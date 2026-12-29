package com.vsscap.baalvault;

import android.content.Context;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import android.util.Base64;
import org.json.JSONArray;
import org.json.JSONObject;
import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.security.KeyStore;
import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;

/** Credentials captured by autofill Save, held AES-GCM encrypted with a
 *  KeyStore key until the vault UI imports them into the encrypted vault. */
public final class PendingSaves {
    private static final String ALIAS = "baal-vault-pending";

    private static SecretKey key() throws Exception {
        KeyStore ks = KeyStore.getInstance("AndroidKeyStore");
        ks.load(null);
        if (ks.containsAlias(ALIAS)) return (SecretKey) ks.getKey(ALIAS, null);
        KeyGenerator kg = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore");
        kg.init(new KeyGenParameterSpec.Builder(ALIAS,
                KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .build());
        return kg.generateKey();
    }

    private static File file(Context c) { return new File(c.getFilesDir(), "pending.enc"); }

    public static synchronized void add(Context c, String name, String user, String pass) {
        try {
            JSONArray arr = new JSONArray(read(c));
            JSONObject o = new JSONObject();
            o.put("name", name); o.put("url", name); o.put("username", user); o.put("password", pass);
            arr.put(o);
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.ENCRYPT_MODE, key());
            byte[] ct = cipher.doFinal(arr.toString().getBytes(StandardCharsets.UTF_8));
            JSONObject blob = new JSONObject();
            blob.put("iv", Base64.encodeToString(cipher.getIV(), Base64.NO_WRAP));
            blob.put("ct", Base64.encodeToString(ct, Base64.NO_WRAP));
            Files.write(file(c).toPath(), blob.toString().getBytes(StandardCharsets.UTF_8));
        } catch (Exception ignored) {}
    }

    public static synchronized String read(Context c) {
        try {
            JSONObject blob = new JSONObject(new String(
                Files.readAllBytes(file(c).toPath()), StandardCharsets.UTF_8));
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.DECRYPT_MODE, key(), new GCMParameterSpec(128,
                Base64.decode(blob.getString("iv"), Base64.DEFAULT)));
            return new String(cipher.doFinal(
                Base64.decode(blob.getString("ct"), Base64.DEFAULT)), StandardCharsets.UTF_8);
        } catch (Exception e) { return "[]"; }
    }

    public static synchronized void clear(Context c) {
        try { Files.deleteIfExists(file(c).toPath()); } catch (Exception ignored) {}
    }
}
