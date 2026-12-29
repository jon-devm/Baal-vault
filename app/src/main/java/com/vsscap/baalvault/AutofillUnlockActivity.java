package com.vsscap.baalvault;

import android.app.Activity;
import android.content.Intent;
import android.graphics.Color;
import android.hardware.biometrics.BiometricManager;
import android.hardware.biometrics.BiometricPrompt;
import android.os.Bundle;
import android.os.CancellationSignal;
import android.service.autofill.Dataset;
import android.text.InputType;
import android.view.autofill.AutofillId;
import android.view.autofill.AutofillManager;
import android.view.autofill.AutofillValue;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.RemoteViews;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Executor;

/** Unlock gate for autofill: master password, access code, access key or
 *  biometrics. Decrypted items live only in memory for this fill. */
public class AutofillUnlockActivity extends Activity {
    private String domain = "", pkg = "";
    private boolean keyboardMode = false;
    private String kind = "password", hint = "";
    private AutofillId usernameId, passwordId;

    // Only the official baal keyboard may receive credentials through the
    // keyboard bridge: package name AND signing-certificate SHA-256 must
    // match. The second fingerprint is this app's own certificate, in case
    // a future keyboard build is signed with the same key as the vault.
    private static final String KEYBOARD_PACKAGE = "br.vss.baalkeyboard";
    private static final String[] KEYBOARD_CERT_SHA256 = {
        "b50bf208fb617d9304cb10a0bd22b5511afc8bc9007776ab613d940f444bcbcb",
        "78bf695fa90e97bd08ea16d553032f0632c573af390802e0a90280284ad1f2ad"
    };

