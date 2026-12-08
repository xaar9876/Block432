package com.norman.block432;

import android.Manifest;
import android.annotation.SuppressLint;
import android.app.Activity;
import android.app.role.RoleManager;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.graphics.Insets;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.provider.Settings;
import android.view.WindowInsets;
import android.webkit.ConsoleMessage;
import android.webkit.JavascriptInterface;
import android.webkit.WebChromeClient;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.FrameLayout;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.HashSet;
import java.util.Set;

public class MainActivity extends Activity {

    private static final int REQ_ROLE = 1;
    private static final int REQ_CONTACTS = 2;
    private static final int REQ_NOTIFY = 3;
    private static final int REQ_EXPORT = 4;
    private static final int REQ_RESTORE = 5;
    private static final int BG = Color.parseColor("#141417");

    private WebView web;
    private boolean pageReady;
    private String pendingTab;

    @SuppressLint({"SetJavaScriptEnabled", "AddJavascriptInterface"})
    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        DebugLog.i(this, "APP", "Opened app, version " + version() + ", Android " + Build.VERSION.RELEASE
                + " (SDK " + Build.VERSION.SDK_INT + "), " + Build.MANUFACTURER + " " + Build.MODEL);
        Rules.blockedCodes(this); // creates defaults on first run
        Notifier.channels(this);
        Notifier.schedule(this);
        pendingTab = getIntent().getStringExtra("tab");

        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(BG);
        root.setOnApplyWindowInsetsListener((v, insets) -> {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                Insets bars = insets.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
                v.setPadding(bars.left, bars.top, bars.right, bars.bottom);
                return WindowInsets.CONSUMED;
            }
            v.setPadding(insets.getSystemWindowInsetLeft(), insets.getSystemWindowInsetTop(),
                    insets.getSystemWindowInsetRight(), insets.getSystemWindowInsetBottom());
            return insets.consumeSystemWindowInsets();
        });

        web = new WebView(this);
        web.setBackgroundColor(BG);
        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setAllowFileAccess(false);
        s.setAllowContentAccess(false);
        web.addJavascriptInterface(new Bridge(), "Android");
        web.setWebViewClient(new WebViewClient() {
            @Override
            public void onPageFinished(WebView view, String url) {
                pageReady = true;
                showPendingTab();
            }
        });
        web.setWebChromeClient(new WebChromeClient() {
            @Override
            public boolean onConsoleMessage(ConsoleMessage m) {
                if (m.messageLevel() == ConsoleMessage.MessageLevel.ERROR) {
                    DebugLog.w(MainActivity.this, "UI", m.message() + " @" + m.sourceId() + ":" + m.lineNumber());
                }
                return true;
            }
        });
        WebView.setWebContentsDebuggingEnabled(true);
        root.addView(web);
        setContentView(root);
        web.loadUrl("file:///android_asset/index.html");

        requestSetup();
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        pendingTab = intent.getStringExtra("tab");
        showPendingTab();
    }

    private void showPendingTab() {
        if (!pageReady || pendingTab == null) return;
        String t = pendingTab.replaceAll("[^a-z]", "");
        pendingTab = null;
        web.evaluateJavascript("window.go && go('" + t + "')", null);
    }

    @Override
    protected void onResume() {
        super.onResume();
        Notifier.checkHealth(this, true);
        if (web != null && pageReady) web.evaluateJavascript("window.onAppResume && onAppResume()", null);
    }

    @Override
    public void onBackPressed() {
        web.evaluateJavascript("window.onBack ? onBack() : false", value -> {
            if (!"true".equals(value)) MainActivity.super.onBackPressed();
        });
    }

    private String version() { return Backup.BuildConfigVersion.get(this); }

    private boolean hasRole() {
        RoleManager rm = getSystemService(RoleManager.class);
        return rm != null && rm.isRoleHeld(RoleManager.ROLE_CALL_SCREENING);
    }

    private boolean hasContacts() {
        return checkSelfPermission(Manifest.permission.READ_CONTACTS) == PackageManager.PERMISSION_GRANTED;
    }

    private void requestSetup() {
        if (!hasContacts()) {
            DebugLog.i(this, "SETUP", "Asking for Contacts permission");
            requestPermissions(new String[]{Manifest.permission.READ_CONTACTS}, REQ_CONTACTS);
        } else if (!hasRole()) {
            DebugLog.i(this, "SETUP", "Asking to become call screening app");
            RoleManager rm = getSystemService(RoleManager.class);
            startActivityForResult(rm.createRequestRoleIntent(RoleManager.ROLE_CALL_SCREENING), REQ_ROLE);
        } else if (!Notifier.canPost(this) && !Rules.prefs(this).getBoolean("asked_notify", false)) {
            Rules.prefs(this).edit().putBoolean("asked_notify", true).apply();
            DebugLog.i(this, "SETUP", "Asking for notification permission");
            requestPermissions(new String[]{"android.permission.POST_NOTIFICATIONS"}, REQ_NOTIFY);
        }
    }

    private void refreshPage() {
        if (web != null && pageReady) web.evaluateJavascript("window.onAppResume && onAppResume()", null);
    }

    private void toast(String msg) {
        String js = JSONObject.quote(msg);
        web.evaluateJavascript("window.toast && toast(" + js + ")", null);
    }

    @Override
    public void onRequestPermissionsResult(int code, String[] perms, int[] results) {
        super.onRequestPermissionsResult(code, perms, results);
        if (code == REQ_CONTACTS) {
            DebugLog.i(this, "SETUP", "Contacts permission " + (hasContacts() ? "granted" : "denied"));
            if (hasContacts()) requestSetup();
        } else if (code == REQ_NOTIFY) {
            DebugLog.i(this, "SETUP", "Notifications " + (Notifier.canPost(this) ? "allowed" : "denied"));
        }
        refreshPage();
    }

    @Override
    protected void onActivityResult(int code, int result, Intent data) {
        super.onActivityResult(code, result, data);
        if (code == REQ_ROLE) {
            DebugLog.i(this, "SETUP", "Call screening role " + (hasRole() ? "granted" : "not granted"));
            if (hasRole()) requestSetup();
        } else if ((code == REQ_EXPORT || code == REQ_RESTORE) && result == RESULT_OK && data != null && data.getData() != null) {
            Uri uri = data.getData();
            new Thread(() -> {
                String msg;
                try {
                    if (code == REQ_EXPORT) {
                        Backup.exportTo(this, uri);
                        msg = "Backup saved.";
                    } else {
                        msg = Backup.restoreFrom(this, uri);
                    }
                } catch (Exception e) {
                    DebugLog.e(this, "BACKUP", code == REQ_EXPORT ? "Save copy failed" : "Restore failed", e);
                    msg = (code == REQ_EXPORT ? "Could not save: " : "Could not restore: ") + e.getMessage();
                }
                String m = msg;
                runOnUiThread(() -> { refreshPage(); toast(m); });
            }).start();
            return;
        }
        refreshPage();
    }

    private void share(String subject, String text) {
        if (text.length() > 400_000) text = "…(trimmed to newest part)\n" + text.substring(text.length() - 400_000);
        Intent i = new Intent(Intent.ACTION_SEND);
        i.setType("text/plain");
        i.putExtra(Intent.EXTRA_SUBJECT, subject);
        i.putExtra(Intent.EXTRA_TEXT, text);
        startActivity(Intent.createChooser(i, subject));
    }

    private void settingChanged() {
        Backup.writeAutoAsync(this);
    }

    /** Methods the screen (assets/index.html) can call. */
    private final class Bridge {
        @JavascriptInterface
        public String getState() {
            try {
                JSONObject o = new JSONObject();
                o.put("hasRole", hasRole());
                o.put("hasContacts", hasContacts());
                o.put("canNotify", Notifier.canPost(MainActivity.this));
                o.put("enabled", Rules.enabled(MainActivity.this));
                o.put("blockPrivate", Rules.blockPrivate(MainActivity.this));
                o.put("blockSpoofed", Rules.blockSpoofed(MainActivity.this));
                o.put("repeatBypass", Rules.repeatBypass(MainActivity.this));
                o.put("notifySummary", Rules.notifySummary(MainActivity.this));
                o.put("notifyWeekly", Rules.notifyWeekly(MainActivity.this));
                o.put("notifyHour", Rules.notifyHour(MainActivity.this));
                o.put("canCheckSpoof", Build.VERSION.SDK_INT >= Build.VERSION_CODES.R);
                o.put("blockedCount", Rules.prefs(MainActivity.this).getInt(Rules.KEY_COUNT, 0));
                o.put("lastBlocked", Rules.prefs(MainActivity.this).getString(Rules.KEY_LAST, ""));
                o.put("codes", new JSONArray(Rules.blockedCodes(MainActivity.this)));
                o.put("allow", new JSONArray(Rules.allowList(MainActivity.this)));
                o.put("block", new JSONArray(Rules.denyList(MainActivity.this)));
                o.put("fresh", Rules.prefs(MainActivity.this).getBoolean(Rules.KEY_FRESH, false));
                o.put("lastBackup", Backup.lastAutoTime(MainActivity.this));
                o.put("version", version());
                return o.toString();
            } catch (Exception e) {
                DebugLog.e(MainActivity.this, "BRIDGE", "getState failed", e);
                return "{}";
            }
        }

        @JavascriptInterface
        public void setEnabled(boolean on) {
            Rules.prefs(MainActivity.this).edit().putBoolean(Rules.KEY_ENABLED, on).apply();
            DebugLog.i(MainActivity.this, "SETTINGS", "Blocking switched " + (on ? "ON" : "OFF"));
            settingChanged();
        }

        @JavascriptInterface
        public void setOption(String key, boolean on) {
            String k;
            switch (key) {
                case "blockPrivate": k = Rules.KEY_BLOCK_PRIVATE; break;
                case "blockSpoofed": k = Rules.KEY_BLOCK_SPOOFED; break;
                case "repeatBypass": k = Rules.KEY_REPEAT; break;
                case "notifySummary": k = Rules.KEY_NOTIFY_SUMMARY; break;
                case "notifyWeekly": k = Rules.KEY_NOTIFY_WEEKLY; break;
                default:
                    DebugLog.w(MainActivity.this, "BRIDGE", "Unknown option " + key);
                    return;
            }
            Rules.prefs(MainActivity.this).edit().putBoolean(k, on).apply();
            DebugLog.i(MainActivity.this, "SETTINGS", key + " switched " + (on ? "ON" : "OFF"));
            settingChanged();
        }

        @JavascriptInterface
        public void setNotifyHour(int hour) {
            if (hour < 0 || hour > 23) return;
            Rules.prefs(MainActivity.this).edit().putInt(Rules.KEY_NOTIFY_HOUR, hour).apply();
            Notifier.schedule(MainActivity.this);
            DebugLog.i(MainActivity.this, "SETTINGS", "Daily summary hour set to " + hour + ":00");
            settingChanged();
        }

        @JavascriptInterface
        public void setCodes(String json) {
            try {
                JSONArray a = new JSONArray(json);
                Set<String> before = Rules.blockedCodes(MainActivity.this);
                Set<String> codes = new HashSet<>();
                for (int i = 0; i < a.length(); i++) codes.add(a.getString(i));
                Rules.setBlockedCodes(MainActivity.this, codes);
                Set<String> added = new HashSet<>(codes); added.removeAll(before);
                Set<String> removed = new HashSet<>(before); removed.removeAll(codes);
                DebugLog.i(MainActivity.this, "SETTINGS", "Blocked codes now " + codes.size()
                        + (added.isEmpty() ? "" : " | added " + added)
                        + (removed.isEmpty() ? "" : " | removed " + removed));
                settingChanged();
            } catch (Exception e) {
                DebugLog.e(MainActivity.this, "BRIDGE", "setCodes failed", e);
            }
        }

        @JavascriptInterface
        public void setListed(String which, String number, boolean add) {
            Rules.setListed(MainActivity.this, which, number, add);
            DebugLog.i(MainActivity.this, "SETTINGS", (add ? "Added " : "Removed ") + number
                    + (add ? " to " : " from ") + ("allow".equals(which) ? "Always-allow" : "Block") + " list");
            settingChanged();
        }

        @JavascriptInterface
        public String testNumber(String number, boolean hidden, boolean spoofFailed) {
            try {
                Rules.Decision d = Rules.decide(MainActivity.this, number, hidden, spoofFailed);
                JSONObject o = new JSONObject();
                o.put("block", d.block);
                o.put("reason", d.reason);
                o.put("contactName", d.contactName);
                o.put("area", d.area);
                o.put("state", d.state);
                DebugLog.i(MainActivity.this, "TEST", "Test " + number + " -> " + (d.block ? "BLOCK" : "ALLOW") + " | " + d.reason);
                return o.toString();
            } catch (Exception e) {
                DebugLog.e(MainActivity.this, "TEST", "Test failed", e);
                return "{\"reason\":\"Test failed, see Log\"}";
            }
        }

        @JavascriptInterface
        public void dial(String number) {
            runOnUiThread(() -> startActivity(new Intent(Intent.ACTION_DIAL, Uri.parse("tel:" + Uri.encode(number)))));
        }

        @JavascriptInterface
        public void requestSetup() { runOnUiThread(MainActivity.this::requestSetup); }

        @JavascriptInterface
        public void openNotificationSettings() {
            runOnUiThread(() -> startActivity(new Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                    .putExtra(Settings.EXTRA_APP_PACKAGE, getPackageName())));
        }

        @JavascriptInterface
        public void testNotification() {
            if (!Notifier.canPost(MainActivity.this)) {
                runOnUiThread(() -> {
                    Rules.prefs(MainActivity.this).edit().putBoolean("asked_notify", true).apply();
                    if (Build.VERSION.SDK_INT >= 33) requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, REQ_NOTIFY);
                });
                return;
            }
            Notifier.test(MainActivity.this);
        }

        @JavascriptInterface
        public String getCalls(int limit) { return CallStore.get(MainActivity.this).list(limit).toString(); }

        @JavascriptInterface
        public void clearCalls() {
            CallStore.get(MainActivity.this).clear();
            DebugLog.i(MainActivity.this, "SETTINGS", "Call history cleared by user");
            settingChanged();
        }

        @JavascriptInterface
        public String getLog() { return DebugLog.readAll(MainActivity.this); }

        @JavascriptInterface
        public void clearLog() {
            DebugLog.clear(MainActivity.this);
            DebugLog.i(MainActivity.this, "SETTINGS", "Debug log cleared by user");
        }

        @JavascriptInterface
        public void share(String subject, String text) { runOnUiThread(() -> MainActivity.this.share(subject, text)); }

        @JavascriptInterface
        public void backupNow() {
            new Thread(() -> {
                Backup.writeAuto(MainActivity.this);
                runOnUiThread(() -> { refreshPage(); toast("Backup updated in Download/Block432."); });
            }).start();
        }

        @JavascriptInterface
        public void exportBackup() {
            runOnUiThread(() -> startActivityForResult(new Intent(Intent.ACTION_CREATE_DOCUMENT)
                    .addCategory(Intent.CATEGORY_OPENABLE).setType("application/json")
                    .putExtra(Intent.EXTRA_TITLE, Backup.suggestedName()), REQ_EXPORT));
        }

        @JavascriptInterface
        public void restoreBackup() {
            runOnUiThread(() -> startActivityForResult(new Intent(Intent.ACTION_OPEN_DOCUMENT)
                    .addCategory(Intent.CATEGORY_OPENABLE).setType("*/*"), REQ_RESTORE));
        }

        @JavascriptInterface
        public void dismissFresh() {
            Rules.prefs(MainActivity.this).edit().putBoolean(Rules.KEY_FRESH, false).apply();
        }

        @JavascriptInterface
        public void log(String msg) { DebugLog.i(MainActivity.this, "UI", msg); }
    }
}
