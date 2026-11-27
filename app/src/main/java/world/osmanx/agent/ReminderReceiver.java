package world.osmanx.agent;

import android.app.AlarmManager;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.os.Build;
import android.os.SystemClock;
import java.util.Map;

/** Local review reminders only. Never sends a request to ChatGPT. */
public class ReminderReceiver extends BroadcastReceiver {
    static final String CHANNEL="osmanx_reminders";
    private static SharedPreferences prefs(Context c) { return c.getSharedPreferences("reminders", Context.MODE_PRIVATE); }
    static void ensure(Context c) {
        NotificationManager n=c.getSystemService(NotificationManager.class);
        n.createNotificationChannel(new NotificationChannel(CHANNEL,"OSMANX — напоминания",NotificationManager.IMPORTANCE_DEFAULT));
    }
    static PendingIntent pending(Context c,int id) {
        return PendingIntent.getBroadcast(c,id,new Intent(c,ReminderReceiver.class).putExtra("id",id),PendingIntent.FLAG_UPDATE_CURRENT|PendingIntent.FLAG_IMMUTABLE);
    }
    static void schedule(Context c,int id,String name,int minutes) {
        if(id<1||minutes<10||minutes>1440)return;
        long due=System.currentTimeMillis()+minutes*60_000L;
        prefs(c).edit().putInt("m"+id,minutes).putString("n"+id,name).putLong("d"+id,due).apply();
        arm(c,id,due);
    }
    static long dueAt(Context c,int id) { return prefs(c).getLong("d"+id,0); }
    static void arm(Context c,int id,long due) {
        long delay=Math.max(1000L,due-System.currentTimeMillis());
        c.getSystemService(AlarmManager.class).setAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP,SystemClock.elapsedRealtime()+delay,pending(c,id));
    }
    static void cancel(Context c,int id) {
        prefs(c).edit().remove("m"+id).remove("n"+id).remove("d"+id).apply();
        c.getSystemService(AlarmManager.class).cancel(pending(c,id));
        c.getSystemService(NotificationManager.class).cancel(id);
    }
    static void restore(Context c) {
        for(Map.Entry<String,?> e:prefs(c).getAll().entrySet()) {
            if(!e.getKey().startsWith("m")||!(e.getValue() instanceof Integer)) continue;
            try {
                int id=Integer.parseInt(e.getKey().substring(1));
                int m=(Integer)e.getValue();
                if(id<1||m<10||m>1440)continue;
                long due=dueAt(c,id);
                if(due<=0) { due=System.currentTimeMillis()+m*60_000L; prefs(c).edit().putLong("d"+id,due).apply(); }
                arm(c,id,due);
            }catch(NumberFormatException ignored){}
        }
    }
    static void notifyUser(Context c,int id,String title,String body) { notifyAgent(c,id,-1,title,body); }
    static void notifyAgent(Context c,int notificationId,int agentId,String title,String body) {
        ensure(c);
        if(Build.VERSION.SDK_INT>=33&&c.checkSelfPermission("android.permission.POST_NOTIFICATIONS")!=PackageManager.PERMISSION_GRANTED)return;
        Intent launch=new Intent(c,MainActivity.class).setAction(Intent.ACTION_VIEW).putExtra("agent",agentId).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP|Intent.FLAG_ACTIVITY_SINGLE_TOP);
        PendingIntent p=PendingIntent.getActivity(c,notificationId,launch,PendingIntent.FLAG_IMMUTABLE|PendingIntent.FLAG_UPDATE_CURRENT);
        Notification n=new Notification.Builder(c,CHANNEL).setSmallIcon(android.R.drawable.ic_popup_reminder).setContentTitle(title).setContentText(body).setStyle(new Notification.BigTextStyle().bigText(body)).setContentIntent(p).setAutoCancel(true).build();
        c.getSystemService(NotificationManager.class).notify(notificationId,n);
    }
    @Override public void onReceive(Context c,Intent i) {
        if(Intent.ACTION_BOOT_COMPLETED.equals(i.getAction())||Intent.ACTION_MY_PACKAGE_REPLACED.equals(i.getAction())) { restore(c);return; }
        int id=i.getIntExtra("id",-1);
        SharedPreferences p=prefs(c); int m=p.getInt("m"+id,0);
        if(id<1||m<10||m>1440)return;
        long oldDue=dueAt(c,id);
        if(oldDue>System.currentTimeMillis()+1000L){arm(c,id,oldDue);return;}
        notifyAgent(c,id,id,"OSMANX · "+p.getString("n"+id,"Агент"),"Пора проверить результат в ChatGPT.");
        long next=System.currentTimeMillis()+m*60_000L;
        p.edit().putLong("d"+id,next).apply();arm(c,id,next);
    }
}
