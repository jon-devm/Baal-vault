package com.vsscap.baalvault;

import android.app.assist.AssistStructure;
import android.content.Intent;
import android.content.IntentSender;
import android.os.CancellationSignal;
import android.service.autofill.AutofillService;
import android.service.autofill.FillCallback;
import android.service.autofill.FillRequest;
import android.service.autofill.FillResponse;
import android.service.autofill.SaveCallback;
import android.service.autofill.SaveInfo;
import android.view.autofill.AutofillId;
import android.widget.RemoteViews;
import java.util.ArrayList;
import java.util.List;

/** System autofill provider: when set as default in Android settings, offers
 *  vault credentials in apps/browsers after the user unlocks the vault. */
public class BaalAutofillService extends AutofillService {

    static final class Fields {
        AutofillId username, password;
        String domain = "", pkg = "";
    }

    static Fields parse(AssistStructure s) {
        Fields f = new Fields();
        if (s.getActivityComponent() != null) f.pkg = s.getActivityComponent().getPackageName();
        for (int i = 0; i < s.getWindowNodeCount(); i++)
            walk(s.getWindowNodeAt(i).getRootViewNode(), f);
        return f;
    }

    private static void walk(AssistStructure.ViewNode n, Fields f) {
        if (n.getWebDomain() != null && !n.getWebDomain().isEmpty()) f.domain = n.getWebDomain();
        String[] hints = n.getAutofillHints();
        String id = n.getIdEntry() == null ? "" : n.getIdEntry().toLowerCase();
        boolean isPassword = false, isUsername = false;
        if (hints != null) for (String h : hints) {
            if (h.contains("password")) isPassword = true;
            if (h.contains("username") || h.contains("email")) isUsername = true;
        }
        int type = n.getInputType();
        if ((type & 0x000000ff) == 0x00000081 || (type & 0x000000ff) == 0x000000e1
                || id.contains("password") || id.contains("senha")) isPassword = true;
        if (id.contains("user") || id.contains("email") || id.contains("login")) isUsername = true;
        if (isPassword && f.password == null) f.password = n.getAutofillId();
        else if (isUsername && f.username == null) f.username = n.getAutofillId();
        for (int i = 0; i < n.getChildCount(); i++) walk(n.getChildAt(i), f);
    }

    @Override public void onFillRequest(FillRequest req, CancellationSignal cancel, FillCallback cb) {
        try {
            AssistStructure s = req.getFillContexts().get(req.getFillContexts().size() - 1).getStructure();
            Fields f = parse(s);
            if (f.password == null && f.username == null) { cb.onSuccess(null); return; }
            if (VaultStore.readVault(this) == null) { cb.onSuccess(null); return; }
            Intent intent = new Intent(this, AutofillUnlockActivity.class);
            intent.putExtra("domain", f.domain);
            intent.putExtra("pkg", f.pkg);
            if (f.username != null) intent.putExtra("usernameId", f.username);
            if (f.password != null) intent.putExtra("passwordId", f.password);
            IntentSender sender = android.app.PendingIntent.getActivity(this, 1, intent,
                android.app.PendingIntent.FLAG_CANCEL_CURRENT
                    | android.app.PendingIntent.FLAG_MUTABLE).getIntentSender();
            RemoteViews presentation = new RemoteViews(getPackageName(), R.layout.autofill_item);
            presentation.setTextViewText(R.id.autofill_text, "baal vault — desbloquear");
            FillResponse.Builder builder = new FillResponse.Builder();
            List<AutofillId> ids = new ArrayList<>();
            if (f.username != null) ids.add(f.username);
            if (f.password != null) ids.add(f.password);
            builder.setAuthentication(ids.toArray(new AutofillId[0]), sender, presentation);
            if (f.password != null) {
                SaveInfo.Builder save = new SaveInfo.Builder(
                    SaveInfo.SAVE_DATA_TYPE_PASSWORD,
                    f.username != null ? new AutofillId[]{f.username, f.password}
                                       : new AutofillId[]{f.password});
                builder.setSaveInfo(save.build());
            }
            cb.onSuccess(builder.build());
        } catch (Exception e) {
            cb.onSuccess(null);
        }
    }

    @Override public void onSaveRequest(android.service.autofill.SaveRequest req, SaveCallback cb) {
        try {
            AssistStructure s = req.getFillContexts().get(req.getFillContexts().size() - 1).getStructure();
            Fields f = parse(s);
            String user = "", pass = "";
            // Re-walk to capture values
            String[] vals = captureValues(s);
            user = vals[0]; pass = vals[1];
            if (!pass.isEmpty())
                PendingSaves.add(this, f.domain.isEmpty() ? f.pkg : f.domain, user, pass);
            cb.onSuccess();
        } catch (Exception e) {
            cb.onFailure("baal vault: não salvou");
        }
    }

    private static String[] captureValues(AssistStructure s) {
        String[] out = {"", ""};
        for (int i = 0; i < s.getWindowNodeCount(); i++)
            capture(s.getWindowNodeAt(i).getRootViewNode(), out);
        return out;
    }

    private static void capture(AssistStructure.ViewNode n, String[] out) {
        if (n.getAutofillValue() != null && n.getAutofillValue().isText()) {
            String v = n.getAutofillValue().getTextValue().toString();
            String id = n.getIdEntry() == null ? "" : n.getIdEntry().toLowerCase();
            int type = n.getInputType();
            boolean isPassword = (type & 0x000000ff) == 0x00000081
                || (type & 0x000000ff) == 0x000000e1 || id.contains("password") || id.contains("senha");
            if (isPassword) out[1] = v;
            else if (id.contains("user") || id.contains("email") || id.contains("login")) out[0] = v;
        }
        for (int i = 0; i < n.getChildCount(); i++) capture(n.getChildAt(i), out);
    }
}
