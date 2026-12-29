package com.vsscap.baalvault;
import android.app.Activity; import android.app.AlertDialog; import android.content.Intent; import android.content.SharedPreferences; import android.net.Uri;
import org.json.JSONObject; import java.io.BufferedReader; import java.io.InputStreamReader; import java.net.HttpURLConnection; import java.net.URL;
/** Verifica release nova no GitHub e avisa, igual ao Fr7. Sem baixar/instalar sozinho. */
public final class UpdateChecker {
  private static final String API="https://api.github.com/repos/jon-devm/Baal-vault/releases/latest";
  public static void check(Activity a){
    SharedPreferences p=a.getSharedPreferences("updates",0);
    if(System.currentTimeMillis()-p.getLong("last",0)<6*3600_000L) return;
    new Thread(()->{ try{
      HttpURLConnection c=(HttpURLConnection)new URL(API).openConnection();
      c.setRequestProperty("Accept","application/vnd.github+json"); c.setConnectTimeout(8000); c.setReadTimeout(8000);
      if(c.getResponseCode()!=200) return;
      StringBuilder sb=new StringBuilder(); try(BufferedReader r=new BufferedReader(new InputStreamReader(c.getInputStream()))){String l;while((l=r.readLine())!=null)sb.append(l);}
      JSONObject j=new JSONObject(sb.toString()); String tag=j.optString("tag_name","").replaceFirst("^v","");
      String url=j.optString("html_url","https://github.com/jon-devm/Baal-vault/releases");
      p.edit().putLong("last",System.currentTimeMillis()).apply();
      String cur=a.getPackageManager().getPackageInfo(a.getPackageName(),0).versionName;
      if(!tag.isEmpty()&&compare(tag,cur)>0&&!tag.equals(p.getString("dismissed",""))){
        a.runOnUiThread(()->new AlertDialog.Builder(a).setTitle("Nova versão do baal vault")
          .setMessage("A versão "+tag+" está disponível (você está na "+cur+"). Baixar a atualização?")
          .setPositiveButton("Baixar", (d,w)->a.startActivity(new Intent(Intent.ACTION_VIEW,Uri.parse(url))))
          .setNegativeButton("Depois",null)
          .setNeutralButton("Não mostrar esta", (d,w)->p.edit().putString("dismissed",tag).apply()).show());
      }
    }catch(Exception ignored){} }).start();
  }
  static int compare(String a,String b){String[] x=a.split("\\."),y=b.split("\\.");for(int i=0;i<Math.max(x.length,y.length);i++){int xi=i<x.length?num(x[i]):0,yi=i<y.length?num(y[i]):0;if(xi!=yi)return Integer.compare(xi,yi);}return 0;}
  static int num(String s){try{return Integer.parseInt(s.replaceAll("[^0-9]",""));}catch(Exception e){return 0;}}
}
