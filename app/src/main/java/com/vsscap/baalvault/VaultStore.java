package com.vsscap.baalvault;

import android.content.Context;
import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

/** Encrypted vault copy in app-private storage, synced from the WebView UI.
 *  The file stays AES-GCM encrypted; only AutofillUnlockActivity decrypts in memory. */
public final class VaultStore {
    private static File vaultFile(Context c) { return new File(c.getFilesDir(), "vault.json"); }
    private static File pepperFile(Context c) { return new File(c.getFilesDir(), "pepper.txt"); }

    public static void save(Context c, String vaultJson, String pepper) {
        try {
            Files.write(vaultFile(c).toPath(), vaultJson.getBytes(StandardCharsets.UTF_8));
            if (pepper != null && !pepper.isEmpty())
                Files.write(pepperFile(c).toPath(), pepper.getBytes(StandardCharsets.UTF_8));
        } catch (Exception ignored) {}
    }

    public static String readVault(Context c) {
        try { return new String(Files.readAllBytes(vaultFile(c).toPath()), StandardCharsets.UTF_8); }
        catch (Exception e) { return null; }
    }

    public static String readPepper(Context c) {
        try { return new String(Files.readAllBytes(pepperFile(c).toPath()), StandardCharsets.UTF_8); }
        catch (Exception e) { return ""; }
    }
}