    private boolean callerIsBaalKeyboard() {
        try {
            String caller = getCallingPackage();
            if (!KEYBOARD_PACKAGE.equals(caller)) return false;
            android.content.pm.PackageInfo info = getPackageManager().getPackageInfo(
                    caller, android.content.pm.PackageManager.GET_SIGNING_CERTIFICATES);
            if (info.signingInfo == null) return false;
            for (android.content.pm.Signature sig
                    : info.signingInfo.getApkContentsSigners()) {
                byte[] digest = java.security.MessageDigest.getInstance("SHA-256")
                        .digest(sig.toByteArray());
                StringBuilder hex = new StringBuilder();
                for (byte b : digest) hex.append(String.format("%02x", b));
                for (String allowed : KEYBOARD_CERT_SHA256)
                    if (allowed.equals(hex.toString())) return true;
            }
        } catch (Exception e) {
            return false;
        }
        return false;
    }
    private LinearLayout root;

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        getWindow().addFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE);
        domain = getIntent().getStringExtra("domain");
        pkg = getIntent().getStringExtra("pkg");
        usernameId = getIntent().getParcelableExtra("usernameId");
        passwordId = getIntent().getParcelableExtra("passwordId");
        keyboardMode = getIntent().getBooleanExtra("keyboard", false);
        kind = getIntent().getStringExtra("kind");
        hint = getIntent().getStringExtra("hint");
        if (kind == null) kind = "password";
        if (hint == null) hint = "";
        if (keyboardMode && !callerIsBaalKeyboard()) {
            // Never unlock or reveal anything to an unverified caller.
            Toast.makeText(this, "baal vault: teclado não reconhecido.",
                    Toast.LENGTH_LONG).show();
            setResult(RESULT_CANCELED);
            finish();
            return;
        }
        if (domain == null) domain = "";
        if (pkg == null) pkg = "";

        ScrollView scroll = new ScrollView(this);
        root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(48, 48, 48, 48);
        root.setBackgroundColor(Color.parseColor("#101014"));
        scroll.addView(root);
        setContentView(scroll);

        TextView title = new TextView(this);
        title.setText("baal vault");
        title.setTextColor(Color.WHITE);
        title.setTextSize(22);
        root.addView(title);
        TextView sub = new TextView(this);
        sub.setText("Desbloquear para preencher " + (domain.isEmpty() ? pkg : domain)
                + (keyboardMode ? " (via baal keyboard)" : ""));
        sub.setTextColor(Color.parseColor("#9a9aa5"));
        root.addView(sub);

        EditText secret = new EditText(this);
        secret.setHint("Senha-mestra, código de acesso ou chave de acesso");
        secret.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        secret.setTextColor(Color.WHITE);
        root.addView(secret);

        Button unlock = new Button(this);
        unlock.setText("Desbloquear");
        unlock.setOnClickListener(v -> tryUnlock(secret.getText().toString()));
        root.addView(unlock);

        if (BiometricVaultKey.isEnrolled(this)) {
            Button bio = new Button(this);
            bio.setText("Usar biometria");
            bio.setOnClickListener(v -> biometricUnlock());
            root.addView(bio);
            biometricUnlock();
        }
    }

    private void tryUnlock(String secret) {
        new Thread(() -> {
            try {
                String vault = VaultStore.readVault(this);
                List<VaultCrypto.Item> items;
                try {
                    items = VaultCrypto.open(vault, secret, "master");
                } catch (Exception e1) {
                    try {
                        items = VaultCrypto.open(vault, secret + VaultStore.readPepper(this), "code");
                    } catch (Exception e2) {
                        items = VaultCrypto.open(vault, secret, "accessKey");
                    }
                }
                List<VaultCrypto.Item> finalItems = items;
                runOnUiThread(() -> showItems(finalItems));
            } catch (Exception e) {
                runOnUiThread(() -> Toast.makeText(this,
                    "Credencial incorreta.", Toast.LENGTH_LONG).show());
            }
        }).start();
    }

    private void biometricUnlock() {
        try {
            javax.crypto.Cipher cipher = BiometricVaultKey.decryptCipher(this);
            Executor ex = getMainExecutor();
            new BiometricPrompt.Builder(this)
                .setTitle("baal vault")
                .setSubtitle("Confirme para preencher")
                .setAllowedAuthenticators(BiometricManager.Authenticators.BIOMETRIC_STRONG)
                .setNegativeButton("Usar senha", ex, (d, w) -> {})
                .build()
                .authenticate(new BiometricPrompt.CryptoObject(cipher),
                    new CancellationSignal(), ex,
                    new BiometricPrompt.AuthenticationCallback() {
                        @Override public void onAuthenticationSucceeded(
                                BiometricPrompt.AuthenticationResult r) {
                            new Thread(() -> {
                                try {
                                    byte[] vk = BiometricVaultKey.unwrap(
                                        AutofillUnlockActivity.this,
                                        r.getCryptoObject().getCipher());
                                    List<VaultCrypto.Item> items = VaultCrypto.openWithVaultKey(
                                        VaultStore.readVault(AutofillUnlockActivity.this), vk);
                                    runOnUiThread(() -> showItems(items));
                                } catch (Exception e) {
                                    runOnUiThread(() -> Toast.makeText(
                                        AutofillUnlockActivity.this,
                                        "Biometria não abriu o cofre.", Toast.LENGTH_LONG).show());
                                }
                            }).start();
                        }
                    });
        } catch (Exception e) {
            Toast.makeText(this, "Biometria indisponível.", Toast.LENGTH_LONG).show();
        }
    }

    private boolean matches(VaultCrypto.Item it) {
        String hay = (it.name + " " + it.url).toLowerCase();
        if (!domain.isEmpty()) {
            String d = domain.toLowerCase().replace("www.", "");
            String rootDomain = d.contains(".") ? d.substring(0, d.lastIndexOf('.')) : d;
            if (hay.contains(d) || hay.contains(rootDomain)) return true;
        }
        if (!pkg.isEmpty()) {
            String p = pkg.toLowerCase();
            if (hay.contains(p)) return true;
            for (String token : p.split("\\.")) {
                if (token.length() < 4) continue;
                if (token.equals("android") || token.equals("mobile")
                        || token.equals("app") || token.equals("apps")) continue;
                if (hay.contains(token)) return true;
            }
        }
        if (!hint.isEmpty() && hay.contains(hint.toLowerCase())) return true;
        return domain.isEmpty() && pkg.isEmpty();
    }

    private void showItems(List<VaultCrypto.Item> items) {
        List<VaultCrypto.Item> matched = new ArrayList<>();
        for (VaultCrypto.Item it : items) if (matches(it)) matched.add(it);
        // Keyboard bridge with exactly one match fills automatically,
        // no extra tap after unlocking.
        if (keyboardMode && matched.size() == 1) { fill(matched.get(0)); return; }
        List<VaultCrypto.Item> show = matched.isEmpty() ? items : matched;
        TextView label = new TextView(this);
        label.setText(matched.isEmpty()
            ? "Nenhum item casou com este site/app. Mostrando todos:"
            : "Escolha a credencial:");
        label.setTextColor(Color.parseColor("#9a9aa5"));
        root.addView(label);
        for (VaultCrypto.Item it : show) {
            Button btn = new Button(this);
            btn.setText(it.name + " — " + it.username);
            btn.setOnClickListener(v -> fill(it));
            root.addView(btn);
        }
        if (show.isEmpty())
            Toast.makeText(this, "Cofre vazio. Abra o baal vault e importe suas senhas.",
                Toast.LENGTH_LONG).show();
    }

    private void fill(VaultCrypto.Item it) {
        if (keyboardMode) {
            // Result goes only to the verified baal keyboard activity that
            // asked; it commits into the field and keeps nothing on disk.
            Intent result = new Intent();
            result.putExtra("name", it.name);
            result.putExtra("username", it.username);
            result.putExtra("password", it.password);
            setResult(RESULT_OK, result);
            finish();
            return;
        }
        RemoteViews presentation = new RemoteViews(getPackageName(), R.layout.autofill_item);
        presentation.setTextViewText(R.id.autofill_text, it.name + " — " + it.username);
        Dataset.Builder ds = new Dataset.Builder(presentation);
        if (usernameId != null)
            ds.setValue(usernameId, AutofillValue.forText(it.username), presentation);
        if (passwordId != null)
            ds.setValue(passwordId, AutofillValue.forText(it.password), presentation);
        Intent result = new Intent();
        result.putExtra(AutofillManager.EXTRA_AUTHENTICATION_RESULT, ds.build());
        setResult(RESULT_OK, result);
        finish();
    }
}
