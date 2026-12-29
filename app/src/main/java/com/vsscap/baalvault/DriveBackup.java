package com.vsscap.baalvault;

import android.app.job.JobInfo;
import android.app.job.JobScheduler;
import android.content.ComponentName;
import android.content.Context;
import android.content.SharedPreferences;
import android.database.Cursor;
import android.net.Uri;
import android.provider.DocumentsContract;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import android.util.Base64;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.security.KeyStore;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;
import java.util.concurrent.Executors;
import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;

/**
 * Automatic daily backup of the ENCRYPTED vault to Google Drive.
 * Two routes, same encrypted file:
 *  1) SAF: user picks a Drive folder once in the system picker; the app keeps a
 *     persistable write grant and rewrites baal-vault-backup.json there daily
 *     and after changes. No OAuth client ID needed; the Drive app syncs it.
 *  2) OAuth (Google sign-in): OIDC + drive.file scope via PKCE; uploads through
 *     the Drive REST API into a "baal vault" folder. Tokens are wrapped by an
 *     AndroidKeyStore key. The public OAuth client ID is embedded.
 * The vault file is AES-GCM encrypted before it ever leaves the device.
 */
public final class DriveBackup {
    static final String PREFS = "drive_backup";
    private static final int JOB_ID = 4201;
    private static final long DAY = 24L * 3600 * 1000;
    private static volatile long lastAttempt = 0;

    private DriveBackup() {}

