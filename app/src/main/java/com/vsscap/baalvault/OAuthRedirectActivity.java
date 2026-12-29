package com.vsscap.baalvault;

import android.app.Activity;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.widget.Toast;

/** Receives com.vsscap.baalvault:/oauth2redirect?code=... after Google sign-in. */
public class OAuthRedirectActivity extends Activity {
    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        Uri data = getIntent() == null ? null : getIntent().getData();
        String code = data == null ? null : data.getQueryParameter("code");
        String state = data == null ? null : data.getQueryParameter("state");
        String error = data == null ? null : data.getQueryParameter("error");
        if (code == null) {
            Toast.makeText(this, "Entrada Google cancelada"
                + (error == null ? "." : ": " + error), Toast.LENGTH_LONG).show();
            goHome(null);
            return;
        }
        Toast.makeText(this, "Conectando sua conta Google…", Toast.LENGTH_SHORT).show();
        new Thread(() -> {
            String email = null, failure = null;
            try {
                email = DriveBackup.finishGoogleSignIn(this, code, state);
                DriveBackup.backupAsync(this, true);
            } catch (Exception e) { failure = String.valueOf(e.getMessage()); }
            final String em = email, fail = failure;
            runOnUiThread(() -> {
                Toast.makeText(this, fail != null ? "Falhou: " + fail
                    : "Conta Google conectada" + (em == null || em.isEmpty() ? "." : ": " + em),
                    Toast.LENGTH_LONG).show();
                goHome(em);
            });
        }).start();
    }

    private void goHome(String email) {
        Intent i = new Intent(this, MainActivity.class);
        i.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        if (email != null && !email.isEmpty()) i.putExtra("google_account", email);
        startActivity(i);
        finish();
    }
}
