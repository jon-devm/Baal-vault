package com.vsscap.baalvault;

import android.util.Base64;
import org.json.JSONArray;
import org.json.JSONObject;
import java.nio.charset.StandardCharsets;
import java.security.spec.KeySpec;
import java.util.ArrayList;
import java.util.List;
import javax.crypto.Cipher;
import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.PBEKeySpec;
import javax.crypto.spec.SecretKeySpec;

/** Decrypts the baal vault v2 format natively (same as the WebCrypto JS):
 *  PBKDF2-SHA256 600k -> AES-256-GCM unwrap of vault key -> AES-256-GCM data. */
public final class VaultCrypto {
    public static final class Item {
        public String name="", url="", username="", password="";
    }

    private static byte[] derive(String secret, byte[] salt, int iterations) throws Exception {
        KeySpec spec = new PBEKeySpec(secret.toCharArray(), salt, iterations, 256);
        return SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).getEncoded();
    }

    private static byte[] aesGcmDecrypt(byte[] key, byte[] iv, byte[] ct) throws Exception {
        Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
        c.init(Cipher.DECRYPT_MODE, new SecretKeySpec(key, "AES"), new GCMParameterSpec(128, iv));
        return c.doFinal(ct);
    }

    private static byte[] unb64(String s) { return Base64.decode(s, Base64.DEFAULT); }

    /** kind: master | accessKey (base32 text) | code (digits+pepper already joined by caller) */
    public static List<Item> open(String vaultJson, String secret, String kind) throws Exception {
        JSONObject v = new JSONObject(vaultJson);
        if (!"baal-vault".equals(v.optString("format")) || v.optInt("version") != 2)
            throw new IllegalArgumentException("formato");
        int iter = v.optInt("iterations", 600000);
        JSONObject wrap = v.getJSONObject("wraps").getJSONObject(kind);
        String normalized = "accessKey".equals(kind)
            ? Base64.encodeToString(fromB32(secret), Base64.NO_WRAP) : secret;
        byte[] wrapKey = derive(normalized, unb64(wrap.getString("salt")), iter);
        byte[] vaultKey = aesGcmDecrypt(wrapKey, unb64(wrap.getString("iv")), unb64(wrap.getString("wrapped")));
        byte[] pt = aesGcmDecrypt(vaultKey, unb64(v.getString("iv")), unb64(v.getString("ciphertext")));
        JSONObject data = new JSONObject(new String(pt, StandardCharsets.UTF_8));
        JSONArray arr = data.optJSONArray("items");
        List<Item> out = new ArrayList<>();
        if (arr != null) for (int i = 0; i < arr.length(); i++) {
            JSONObject o = arr.getJSONObject(i);
            Item it = new Item();
            it.name = o.optString("name"); it.url = o.optString("url");
            it.username = o.optString("username"); it.password = o.optString("password");
            out.add(it);
        }
        return out;
    }

    public static List<Item> openWithVaultKey(String vaultJson, byte[] vaultKey) throws Exception {
        JSONObject v = new JSONObject(vaultJson);
        byte[] pt = aesGcmDecrypt(vaultKey, unb64(v.getString("iv")), unb64(v.getString("ciphertext")));
        JSONObject data = new JSONObject(new String(pt, StandardCharsets.UTF_8));
        JSONArray arr = data.optJSONArray("items");
        List<Item> out = new ArrayList<>();
        if (arr != null) for (int i = 0; i < arr.length(); i++) {
            JSONObject o = arr.getJSONObject(i);
            Item it = new Item();
            it.name = o.optString("name"); it.url = o.optString("url");
            it.username = o.optString("username"); it.password = o.optString("password");
            out.add(it);
        }
        return out;
    }

    static byte[] fromB32(String str) {
        String A = "ABCDEFGHIJKLMNOPQRSTUVWXYZ234567";
        int bits = 0, val = 0;
        java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
        for (char c : str.toUpperCase().toCharArray()) {
            int idx = A.indexOf(c); if (idx < 0) continue;
            val = (val << 5) | idx; bits += 5;
            if (bits >= 8) { out.write((val >> (bits - 8)) & 255); bits -= 8; }
        }
        return out.toByteArray();
    }
}
