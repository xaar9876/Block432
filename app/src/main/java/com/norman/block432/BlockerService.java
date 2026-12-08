package com.norman.block432;

import android.Manifest;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.net.Uri;
import android.os.Build;
import android.provider.ContactsContract;
import android.telecom.Call;
import android.telecom.CallScreeningService;
import android.telecom.Connection;
import android.telecom.TelecomManager;

import java.util.Set;

/** Rejects incoming calls from blocked area codes unless the number is a saved contact. Logs every call. */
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
            entry.number = number;
            entry.callerName = details.getCallerDisplayName();
            entry.presentation = presentation(details.getHandlePresentation());
            entry.verification = verification(details);
            entry.area = Rules.areaCode(number);
            entry.state = entry.area != null ? Rules.codeToState(this).get(entry.area) : null;

            Set<String> codes = Rules.blockedCodes(this);
            boolean hidden = number == null || number.isEmpty()
                    || details.getHandlePresentation() != TelecomManager.PRESENTATION_ALLOWED;
            boolean spoofFailed = Build.VERSION.SDK_INT >= Build.VERSION_CODES.R
                    && details.getCallerNumberVerificationStatus() == Connection.VERIFICATION_STATUS_FAILED;
            boolean areaBlocked = entry.area != null && codes.contains(entry.area);

            if (!Rules.enabled(this)) {
                entry.reason = "Blocking switched off";
            } else if (hidden) {
                if (Rules.blockPrivate(this)) {
                    block = true;
                    entry.reason = "Blocked: private/hidden number";
                } else {
                    entry.reason = "Hidden or private number (allowed)";
                }
            } else {
                // A saved contact always rings, whatever the other rules say.
                Lookup contact = lookupContact(number);
                entry.contactName = contact.name;
                if (contact.found) {
                    entry.reason = "Saved contact";
                } else if (contact.error != null && (areaBlocked || spoofFailed)) {
                    entry.reason = "Allowed: " + contact.error;
                } else if (spoofFailed && Rules.blockSpoofed(this)) {
                    block = true;
                    entry.reason = "Blocked: failed carrier number check (likely spoofed)";
                } else if (entry.area == null) {
                    entry.reason = "Not a US/Canada number (allowed)";
                } else if (areaBlocked) {
                    block = true;
                    entry.reason = "Blocked area code " + entry.area + (entry.state != null ? " (" + entry.state + ")" : "");
                } else {
                    entry.reason = "Area code " + entry.area + " not blocked"
                            + (spoofFailed ? " (failed number check; spoof blocking is off)" : "");
                }
            }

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

    private static final class Lookup {
        boolean found;
        String name;
        String error;
    }

    private Lookup lookupContact(String number) {
        Lookup r = new Lookup();
        if (checkSelfPermission(Manifest.permission.READ_CONTACTS) != PackageManager.PERMISSION_GRANTED) {
            r.error = "no Contacts permission";
            DebugLog.w(this, "CONTACTS", "READ_CONTACTS not granted; cannot check contacts, allowing call");
            return r;
        }
        Uri uri = Uri.withAppendedPath(ContactsContract.PhoneLookup.CONTENT_FILTER_URI, Uri.encode(number));
        try (Cursor c = getContentResolver().query(uri,
                new String[]{ContactsContract.PhoneLookup.DISPLAY_NAME}, null, null, null)) {
            if (c != null && c.moveToFirst()) {
                r.found = true;
                r.name = c.getString(0);
            }
        } catch (Exception e) {
            r.error = "contacts lookup failed";
            DebugLog.e(this, "CONTACTS", "Lookup failed for " + number, e);
        }
        return r;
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
