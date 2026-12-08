package com.norman.block432;

import android.Manifest;
import android.annotation.SuppressLint;
import android.app.Activity;
import android.app.role.RoleManager;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.graphics.Insets;
import android.os.Build;
import android.os.Bundle;
import android.view.View;
import android.view.WindowInsets;
import android.webkit.ConsoleMessage;
import android.webkit.JavascriptInterface;
import android.webkit.WebChromeClient;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.widget.FrameLayout;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.HashSet;
import java.util.Set;

public class MainActivity extends Activity {

    private static final int REQ_ROLE = 1;
    private static final int REQ_CONTACTS = 2;
    private static final int BG = Color.parseColor("#141417");

    private WebView web;

    @SuppressLint({"SetJavaScriptEnabled", "AddJavascriptInterface"})
    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        DebugLog.i(this, "APP", "Opened app, version " + version() + ", Android " + Build.VERSION.RELEASE
                + " (SDK " + Build.VERSION.SDK_INT + "), " + Build.MANUFACTURER + " " + Build.MODEL);

        // Keep content clear of the status bar and nav bar (this is what cut the text off before).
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
    protected void onResume() {
        super.onResume();
        if (web != null) web.evaluateJavascript("window.onAppResume && onAppResume()", null);
    }

    @Override
    public void onBackPressed() {
        web.evaluateJavascript("window.onBack ? onBack() : false", value -> {
            if (!"true".equals(value)) MainActivity.super.onBackPressed();
        });
    }

    private String version() {
        try {
            return getPackageManager().getPackageInfo(getPackageName(), 0).versionName;
        } catch (Exception e) {
            return "?";
        }
    }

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
        }
    }

    @Override
    public void onRequestPermissionsResult(int code, String[] perms, int[] results) {
        super.onRequestPermissionsResult(code, perms, results);
        DebugLog.i(this, "SETUP", "Contacts permission " + (hasContacts() ? "granted" : "denied"));
        if (hasContacts()) requestSetup();
        onResume();
    }

    @Override
    protected void onActivityResult(int code, int result, Intent data) {
        super.onActivityResult(code, result, data);
        DebugLog.i(this, "SETUP", "Call screening role " + (hasRole() ? "granted" : "not granted"));
        onResume();
    }

    private void share(String subject, String text) {
        if (text.length() > 400_000) text = "…(trimmed to newest part)\n" + text.substring(text.length() - 400_000);
        Intent i = new Intent(Intent.ACTION_SEND);
        i.setType("text/plain");
        i.putExtra(Intent.EXTRA_SUBJECT, subject);
        i.putExtra(Intent.EXTRA_TEXT, text);
        startActivity(Intent.createChooser(i, subject));
    }

    /** Methods the screen (assets/index.html) can call. */
    private final class Bridge {
        @JavascriptInterface
        public String getState() {
            try {
                JSONObject o = new JSONObject();
                o.put("hasRole", hasRole());
                o.put("hasContacts", hasContacts());
                o.put("enabled", Rules.enabled(MainActivity.this));
                o.put("blockPrivate", Rules.blockPrivate(MainActivity.this));
                o.put("blockSpoofed", Rules.blockSpoofed(MainActivity.this));
                o.put("canCheckSpoof", Build.VERSION.SDK_INT >= Build.VERSION_CODES.R);
                o.put("blockedCount", Rules.prefs(MainActivity.this).getInt(Rules.KEY_COUNT, 0));
                o.put("lastBlocked", Rules.prefs(MainActivity.this).getString(Rules.KEY_LAST, ""));
                o.put("codes", new JSONArray(Rules.blockedCodes(MainActivity.this)));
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
        }

        @JavascriptInterface
        public void setOption(String key, boolean on) {
            String k;
            if ("blockPrivate".equals(key)) k = Rules.KEY_BLOCK_PRIVATE;
            else if ("blockSpoofed".equals(key)) k = Rules.KEY_BLOCK_SPOOFED;
            else { DebugLog.w(MainActivity.this, "BRIDGE", "Unknown option " + key); return; }
            Rules.prefs(MainActivity.this).edit().putBoolean(k, on).apply();
            DebugLog.i(MainActivity.this, "SETTINGS", key + " switched " + (on ? "ON" : "OFF"));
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
            } catch (Exception e) {
                DebugLog.e(MainActivity.this, "BRIDGE", "setCodes failed", e);
            }
        }

        @JavascriptInterface
        public void requestSetup() { runOnUiThread(MainActivity.this::requestSetup); }

        @JavascriptInterface
        public String getCalls(int limit) { return CallStore.get(MainActivity.this).list(limit).toString(); }

        @JavascriptInterface
        public void clearCalls() {
            CallStore.get(MainActivity.this).clear();
            DebugLog.i(MainActivity.this, "SETTINGS", "Call history cleared by user");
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
        public void log(String msg) { DebugLog.i(MainActivity.this, "UI", msg); }
    }
}
