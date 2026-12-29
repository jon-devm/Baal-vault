package com.vsscap.baalvault;
import android.app.NotificationChannel; import android.app.NotificationManager;
import android.app.PendingIntent; import android.content.Context; import android.content.Intent;
import android.content.pm.PackageManager; import android.net.Uri; import android.os.Build;
/** Camada de notificacoes locais (Android puro, sem Firebase).
 *  O servico FCM (firebase/BaalMessagingService.java, ativado apos o
 *  google-services.json) e o UpdateChecker chamam show() daqui.
 *  Regra: nunca colocar senha, item do cofre ou dado sensivel em notificacao. */
public final class BaalNotifications {
  public static final String CH_UPDATES="atualizacoes", CH_SECURITY="seguranca", CH_BACKUP="backup";
  private BaalNotifications(){}
  public static void ensureChannels(Context c){
    NotificationManager nm=(NotificationManager)c.getSystemService(Context.NOTIFICATION_SERVICE);
    if(nm==null) return;
    nm.createNotificationChannel(new NotificationChannel(CH_UPDATES,"Atualizacoes",NotificationManager.IMPORTANCE_DEFAULT));
    nm.createNotificationChannel(new NotificationChannel(CH_SECURITY,"Seguranca",NotificationManager.IMPORTANCE_HIGH));
    nm.createNotificationChannel(new NotificationChannel(CH_BACKUP,"Backup",NotificationManager.IMPORTANCE_LOW));
  }
  public static boolean canPost(Context c){
    return Build.VERSION.SDK_INT<33 || c.checkSelfPermission("android.permission.POST_NOTIFICATIONS")==PackageManager.PERMISSION_GRANTED;
  }
  /** url opcional (https). Retorna false se sem permissao (Android 13+). */
  public static boolean show(Context c,String channel,String title,String body,String url){
    ensureChannels(c); if(!canPost(c)) return false;
    Intent open = (url!=null && url.startsWith("https://"))
      ? new Intent(Intent.ACTION_VIEW,Uri.parse(url))
      : c.getPackageManager().getLaunchIntentForPackage(c.getPackageName());
    PendingIntent pi = open==null?null:PendingIntent.getActivity(c,(int)System.currentTimeMillis(),open,
      PendingIntent.FLAG_UPDATE_CURRENT|PendingIntent.FLAG_IMMUTABLE);
    android.app.Notification n=new android.app.Notification.Builder(c,channel)
      .setSmallIcon(android.R.drawable.ic_dialog_info)
      .setContentTitle(title).setContentText(body)
      .setStyle(new android.app.Notification.BigTextStyle().bigText(body))
      .setAutoCancel(true).setContentIntent(pi).build();
    NotificationManager nm=(NotificationManager)c.getSystemService(Context.NOTIFICATION_SERVICE);
    if(nm==null) return false;
    nm.notify((int)(System.currentTimeMillis()%100000),n); return true;
  }
}
