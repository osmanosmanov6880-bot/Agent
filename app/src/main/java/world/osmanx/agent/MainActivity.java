package world.osmanx.agent;
import android.Manifest;import android.app.*;import android.content.*;import android.content.pm.PackageManager;import android.net.Uri;import android.os.*;import android.webkit.*;import android.widget.Toast;import android.view.View;import java.io.*;import java.nio.charset.StandardCharsets;import org.json.JSONObject;
public class MainActivity extends Activity {
 private WebView web;private EnginePanel enginePanel;private boolean hqOpened=false;private boolean pageReady=false;private int pendingAgent=-1;private String pendingShare="";private String exportText="";private static final int EXPORT=31,IMPORT=32;private static final String LOCAL="file:///android_asset/index.html";
 @Override public void onCreate(Bundle b){super.onCreate(b);readIntent(getIntent());ReminderReceiver.ensure(this);ReminderReceiver.restore(this);web=new WebView(this);web.setBackgroundColor(0xff080a0c);installSafeContent();WebSettings s=web.getSettings();s.setJavaScriptEnabled(true);s.setDomStorageEnabled(true);s.setAllowFileAccess(false);s.setAllowContentAccess(false);s.setAllowFileAccessFromFileURLs(false);s.setAllowUniversalAccessFromFileURLs(false);s.setBlockNetworkLoads(true);s.setJavaScriptCanOpenWindowsAutomatically(false);s.setSupportMultipleWindows(false);web.setWebViewClient(new WebViewClient(){@Override public void onPageFinished(WebView w,String u){if(LOCAL.equals(u)){pageReady=true;boolean deep=pendingAgent>0||!pendingShare.isEmpty();openPending();if(!deep&&!hqOpened){hqOpened=true;openHQ();}}}@Override public boolean shouldOverrideUrlLoading(WebView w,WebResourceRequest r){return !LOCAL.equals(r.getUrl().toString());}@Override public boolean shouldOverrideUrlLoading(WebView w,String u){return !LOCAL.equals(u);}});web.setWebChromeClient(new WebChromeClient());web.addJavascriptInterface(new Bridge(),"OSMANXNative");web.loadUrl(LOCAL);}
 /**
  * Apply system insets to a real parent layout, not to WebView's own padding.
  * The WebView viewport is physically measured inside the safe content area.
  */
 private void installSafeContent(){
  android.widget.FrameLayout root=new android.widget.FrameLayout(this);
  root.setBackgroundColor(0xff080a0c);
  root.setClipToPadding(true);
  android.widget.LinearLayout column=new android.widget.LinearLayout(this);
  column.setOrientation(android.widget.LinearLayout.VERTICAL);
  root.addView(column,new android.widget.FrameLayout.LayoutParams(-1,-1));
  android.widget.Button engine=new android.widget.Button(this);
  engine.setText("OSMANX  /  Открыть штаб");
  engine.setTextColor(0xffe8c580);
  engine.setBackgroundColor(0xff17191b);
  engine.setAllCaps(false);
  engine.setOnClickListener(v->openHQ());
  column.addView(engine,new android.widget.LinearLayout.LayoutParams(-1,-2));
  column.addView(web,new android.widget.LinearLayout.LayoutParams(-1,0,1));
  if(Build.VERSION.SDK_INT>=30){
   getWindow().setDecorFitsSystemWindows(false);
   root.setOnApplyWindowInsetsListener((v,in)->{
    android.graphics.Insets safe=in.getInsets(android.view.WindowInsets.Type.systemBars()|android.view.WindowInsets.Type.displayCutout()|android.view.WindowInsets.Type.ime());
    if(v.getPaddingLeft()!=safe.left||v.getPaddingTop()!=safe.top||v.getPaddingRight()!=safe.right||v.getPaddingBottom()!=safe.bottom){
     v.setPadding(safe.left,safe.top,safe.right,safe.bottom);
    }
    return android.view.WindowInsets.CONSUMED;
   });
  }
  setContentView(root);
  if(Build.VERSION.SDK_INT>=30){
   android.view.WindowInsetsController controller=getWindow().getInsetsController();
   if(controller!=null)controller.setSystemBarsAppearance(0,android.view.WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS|android.view.WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS);
   root.post(root::requestApplyInsets);
  }
 }
 private void openHQ(){if(!pageReady)return;web.evaluateJavascript("localStorage.getItem('osmanx.agent.v1')", value->{if(isFinishing())return;enginePanel=new EnginePanel(this);enginePanel.show(value);});}
 private void readIntent(Intent i){pendingAgent=i.getIntExtra("agent",-1);pendingShare="";if(Intent.ACTION_SEND.equals(i.getAction())&&"text/plain".equals(i.getType())){String text=i.getStringExtra(Intent.EXTRA_TEXT);if(text!=null&&text.length()<=16000)pendingShare=text;}}
 private void openPending(){if(!pageReady)return;if(!pendingShare.isEmpty()){String value=pendingShare;pendingShare="";pendingAgent=-1;web.evaluateJavascript("window.OSMANXShareChat && window.OSMANXShareChat("+JSONObject.quote(value)+")",null);return;}if(pendingAgent>0){int id=pendingAgent;pendingAgent=-1;web.evaluateJavascript("window.OSMANXOpenAgent && window.OSMANXOpenAgent("+id+")",null);}}
 @Override protected void onNewIntent(Intent i){super.onNewIntent(i);setIntent(i);readIntent(i);if((pendingAgent>0||!pendingShare.isEmpty())&&enginePanel!=null)enginePanel.dismiss();openPending();}
 private boolean allowed(String url){if("https://chatgpt.com/".equals(url)||"https://chatgpt.com/schedules".equals(url))return true;try{java.net.URI u=new java.net.URI(url);String h=u.getHost(),p=u.getPath();return "https".equals(u.getScheme())&&h!=null&&(h.equals("chatgpt.com")||h.equals("www.chatgpt.com")||h.equals("chat.openai.com"))&&u.getUserInfo()==null&&u.getPort()==-1&&p!=null&&p.matches("/(?:g/[A-Za-z0-9_-]+(?:/[A-Za-z0-9_-]+)?/)?c/[A-Za-z0-9_-]+/?")&&u.getRawPath().equals(p)&&u.getRawQuery()==null&&u.getRawFragment()==null;}catch(Exception e){return false;}}
 private void launchChat(String url){if(!allowed(url))return;try{startActivity(new Intent(Intent.ACTION_VIEW,Uri.parse(url)));}catch(Exception e){Toast.makeText(this,"Не удалось открыть чат",Toast.LENGTH_SHORT).show();}}
 private class Bridge {
 @JavascriptInterface public void pin(int id,String name){if(id<1)return;runOnUiThread(()->{android.content.pm.ShortcutManager sm=getSystemService(android.content.pm.ShortcutManager.class);if(sm==null||!sm.isRequestPinShortcutSupported()){Toast.makeText(MainActivity.this,"Этот лаунчер не поддерживает ярлыки",Toast.LENGTH_LONG).show();return;}Intent i=new Intent(MainActivity.this,MainActivity.class).setAction(Intent.ACTION_VIEW).putExtra("agent",id).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP|Intent.FLAG_ACTIVITY_SINGLE_TOP);android.content.pm.ShortcutInfo si=new android.content.pm.ShortcutInfo.Builder(MainActivity.this,"agent_"+id).setShortLabel(name.length()>30?name.substring(0,30):name).setIcon(android.graphics.drawable.Icon.createWithResource(MainActivity.this,R.drawable.agent_icon)).setIntent(i).build();sm.requestPinShortcut(si,null);});}
 @JavascriptInterface public void openChat(String url){if(!allowed(url))return;runOnUiThread(()->launchChat(url));}
 @JavascriptInterface public void copyAndOpen(String url,String text){if(!allowed(url)||text==null||text.length()>100000)return;runOnUiThread(()->{((ClipboardManager)getSystemService(CLIPBOARD_SERVICE)).setPrimaryClip(ClipData.newPlainText("OSMANX",text));launchChat(url);});}
 @JavascriptInterface public long nextDue(int id){return ReminderReceiver.dueAt(MainActivity.this,id);}
 @JavascriptInterface public void notifyAgent(int agent,String title,String body){if(agent<1)return;runOnUiThread(()->ReminderReceiver.notifyAgent(MainActivity.this,(int)(System.currentTimeMillis()&0x7fffffff),agent,title,body));}
 @JavascriptInterface public void copy(String text){runOnUiThread(()->((ClipboardManager)getSystemService(CLIPBOARD_SERVICE)).setPrimaryClip(ClipData.newPlainText("OSMANX",text)));}
 @JavascriptInterface public void schedule(int id,String name,int minutes){runOnUiThread(()->ReminderReceiver.schedule(MainActivity.this,id,name,minutes));}
 @JavascriptInterface public void cancel(int id){runOnUiThread(()->ReminderReceiver.cancel(MainActivity.this,id));}
 @JavascriptInterface public void notify(String title,String body){runOnUiThread(()->ReminderReceiver.notifyUser(MainActivity.this,(int)(System.currentTimeMillis()&0x7fffffff),title,body));}
 @JavascriptInterface public void requestNotifications(){runOnUiThread(()->{if(Build.VERSION.SDK_INT>=33&&checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)!=PackageManager.PERMISSION_GRANTED)requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS},9);});}
 @JavascriptInterface public void exportData(String json){runOnUiThread(()->{exportText=json;Intent i=new Intent(Intent.ACTION_CREATE_DOCUMENT).setType("application/json").addCategory(Intent.CATEGORY_OPENABLE).putExtra(Intent.EXTRA_TITLE,"OSMANX-backup.json");startActivityForResult(i,EXPORT);});}
 @JavascriptInterface public void importData(){runOnUiThread(()->startActivityForResult(new Intent(Intent.ACTION_OPEN_DOCUMENT).setType("application/json").addCategory(Intent.CATEGORY_OPENABLE),IMPORT));}
 }
 @Override protected void onActivityResult(int request,int result,Intent data){super.onActivityResult(request,result,data);if(request==EnginePanel.EXPORT_REQUEST){if(enginePanel!=null)enginePanel.saveExport(result,data);return;}if(result!=RESULT_OK||data==null||data.getData()==null)return;try{if(request==EXPORT){try(OutputStream out=getContentResolver().openOutputStream(data.getData())){if(out==null)throw new IOException();out.write(exportText.getBytes(StandardCharsets.UTF_8));}exportText="";Toast.makeText(this,"Резервная копия сохранена",Toast.LENGTH_SHORT).show();}else if(request==IMPORT){try(InputStream in=getContentResolver().openInputStream(data.getData());ByteArrayOutputStream out=new ByteArrayOutputStream()){if(in==null)throw new IOException();byte[] b=new byte[8192];int n;while((n=in.read(b))!=-1){if(out.size()+n>5000000)throw new IOException("Too large");out.write(b,0,n);}String json=new String(out.toByteArray(),StandardCharsets.UTF_8);web.evaluateJavascript("window.OSMANXImport("+JSONObject.quote(json)+")",null);}}}catch(Exception e){Toast.makeText(this,"Ошибка файла",Toast.LENGTH_LONG).show();}}
 @Override public void onBackPressed(){web.evaluateJavascript("window.OSMANXBack ? window.OSMANXBack() : false",v->{if("false".equals(v))finish();});}
}