    static SharedPreferences prefs(Context c) {
        return c.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    public static boolean isConnected(Context c) {
        String mode = prefs(c).getString("mode", "");
        return "saf".equals(mode) || "oauth".equals(mode);
    }

    public static String account(Context c) { return prefs(c).getString("account", ""); }
    public static String provider(Context c) { return prefs(c).getString("provider", ""); }

    public static void setAccount(Context c, String email, String provider) {
        prefs(c).edit().putString("account", email == null ? "" : email)
            .putString("provider", provider == null ? "" : provider).apply();
    }

    public static String statusJson(Context c) {
        SharedPreferences p = prefs(c);
        long last = p.getLong("last_backup", 0);
        String when = last == 0 ? "" : new SimpleDateFormat("dd/MM HH:mm", Locale.getDefault())
            .format(new Date(last));
        return "{\"connected\":" + isConnected(c)
            + ",\"mode\":\"" + DriveUtil.jsonEscape(p.getString("mode", "")) + "\""
            + ",\"account\":\"" + DriveUtil.jsonEscape(p.getString("account", "")) + "\""
            + ",\"provider\":\"" + DriveUtil.jsonEscape(p.getString("provider", "")) + "\""
            + ",\"hasClientId\":" + !p.getString("client_id", "").isEmpty()
            + ",\"biometric\":" + BiometricVaultKey.isEnrolled(c)
            + ",\"lastBackup\":\"" + when + "\""
            + ",\"error\":\"" + DriveUtil.jsonEscape(p.getString("last_error", "")) + "\"}";
    }

    // ---------- SAF route ----------
    /** User picked a folder (ideally inside Google Drive). Reuse or create the backup file. */
    public static void connectSafFolder(Context c, Uri treeUri) throws Exception {
        String treeId = DocumentsContract.getTreeDocumentId(treeUri);
        Uri parent = DocumentsContract.buildDocumentUriUsingTree(treeUri, treeId);
        Uri children = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, treeId);
        Uri fileUri = null;
        try (Cursor cur = c.getContentResolver().query(children,
                new String[]{DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                             DocumentsContract.Document.COLUMN_DISPLAY_NAME},
                null, null, null)) {
            while (cur != null && cur.moveToNext()) {
                if (DriveUtil.BACKUP_NAME.equals(cur.getString(1))) {
                    fileUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, cur.getString(0));
                    break;
                }
            }
        }
        if (fileUri == null) {
            fileUri = DocumentsContract.createDocument(c.getContentResolver(), parent,
                "application/json", DriveUtil.BACKUP_NAME);
        }
        if (fileUri == null) throw new Exception("Não consegui criar o arquivo na pasta escolhida.");
        prefs(c).edit().putString("mode", "saf")
            .putString("saf_tree", treeUri.toString())
            .putString("saf_file", fileUri.toString())
            .putString("last_error", "").apply();
        scheduleDaily(c);
    }

    private static void uploadSaf(Context c, String vaultJson) throws Exception {
        Uri fileUri = Uri.parse(prefs(c).getString("saf_file", ""));
        try (OutputStream out = c.getContentResolver().openOutputStream(fileUri, "wt")) {
            if (out == null) throw new Exception("Pasta do Drive sem acesso de escrita.");
            out.write(vaultJson.getBytes(StandardCharsets.UTF_8));
        }
    }

    // ---------- OAuth route ----------
    // Public OAuth client identifier for com.vsscap.baalvault (not a secret;
    // PKCE flow, no client secret). A locally saved ID overrides it.
    static final String DEFAULT_CLIENT_ID =
        "98639343815-udr7lk6qrs1p6df7bt4jpe6fkfk5grml.apps.googleusercontent.com";

    public static String clientId(Context c) {
        String saved = prefs(c).getString("client_id", "");
        return saved == null || saved.trim().isEmpty() ? DEFAULT_CLIENT_ID : saved.trim();
    }

    public static void setClientId(Context c, String id) {
        prefs(c).edit().putString("client_id", id == null ? "" : id.trim()).apply();
    }

    /** Returns the Google sign-in URL; verifier/state kept for the redirect. */
    public static String beginGoogleSignIn(Context c) throws Exception {
        String verifier = DriveUtil.pkceVerifier();
        String state = DriveUtil.randomState();
        prefs(c).edit().putString("code_verifier", verifier)
            .putString("oauth_state", state).apply();
        return DriveUtil.authUrl(clientId(c), DriveUtil.pkceChallenge(verifier), state);
    }

    /** Exchange the auth code, fetch the account e-mail, connect Drive. Returns e-mail. */
    public static String finishGoogleSignIn(Context c, String code, String state) throws Exception {
        SharedPreferences p = prefs(c);
        if (!p.getString("oauth_state", "").equals(state)) throw new Exception("Estado OAuth inválido.");
        String body = "code=" + DriveUtil.enc(code)
            + "&client_id=" + DriveUtil.enc(clientId(c))
            + "&redirect_uri=" + DriveUtil.enc(DriveUtil.REDIRECT_URI)
            + "&grant_type=authorization_code"
            + "&code_verifier=" + DriveUtil.enc(p.getString("code_verifier", ""));
        String resp = http("POST", "https://oauth2.googleapis.com/token", null,
            body.getBytes(StandardCharsets.UTF_8), "application/x-www-form-urlencoded");
        String access = DriveUtil.jsonString(resp, "access_token");
        String refresh = DriveUtil.jsonString(resp, "refresh_token");
        long expiresIn = DriveUtil.jsonLong(resp, "expires_in", 3600);
        if (access == null) throw new Exception("Google não devolveu token de acesso.");
        if (refresh == null) refresh = tokenField(c, "refresh");
        storeTokens(c, access, refresh, System.currentTimeMillis() + expiresIn * 1000);
        String info = http("GET", "https://openidconnect.googleapis.com/v1/userinfo",
            access, null, null);
        String email = DriveUtil.jsonString(info, "email");
        p.edit().putString("mode", "oauth").putString("last_error", "")
            .remove("code_verifier").remove("oauth_state").apply();
        setAccount(c, email == null ? "" : email, "google");
        scheduleDaily(c);
        return email == null ? "" : email;
    }

    private static String accessToken(Context c) throws Exception {
        long expiry = 0;
        try { expiry = Long.parseLong(tokenField(c, "expiry")); } catch (Exception ignored) {}
        String access = tokenField(c, "access");
        if (access != null && System.currentTimeMillis() < expiry - 60000) return access;
        String refresh = tokenField(c, "refresh");
        if (refresh == null || refresh.isEmpty())
            throw new Exception("Sessão Google expirada. Entre com Google de novo.");
        String body = "client_id=" + DriveUtil.enc(clientId(c))
            + "&grant_type=refresh_token&refresh_token=" + DriveUtil.enc(refresh);
        String resp = http("POST", "https://oauth2.googleapis.com/token", null,
            body.getBytes(StandardCharsets.UTF_8), "application/x-www-form-urlencoded");
        access = DriveUtil.jsonString(resp, "access_token");
        long expiresIn = DriveUtil.jsonLong(resp, "expires_in", 3600);
        if (access == null) throw new Exception("Não renovei o acesso ao Google.");
        storeTokens(c, access, refresh, System.currentTimeMillis() + expiresIn * 1000);
        return access;
    }

    private static void uploadOAuth(Context c, String vaultJson) throws Exception {
        String token = accessToken(c);
        SharedPreferences p = prefs(c);
        String folderId = p.getString("folder_id", "");
        if (folderId.isEmpty()) {
            String q = DriveUtil.enc("name='" + DriveUtil.FOLDER_NAME
                + "' and mimeType='application/vnd.google-apps.folder' and trashed=false");
            String list = http("GET",
                "https://www.googleapis.com/drive/v3/files?q=" + q + "&fields=files(id)",
                token, null, null);
            folderId = DriveUtil.jsonString(list, "id");
            if (folderId == null) {
                String created = http("POST", "https://www.googleapis.com/drive/v3/files", token,
                    ("{\"name\":\"" + DriveUtil.FOLDER_NAME
                        + "\",\"mimeType\":\"application/vnd.google-apps.folder\"}")
                        .getBytes(StandardCharsets.UTF_8), "application/json");
                folderId = DriveUtil.jsonString(created, "id");
            }
            if (folderId == null) throw new Exception("Não criei a pasta no Drive.");
            p.edit().putString("folder_id", folderId).apply();
        }
        String fileId = p.getString("file_id", "");
        if (!fileId.isEmpty()) {
            try {
                http("PATCH", "https://www.googleapis.com/upload/drive/v3/files/" + fileId
                    + "?uploadType=media", token,
                    vaultJson.getBytes(StandardCharsets.UTF_8), "application/json");
                return;
            } catch (Exception e) {
                if (!String.valueOf(e.getMessage()).contains("404")) throw e;
                fileId = "";
            }
        }
        String boundary = "baal" + System.currentTimeMillis();
        String meta = "{\"name\":\"" + DriveUtil.BACKUP_NAME
            + "\",\"parents\":[\"" + folderId + "\"]}";
        String created = http("POST",
            "https://www.googleapis.com/upload/drive/v3/files?uploadType=multipart",
            token, DriveUtil.multipartBody(boundary, meta, vaultJson),
            "multipart/related; boundary=" + boundary);
        fileId = DriveUtil.jsonString(created, "id");
        if (fileId == null) throw new Exception("Upload ao Drive não confirmou o arquivo.");
        p.edit().putString("file_id", fileId).apply();
    }

    // ---------- token storage (KeyStore-wrapped) ----------
    private static SecretKey tokenKey() throws Exception {
        KeyStore ks = KeyStore.getInstance("AndroidKeyStore");
        ks.load(null);
        if (ks.containsAlias("baal-drive-tokens"))
            return (SecretKey) ks.getKey("baal-drive-tokens", null);
        KeyGenerator kg = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore");
        kg.init(new KeyGenParameterSpec.Builder("baal-drive-tokens",
                KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build());
        return kg.generateKey();
    }

    private static void storeTokens(Context c, String access, String refresh, long expiry)
            throws Exception {
        String json = "{\"access\":\"" + DriveUtil.jsonEscape(access)
            + "\",\"refresh\":\"" + DriveUtil.jsonEscape(refresh == null ? "" : refresh)
            + "\",\"expiry\":\"" + expiry + "\"}";
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.ENCRYPT_MODE, tokenKey());
        byte[] ct = cipher.doFinal(json.getBytes(StandardCharsets.UTF_8));
        prefs(c).edit().putString("tokens",
            Base64.encodeToString(cipher.getIV(), Base64.NO_WRAP) + ":"
            + Base64.encodeToString(ct, Base64.NO_WRAP)).apply();
    }

    private static String tokenField(Context c, String field) {
        try {
            String stored = prefs(c).getString("tokens", "");
            String[] parts = stored.split(":");
            if (parts.length != 2) return null;
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.DECRYPT_MODE, tokenKey(),
                new GCMParameterSpec(128, Base64.decode(parts[0], Base64.DEFAULT)));
            String json = new String(cipher.doFinal(Base64.decode(parts[1], Base64.DEFAULT)),
                StandardCharsets.UTF_8);
            return DriveUtil.jsonString(json, field);
        } catch (Exception e) { return null; }
    }

    // ---------- backup orchestration ----------
    public static synchronized String backupNow(Context c) throws Exception {
        if (!isConnected(c)) throw new Exception("Drive não conectado.");
        String vault = VaultStore.readVault(c);
        if (!DriveUtil.isEncryptedVault(vault))
            throw new Exception("Cofre ainda não criado neste aparelho; nada para enviar.");
        try {
            if ("oauth".equals(prefs(c).getString("mode", ""))) uploadOAuth(c, vault);
            else uploadSaf(c, vault);
            prefs(c).edit().putLong("last_backup", System.currentTimeMillis())
                .putString("last_error", "").apply();
            return "Backup criptografado enviado ao Drive.";
        } catch (Exception e) {
            prefs(c).edit().putString("last_error",
                String.valueOf(e.getMessage())).apply();
            throw e;
        }
    }

    /** Fire-and-forget after vault changes (throttled) and on connect. */
    public static void backupAsync(Context c, boolean force) {
        if (!isConnected(c)) return;
        long now = System.currentTimeMillis();
        if (!force && now - lastAttempt < 10 * 60 * 1000) return;
        lastAttempt = now;
        Context app = c.getApplicationContext();
        Executors.newSingleThreadExecutor().execute(() -> {
            try { backupNow(app); } catch (Exception ignored) {}
        });
    }

    public static void scheduleDaily(Context c) {
        if (!isConnected(c)) return;
        JobScheduler js = c.getSystemService(JobScheduler.class);
        if (js == null) return;
        JobInfo.Builder b = new JobInfo.Builder(JOB_ID,
                new ComponentName(c, DriveBackupJobService.class))
            .setPeriodic(DAY, 3600 * 1000)
            .setPersisted(true);
        if ("oauth".equals(prefs(c).getString("mode", "")))
            b.setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY);
        js.schedule(b.build());
    }

    public static void disconnect(Context c) {
        SharedPreferences p = prefs(c);
        String mode = p.getString("mode", "");
        try {
            if ("saf".equals(mode)) {
                Uri tree = Uri.parse(p.getString("saf_tree", ""));
                c.getContentResolver().releasePersistableUriPermission(tree,
                    android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION
                    | android.content.Intent.FLAG_GRANT_WRITE_URI_PERMISSION);
            }
        } catch (Exception ignored) {}
        p.edit().remove("mode").remove("saf_tree").remove("saf_file")
            .remove("tokens").remove("folder_id").remove("file_id").apply();
        JobScheduler js = c.getSystemService(JobScheduler.class);
        if (js != null) js.cancel(JOB_ID);
    }

    private static String http(String method, String url, String bearer,
                               byte[] body, String contentType) throws Exception {
        HttpURLConnection conn = (HttpURLConnection) new URL(url).openConnection();
        conn.setRequestMethod(method);
        conn.setConnectTimeout(20000);
        conn.setReadTimeout(30000);
        if (bearer != null) conn.setRequestProperty("Authorization", "Bearer " + bearer);
        if (body != null) {
            conn.setDoOutput(true);
            if (contentType != null) conn.setRequestProperty("Content-Type", contentType);
            try (OutputStream out = conn.getOutputStream()) { out.write(body); }
        }
        int code = conn.getResponseCode();
        InputStream in = code >= 400 ? conn.getErrorStream() : conn.getInputStream();
        String resp = "";
        if (in != null) {
            ByteArrayOutputStream buf = new ByteArrayOutputStream();
            byte[] chunk = new byte[8192];
            int n;
            while ((n = in.read(chunk)) > 0) buf.write(chunk, 0, n);
            resp = buf.toString("UTF-8");
        }
        if (code >= 400) {
            String msg = DriveUtil.jsonString(resp, "error_description");
            if (msg == null) msg = DriveUtil.jsonString(resp, "message");
            throw new Exception("HTTP " + code + (msg == null ? "" : ": " + msg));
        }
        return resp;
    }
}
