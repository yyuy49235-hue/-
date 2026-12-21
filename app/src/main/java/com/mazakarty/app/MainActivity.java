package com.mazakarty.app;

import android.Manifest;
import android.app.Activity;
import android.app.NotificationManager;
import android.content.ActivityNotFoundException;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.PowerManager;
import android.provider.OpenableColumns;
import android.provider.Settings;
import android.webkit.JavascriptInterface;
import android.webkit.ValueCallback;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;

import androidx.webkit.WebViewAssetLoader;

import org.json.JSONObject;

import java.io.File;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.FileOutputStream;

public class MainActivity extends Activity {
    private static final int PICK_AUDIO = 1001;      // <input type="file"> inside the page
    private static final int PICK_RINGTONE = 1002;   // timer ringtone, copied into app storage
    private static final int REQ_NOTIF = 2001;
    private static final long MAX_RINGTONE_BYTES = 25L * 1024 * 1024;
    private static final String HOST = "appassets.androidplatform.net";

    private WebView webView;
    private WebViewAssetLoader assetLoader;
    private ValueCallback<Uri[]> fileCallback;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        assetLoader = new WebViewAssetLoader.Builder()
                .addPathHandler("/assets/", new WebViewAssetLoader.AssetsPathHandler(this))
                .build();

        webView = new WebView(this);
        setContentView(webView);

        WebSettings settings = webView.getSettings();
        settings.setJavaScriptEnabled(true);
        settings.setDomStorageEnabled(true);
        settings.setDatabaseEnabled(true);
        settings.setMediaPlaybackRequiresUserGesture(false);
        settings.setAllowFileAccess(false);
        settings.setAllowContentAccess(false);
        settings.setSupportZoom(false);
        settings.setBuiltInZoomControls(false);
        settings.setDisplayZoomControls(false);

        webView.addJavascriptInterface(new Bridge(), "AndroidBridge");

        webView.setWebChromeClient(new WebChromeClient() {
            @Override
            public boolean onShowFileChooser(WebView view, ValueCallback<Uri[]> callback,
                                             FileChooserParams params) {
                if (fileCallback != null) fileCallback.onReceiveValue(null);
                fileCallback = callback;
                Intent intent = new Intent(Intent.ACTION_GET_CONTENT);
                intent.addCategory(Intent.CATEGORY_OPENABLE);
                intent.setType("audio/*");
                try {
                    startActivityForResult(intent, PICK_AUDIO);
                } catch (ActivityNotFoundException e) {
                    fileCallback = null;
                    return false;
                }
                return true;
            }
        });

