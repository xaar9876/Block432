package com.norman.block432;

import android.content.SharedPreferences;
import android.os.Build;
import android.telecom.Call;
import android.telecom.CallScreeningService;
import android.telecom.Connection;
import android.telecom.TelecomManager;

/** Screens every incoming call with Rules.decide() and records it in the call history. */
public class BlockerService extends CallScreeningService {

    @Override
    public void onScreenCall(Call.Details details) {
        CallStore.Entry entry = new CallStore.Entry();
        boolean block = false;
        try {
            if (details.getCallDirection() != Call.Details.DIRECTION_INCOMING) {
                DebugLog.i(this, "SCREEN", "Skipped non-incoming call");
                respondToCall(details, new CallResponse.Builder().build());
                return;
            }

            String number = details.getHandle() != null ? details.getHandle().getSchemeSpecificPart() : null;
            boolean hidden = number == null || number.isEmpty()
                    || details.getHandlePresentation() != TelecomManager.PRESENTATION_ALLOWED;
            boolean spoofFailed = Build.VERSION.SDK_INT >= Build.VERSION_CODES.R
                    && details.getCallerNumberVerificationStatus() == Connection.VERIFICATION_STATUS_FAILED;

            entry.number = number;
            entry.callerName = details.getCallerDisplayName();
            entry.presentation = presentation(details.getHandlePresentation());
            entry.verification = verification(details);

            Rules.Decision d = Rules.decide(this, number, hidden, spoofFailed);
            block = d.block;
            entry.reason = d.reason;
            entry.contactName = d.contactName;
            entry.area = d.area;
            entry.state = d.state;

            DebugLog.i(this, "SCREEN", (block ? "BLOCK " : "ALLOW ") + number
                    + " | " + entry.reason
                    + " | cnam=" + entry.callerName
                    + " | contact=" + entry.contactName
                    + " | verify=" + entry.verification
                    + " | presentation=" + entry.presentation);
        } catch (Exception e) {
            block = false;
            entry.reason = "Error, allowed (see Log)";
            DebugLog.e(this, "SCREEN", "Error screening call; letting it through", e);
        }

        CallResponse.Builder response = new CallResponse.Builder();
        if (block) {
            response.setDisallowCall(true)
                    .setRejectCall(true)
                    .setSkipNotification(true)
                    .setSkipCallLog(false);
        }
        respondToCall(details, response.build());

        try {
            entry.blocked = block;
            CallStore.get(this).add(entry);
            if (block) {
                SharedPreferences p = Rules.prefs(this);
                p.edit().putInt(Rules.KEY_COUNT, p.getInt(Rules.KEY_COUNT, 0) + 1)
                        .putString(Rules.KEY_LAST, entry.number).apply();
            }
        } catch (Exception e) {
            DebugLog.e(this, "STORE", "Could not save call history", e);
        }
    }

    private static String verification(Call.Details d) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return null;
        switch (d.getCallerNumberVerificationStatus()) {
            case Connection.VERIFICATION_STATUS_PASSED: return "Verified";
            case Connection.VERIFICATION_STATUS_FAILED: return "Failed (likely spoofed)";
            default: return "Not verified";
        }
    }

    private static String presentation(int p) {
        switch (p) {
            case TelecomManager.PRESENTATION_ALLOWED: return "shown";
            case TelecomManager.PRESENTATION_RESTRICTED: return "private";
            case TelecomManager.PRESENTATION_UNKNOWN: return "unknown";
            case TelecomManager.PRESENTATION_PAYPHONE: return "payphone";
            default: return String.valueOf(p);
        }
    }
}
