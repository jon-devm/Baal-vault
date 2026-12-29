package com.vsscap.baalvault;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.hardware.biometrics.BiometricManager;
import android.hardware.biometrics.BiometricPrompt;
import android.net.Uri;
import android.os.Bundle;
import android.os.CancellationSignal;
import android.provider.Settings;
import android.util.Base64;
import android.webkit.JavascriptInterface;
import android.webkit.ValueCallback;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.EditText;
import android.widget.Toast;
import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.Executor;

public class MainActivity extends Activity {
    private WebView web;
    private ValueCallback<Uri[]> fileCallback;
    private String pendingSaveName, pendingSaveText;
    private String pendingImportName = "", pendingImportText = "";
    private boolean pageLoaded = false;
    private final java.util.List<String> pendingJs = new java.util.ArrayList<>();

    /** Run JS now if the UI is loaded, else queue it for onPageFinished.
     *  Cold-start intents (Google return, sync link, shared import) used
     *  to fire after a fixed delay and could be lost before page load. */
    private void evalJs(String js) {
        if (web == null) return;
        web.post(() -> {
            if (pageLoaded) web.evaluateJavascript(js, null);
            else pendingJs.add(js);
        });
    }
    private static final int REQ_FILE = 10, REQ_SAVE = 11, REQ_DRIVE_TREE = 12;

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        getWindow().addFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE);
        web = new WebView(this);
        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setAllowFileAccess(false);
        s.setAllowContentAccess(false);
        s.setSaveFormData(false);
        s.setGeolocationEnabled(false);
        s.setMixedContentMode(WebSettings.MIXED_CONTENT_NEVER_ALLOW);
        web.addJavascriptInterface(new Bridge(), "AndroidVault");
        web.setWebViewClient(new WebViewClient() {
            @Override public void onPageFinished(WebView v, String url) {
                pageLoaded = true;
                for (String js : pendingJs) v.evaluateJavascript(js, null);
                pendingJs.clear();
            }
            @Override public WebResourceResponse shouldInterceptRequest(WebView v, WebResourceRequest req) {
                // Serve the vault UI from assets on a secure-context origin so
                // WebCrypto (crypto.subtle) and localStorage work. No network.
                if ("baal-vault.local".equals(req.getUrl().getHost())) {
                    try {
                        InputStream in = getAssets().open("index.html");
                        return new WebResourceResponse("text/html", "utf-8", in);
                    } catch (Exception e) { return null; }
                }
                return new WebResourceResponse("text/plain", "utf-8",
                    new ByteArrayInputStream(new byte[0]));
            }
        });
        web.setWebChromeClient(new WebChromeClient() {
            @Override public boolean onShowFileChooser(WebView v, ValueCallback<Uri[]> cb, FileChooserParams p) {
                fileCallback = cb;
                Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
                i.addCategory(Intent.CATEGORY_OPENABLE);
                String[] accept = p.getAcceptTypes();
                boolean wantsImage = false;
                if (accept != null) for (String a : accept)
                    if (a != null && a.startsWith("image/")) wantsImage = true;
                if (wantsImage) {
                    i.setType("image/*");
                } else {
                    i.setType("*/*");
                    i.putExtra(Intent.EXTRA_MIME_TYPES, new String[]{
                        "text/csv", "text/comma-separated-values", "application/json",
                        "text/plain", "application/octet-stream", "*/*"});
                }
                startActivityForResult(i, REQ_FILE);
                return true;
            }
            @Override public boolean onJsAlert(WebView v, String url, String msg, final android.webkit.JsResult r) {
                new AlertDialog.Builder(MainActivity.this).setMessage(msg)
                    .setPositiveButton("OK", (d, w) -> r.confirm())
                    .setOnCancelListener(d -> r.cancel()).show();
                return true;
            }
            @Override public boolean onJsConfirm(WebView v, String url, String msg, final android.webkit.JsResult r) {
                new AlertDialog.Builder(MainActivity.this).setMessage(msg)
                    .setPositiveButton("OK", (d, w) -> r.confirm())
                    .setNegativeButton("Cancelar", (d, w) -> r.cancel())
                    .setOnCancelListener(d -> r.cancel()).show();
                return true;
            }
            @Override public boolean onJsPrompt(WebView v, String url, String msg, String def,
                                                 final android.webkit.JsPromptResult r) {
                EditText input = new EditText(MainActivity.this);
                input.setText(def == null ? "" : def);
                new AlertDialog.Builder(MainActivity.this).setMessage(msg).setView(input)
                    .setPositiveButton("OK", (d, w) -> r.confirm(input.getText().toString()))
                    .setNegativeButton("Cancelar", (d, w) -> r.cancel())
                    .setOnCancelListener(d -> r.cancel()).show();
                return true;
            }
        });
        setContentView(web);
        web.loadUrl("https://baal-vault.local/");
        DriveBackup.scheduleDaily(this);
        UpdateChecker.check(this);
        handleGoogleIntent(getIntent());
        handleSyncIntent(getIntent());
        handleImportIntent(getIntent());
    }

    @Override public void onBackPressed() {
        if (web != null) {
            web.evaluateJavascript(
                "window.handleBack?handleBack():false", value -> {
                    if (!"true".equals(value)) finish();
                });
        } else super.onBackPressed();
    }

    @Override protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        handleGoogleIntent(intent);
        handleSyncIntent(intent);
        handleImportIntent(intent);
    }

    private void handleGoogleIntent(Intent intent) {
        if (intent == null) return;
        String email = intent.getStringExtra("google_account");
        if (email != null && !email.isEmpty()) {
            evalJs("window.onGoogleAccount&&onGoogleAccount("
                + org.json.JSONObject.quote(email) + ")");
        }
    }

    /** Links from the user's OWN Muse (sync profile / received batch receipt v2.7):
     *  baalvault://sync?code=..&name=..&address=..&photo=..
     *  Only forwards the link to the UI, which validates the pairing
     *  code and saves name/address/photo on this device. */
    private void handleSyncIntent(Intent intent) {
        if (intent == null || !Intent.ACTION_VIEW.equals(intent.getAction())) return;
        Uri data = intent.getData();
        if (data == null || !"baalvault".equals(data.getScheme())) return;
        String url = data.toString();
        evalJs("(window.onVaultLink||window.onSyncLink)&&((window.onVaultLink||window.onSyncLink)("
            + org.json.JSONObject.quote(url) + "))");
    }

    /** Direct import: another app/browser shares its export file to the
     *  baal vault (ACTION_SEND / ACTION_VIEW). Content is kept only in
     *  memory until the vault is unlocked and the user confirms the
     *  preview; nothing is written to disk in plain text. */
    private void handleImportIntent(Intent intent) {
        if (intent == null) return;
        Uri uri = null;
        if (Intent.ACTION_SEND.equals(intent.getAction()))
            uri = intent.getParcelableExtra(Intent.EXTRA_STREAM);
        else if (Intent.ACTION_VIEW.equals(intent.getAction()))
            uri = intent.getData();
        if (uri == null) return;
        // Sync deep links are handled above, never read as files.
        if ("baalvault".equals(uri.getScheme())) return;
        try {
            String name = "importado";
            try (android.database.Cursor cur = getContentResolver().query(uri,
                    new String[]{android.provider.OpenableColumns.DISPLAY_NAME},
                    null, null, null)) {
                if (cur != null && cur.moveToFirst()) name = cur.getString(0);
            } catch (Exception ignored) {}
            ByteArrayOutputStreamBuf buf = new ByteArrayOutputStreamBuf();
            try (InputStream in = getContentResolver().openInputStream(uri)) {
                if (in == null) throw new Exception("sem acesso ao arquivo");
                byte[] chunk = new byte[8192]; int n;
                while ((n = in.read(chunk)) > 0) {
                    buf.write(chunk, 0, n);
                    if (buf.size() > 10 * 1024 * 1024)
                        throw new Exception("arquivo grande demais (máx. 10 MB)");
                }
            }
            pendingImportName = name == null ? "importado" : name;
            pendingImportText = buf.toString("UTF-8");
            Toast.makeText(this, "Arquivo recebido. Desbloqueie o cofre para "
                + "conferir e importar.", Toast.LENGTH_LONG).show();
            evalJs("window.onPendingImport&&onPendingImport()");
        } catch (Exception e) {
            Toast.makeText(this, "Não li o arquivo compartilhado: "
                + e.getMessage(), Toast.LENGTH_LONG).show();
        }
    }
    private static final class ByteArrayOutputStreamBuf
            extends java.io.ByteArrayOutputStream {}

    private void notifyDrive() {
        evalJs("window.refreshDriveStatus&&refreshDriveStatus()");
    }

    /** Ask once, in context, so backup failures can notify (Android 13+). */
    private void requestNotificationPermission() {
        if (android.os.Build.VERSION.SDK_INT >= 33
                && checkSelfPermission("android.permission.POST_NOTIFICATIONS")
                    != android.content.pm.PackageManager.PERMISSION_GRANTED) {
            requestPermissions(
                new String[]{"android.permission.POST_NOTIFICATIONS"}, 21);
        }
    }

    @Override protected void onActivityResult(int req, int res, Intent data) {
        super.onActivityResult(req, res, data);
        if (req == REQ_FILE && fileCallback != null) {
            Uri[] uris = (res == RESULT_OK && data != null && data.getData() != null)
                ? new Uri[]{data.getData()} : null;
            fileCallback.onReceiveValue(uris);
            fileCallback = null;
        } else if (req == REQ_DRIVE_TREE && res == RESULT_OK && data != null && data.getData() != null) {
            Uri tree = data.getData();
            try {
                getContentResolver().takePersistableUriPermission(tree,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION
                    | Intent.FLAG_GRANT_WRITE_URI_PERMISSION);
                DriveBackup.connectSafFolder(this, tree);
                Toast.makeText(this,
                    "Drive conectado. Salvando backup e chave de recuperação…",
                    Toast.LENGTH_LONG).show();
                new Thread(() -> {
                    String msg;
                    try { msg = DriveBackup.backupNow(this); }
                    catch (Exception e) { msg = "Drive conectado, mas o envio falhou: "
                        + e.getMessage(); }
                    final String m = msg;
                    runOnUiThread(() -> {
                        Toast.makeText(this, m, Toast.LENGTH_LONG).show();
                        notifyDrive();
                    });
                }).start();
            } catch (Exception e) {
                Toast.makeText(this, "Não conectei o Drive: " + e.getMessage(),
                    Toast.LENGTH_LONG).show();
            }
            notifyDrive();
        } else if (req == REQ_SAVE && res == RESULT_OK && data != null && data.getData() != null) {
            try (OutputStream out = getContentResolver().openOutputStream(data.getData())) {
                out.write(pendingSaveText.getBytes(StandardCharsets.UTF_8));
                Toast.makeText(this, "Arquivo salvo: " + pendingSaveName, Toast.LENGTH_LONG).show();
            } catch (Exception e) {
                Toast.makeText(this, "Não consegui salvar o arquivo.", Toast.LENGTH_LONG).show();
            }
        }
    }

    public class Bridge {
        @JavascriptInterface public void saveFile(String name, String text) {
            runOnUiThread(() -> {
                pendingSaveName = name; pendingSaveText = text;
                Intent i = new Intent(Intent.ACTION_CREATE_DOCUMENT);
                i.addCategory(Intent.CATEGORY_OPENABLE);
                i.setType("application/json");
                i.putExtra(Intent.EXTRA_TITLE, name);
                startActivityForResult(i, REQ_SAVE);
            });
        }
        @JavascriptInterface public void copyText(String text) {
            runOnUiThread(() -> {
                ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
                ClipData clip = ClipData.newPlainText("baal vault", text);
                if (android.os.Build.VERSION.SDK_INT >= 33) {
                    android.os.PersistableBundle extras = new android.os.PersistableBundle();
                    extras.putBoolean(android.content.ClipDescription.EXTRA_IS_SENSITIVE, true);
                    clip.getDescription().setExtras(extras);
                }
                cm.setPrimaryClip(clip);
            });
        }
        @JavascriptInterface public void syncVault(String vaultJson, String pepper) {
            VaultStore.save(MainActivity.this, vaultJson, pepper);
            DriveBackup.backupAsync(MainActivity.this, false);
        }
        @JavascriptInterface public String driveStatus() {
            return DriveBackup.statusJson(MainActivity.this);
        }
        @JavascriptInterface public void setAccount(String email, String provider) {
            DriveBackup.setAccount(MainActivity.this, email, provider);
        }
        /** Primary Drive connection: Google sign-in directly (OAuth+PKCE),
         *  Drive API creates the folder itself. No file manager involved.
         *  If already connected via Google, just backs up now. */
        @JavascriptInterface public void connectDrive() {
            runOnUiThread(() -> {
                requestNotificationPermission();
                if (DriveBackup.isConnected(MainActivity.this)
                        && "oauth".equals(DriveBackup.mode(MainActivity.this))) {
                    backupDriveNow();
                } else {
                    signInGoogle();
                }
            });
        }
        /** Fallback only: pick a folder in the system file manager (SAF). */
        @JavascriptInterface public void connectDriveFolder() {
            runOnUiThread(() -> {
                Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE);
                i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION
                    | Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                    | Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION);
                Toast.makeText(MainActivity.this,
                    "Escolha (ou crie) a pasta do cofre no Google Drive e confirme.",
                    Toast.LENGTH_LONG).show();
                startActivityForResult(i, REQ_DRIVE_TREE);
            });
        }
        @JavascriptInterface public void backupDriveNow() {
            new Thread(() -> {
                String msg;
                try { msg = DriveBackup.backupNow(MainActivity.this); }
                catch (Exception e) { msg = "Backup falhou: " + e.getMessage(); }
                final String m = msg;
                runOnUiThread(() -> {
                    Toast.makeText(MainActivity.this, m, Toast.LENGTH_LONG).show();
                    notifyDrive();
                });
            }).start();
        }
        /** Fresh recovery key from account creation/rotation: queue it and
         *  save to Drive automatically (now if connected, on connect if not). */
        @JavascriptInterface public void saveRecoveryKey(String recoveryJson) {
            DriveBackup.saveRecoveryKey(MainActivity.this, recoveryJson);
            new Thread(() -> {
                String msg = null;
                try { msg = DriveBackup.uploadRecoveryNow(MainActivity.this); }
                catch (Exception e) { msg = "Chave de recuperação aguardando o Drive: "
                    + e.getMessage(); }
                final String m = msg;
                runOnUiThread(() -> {
                    if (m != null && !m.isEmpty())
                        Toast.makeText(MainActivity.this, m, Toast.LENGTH_LONG).show();
                    notifyDrive();
                });
            }).start();
        }
        /** Link a Google account to an existing (e-mail) account, anytime
         *  from Settings. If already linked via OAuth, just save+verify. */
        @JavascriptInterface public void linkGoogle() {
            runOnUiThread(() -> {
                requestNotificationPermission();
                if (DriveBackup.isConnected(MainActivity.this)
                        && "oauth".equals(DriveBackup.mode(MainActivity.this))) {
                    Toast.makeText(MainActivity.this,
                        "Conta Google já vinculada. Salvando e verificando…",
                        Toast.LENGTH_LONG).show();
                    backupDriveNow();
                } else signInGoogle();
            });
        }
        /** Read the Drive backup back and compare its hash with the vault. */
        @JavascriptInterface public void verifyDriveNow() {
            new Thread(() -> {
                String msg;
                try { msg = DriveBackup.verifyNow(MainActivity.this); }
                catch (Exception e) { msg = "Verificação falhou: " + e.getMessage(); }
                final String m = msg;
                runOnUiThread(() -> {
                    Toast.makeText(MainActivity.this, m, Toast.LENGTH_LONG).show();
                    notifyDrive();
                });
            }).start();
        }
        @JavascriptInterface public void disconnectDrive() {
            DriveBackup.disconnect(MainActivity.this);
            runOnUiThread(() -> notifyDrive());
        }
        /** Real Google account sign-in: OAuth 2.0 + PKCE in the browser,
         *  scopes openid/email/profile + drive.file (least privilege).
         *  Needs a one-time OAuth client ID; asked once and kept on device. */
        @JavascriptInterface public void signInGoogle() {
            runOnUiThread(() -> {
                String clientId = DriveBackup.clientId(MainActivity.this);
                if (clientId.isEmpty()) {
                    EditText input = new EditText(MainActivity.this);
                    input.setHint("xxxx.apps.googleusercontent.com");
                    new AlertDialog.Builder(MainActivity.this)
                        .setTitle("Entrar com Google")
                        .setMessage("Falta um passo único de configuração: o ID do cliente "
                            + "OAuth do baal vault (Google Cloud Console, tipo Android, "
                            + "pacote com.vsscap.baalvault). Cole o ID aqui uma vez; "
                            + "depois a entrada é só tocar e aprovar sua conta.")
                        .setView(input)
                        .setPositiveButton("Salvar e entrar", (d, w) -> {
                            DriveBackup.setClientId(MainActivity.this,
                                input.getText().toString());
                            openGoogleSignIn();
                        })
                        .setNegativeButton("Agora não", null)
                        .show();
                } else openGoogleSignIn();
            });
        }
        private void openGoogleSignIn() {
            try {
                String url = DriveBackup.beginGoogleSignIn(MainActivity.this);
                startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url)));
            } catch (Exception e) {
                Toast.makeText(MainActivity.this,
                    "Não abri a entrada Google: " + e.getMessage(), Toast.LENGTH_LONG).show();
            }
        }
        /** Unlock the vault key with fingerprint/face; key goes only to the
         *  local vault UI in memory, never leaves the device. */
        @JavascriptInterface public void biometricUnlock() {
            runOnUiThread(() -> {
                if (!BiometricVaultKey.isEnrolled(MainActivity.this)) {
                    Toast.makeText(MainActivity.this,
                        "Digital ainda não ativada. Entre uma vez e ative a biometria.",
                        Toast.LENGTH_LONG).show();
                    return;
                }
                try {
                    javax.crypto.Cipher cipher = BiometricVaultKey.decryptCipher(MainActivity.this);
                    Executor ex = getMainExecutor();
                    new BiometricPrompt.Builder(MainActivity.this)
                        .setTitle("Desbloquear baal vault")
                        .setSubtitle("Use sua digital ou rosto")
                        .setAllowedAuthenticators(BiometricManager.Authenticators.BIOMETRIC_STRONG)
                        .setNegativeButton("Cancelar", ex, (d, w) -> {})
                        .build()
                        .authenticate(new BiometricPrompt.CryptoObject(cipher),
                            new CancellationSignal(), ex,
                            new BiometricPrompt.AuthenticationCallback() {
                                @Override public void onAuthenticationSucceeded(
                                        BiometricPrompt.AuthenticationResult r) {
                                    try {
                                        byte[] vk = BiometricVaultKey.unwrap(
                                            MainActivity.this, r.getCryptoObject().getCipher());
                                        String b64 = Base64.encodeToString(vk, Base64.NO_WRAP);
                                        web.evaluateJavascript(
                                            "window.onBiometricKey&&onBiometricKey('"
                                            + b64 + "')", null);
                                    } catch (Exception e) {
                                        Toast.makeText(MainActivity.this,
                                            "Digital não abriu o cofre. Use outra forma de entrar.",
                                            Toast.LENGTH_LONG).show();
                                    }
                                }
                                @Override public void onAuthenticationError(int code, CharSequence msg) {
                                    if (code != 10 /* ERROR_USER_CANCELED */
                                            && code != 13 /* ERROR_NEGATIVE_BUTTON */)
                                        Toast.makeText(MainActivity.this, String.valueOf(msg),
                                            Toast.LENGTH_LONG).show();
                                }
                            });
                } catch (Exception e) {
                    Toast.makeText(MainActivity.this,
                        "Biometria indisponível ou digital nova cadastrada. Entre pela outra forma e reative.",
                        Toast.LENGTH_LONG).show();
                }
            });
        }
        /** Connection status of the baal keyboard: installed? current IME? */
        @JavascriptInterface public String keyboardStatus() {
            boolean installed=false; String version="";
            try { android.content.pm.PackageInfo pi=getPackageManager().getPackageInfo("br.vss.baalkeyboard",0);
                installed=true; version=pi.versionName==null?"":pi.versionName; } catch(Exception ignored){}
            String ime=Settings.Secure.getString(getContentResolver(), Settings.Secure.DEFAULT_INPUT_METHOD);
            boolean isDefault=ime!=null && ime.startsWith("br.vss.baalkeyboard/");
            return "{\"installed\":"+installed+",\"isDefault\":"+isDefault+",\"version\":\""+version+"\"}";
        }
        @JavascriptInterface public void openKeyboardApp() {
            runOnUiThread(() -> {
                Intent i=getPackageManager().getLaunchIntentForPackage("br.vss.baalkeyboard");
                if(i!=null) startActivity(i);
                else Toast.makeText(MainActivity.this,"Teclado baal não instalado neste aparelho.",Toast.LENGTH_LONG).show();
            });
        }
        @JavascriptInterface public void openKeyboardSettings() {
            runOnUiThread(() -> startActivity(new Intent(Settings.ACTION_INPUT_METHOD_SETTINGS)));
        }
        /** Batch share to the user's OWN Muse (configurable destination,
         *  never hardcoded to anyone else's agent): encrypted packet via
         *  Android share sheet, pre-addressed when an e-mail is set.
         *  The one-time code is NEVER included here; it goes separately. */
        @JavascriptInterface public void shareBatch(String name, String packetJson,
                                                   String museName, String museAddress,
                                                   String contextText) {
            runOnUiThread(() -> {
                Intent i=new Intent(Intent.ACTION_SEND);
                i.setType("text/plain");
                i.putExtra(Intent.EXTRA_SUBJECT, name);
                // Context first (so any Muse understands the packet and
                // knows how to confirm receipt), then the encrypted
                // packet. The one-time code is NEVER in this message.
                String ctx=contextText==null?"":contextText;
                i.putExtra(Intent.EXTRA_TEXT, ctx + packetJson);
                String addr=museAddress==null?"":museAddress.trim();
                if (!addr.isEmpty()) i.putExtra(Intent.EXTRA_EMAIL, new String[]{addr});
                String label=(museName==null||museName.trim().isEmpty())
                        ? "meu Muse" : museName.trim();
                startActivity(Intent.createChooser(i,
                        "Enviar lote criptografado para " + label));
            });
        }

        /** Share plain text (the sync request message for the user's
         *  OWN Muse) through the Android share sheet. */
        @JavascriptInterface public void shareText(String subject, String text) {
            runOnUiThread(() -> {
                Intent i = new Intent(Intent.ACTION_SEND);
                i.setType("text/plain");
                i.putExtra(Intent.EXTRA_SUBJECT, subject);
                i.putExtra(Intent.EXTRA_TEXT, text);
                startActivity(Intent.createChooser(i, subject));
            });
        }

        /** Download the photo URL that came inside the sync link the
         *  user's Muse replied with (https only, size-capped, image
         *  content type). Result returns as a data URL kept only on
         *  this device. Runs only after the user applies a sync link. */
        @JavascriptInterface public void fetchPhotoUrl(String url) {
            new Thread(() -> {
                String dataUrl = null;
                try {
                    if (url != null && url.trim().startsWith("https://"))
                        dataUrl = downloadImageDataUrl(url.trim());
                } catch (Exception ignored) { dataUrl = null; }
                final String d = dataUrl;
                runOnUiThread(() -> {
                    if (web != null) web.evaluateJavascript(
                        "window.onMusePhotoResult&&onMusePhotoResult("
                        + (d != null) + ","
                        + (d == null ? "null" : org.json.JSONObject.quote(d))
                        + ",\"\")", null);
                });
            }).start();
        }
        private String downloadImageDataUrl(String url) throws Exception {
            java.net.HttpURLConnection conn =
                (java.net.HttpURLConnection) new java.net.URL(url).openConnection();
            conn.setConnectTimeout(8000);
            conn.setReadTimeout(8000);
            conn.setInstanceFollowRedirects(true);
            conn.setRequestProperty("User-Agent", "baal-vault");
            int code = conn.getResponseCode();
            if (code != 200) return null;
            String type = conn.getContentType();
            if (type == null || !type.startsWith("image/")) return null;
            try (InputStream in = conn.getInputStream()) {
                java.io.ByteArrayOutputStream buf =
                    new java.io.ByteArrayOutputStream();
                byte[] chunk = new byte[8192]; int n;
                while ((n = in.read(chunk)) > 0) {
                    buf.write(chunk, 0, n);
                    if (buf.size() > 2 * 1024 * 1024) return null;
                }
                if (buf.size() == 0) return null;
                return "data:" + type.split(";")[0] + ";base64,"
                    + Base64.encodeToString(buf.toByteArray(), Base64.NO_WRAP);
            } finally { conn.disconnect(); }
        }
        @JavascriptInterface public String getPendingSaves() {
            return PendingSaves.read(MainActivity.this);
        }
        @JavascriptInterface public void clearPendingSaves() {
            PendingSaves.clear(MainActivity.this);
        }
        @JavascriptInterface public void requestAutofillDefault() {
            runOnUiThread(() -> {
                try {
                    Intent i = new Intent(Settings.ACTION_REQUEST_SET_AUTOFILL_SERVICE);
                    i.setData(Uri.parse("package:" + getPackageName()));
                    startActivity(i);
                } catch (Exception e) {
                    startActivity(new Intent(Settings.ACTION_SETTINGS));
                }
            });
        }
        @JavascriptInterface public void openGoogleExport() {
            runOnUiThread(() -> startActivity(new Intent(Intent.ACTION_VIEW,
                Uri.parse("https://passwords.google.com/options"))));
        }
        @JavascriptInterface public String getPendingImport() {
            if (pendingImportText.isEmpty()) return "";
            String json = "{\"name\":" + org.json.JSONObject.quote(pendingImportName)
                + ",\"text\":" + org.json.JSONObject.quote(pendingImportText) + "}";
            pendingImportName = ""; pendingImportText = "";
            return json;
        }
        /** Returns the fresh status JSON so the UI confirms exactly what
         *  was saved (frequency, toggles, job really scheduled). */
        @JavascriptInterface public String setBackupSchedule(int hours,
                boolean wifiOnly, boolean afterChanges) {
            DriveBackup.setBackupSchedule(MainActivity.this, hours, wifiOnly,
                afterChanges);
            runOnUiThread(() -> notifyDrive());
            return DriveBackup.statusJson(MainActivity.this);
        }
        /** Compatible password sources installed on this device: browsers
         *  and password managers. Android does not let any app read another
         *  app's passwords directly, so the honest direct path is: open the
         *  source app's own export and share/send the file to baal vault,
         *  or pick it here. Detection only reports what is installed. */
        @JavascriptInterface public String compatibleApps() {
            String[][] known = {
                {"Google Passwords / Chrome", "com.android.chrome", "browser"},
                {"Microsoft Edge", "com.microsoft.emmx", "browser"},
                {"Firefox", "org.mozilla.firefox", "browser"},
                {"Brave", "com.brave.browser", "browser"},
                {"Opera", "com.opera.browser", "browser"},
                {"Samsung Internet", "com.sec.android.app.sbrowser", "browser"},
                {"Samsung Pass / Wallet", "com.samsung.android.spay", "manager"},
                {"Bitwarden", "com.x8bit.bitwarden", "manager"},
                {"1Password", "com.onepassword.android", "manager"},
                {"LastPass", "com.lastpass.lpandroid", "manager"},
                {"Proton Pass", "proton.android.pass", "manager"},
                {"Dashlane", "com.dashlane", "manager"},
                {"Microsoft Authenticator", "com.azure.authenticator", "manager"},
            };
            StringBuilder out = new StringBuilder("[");
            android.content.pm.PackageManager pm = getPackageManager();
            for (int i = 0; i < known.length; i++) {
                boolean installed;
                try { pm.getPackageInfo(known[i][1], 0); installed = true; }
                catch (Exception e) { installed = false; }
                if (i > 0) out.append(',');
                out.append("{\"name\":").append(org.json.JSONObject.quote(known[i][0]))
                   .append(",\"pkg\":").append(org.json.JSONObject.quote(known[i][1]))
                   .append(",\"kind\":").append(org.json.JSONObject.quote(known[i][2]))
                   .append(",\"installed\":").append(installed).append('}');
            }
            return out.append(']').toString();
        }
        @JavascriptInterface public void openCompatibleApp(String pkg) {
            runOnUiThread(() -> {
                try {
                    if ("com.android.chrome".equals(pkg)) {
                        startActivity(new Intent(Intent.ACTION_VIEW,
                            Uri.parse("https://passwords.google.com/options")));
                        return;
                    }
                    Intent i = getPackageManager().getLaunchIntentForPackage(pkg);
                    if (i == null) throw new Exception("app não instalado");
                    startActivity(i);
                } catch (Exception e) {
                    Toast.makeText(MainActivity.this,
                        "Não abri o app: " + e.getMessage(), Toast.LENGTH_LONG).show();
                }
            });
        }
        /** Enroll fingerprint/face unlock: vault key wrapped by KeyStore key
         *  that requires biometric auth on every use. */
        @JavascriptInterface public void enrollBiometric(String vaultKeyB64) {
            runOnUiThread(() -> {
                BiometricManager bm = getSystemService(BiometricManager.class);
                if (bm == null || bm.canAuthenticate(BiometricManager.Authenticators.BIOMETRIC_STRONG)
                        != BiometricManager.BIOMETRIC_SUCCESS) {
                    Toast.makeText(MainActivity.this,
                        "Biometria forte não disponível neste aparelho.", Toast.LENGTH_LONG).show();
                    return;
                }
                try {
                    javax.crypto.Cipher cipher = BiometricVaultKey.encryptCipher();
                    Executor ex = getMainExecutor();
                    new BiometricPrompt.Builder(MainActivity.this)
                        .setTitle("Ativar biometria")
                        .setSubtitle("Confirme para proteger a chave do cofre")
                        .setAllowedAuthenticators(BiometricManager.Authenticators.BIOMETRIC_STRONG)
                        .setNegativeButton("Cancelar", ex, (d, w) -> {})
                        .build()
                        .authenticate(new BiometricPrompt.CryptoObject(cipher),
                            new CancellationSignal(), ex,
                            new BiometricPrompt.AuthenticationCallback() {
                                @Override public void onAuthenticationSucceeded(
                                        BiometricPrompt.AuthenticationResult r) {
                                    try {
                                        BiometricVaultKey.storeWrapped(MainActivity.this,
                                            r.getCryptoObject().getCipher(),
                                            Base64.decode(vaultKeyB64, Base64.DEFAULT));
                                        Toast.makeText(MainActivity.this,
                                            "Biometria ativada para o cofre.", Toast.LENGTH_LONG).show();
                                        notifyDrive();
                                    } catch (Exception e) {
                                        Toast.makeText(MainActivity.this,
                                            "Falhou ao ativar biometria.", Toast.LENGTH_LONG).show();
                                    }
                                }
                            });
                } catch (Exception e) {
                    Toast.makeText(MainActivity.this, "Biometria indisponível.", Toast.LENGTH_LONG).show();
                }
            });
        }
    }
}
