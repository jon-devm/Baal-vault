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
    private static final int REQ_FILE = 10, REQ_SAVE = 11, REQ_DRIVE_TREE = 12;

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        web = new WebView(this);
        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setAllowFileAccess(false);
        s.setAllowContentAccess(false);
        web.addJavascriptInterface(new Bridge(), "AndroidVault");
        web.setWebViewClient(new WebViewClient() {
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
                i.setType("*/*");
                i.putExtra(Intent.EXTRA_MIME_TYPES, new String[]{
                    "text/csv", "text/comma-separated-values", "application/json",
                    "text/plain", "application/octet-stream", "*/*"});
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
    }

    @Override protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        handleGoogleIntent(intent);
    }

    private void handleGoogleIntent(Intent intent) {
        if (intent == null) return;
        String email = intent.getStringExtra("google_account");
        if (email != null && !email.isEmpty() && web != null) {
            web.postDelayed(() -> web.evaluateJavascript(
                "window.onGoogleAccount&&onGoogleAccount("
                + org.json.JSONObject.quote(email) + ")", null), 600);
        }
    }

    private void notifyDrive() {
        if (web != null) web.post(() -> web.evaluateJavascript(
            "window.refreshDriveStatus&&refreshDriveStatus()", null));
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
                DriveBackup.backupAsync(this, true);
                Toast.makeText(this,
                    "Drive conectado. Backup automático diário ativado.",
                    Toast.LENGTH_LONG).show();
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
                cm.setPrimaryClip(ClipData.newPlainText("baal vault", text));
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
        @JavascriptInterface public void connectDrive() {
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
