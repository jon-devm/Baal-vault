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
    private AutofillId usernameId, passwordId;
    private LinearLayout root;

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        domain = getIntent().getStringExtra("domain");
        pkg = getIntent().getStringExtra("pkg");
        usernameId = getIntent().getParcelableExtra("usernameId");
        passwordId = getIntent().getParcelableExtra("passwordId");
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
        sub.setText("Desbloquear para preencher " + (domain.isEmpty() ? pkg : domain));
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
        if (!pkg.isEmpty() && hay.contains(pkg.toLowerCase())) return true;
        return domain.isEmpty() && pkg.isEmpty();
    }

    private void showItems(List<VaultCrypto.Item> items) {
        List<VaultCrypto.Item> matched = new ArrayList<>();
        for (VaultCrypto.Item it : items) if (matches(it)) matched.add(it);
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
