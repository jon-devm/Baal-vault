package com.vsscap.baalvault;

import android.app.Activity;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.widget.Toast;

/**
 * Receives the Google OAuth return.
 *
 * Google redirects to the custom-scheme URI
 * {@code com.vsscap.baalvault:/oauth2redirect?code=...&state=...}
 * (single slash, no host). The manifest filter matches on scheme only,
 * so this activity validates the path/host itself and also accepts the
 * double-slash form ({@code com.vsscap.baalvault://oauth2redirect?...})
 * in case a browser normalizes the URI.
 */
public class OAuthRedirectActivity extends Activity {
    private boolean handled;

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        getWindow().addFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE);
        handle(getIntent());
    }

    @Override protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        handle(intent);
    }

    private void handle(Intent intent) {
        // Auth codes are single-use: never exchange the same return twice
        // (rotation / onNewIntent redelivery would fail and look like a loop).
        if (handled) return;
        handled = true;

        Uri data = intent == null ? null : intent.getData();
        if (!isOAuthReturn(data)) {
            Toast.makeText(this, "Retorno do Google não reconhecido.", Toast.LENGTH_LONG).show();
            goHome(null);
            return;
        }
        String code = data.getQueryParameter("code");
        String state = data.getQueryParameter("state");
        String error = data.getQueryParameter("error");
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

    /** Accepts ...:/oauth2redirect (path) and ...://oauth2redirect (host). */
    static boolean isOAuthReturn(Uri data) {
        if (data == null || !"com.vsscap.baalvault".equals(data.getScheme())) return false;
        String path = data.getPath();
        return "/oauth2redirect".equals(path) || "oauth2redirect".equals(data.getHost());
    }

    private void goHome(String email) {
        Intent i = new Intent(this, MainActivity.class);
        i.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        if (email != null && !email.isEmpty()) i.putExtra("google_account", email);
        startActivity(i);
        finish();
    }
}
