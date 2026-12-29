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
    private static final int JOB_ID_TRAILING = 4202;
    private static final long DAY = 24L * 3600 * 1000;
    /** User-chosen periodic backup: 0 = manual/only-on-change, else hours. */
    public static long backupIntervalHours(Context c) {
        return prefs(c).getLong("backup_interval_hours", 24);
    }
    public static boolean backupWifiOnly(Context c) {
        return prefs(c).getBoolean("backup_wifi_only", false);
    }
    public static boolean backupAfterChanges(Context c) {
        return prefs(c).getBoolean("backup_after_changes", true);
    }
    public static void setBackupSchedule(Context c, long hours, boolean wifiOnly,
                                         boolean afterChanges) {
        long h = (hours == 0 || hours == 1 || hours == 6 || hours == 12 || hours == 24
                || hours == 72 || hours == 168) ? hours : 24;
        prefs(c).edit().putLong("backup_interval_hours", h)
            .putBoolean("backup_wifi_only", wifiOnly)
            .putBoolean("backup_after_changes", afterChanges).apply();
        scheduleDaily(c);
    }
    private static volatile long lastAttempt = 0;

    private DriveBackup() {}

    static SharedPreferences prefs(Context c) {
        return c.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    public static boolean isConnected(Context c) {
        String mode = prefs(c).getString("mode", "");
        return "saf".equals(mode) || "oauth".equals(mode);
    }

    public static String mode(Context c) { return prefs(c).getString("mode", ""); }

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
        long rec = p.getLong("recovery_saved_at", 0);
        String recWhen = rec == 0 ? "" : new SimpleDateFormat("dd/MM HH:mm", Locale.getDefault())
            .format(new Date(rec));
        return "{\"connected\":" + isConnected(c)
            + ",\"mode\":\"" + DriveUtil.jsonEscape(p.getString("mode", "")) + "\""
            + ",\"account\":\"" + DriveUtil.jsonEscape(p.getString("account", "")) + "\""
            + ",\"provider\":\"" + DriveUtil.jsonEscape(p.getString("provider", "")) + "\""
            + ",\"hasClientId\":" + !p.getString("client_id", "").isEmpty()
            + ",\"biometric\":" + BiometricVaultKey.isEnrolled(c)
            + ",\"lastBackup\":\"" + when + "\""
            + ",\"error\":\"" + DriveUtil.jsonEscape(p.getString("last_error", "")) + "\""
            + ",\"recoverySaved\":" + (rec != 0)
            + ",\"recoveryPending\":" + !p.getString("recovery_pending", "").isEmpty()
            + ",\"recoveryWhen\":\"" + recWhen + "\""
            + ",\"recoveryMode\":\"" + DriveUtil.jsonEscape(p.getString("recovery_mode", "")) + "\""
            + ",\"recoveryError\":\"" + DriveUtil.jsonEscape(p.getString("recovery_error", "")) + "\""
            + ",\"backupIntervalHours\":" + backupIntervalHours(c)
            + ",\"backupWifiOnly\":" + backupWifiOnly(c)
            + ",\"backupAfterChanges\":" + backupAfterChanges(c)
            + ",\"backupJobScheduled\":" + isJobScheduled(c)
            + ",\"scheduleError\":" + "\"" + DriveUtil.jsonEscape(
                p.getString("schedule_error", "")) + "\""
            + ",\"nextBackupAt\":" + nextBackupAt(c)
            + ",\"backupVerified\":" + (p.getLong("last_verified", 0) == 0 ? "\"\""
                : "\"" + new SimpleDateFormat("dd/MM HH:mm", Locale.getDefault())
                    .format(new Date(p.getLong("last_verified", 0))) + "\"")
            + ",\"backupSize\":" + (p.getLong("backup_size", 0) == 0 ? "\"\""
                : "\"" + String.format(Locale.getDefault(), "%.1f KB",
                    p.getLong("backup_size", 0) / 1024.0) + "\"")
            + ",\"backupHash\":" + "\"" + DriveUtil.jsonEscape(
                p.getString("backup_hash", "")) + "\""
            + ",\"autofillDefault\":" + isAutofillDefault(c) + "}";
    }

    /** Is the periodic backup job really registered with JobScheduler? */
    public static boolean isJobScheduled(Context c) {
        try {
            JobScheduler js = c.getSystemService(JobScheduler.class);
            return js != null && js.getPendingJob(JOB_ID) != null;
        } catch (Exception e) { return false; }
    }

    /** Estimate only: JobScheduler does not expose the exact next run. */
    public static long nextBackupAt(Context c) {
        long hours = backupIntervalHours(c);
        long last = prefs(c).getLong("last_backup", 0);
        if (!isConnected(c) || hours <= 0 || last == 0) return 0;
        return last + hours * 3600L * 1000L;
    }

    // ---------- SAF route ----------
    public static boolean isAutofillDefault(Context c) {
        try {
            String svc = android.provider.Settings.Secure.getString(
                c.getContentResolver(), "autofill_service");
            return svc != null && svc.contains(c.getPackageName());
        } catch (Exception e) { return false; }
    }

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

    // ---------- recovery key auto-save ----------
    // The recovery key is generated in the UI at account creation (or rotated
    // once for an existing vault) and handed here. Until Drive is connected it
    // stays pending, wrapped by an AndroidKeyStore key (never plaintext on
    // disk). Once connected it is uploaded automatically: via Google sign-in
    // into the hidden appDataFolder (only this app + the user's Google account
    // can read it, invisible in Drive UI); via the SAF folder picker as a file
    // in the folder the user chose (visible there, like the backup itself).
    private static SecretKey wrapKeyFor(String alias) throws Exception {
        KeyStore ks = KeyStore.getInstance("AndroidKeyStore");
        ks.load(null);
        if (ks.containsAlias(alias)) return (SecretKey) ks.getKey(alias, null);
        KeyGenerator kg = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore");
        kg.init(new KeyGenParameterSpec.Builder(alias,
                KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build());
        return kg.generateKey();
    }

    private static String wrapString(String alias, String plain) throws Exception {
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.ENCRYPT_MODE, wrapKeyFor(alias));
        return Base64.encodeToString(cipher.getIV(), Base64.NO_WRAP) + ":"
            + Base64.encodeToString(cipher.doFinal(plain.getBytes(StandardCharsets.UTF_8)),
                Base64.NO_WRAP);
    }

    private static String unwrapString(String alias, String stored) {
        try {
            String[] parts = stored.split(":");
            if (parts.length != 2) return null;
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.DECRYPT_MODE, wrapKeyFor(alias),
                new GCMParameterSpec(128, Base64.decode(parts[0], Base64.DEFAULT)));
            return new String(cipher.doFinal(Base64.decode(parts[1], Base64.DEFAULT)),
                StandardCharsets.UTF_8);
        } catch (Exception e) { return null; }
    }

    /** Queue a freshly generated recovery key for automatic Drive save. */
    public static void saveRecoveryKey(Context c, String recoveryJson) {
        if (recoveryJson == null || !recoveryJson.contains("\"baal-vault-recovery\"")
                || !recoveryJson.contains("\"recoveryKey\"")) return;
        try {
            prefs(c).edit()
                .putString("recovery_pending", wrapString("baal-recovery-pending", recoveryJson))
                .remove("recovery_saved_at").putString("recovery_error", "").apply();
        } catch (Exception ignored) {}
    }

    public static boolean hasPendingRecovery(Context c) {
        return !prefs(c).getString("recovery_pending", "").isEmpty();
    }

    /** Upload the pending recovery key if Drive is connected. Returns status text. */
    public static synchronized String uploadRecoveryNow(Context c) throws Exception {
        String pending = prefs(c).getString("recovery_pending", "");
        if (pending.isEmpty()) return "";
        if (!isConnected(c)) return "Chave de recuperação aguardando conexão com o Drive.";
        String json = unwrapString("baal-recovery-pending", pending);
        if (json == null) throw new Exception("Chave de recuperação pendente ilegível neste aparelho.");
        String mode = prefs(c).getString("mode", "");
        try {
            if ("oauth".equals(mode)) uploadRecoveryOAuth(c, json);
            else uploadRecoverySaf(c, json);
            prefs(c).edit().remove("recovery_pending")
                .putLong("recovery_saved_at", System.currentTimeMillis())
                .putString("recovery_mode", mode).putString("recovery_error", "").apply();
            return "Chave de recuperação salva no Drive.";
        } catch (Exception e) {
            prefs(c).edit().putString("recovery_error",
                String.valueOf(e.getMessage())).apply();
            throw e;
        }
    }

    private static void uploadRecoveryOAuth(Context c, String json) throws Exception {
        String token = accessToken(c);
        SharedPreferences p = prefs(c);
        String fileId = p.getString("recovery_file_id", "");
        if (!fileId.isEmpty()) {
            try {
                http("PATCH", "https://www.googleapis.com/upload/drive/v3/files/" + fileId
                    + "?uploadType=media", token,
                    json.getBytes(StandardCharsets.UTF_8), "application/json");
                return;
            } catch (Exception e) {
                if (!String.valueOf(e.getMessage()).contains("404")) throw e;
                fileId = "";
            }
        }
        String q = DriveUtil.enc("name='" + DriveUtil.RECOVERY_NAME + "' and trashed=false");
        String list = http("GET",
            "https://www.googleapis.com/drive/v3/files?spaces=appDataFolder&q=" + q
                + "&fields=files(id)", token, null, null);
        fileId = DriveUtil.jsonString(list, "id");
        if (fileId != null) {
            http("PATCH", "https://www.googleapis.com/upload/drive/v3/files/" + fileId
                + "?uploadType=media", token,
                json.getBytes(StandardCharsets.UTF_8), "application/json");
        } else {
            String boundary = "baal" + System.currentTimeMillis();
            String meta = "{\"name\":\"" + DriveUtil.RECOVERY_NAME
                + "\",\"parents\":[\"appDataFolder\"]}";
            String created = http("POST",
                "https://www.googleapis.com/upload/drive/v3/files?uploadType=multipart",
                token, DriveUtil.multipartBody(boundary, meta, json),
                "multipart/related; boundary=" + boundary);
            fileId = DriveUtil.jsonString(created, "id");
            if (fileId == null) throw new Exception("Upload da chave de recuperação não confirmou.");
        }
        p.edit().putString("recovery_file_id", fileId).apply();
    }

    private static void uploadRecoverySaf(Context c, String json) throws Exception {
        SharedPreferences p = prefs(c);
        Uri treeUri = Uri.parse(p.getString("saf_tree", ""));
        String treeId = DocumentsContract.getTreeDocumentId(treeUri);
        Uri parent = DocumentsContract.buildDocumentUriUsingTree(treeUri, treeId);
        Uri children = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, treeId);
        Uri fileUri = null;
        try (Cursor cur = c.getContentResolver().query(children,
                new String[]{DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                             DocumentsContract.Document.COLUMN_DISPLAY_NAME},
                null, null, null)) {
            while (cur != null && cur.moveToNext()) {
                if (DriveUtil.RECOVERY_NAME.equals(cur.getString(1))) {
                    fileUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, cur.getString(0));
                    break;
                }
            }
        }
        if (fileUri == null) {
            fileUri = DocumentsContract.createDocument(c.getContentResolver(), parent,
                "application/json", DriveUtil.RECOVERY_NAME);
        }
        if (fileUri == null) throw new Exception("Não consegui criar o arquivo da chave na pasta do Drive.");
        try (OutputStream out = c.getContentResolver().openOutputStream(fileUri, "wt")) {
            if (out == null) throw new Exception("Pasta do Drive sem acesso de escrita.");
            out.write(json.getBytes(StandardCharsets.UTF_8));
        }
    }

    // ---------- backup orchestration ----------
    public static synchronized String backupNow(Context c) throws Exception {
        if (!isConnected(c)) throw new Exception("Drive não conectado.");
        String recoveryMsg = "";
        try { recoveryMsg = uploadRecoveryNow(c); } catch (Exception e) {
            recoveryMsg = "Chave de recuperação não salva: " + e.getMessage();
        }
        String vault = VaultStore.readVault(c);
        if (!DriveUtil.isEncryptedVault(vault)) {
            if (!recoveryMsg.isEmpty()) return recoveryMsg;
            throw new Exception("Cofre ainda não criado neste aparelho; nada para enviar.");
        }
        try {
            if ("oauth".equals(prefs(c).getString("mode", ""))) uploadOAuth(c, vault);
            else uploadSaf(c, vault);
            String proof = verifyRemoteMatches(c, vault);
            prefs(c).edit().putLong("last_backup", System.currentTimeMillis())
                .putString("last_error", "").apply();
            return "Backup criptografado enviado ao Drive. " + proof
                + (recoveryMsg.isEmpty() ? "" : " " + recoveryMsg);
        } catch (Exception e) {
            prefs(c).edit().putString("last_error",
                String.valueOf(e.getMessage())).apply();
            throw e;
        }
    }

    /** Fire-and-forget after vault changes (throttled) and on connect.
     *  A change inside the throttle window schedules a one-off trailing
     *  job instead of being silently dropped until the periodic run. */
    public static void backupAsync(Context c, boolean force) {
        if (!isConnected(c)) return;
        if (!force && !backupAfterChanges(c)) return;
        long now = System.currentTimeMillis();
        long wait = 10 * 60 * 1000 - (now - lastAttempt);
        if (!force && wait > 0) { scheduleTrailing(c, wait); return; }
        lastAttempt = now;
        Context app = c.getApplicationContext();
        Executors.newSingleThreadExecutor().execute(() -> {
            try { backupNow(app); } catch (Exception ignored) {}
        });
    }

    private static void scheduleTrailing(Context c, long waitMs) {
        try {
            JobScheduler js = c.getSystemService(JobScheduler.class);
            if (js == null) return;
            JobInfo.Builder b = new JobInfo.Builder(JOB_ID_TRAILING,
                    new ComponentName(c, DriveBackupJobService.class))
                .setMinimumLatency(Math.max(waitMs, 60 * 1000))
                .setPersisted(true)
                .setBackoffCriteria(15L * 60 * 1000, JobInfo.BACKOFF_POLICY_EXPONENTIAL);
            if (backupWifiOnly(c)) b.setRequiredNetworkType(JobInfo.NETWORK_TYPE_UNMETERED);
            else if ("oauth".equals(prefs(c).getString("mode", "")))
                b.setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY);
            js.schedule(b.build());
        } catch (Exception ignored) {}
    }

    /** Periodic backup at the interval the user chose (persisted across
     *  reboot, retried by JobScheduler with backoff on failure). */
    public static boolean scheduleDaily(Context c) {
        JobScheduler js = c.getSystemService(JobScheduler.class);
        if (js == null) return false;
        long hours = backupIntervalHours(c);
        if (!isConnected(c) || hours <= 0) {
            js.cancel(JOB_ID);
            prefs(c).edit().putString("schedule_error", "").apply();
            return true;
        }
        long period = hours * 3600L * 1000L;
        long flex = Math.min(period / 4, 3600L * 1000L);
        JobInfo.Builder b = new JobInfo.Builder(JOB_ID,
                new ComponentName(c, DriveBackupJobService.class))
            .setPeriodic(period, Math.max(flex, 15L * 60 * 1000))
            .setPersisted(true)
            .setBackoffCriteria(15L * 60 * 1000, JobInfo.BACKOFF_POLICY_EXPONENTIAL);
        if (backupWifiOnly(c)) b.setRequiredNetworkType(JobInfo.NETWORK_TYPE_UNMETERED);
        else if ("oauth".equals(prefs(c).getString("mode", "")))
            b.setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY);
        int result;
        try { result = js.schedule(b.build()); }
        catch (Exception e) {
            prefs(c).edit().putString("schedule_error",
                "Não agendei o backup periódico: " + e.getMessage()).apply();
            return false;
        }
        boolean ok = result == JobScheduler.RESULT_SUCCESS;
        prefs(c).edit().putString("schedule_error", ok ? ""
            : "O Android recusou agendar o backup periódico (código " + result + ").")
            .apply();
        return ok;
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
            .remove("tokens").remove("folder_id").remove("file_id")
            .remove("recovery_file_id").remove("recovery_saved_at")
            .remove("recovery_mode").remove("last_verified")
            .remove("backup_size").remove("backup_hash")
            .remove("last_backup").putString("last_error", "")
            .putString("schedule_error", "").apply();
        JobScheduler js = c.getSystemService(JobScheduler.class);
        if (js != null) { js.cancel(JOB_ID); js.cancel(JOB_ID_TRAILING); }
    }

    private static String http(String method, String url, String bearer,
                               byte[] body, String contentType) throws Exception {
        return new String(httpBytes(method, url, bearer, body, contentType),
            StandardCharsets.UTF_8);
    }

    private static byte[] httpBytes(String method, String url, String bearer,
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
        ByteArrayOutputStream buf = new ByteArrayOutputStream();
        if (in != null) {
            byte[] chunk = new byte[8192];
            int n;
            while ((n = in.read(chunk)) > 0) buf.write(chunk, 0, n);
        }
        if (code >= 400) {
            String resp = buf.toString("UTF-8");
            String msg = DriveUtil.jsonString(resp, "error_description");
            if (msg == null) msg = DriveUtil.jsonString(resp, "message");
            throw new Exception("HTTP " + code + (msg == null ? "" : ": " + msg));
        }
        return buf.toByteArray();
    }

    /** Read the backup file back from Drive (OAuth API or SAF folder). */
    private static byte[] fetchRemoteBackup(Context c) throws Exception {
        SharedPreferences p = prefs(c);
        if ("oauth".equals(p.getString("mode", ""))) {
            String token = accessToken(c);
            String fileId = p.getString("file_id", "");
            if (fileId.isEmpty()) {
                String q = DriveUtil.enc("name='" + DriveUtil.BACKUP_NAME
                    + "' and trashed=false");
                String list = http("GET",
                    "https://www.googleapis.com/drive/v3/files?q=" + q
                        + "&fields=files(id)", token, null, null);
                fileId = DriveUtil.jsonString(list, "id");
                if (fileId == null)
                    throw new Exception("Arquivo " + DriveUtil.BACKUP_NAME
                        + " não encontrado no Drive.");
                p.edit().putString("file_id", fileId).apply();
            }
            return httpBytes("GET",
                "https://www.googleapis.com/drive/v3/files/" + fileId + "?alt=media",
                token, null, null);
        }
        Uri fileUri = Uri.parse(p.getString("saf_file", ""));
        try (InputStream in = c.getContentResolver().openInputStream(fileUri)) {
            if (in == null) throw new Exception("Pasta do Drive sem acesso de leitura.");
            ByteArrayOutputStream buf = new ByteArrayOutputStream();
            byte[] chunk = new byte[8192]; int n;
            while ((n = in.read(chunk)) > 0) buf.write(chunk, 0, n);
            return buf.toByteArray();
        }
    }

    /** Proof, not promise: download the Drive copy and compare SHA-256
     *  with the local encrypted vault. Stores when/size/hash for the UI. */
    private static String verifyRemoteMatches(Context c, String vaultJson)
            throws Exception {
        byte[] local = vaultJson.getBytes(StandardCharsets.UTF_8);
        byte[] remote = fetchRemoteBackup(c);
        String localHash = DriveUtil.sha256Hex(local);
        String remoteHash = DriveUtil.sha256Hex(remote);
        if (!localHash.equals(remoteHash))
            throw new Exception("O arquivo no Drive é diferente deste cofre "
                + "(hash não confere). Toque em Salvar e verificar agora.");
        long now = System.currentTimeMillis();
        prefs(c).edit().putLong("last_verified", now)
            .putLong("backup_size", remote.length)
            .putString("backup_hash", remoteHash.substring(0, 12)).apply();
        return "✓ Verificado no Drive: " + DriveUtil.BACKUP_NAME + ", "
            + String.format(Locale.getDefault(), "%.1f KB", remote.length / 1024.0)
            + ", hash " + remoteHash.substring(0, 12) + "… idêntico a este cofre.";
    }

    /** User-triggered check: is what is on Drive really this vault? */
    public static synchronized String verifyNow(Context c) throws Exception {
        if (!isConnected(c)) throw new Exception("Drive não conectado.");
        String vault = VaultStore.readVault(c);
        if (!DriveUtil.isEncryptedVault(vault))
            throw new Exception("Cofre ainda não criado neste aparelho.");
        try {
            return verifyRemoteMatches(c, vault);
        } catch (Exception e) {
            prefs(c).edit().putString("last_error",
                String.valueOf(e.getMessage())).apply();
            throw e;
        }
    }
}
