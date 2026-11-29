package com.minidesk.app;

import android.Manifest;
import android.annotation.SuppressLint;
import android.app.Activity;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.BitmapFactory;
import android.graphics.Color;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.view.View;
import android.view.Window;
import android.webkit.JavascriptInterface;
import android.webkit.ValueCallback;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import org.json.JSONObject;

public class MainActivity extends Activity {

    private static final String APP_URL = "https://minidesk-corporation.web.app/";
    private static final int FILE_CHOOSER_REQUEST_CODE = 1002;
    private WebView webView;
    private boolean pageFinished = false;
    private String pendingAuthJson = null;
    private ValueCallback<Uri[]> fileUploadCallback = null;

    @SuppressLint("SetJavaScriptEnabled")
    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        Window window = getWindow();
        window.setStatusBarColor(Color.WHITE);
        window.setNavigationBarColor(Color.WHITE);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            View decor = window.getDecorView();
            decor.setSystemUiVisibility(View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR);
        }

        webView = new WebView(this);
        webView.setBackgroundColor(Color.WHITE);
        webView.setOverScrollMode(View.OVER_SCROLL_NEVER);
        webView.setHapticFeedbackEnabled(false);
        webView.setOnLongClickListener(v -> {
            WebView.HitTestResult hit = webView.getHitTestResult();
            if (hit != null && hit.getType() == WebView.HitTestResult.EDIT_TEXT_TYPE) {
                return false;
            }
            return true;
        });

        WebSettings settings = webView.getSettings();
        settings.setJavaScriptEnabled(true);
        settings.setDomStorageEnabled(true);
        settings.setDatabaseEnabled(true);
        settings.setCacheMode(WebSettings.LOAD_NO_CACHE);
        settings.setMediaPlaybackRequiresUserGesture(false);
        settings.setLoadWithOverviewMode(true);
        settings.setUseWideViewPort(true);
        String defaultUa = settings.getUserAgentString();
        if (defaultUa != null) {
            defaultUa = defaultUa.replace("; wv)", ")");
        }
        settings.setUserAgentString((defaultUa != null ? defaultUa : "") + " MinideskApp/1.0");

        webView.setWebChromeClient(new WebChromeClient() {
            @Override
            public boolean onShowFileChooser(WebView view, ValueCallback<Uri[]> filePathCallback, FileChooserParams fileChooserParams) {
                if (fileUploadCallback != null) {
                    fileUploadCallback.onReceiveValue(null);
                    fileUploadCallback = null;
                }
                fileUploadCallback = filePathCallback;
                try {
                    startActivityForResult(fileChooserParams.createIntent(), FILE_CHOOSER_REQUEST_CODE);
                    return true;
                } catch (Exception e) {
                    fileUploadCallback = null;
                    return false;
                }
            }
        });
        webView.setWebViewClient(new WebViewClient() {
            @Override
            public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
                Uri uri = request.getUrl();
                String host = uri.getHost();
                if ("1".equals(uri.getQueryParameter("apk_auth"))) {
                    openInExternalChrome(uri);
                    return true;
                }
                if (host != null && (
                        host.equals("minidesk-corporation.web.app") ||
                        host.equals("minidesk-corporation.firebaseapp.com") ||
                        host.endsWith(".firebaseio.com") ||
                        host.endsWith(".firebaseapp.com") ||
                        host.endsWith(".google.com") ||
                        host.endsWith(".gstatic.com"))) {
                    return false;
                }
                openInExternalChrome(uri);
                return true;
            }

            @Override
            public void onPageFinished(WebView view, String url) {
                super.onPageFinished(view, url);
                pageFinished = true;
                if (pendingAuthJson != null) {
                    String payload = pendingAuthJson;
                    pendingAuthJson = null;
                    deliverAuthToWebView(payload);
                }
            }
        });

        webView.addJavascriptInterface(new Object() {
            @JavascriptInterface
            public void showNotification(String title, String body) {
                showNativeNotification(title, body);
            }
        }, "MinideskNative");

        setContentView(webView);
        createNotificationChannel();
        requestNotificationPermissionIfNeeded();
        handleAuthIntent(getIntent());
        webView.clearCache(true);
        webView.loadUrl(APP_URL);
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        handleAuthIntent(intent);
    }

    private void openInExternalChrome(Uri uri) {
        Intent chromeIntent = new Intent(Intent.ACTION_VIEW, uri);
        chromeIntent.setPackage("com.android.chrome");
        Bundle customTabExtras = new Bundle();
        customTabExtras.putBinder("android.support.customtabs.extra.SESSION", null);
        customTabExtras.putInt("android.support.customtabs.extra.TOOLBAR_COLOR", Color.WHITE);
        chromeIntent.putExtras(customTabExtras);
        try {
            startActivity(chromeIntent);
        } catch (ActivityNotFoundException e) {
            Intent fallbackIntent = new Intent(Intent.ACTION_VIEW, uri);
            startActivity(fallbackIntent);
        }
    }

    private void handleAuthIntent(Intent intent) {
        if (intent == null) return;
        Uri data = intent.getData();
        if (data == null) return;
        if (!"minidesk".equals(data.getScheme()) || !"auth".equals(data.getHost())) return;

        try {
            JSONObject obj = new JSONObject();
            String idToken = data.getQueryParameter("id_token");
            String accessToken = data.getQueryParameter("access_token");
            String error = data.getQueryParameter("error");
            if (idToken != null) obj.put("idToken", idToken);
            if (accessToken != null) obj.put("accessToken", accessToken);
            if (error != null) obj.put("error", error);
            intent.setData(null);

            String payload = obj.toString();
            if (pageFinished && webView != null) {
                deliverAuthToWebView(payload);
            } else {
                pendingAuthJson = payload;
            }
        } catch (Exception ignored) {
        }
    }

    private void deliverAuthToWebView(String jsonPayload) {
        if (webView == null) return;
        webView.post(() -> {
            String js = "if (window.handleNativeAuthCallback) { window.handleNativeAuthCallback(" + jsonPayload + "); } else { window._pendingNativeAuth = " + jsonPayload + "; }";
            webView.evaluateJavascript(js, null);
        });
    }

    private void createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            NotificationChannel channel = new NotificationChannel(
                    "minidesk_reminders",
                    "Minidesk Reminders",
                    NotificationManager.IMPORTANCE_HIGH
            );
            channel.setDescription("Task deadline reminders");
            NotificationManager manager = getSystemService(NotificationManager.class);
            if (manager != null) {
                manager.createNotificationChannel(channel);
            }
        }
    }

    private void requestNotificationPermissionIfNeeded() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            if (checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
                requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, 1001);
            }
        }
    }

    private void showNativeNotification(String title, String body) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            if (checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
                requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, 1001);
                return;
            }
        }
        NotificationManager manager = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        if (manager == null) return;

        Intent openIntent = new Intent(this, MainActivity.class);
        openIntent.setFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        int flags = PendingIntent.FLAG_UPDATE_CURRENT | (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M ? PendingIntent.FLAG_IMMUTABLE : 0);
        PendingIntent pi = PendingIntent.getActivity(this, 0, openIntent, flags);

        Notification.Builder builder = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
                ? new Notification.Builder(this, "minidesk_reminders")
                : new Notification.Builder(this);

        Notification notif = builder
                .setSmallIcon(R.drawable.ic_stat_minidesk)
                .setLargeIcon(BitmapFactory.decodeResource(getResources(), R.mipmap.ic_launcher))
                .setContentTitle(title != null && !title.isEmpty() ? title : "Minidesk")
                .setContentText(body != null ? body : "")
                .setAutoCancel(true)
                .setContentIntent(pi)
                .build();

        manager.notify((int) (System.currentTimeMillis() & 0xfffffff), notif);
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == FILE_CHOOSER_REQUEST_CODE && fileUploadCallback != null) {
            Uri[] results = WebChromeClient.FileChooserParams.parseResult(resultCode, data);
            fileUploadCallback.onReceiveValue(results);
            fileUploadCallback = null;
        }
    }

    @Override
    public void onBackPressed() {
        if (webView != null && webView.canGoBack()) {
            webView.goBack();
        } else {
            super.onBackPressed();
        }
    }
}
