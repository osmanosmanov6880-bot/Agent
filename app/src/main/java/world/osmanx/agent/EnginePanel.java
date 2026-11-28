package world.osmanx.agent;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.SharedPreferences;
import android.os.Handler;
import android.os.Looper;
import android.text.InputType;
import android.view.ViewGroup;
import android.widget.*;
import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import javax.net.ssl.HttpsURLConnection;
import org.json.*;

/** Real transport to the owner-operated Codex worker, independent of local reminders. */
final class EnginePanel {
    private final Activity activity;
    private final SharedPreferences prefs;
    private final ExecutorService net=Executors.newSingleThreadExecutor();
    private final Handler handler=new Handler(Looper.getMainLooper());
    private final ArrayList<JSONObject> agents=new ArrayList<>();
    private EditText origin,secret,rounds,interval,prompt;
    private TextView status;
    private Spinner picker;
    private Button check,start,refresh,stop;
    private AlertDialog dialog;
    private boolean busy=false,closed=false;
    private String job="";
    EnginePanel(Activity a){activity=a;prefs=a.getSharedPreferences("engine_private",0);}
    private int dp(int n){return Math.round(n*activity.getResources().getDisplayMetrics().density);}
    private void label(LinearLayout box,String text){
        TextView v=new TextView(activity);v.setText(text);v.setTextColor(0xffe8c580);v.setPadding(0,dp(10),0,dp(4));box.addView(v);
    }
    private EditText field(LinearLayout box,String value,int type){
        EditText e=new EditText(activity);e.setTextColor(0xffeeeeee);e.setHintTextColor(0xff999999);e.setInputType(type);e.setText(value);box.addView(e,new LinearLayout.LayoutParams(-1,-2));return e;
    }
    private Button button(LinearLayout box,String title,Runnable f){
        Button b=new Button(activity);b.setText(title);b.setAllCaps(false);b.setOnClickListener(v->f.run());box.addView(b,new LinearLayout.LayoutParams(-1,-2));return b;
    }
    void show(String raw){
        try{
            Object parsed=new JSONTokener(raw==null?"null":raw).nextValue();
            if(parsed instanceof String){
                JSONArray arr=new JSONObject((String)parsed).optJSONArray("agents");
                if(arr!=null)for(int i=0;i<arr.length();i++){JSONObject a=arr.optJSONObject(i);if(a!=null&&!a.optString("task").trim().isEmpty())agents.add(a);}
            }
        }catch(Exception ignored){}
        ScrollView scroll=new ScrollView(activity);
        LinearLayout box=new LinearLayout(activity);box.setOrientation(1);box.setPadding(dp(18),dp(8),dp(18),dp(20));box.setBackgroundColor(0xff101317);scroll.addView(box);
        label(box,"Реальное выполнение • Codex через собственный сервер");
        label(box,"Адрес HTTPS-исполнителя");
        origin=field(box,prefs.getString("origin",""),InputType.TYPE_CLASS_TEXT|InputType.TYPE_TEXT_VARIATION_URI);origin.setHint("https://engine.example.org");
        label(box,"Ключ подключения к твоему серверу (не пароль ChatGPT)");
        secret=field(box,prefs.getString("secret",""),InputType.TYPE_CLASS_TEXT|InputType.TYPE_TEXT_VARIATION_PASSWORD);
        label(box,"Профиль и задание");picker=new Spinner(activity);ArrayList<String> names=new ArrayList<>();names.add("Новое задание");for(JSONObject a:agents)names.add(a.optString("name","Агент"));
        picker.setAdapter(new ArrayAdapter<>(activity,android.R.layout.simple_spinner_dropdown_item,names));box.addView(picker);
        prompt=field(box,"",InputType.TYPE_CLASS_TEXT|InputType.TYPE_TEXT_FLAG_MULTI_LINE);prompt.setMinLines(4);prompt.setHint("Опиши задачу");
        picker.setOnItemSelectedListener(new android.widget.AdapterView.OnItemSelectedListener(){
            public void onItemSelected(android.widget.AdapterView<?> p,android.view.View v,int i,long id){if(i>0){JSONObject a=agents.get(i-1);prompt.setText(a.optString("task"));interval.setText(String.valueOf(Math.max(10,a.optInt("interval",10))));}}
            public void onNothingSelected(android.widget.AdapterView<?> p){}
        });
        label(box,"Число итераций (1–24)");rounds=field(box,"1",InputType.TYPE_CLASS_NUMBER);
        label(box,"Интервал между завершёнными итерациями (минуты)");interval=field(box,"10",InputType.TYPE_CLASS_NUMBER);
        status=new TextView(activity);status.setTextColor(0xffeeeeee);status.setTextIsSelectable(true);status.setPadding(0,dp(12),0,dp(12));box.addView(status);
        job=prefs.getString("job","");
        status.setText(job.isEmpty()?"Не подключено. Локальный таймер не запускает ИИ.":"Последнее задание: "+job+"\nНажми «Проверить результат».");
        check=button(box,"Проверить подключение",()->request("GET","/v1/health",null,false));
        start=button(box,"Отправить задание на исполнение",()->{
            try{
                int n=Integer.parseInt(rounds.getText().toString()),m=Integer.parseInt(interval.getText().toString());
                String task=prompt.getText().toString().trim();
                if(n<1||n>24||m<10||m>1440||task.isEmpty()||task.length()>30000)throw new IllegalArgumentException("Задание до 30 000 знаков, 1–24 итерации, интервал 10–1440 мин.");
                String id=UUID.randomUUID().toString();
                JSONObject data=new JSONObject().put("id",id).put("prompt",task).put("rounds",n).put("interval",m);
                new AlertDialog.Builder(activity).setTitle("Запустить Codex?").setMessage("Задание будет отправлено на указанный сервер и может расходовать доступный лимит Codex. Изменения ограничены рабочей папкой.").setNegativeButton("Отмена",null).setPositiveButton("Запустить",(d,w)->{
                    job=id;request("POST","/v1/jobs",data,true);
                }).show();
            }catch(Exception e){status.setText(e.getMessage());}
        });
        refresh=button(box,"Проверить результат",()->{if(!job.isEmpty())request("GET","/v1/jobs/"+job,null,true);else status.setText("Сначала запусти задание.");});
        stop=button(box,"Остановить следующие итерации",()->{if(!job.isEmpty())request("POST","/v1/jobs/"+job+"/stop",new JSONObject(),true);});
        button(box,"Открыть облачные задачи ChatGPT",()->activity.startActivity(new android.content.Intent(android.content.Intent.ACTION_VIEW,android.net.Uri.parse("https://chatgpt.com/schedules"))));
        label(box,"Обычные чаты не синхронизируются с Codex. Здесь отображается ответ реального исполнителя, а не проценты таймера.");
        dialog=new AlertDialog.Builder(activity).setTitle("OSMANX • REAL ENGINE").setView(scroll).setNegativeButton("Закрыть",null).create();
        dialog.setOnDismissListener(d->{closed=true;handler.removeCallbacksAndMessages(null);net.shutdownNow();});dialog.show();
        handler.postDelayed(poll,6000);
    }
    private final Runnable poll=new Runnable(){public void run(){if(closed)return;if(!busy&&!job.isEmpty()&&origin.getText().toString().trim().equals(prefs.getString("origin","")))request("GET","/v1/jobs/"+job,null,true);handler.postDelayed(this,6000);}};
    private void request(String method,String path,JSONObject data,boolean isJob){
        if(busy||closed)return;
        String address=origin.getText().toString().trim().replaceAll("/+$",""),token=secret.getText().toString().trim();
        try{
            URI u=new URI(address);
            if(!"https".equals(u.getScheme())||u.getHost()==null||u.getUserInfo()!=null||u.getQuery()!=null||u.getFragment()!=null||!(u.getPath()==null||u.getPath().isEmpty())||token.length()<24||token.length()>256||token.contains("\n")||token.contains("\r"))throw new Exception();
        }catch(Exception e){status.setText("Введи корректный HTTPS-адрес без пути и ключ от 24 знаков.");return;}
        if(!address.equals(prefs.getString("origin",""))&&!path.equals("/v1/health")&&!path.equals("/v1/jobs")){status.setText("Сначала проверь новый сервер или создай на нём задание.");return;}
        if(path.equals("/v1/jobs"))prefs.edit().putString("origin",address).putString("secret",token).putString("job",job).apply();
        busy=true;start.setEnabled(false);check.setEnabled(false);refresh.setEnabled(false);stop.setEnabled(false);
        status.setText("Запрос к исполнителю…");
        net.execute(()->{
            String message;
            try{
                JSONObject r=call(address+path,token,method,data);
                if(!isJob){
                    prefs.edit().putString("origin",address).putString("secret",token).apply();
                    message="Сервер отвечает. "+(r.optBoolean("chatgpt_login")?"Codex авторизован в ChatGPT.":"Codex не авторизован через ChatGPT: войди на сервере.");
                }else{
                    String state=r.optString("status","unknown");
                    String ru=switch(state){case "queued"->"В очереди";case "running"->"Codex выполняет итерацию";case "waiting"->"Ожидает следующей итерации";case "completed"->"Все запуски завершены";case "failed"->"Ошибка исполнения";case "stopped"->"Остановлено";default->state;};
                    message=ru+"\nИтерации: "+r.optInt("completed")+"/"+r.optInt("rounds")+"\nID: "+r.optString("id")+"\n"+(r.optBoolean("stop_requested")?"Следующие итерации остановлены.\n":"")+"\n"+r.optString("result")+"\n"+r.optString("error");
                }
            }catch(Exception e){message="Нет подтверждения от исполнителя: "+e.getMessage()+"\nНе считай задание выполненным. Проверь соединение и статус по ID.";}
            String out=message;handler.post(()->{if(closed)return;busy=false;status.setText(out);start.setEnabled(true);check.setEnabled(true);refresh.setEnabled(true);stop.setEnabled(true);});
        });
    }
    private static JSONObject call(String url,String token,String method,JSONObject data)throws Exception{
        HttpsURLConnection c=(HttpsURLConnection)new URL(url).openConnection();
        try{
            c.setInstanceFollowRedirects(false);c.setConnectTimeout(10000);c.setReadTimeout(15000);c.setRequestMethod(method);
            c.setRequestProperty("Authorization","Bearer "+token);c.setRequestProperty("Accept","application/json");
            if(data!=null){c.setDoOutput(true);c.setRequestProperty("Content-Type","application/json; charset=utf-8");byte[] b=data.toString().getBytes(StandardCharsets.UTF_8);c.setFixedLengthStreamingMode(b.length);try(OutputStream os=c.getOutputStream()){os.write(b);}}
            int code=c.getResponseCode();if(code<200||code>=300)throw new IOException("HTTP "+code);
            try(InputStream in=c.getInputStream();ByteArrayOutputStream out=new ByteArrayOutputStream()){
                byte[] b=new byte[4096];int n;while((n=in.read(b))!=-1){if(out.size()+n>512000)throw new IOException("Ответ слишком большой");out.write(b,0,n);}return new JSONObject(out.toString("UTF-8"));
            }
        }finally{c.disconnect();}
    }
}
