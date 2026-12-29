package com.vsscap.baalvault;

import android.content.Context;
import android.content.SharedPreferences;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import android.util.Base64;
import java.security.KeyStore;
import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;

/** Vault key wrapped by an AndroidKeyStore AES key that requires biometric auth per use.
 *  The wrapped blob is useless without the user's fingerprint/face on this device. */
public final class BiometricVaultKey {
    private static final String ALIAS = "baal-vault-biometric";
    private static final String PREFS = "biometric";

    public static boolean isEnrolled(Context c) {
        return c.getSharedPreferences(PREFS, Context.MODE_PRIVATE).contains("wrapped");
    }

    private static SecretKey key(boolean create) throws Exception {
        KeyStore ks = KeyStore.getInstance("AndroidKeyStore");
        ks.load(null);
        if (ks.containsAlias(ALIAS)) return (SecretKey) ks.getKey(ALIAS, null);
        if (!create) return null;
        KeyGenerator kg = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore");
        kg.init(new KeyGenParameterSpec.Builder(ALIAS,
                KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setUserAuthenticationRequired(true)
            .setInvalidatedByBiometricEnrollment(true)
            .build());
        return kg.generateKey();
    }

    /** Cipher to hand to BiometricPrompt.CryptoObject for enrollment (encrypt). */
    public static Cipher encryptCipher() throws Exception {
        Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
        c.init(Cipher.ENCRYPT_MODE, key(true));
        return c;
    }

    public static void storeWrapped(Context c, Cipher authedCipher, byte[] vaultKey) throws Exception {
        byte[] ct = authedCipher.doFinal(vaultKey);
        SharedPreferences p = c.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        p.edit()
            .putString("wrapped", Base64.encodeToString(ct, Base64.NO_WRAP))
            .putString("iv", Base64.encodeToString(authedCipher.getIV(), Base64.NO_WRAP))
            .apply();
    }

    /** Cipher to hand to BiometricPrompt.CryptoObject for unlock (decrypt). */
    public static Cipher decryptCipher(Context c) throws Exception {
        SharedPreferences p = c.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        byte[] iv = Base64.decode(p.getString("iv", ""), Base64.DEFAULT);
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.DECRYPT_MODE, key(false), new GCMParameterSpec(128, iv));
        return cipher;
    }

    public static byte[] unwrap(Context c, Cipher authedCipher) throws Exception {
        SharedPreferences p = c.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        byte[] ct = Base64.decode(p.getString("wrapped", ""), Base64.DEFAULT);
        return authedCipher.doFinal(ct);
    }
}
