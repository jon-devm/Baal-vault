package com.vsscap.baalvault;
import android.content.SharedPreferences;
import com.google.firebase.messaging.FirebaseMessagingService;
import com.google.firebase.messaging.RemoteMessage;
import java.util.Map;
/** FCM: recebe push e mostra via BaalNotifications.
 *  ATIVACAO: mover para app/src/main/java/... somente junto com a
 *  dependencia firebase-messaging e o google-services.json (ver
 *  docs/firebase-notificacoes.md). Sem isso nao compila no build manual.
 *  Payload esperado (data): tipo=atualizacao|seguranca|backup, titulo, corpo, url(https).
 *  NUNCA enviar senha/item do cofre/dado sensivel em push. */
public class BaalMessagingService extends FirebaseMessagingService {
  @Override public void onMessageReceived(RemoteMessage msg){
    Map<String,String> d=msg.getData();
    String titulo=d.getOrDefault("titulo", msg.getNotification()!=null?msg.getNotification().getTitle():"baal vault");
    String corpo=d.getOrDefault("corpo", msg.getNotification()!=null?msg.getNotification().getBody():"");
    String tipo=d.getOrDefault("tipo","atualizacao");
    String canal="seguranca".equals(tipo)?BaalNotifications.CH_SECURITY
               :"backup".equals(tipo)?BaalNotifications.CH_BACKUP:BaalNotifications.CH_UPDATES;
    if(titulo!=null && corpo!=null && !corpo.isEmpty())
      BaalNotifications.show(this,canal,titulo,corpo,d.get("url"));
  }
  @Override public void onNewToken(String token){
    // Token fica so no aparelho ate existir servidor proprio; nunca logar.
    SharedPreferences p=getSharedPreferences("fcm",MODE_PRIVATE);
    p.edit().putString("token",token).apply();
  }
}
