package world.osmanx.agent;

import android.app.Activity;
import android.app.Dialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.net.Uri;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.view.Window;
import android.view.WindowManager;
import android.webkit.*;
import android.widget.FrameLayout;
import android.widget.Toast;
import java.io.*;
import java.net.URI;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import javax.net.ssl.HttpsURLConnection;
import org.json.*;

/** Only the trusted bundled HQ page receives a native bridge. */
final class EnginePanel {
    static final int EXPORT_REQUEST=35;
    private static final String LOCAL="file:///android_asset/studio.html";
    private final Activity activity;
    private final SharedPreferences prefs;
    private final ExecutorService net=Executors.newSingleThreadExecutor();
    private final Handler ui=new Handler(Looper.getMainLooper());
    private WebView web;
    private Dialog dialog;
    private boolean busy=false,closed=false,ready=false;
    private String job="",jobState="unknown";
    private byte[] pendingZip;
    EnginePanel(Activity a){activity=a;prefs=a.getSharedPreferences("engine_private",0);}
    void show(String raw){
        JSONArray agents=new JSONArray();
        try{
            Object parsed=new JSONTokener(raw==null?"null":raw).nextValue();
            if(parsed instanceof String){
                JSONArray arr=new JSONObject((String)parsed).optJSONArray("agents");
                if(arr!=null)for(int i=0;i<arr.length();i++){
                    JSONObject a=arr.optJSONObject(i);
                    if(a!=null&&!a.optString("task").trim().isEmpty())agents.put(new JSONObject().put("name",a.optString("name","Агент")).put("task",a.optString("task")));
                }
            }
        }catch(Exception ignored){}
        job=prefs.getString("job","");if(!validId(job))job="";
        final JSONObject initial=new JSONObject();
        try{initial.put("origin",prefs.getString("origin","")).put("secret",prefs.getString("secret","")).put("job",job).put("agents",agents);}catch(JSONException ignored){}
        dialog=new Dialog(activity,android.R.style.Theme_Material_NoActionBar);web=new WebView(activity);web.setBackgroundColor(0xff080f1c);
        WebSettings s=web.getSettings();s.setJavaScriptEnabled(true);s.setDomStorageEnabled(false);s.setAllowFileAccess(false);s.setAllowContentAccess(false);s.setBlockNetworkLoads(true);s.setJavaScriptCanOpenWindowsAutomatically(false);s.setSupportMultipleWindows(false);
        web.setWebViewClient(new WebViewClient(){
            @Override public boolean shouldOverrideUrlLoading(WebView w,WebResourceRequest r){return !LOCAL.equals(r.getUrl().toString());}
            @Override public boolean shouldOverrideUrlLoading(WebView w,String u){return !LOCAL.equals(u);}
            @Override public void onPageFinished(WebView w,String u){if(!ready&&LOCAL.equals(u)&&!closed){ready=true;emit("engineInit",initial);}}
        });
        web.setWebChromeClient(new WebChromeClient());web.addJavascriptInterface(new Bridge(),"OSMANXEngine");
        FrameLayout root=new FrameLayout(activity);root.setBackgroundColor(0xff080f1c);root.addView(web,new FrameLayout.LayoutParams(-1,-1));dialog.setContentView(root);
        dialog.setOnDismissListener(d->{closed=true;pendingZip=null;net.shutdownNow();web.removeJavascriptInterface("OSMANXEngine");web.destroy();});dialog.show();
        Window window=dialog.getWindow();
        if(window!=null){
            window.setLayout(-1,-1);window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
            if(Build.VERSION.SDK_INT>=30){
                window.setDecorFitsSystemWindows(false);
                root.setOnApplyWindowInsetsListener((v,in)->{android.graphics.Insets safe=in.getInsets(android.view.WindowInsets.Type.systemBars()|android.view.WindowInsets.Type.displayCutout()|android.view.WindowInsets.Type.ime());v.setPadding(safe.left,safe.top,safe.right,safe.bottom);return android.view.WindowInsets.CONSUMED;});
                root.post(root::requestApplyInsets);
                android.view.WindowInsetsController controller=window.getInsetsController();if(controller!=null)controller.setSystemBarsAppearance(0,android.view.WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS|android.view.WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS);
            }
        }
        web.loadUrl(LOCAL);
    }
    private void emit(String fn,JSONObject data){if(!closed&&ready)web.evaluateJavascript("window."+fn+"(JSON.parse("+JSONObject.quote(data.toString())+"))",null);}
    private final class Bridge {
        @JavascriptInterface public void close(){ui.post(()->dialog.dismiss());}
        @JavascriptInterface public void cloud(){ui.post(()->{try{activity.startActivity(new Intent(Intent.ACTION_VIEW,Uri.parse("https://chatgpt.com/schedules")));}catch(Exception ignored){}});}
        @JavascriptInterface public void copy(String value){if(value!=null&&value.length()<=100000)ui.post(()->((ClipboardManager)activity.getSystemService(Context.CLIPBOARD_SERVICE)).setPrimaryClip(ClipData.newPlainText("OSMANX",value)));}
        @JavascriptInterface public void request(String input){if(input==null||input.length()>100000)return;ui.post(()->handle(input));}
    }
    private boolean validId(String id){return id!=null&&id.matches("[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}");}
    private boolean terminal(){return "completed".equals(jobState)||"failed".equals(jobState)||"stopped".equals(jobState);}
    private JSONObject failure(String action,String message){JSONObject r=new JSONObject();try{r.put("action",action).put("error",message==null?"Неизвестная ошибка":message);if(!job.isEmpty())r.put("id",job);}catch(JSONException ignored){}return r;}
    private void handle(String input){
        if(closed||busy)return;String action="";
        try{
            JSONObject q=new JSONObject(input);action=q.optString("action");
            String address=q.optString("origin").trim().replaceAll("/+$",""),token=q.optString("secret").trim();
            URI u=new URI(address);
            if(!"https".equals(u.getScheme())||u.getHost()==null||u.getUserInfo()!=null||u.getQuery()!=null||u.getFragment()!=null||!(u.getPath()==null||u.getPath().isEmpty())||token.length()<32||token.length()>256||token.contains("\n")||token.contains("\r"))throw new IOException("Укажи HTTPS-адрес без пути и ключ от 32 знаков.");
            String saved=prefs.getString("origin","");
            if(!job.isEmpty()&&!terminal()&&!address.equals(saved))throw new IOException("Сначала проверь или заверши текущее задание на прежнем сервере.");
            String method,path,target=job;JSONObject body=null;
            switch(action){
                case "health":method="GET";path="/v1/health";break;
                case "list":method="GET";path="/v1/jobs";break;
                case "start":
                    if(!job.isEmpty()&&!terminal())throw new IOException("Сначала проверь или останови выбранное задание.");
                    String prompt=q.optString("prompt");int rounds=q.optInt("rounds",0),interval=q.optInt("interval",0);
                    if(prompt.trim().isEmpty()||prompt.length()>30000||rounds<1||rounds>24||interval<10||interval>1440)throw new IOException("Проверь задание и параметры запуска.");
                    job=UUID.randomUUID().toString();target=job;jobState="unknown";
                    body=new JSONObject().put("id",job).put("prompt",prompt).put("rounds",rounds).put("interval",interval);
                    method="POST";path="/v1/jobs";prefs.edit().putString("origin",address).putString("secret",token).putString("job",job).apply();break;
                case "select":
                    target=q.optString("id");if(!validId(target)||!address.equals(saved))throw new IOException("Некорректный проект.");
                    method="GET";path="/v1/jobs/"+target;break;
                case "status":case "stop":case "export":
                    if(!validId(job)||!job.equals(q.optString("job"))||!address.equals(saved))throw new IOException("Нет задания для этого сервера.");
                    if(action.equals("export")&&!terminal())throw new IOException("Архив доступен после завершения задания.");
                    method=action.equals("stop")?"POST":"GET";path="/v1/jobs/"+job+(action.equals("stop")?"/stop":action.equals("export")?"/export":"");if(action.equals("stop"))body=new JSONObject();break;
                default:throw new IOException("Неизвестная команда.");
            }
            final String op=action,verb=method,endpoint=path,jobAtRequest=target;final JSONObject payload=body;busy=true;
            net.execute(()->{
                JSONObject out;byte[] zip=null;
                try{
                    out=call(address+endpoint,token,verb,payload,op.equals("export")?8_000_000:512_000);out.put("action",op);
                    if(op.equals("export")){
                        if(!jobAtRequest.equals(out.optString("id")))throw new IOException("Архив не соответствует заданию.");
                        zip=android.util.Base64.decode(out.getString("zip"),android.util.Base64.DEFAULT);if(zip.length>5_000_000)throw new IOException("Архив слишком большой.");
                        out.remove("zip");out.put("message","Выбери место сохранения ZIP.");
                    }else if(!op.equals("health")&&!op.equals("list")){
                        if(!jobAtRequest.equals(out.optString("id")))throw new IOException("Ответ не соответствует заданию.");
                        out.put("error_message",out.optString("error"));out.remove("error");
                    }
                }catch(Exception e){
                    out=new JSONObject();
                    try{out.put("action",op).put("error","Нет подтверждения от сервера: "+e.getMessage());if(!job.isEmpty())out.put("id",job);
                        if((op.equals("status")&&e instanceof HttpFailure&&((HttpFailure)e).code==404)||(op.equals("start")&&e instanceof HttpFailure&&(((HttpFailure)e).code==400||((HttpFailure)e).code==401||((HttpFailure)e).code==503))){out.put("clear_job",true);out.remove("id");}
                    }catch(JSONException ignored){}
                }
                final JSONObject reply=out;final byte[] export=zip;
                ui.post(()->{
                    if(closed)return;busy=false;
                    if(reply.optBoolean("clear_job")){job="";jobState="unknown";prefs.edit().remove("job").apply();}
                    if(!reply.has("error")){
                        if(op.equals("health")){
                            if(!job.isEmpty()&&!address.equals(saved)&&terminal()){job="";jobState="unknown";prefs.edit().remove("job").apply();try{reply.put("clear_job",true);}catch(JSONException ignored){}}
                            prefs.edit().putString("origin",address).putString("secret",token).apply();
                        }else if(op.equals("export")){
                            pendingZip=export;
                            try{Intent i=new Intent(Intent.ACTION_CREATE_DOCUMENT).setType("application/zip").addCategory(Intent.CATEGORY_OPENABLE).putExtra(Intent.EXTRA_TITLE,"OSMANX-"+jobAtRequest.substring(0,8)+".zip");activity.startActivityForResult(i,EXPORT_REQUEST);}catch(Exception e){pendingZip=null;emit("engineReply",failure(op,"Не удалось открыть сохранение ZIP."));return;}
                        }else if(!op.equals("list")){job=jobAtRequest;jobState=reply.optString("status","unknown");prefs.edit().putString("job",job).putString("secret",token).apply();}
                    }
                    emit("engineReply",reply);
                });
            });
        }catch(Exception e){busy=false;emit("engineReply",failure(action,e.getMessage()));}
    }
    void dismiss(){if(dialog!=null&&dialog.isShowing())dialog.dismiss();}
    void saveExport(int result,Intent data){
        byte[] zip=pendingZip;pendingZip=null;if(result!=Activity.RESULT_OK||data==null||data.getData()==null||zip==null)return;
        Uri uri=data.getData();
        new Thread(()->{try(OutputStream out=activity.getContentResolver().openOutputStream(uri)){if(out==null)throw new IOException();out.write(zip);ui.post(()->Toast.makeText(activity,"ZIP сохранён",Toast.LENGTH_SHORT).show());}catch(Exception e){ui.post(()->Toast.makeText(activity,"Не удалось сохранить ZIP",Toast.LENGTH_LONG).show());}}).start();
    }
    private static final class HttpFailure extends IOException {final int code;HttpFailure(int c){super("HTTP "+c);code=c;}}
    private static JSONObject call(String url,String token,String method,JSONObject data,int limit)throws Exception{
        HttpsURLConnection c=(HttpsURLConnection)new URL(url).openConnection();
        try{
            c.setInstanceFollowRedirects(false);c.setConnectTimeout(10000);c.setReadTimeout(20000);c.setRequestMethod(method);c.setRequestProperty("Authorization","Bearer "+token);c.setRequestProperty("Accept","application/json");
            if(data!=null){c.setDoOutput(true);c.setRequestProperty("Content-Type","application/json; charset=utf-8");byte[] b=data.toString().getBytes(StandardCharsets.UTF_8);c.setFixedLengthStreamingMode(b.length);try(OutputStream os=c.getOutputStream()){os.write(b);}}
            int code=c.getResponseCode();if(code<200||code>=300)throw new HttpFailure(code);
            try(InputStream in=c.getInputStream();ByteArrayOutputStream out=new ByteArrayOutputStream()){
                byte[] b=new byte[4096];int n;while((n=in.read(b))!=-1){if(out.size()+n>limit)throw new IOException("Ответ слишком большой");out.write(b,0,n);}return new JSONObject(out.toString("UTF-8"));
            }
        }finally{c.disconnect();}
    }
}
