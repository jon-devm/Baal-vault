package com.vsscap.baalvault;

import java.io.ByteArrayOutputStream;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Base64;

/** Pure helpers (no Android deps) so they can be unit-tested on the JVM. */
public final class DriveUtil {
    // Custom-scheme redirect for the Android OAuth client. Google blocks it
    // with Error 400 invalid_request ("Custom URI scheme is not enabled for
    // your Android client") until "Enable custom URI scheme" is turned on in
    // Google Cloud Console > Credentials > baal vault Android > Advanced
    // Settings. No app-side change can bypass that console switch.
    public static final String REDIRECT_URI = "com.vsscap.baalvault:/oauth2redirect";
    public static final String SCOPE =
        "openid email profile https://www.googleapis.com/auth/drive.file"
        + " https://www.googleapis.com/auth/drive.appdata";
    public static final String BACKUP_NAME = "baal-vault-backup.json";
    public static final String RECOVERY_NAME = "baal-vault-recovery.json";
    public static final String FOLDER_NAME = "baal vault";

    private DriveUtil() {}

    public static String b64url(byte[] b) {
        return Base64.getUrlEncoder().withoutPadding().encodeToString(b);
    }

    public static String pkceVerifier() {
        byte[] b = new byte[48];
        new SecureRandom().nextBytes(b);
        return b64url(b);
    }

    public static String pkceChallenge(String verifier) throws Exception {
        MessageDigest md = MessageDigest.getInstance("SHA-256");
        return b64url(md.digest(verifier.getBytes(StandardCharsets.US_ASCII)));
    }

    public static String randomState() {
        byte[] b = new byte[24];
        new SecureRandom().nextBytes(b);
        return b64url(b);
    }

    public static String enc(String s) {
        try { return URLEncoder.encode(s, "UTF-8"); }
        catch (Exception e) { return s; }
    }

    public static String authUrl(String clientId, String challenge, String state) {
        return "https://accounts.google.com/o/oauth2/v2/auth"
            + "?client_id=" + enc(clientId)
            + "&redirect_uri=" + enc(REDIRECT_URI)
            + "&response_type=code"
            + "&scope=" + enc(SCOPE)
            + "&code_challenge=" + enc(challenge)
            + "&code_challenge_method=S256"
            + "&access_type=offline&prompt=consent"
            + "&state=" + enc(state);
    }

    /** Extract a top-level string field from a flat JSON object (token/userinfo/drive). */
    public static String jsonString(String json, String field) {
        if (json == null) return null;
        String key = "\"" + field + "\"";
        int i = json.indexOf(key);
        if (i < 0) return null;
        int colon = json.indexOf(':', i + key.length());
        if (colon < 0) return null;
        int start = json.indexOf('"', colon);
        if (start < 0) return null;
        StringBuilder out = new StringBuilder();
        for (int j = start + 1; j < json.length(); j++) {
            char c = json.charAt(j);
            if (c == '\\' && j + 1 < json.length()) {
                char n = json.charAt(++j);
                switch (n) {
                    case 'n': out.append('\n'); break;
                    case 't': out.append('\t'); break;
                    case 'r': out.append('\r'); break;
                    case 'u':
                        if (j + 4 < json.length()) {
                            out.append((char) Integer.parseInt(json.substring(j + 1, j + 5), 16));
                            j += 4;
                        }
                        break;
                    default: out.append(n);
                }
            } else if (c == '"') {
                return out.toString();
            } else out.append(c);
        }
        return null;
    }

    public static long jsonLong(String json, String field, long fallback) {
        if (json == null) return fallback;
        String key = "\"" + field + "\"";
        int i = json.indexOf(key);
        if (i < 0) return fallback;
        int colon = json.indexOf(':', i + key.length());
        if (colon < 0) return fallback;
        int j = colon + 1;
        while (j < json.length() && (json.charAt(j) == ' ' || json.charAt(j) == '"')) j++;
        int start = j;
        while (j < json.length() && (Character.isDigit(json.charAt(j)) || json.charAt(j) == '-')) j++;
        if (start == j) return fallback;
        try { return Long.parseLong(json.substring(start, j)); }
        catch (Exception e) { return fallback; }
    }

    /** Only ever upload the encrypted vault envelope, never plaintext. */
    public static boolean isEncryptedVault(String json) {
        return json != null
            && json.contains("\"format\":\"baal-vault\"")
            && json.contains("\"ciphertext\"")
            && !json.contains("\"password\"");
    }

    public static byte[] multipartBody(String boundary, String metadataJson, String content)
            throws Exception {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        String head = "--" + boundary + "\r\n"
            + "Content-Type: application/json; charset=UTF-8\r\n\r\n"
            + metadataJson + "\r\n"
            + "--" + boundary + "\r\n"
            + "Content-Type: application/json\r\n\r\n";
        out.write(head.getBytes(StandardCharsets.UTF_8));
        out.write(content.getBytes(StandardCharsets.UTF_8));
        out.write(("\r\n--" + boundary + "--\r\n").getBytes(StandardCharsets.UTF_8));
        return out.toByteArray();
    }

    /** SHA-256 hex, used to prove the Drive copy is byte-identical. */
    public static String sha256Hex(byte[] data) throws Exception {
        byte[] d = MessageDigest.getInstance("SHA-256").digest(data);
        StringBuilder out = new StringBuilder();
        for (byte b : d) out.append(String.format("%02x", b));
        return out.toString();
    }

    public static String jsonEscape(String s) {
        return s == null ? "" : s.replace("\\", "\\\\").replace("\"", "\\\"")
            .replace("\n", "\\n").replace("\r", "\\r");
    }
}