        webView.setWebViewClient(new WebViewClient() {
            @Override
            public WebResourceResponse shouldInterceptRequest(WebView view, WebResourceRequest request) {
                return assetLoader.shouldInterceptRequest(request.getUrl());
            }

            // The page talks to native code, so never let it navigate away from the bundled assets.
            @Override
            public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
                return !HOST.equals(request.getUrl().getHost());
            }
        });

        if (savedInstanceState == null) {
            webView.loadUrl("https://" + HOST + "/assets/study-v11-prior-study/index.html");
        } else {
            webView.restoreState(savedInstanceState);
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        // Coming back to the app (e.g. from the notification) silences a ringing timer.
        if (RingService.running) stopRingNow();
    }

    private void stopRingNow() {
        startService(new Intent(this, RingService.class)
                .setAction(RingService.ACTION_STOP)
                .putExtra(RingService.EXTRA_DISMISS, true));
    }

    private void js(final String code) {
        runOnUiThread(new Runnable() {
            @Override public void run() {
                if (webView != null) webView.evaluateJavascript(code, null);
            }
        });
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);

        if (requestCode == PICK_AUDIO) {
            if (fileCallback == null) return;
            fileCallback.onReceiveValue(
                    WebChromeClient.FileChooserParams.parseResult(resultCode, data));
            fileCallback = null;
            return;
        }

        if (requestCode == PICK_RINGTONE) {
            final Uri uri = (resultCode == RESULT_OK && data != null) ? data.getData() : null;
            if (uri == null) return;
            new Thread(new Runnable() {
                @Override public void run() {
                    String name = copyRingtone(uri);
                    js("window.onRingtonePicked&&window.onRingtonePicked("
                            + JSONObject.quote(name == null ? "" : name) + "," + (name != null) + ")");
                }
            }).start();
        }
    }

    /** Copies the picked audio into app storage so it keeps working after the original is moved or deleted. */
    private String copyRingtone(Uri uri) {
        File tmp = new File(getFilesDir(), "ringtone.tmp");
        String name = "نغمة مخصصة";
        try {
            Cursor cur = getContentResolver().query(uri, new String[]{OpenableColumns.DISPLAY_NAME}, null, null, null);
            if (cur != null) {
                try {
                    if (cur.moveToFirst() && !cur.isNull(0)) name = cur.getString(0);
                } finally {
                    cur.close();
                }
            }
            InputStream in = getContentResolver().openInputStream(uri);
            if (in == null) return null;
            long total = 0;
            try {
                OutputStream out = new FileOutputStream(tmp);
                try {
                    byte[] buf = new byte[16 * 1024];
                    int n;
                    while ((n = in.read(buf)) > 0) {
                        total += n;
                        if (total > MAX_RINGTONE_BYTES) {
                            tmp.delete();
                            return null;
                        }
                        out.write(buf, 0, n);
                    }
                } finally {
                    out.close();
                }
            } finally {
                in.close();
            }
            File dest = new File(getFilesDir(), "ringtone.audio");
            if (dest.exists() && !dest.delete()) return null;
            if (!tmp.renameTo(dest)) return null;
            getSharedPreferences(Notifs.PREFS, MODE_PRIVATE).edit().putString("ringtone_name", name).apply();
            return name;
        } catch (Exception e) {
            tmp.delete();
            return null;
        }
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode == REQ_NOTIF) {
            Notifs.restoreTimer(this);   // show the countdown if the timer was started before the user answered
            js("window.refreshAlerts&&window.refreshAlerts()");
        }
    }

    @Override
    protected void onSaveInstanceState(Bundle outState) {
        super.onSaveInstanceState(outState);
        if (webView != null) webView.saveState(outState);
    }

    @Override
    public void onBackPressed() {
        if (webView != null && webView.canGoBack()) {
            webView.goBack();
        } else {
            super.onBackPressed();
        }
    }

    @Override
    protected void onDestroy() {
        if (webView != null) {
            webView.destroy();
            webView = null;
        }
        super.onDestroy();
    }

    /** Methods the page can call. They run on a background thread, so UI work goes through runOnUiThread. */
    public class Bridge {
        @JavascriptInterface
        public void startTimer(String endAtMs, String title, String endTitle, String endText) {
            long end;
            try {
                end = Long.parseLong(endAtMs);
            } catch (NumberFormatException e) {
                return;
            }
            Notifs.startTimer(getApplicationContext(), end, title, endTitle, endText);
        }

        @JavascriptInterface
        public void cancelTimer() {
            Notifs.cancelTimer(getApplicationContext());
            if (RingService.running) stopRingNow();
        }

        @JavascriptInterface
        public void stopRing() {
            if (RingService.running) stopRingNow();
        }

        @JavascriptInterface
        public void testRing() {
            runOnUiThread(new Runnable() {
                @Override public void run() {
                    Intent s = new Intent(MainActivity.this, RingService.class)
                            .putExtra(RingService.EXTRA_TEST, true);
                    try {
                        if (Build.VERSION.SDK_INT >= 26) startForegroundService(s);
                        else startService(s);
                    } catch (Exception ignored) { }
                }
            });
        }

        @JavascriptInterface
        public void setReminder(boolean on, int hour, int minute) {
            Notifs.setReminder(getApplicationContext(), on, hour, minute);
        }

        @JavascriptInterface
        public void setCards(String json) {
            Notifs.setCards(getApplicationContext(), json);
        }

        @JavascriptInterface
        public void setTimetable(String json, int leadMinutes, boolean on) {
            Notifs.setTimetable(getApplicationContext(), json, leadMinutes, on);
        }

        @JavascriptInterface
        public void setExams(String json) {
            Notifs.setExams(getApplicationContext(), json);
        }

        @JavascriptInterface
        public void requestNotifPermission() {
            runOnUiThread(new Runnable() {
                @Override public void run() {
                    if (Build.VERSION.SDK_INT >= 33
                            && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)
                            != PackageManager.PERMISSION_GRANTED) {
                        requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, REQ_NOTIF);
                    }
                }
            });
        }

        @JavascriptInterface
        public boolean notifEnabled() {
            NotificationManager nm = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
            return nm.areNotificationsEnabled();
        }

        @JavascriptInterface
        public void openNotifSettings() {
            runOnUiThread(new Runnable() {
                @Override public void run() {
                    try {
                        startActivity(new Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                                .putExtra(Settings.EXTRA_APP_PACKAGE, getPackageName()));
                    } catch (Exception ignored) { }
                }
            });
        }

        @JavascriptInterface
        public boolean batteryOk() {
            PowerManager pm = (PowerManager) getSystemService(Context.POWER_SERVICE);
            return pm.isIgnoringBatteryOptimizations(getPackageName());
        }

        @JavascriptInterface
        public void openBatterySettings() {
            runOnUiThread(new Runnable() {
                @Override public void run() {
                    try {
                        startActivity(new Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                                Uri.parse("package:" + getPackageName())));
                    } catch (Exception e) {
                        try {
                            startActivity(new Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS));
                        } catch (Exception ignored) { }
                    }
                }
            });
        }

        @JavascriptInterface
        public void pickRingtone() {
            runOnUiThread(new Runnable() {
                @Override public void run() {
                    Intent intent = new Intent(Intent.ACTION_GET_CONTENT);
                    intent.addCategory(Intent.CATEGORY_OPENABLE);
                    intent.setType("audio/*");
                    try {
                        startActivityForResult(intent, PICK_RINGTONE);
                    } catch (ActivityNotFoundException ignored) { }
                }
            });
        }

        @JavascriptInterface
        public void clearRingtone() {
            new File(getFilesDir(), "ringtone.audio").delete();
            getSharedPreferences(Notifs.PREFS, MODE_PRIVATE).edit().remove("ringtone_name").apply();
        }

        @JavascriptInterface
        public String ringtoneName() {
            SharedPreferences p = getSharedPreferences(Notifs.PREFS, MODE_PRIVATE);
            return new File(getFilesDir(), "ringtone.audio").exists() ? p.getString("ringtone_name", "") : "";
        }
    }
}
