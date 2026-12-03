package com.cooe.smartlock;

import android.Manifest;
import android.annotation.SuppressLint;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.View;
import android.view.inputmethod.EditorInfo;
import android.webkit.CookieManager;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.app.ActivityCompat;
import androidx.core.app.NotificationCompat;
import androidx.core.content.ContextCompat;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class MainActivity extends AppCompatActivity {
    private WebView webView;
    private EditText urlInput;
    private TextView statusBanner, patternBanner, lockTimerText, lockReasonText;
    private Switch notifSwitch;
    private LinearLayout lockOverlay;
    private SharedPreferences prefs;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final ExecutorService apiExecutor = Executors.newSingleThreadExecutor();
    private String lastAlertSent = "";

    @SuppressLint("SetJavaScriptEnabled")
    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        prefs = getSharedPreferences("CooeSmartPrefs", Context.MODE_PRIVATE);
        RiskTracker.checkDailyReset(prefs);
        createAlertChannel();

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
                ActivityCompat.requestPermissions(this, new String[]{Manifest.permission.POST_NOTIFICATIONS}, 101);
            }
        }

        FrameLayout root = new FrameLayout(this);
        LinearLayout mainLayout = new LinearLayout(this);
        mainLayout.setOrientation(LinearLayout.VERTICAL);
        mainLayout.setBackgroundColor(Color.parseColor("#14191e"));

        LinearLayout topHeaderRow = new LinearLayout(this);
        topHeaderRow.setOrientation(LinearLayout.HORIZONTAL);
        topHeaderRow.setGravity(Gravity.CENTER_VERTICAL);
        topHeaderRow.setPadding(16, 10, 16, 4);

        statusBanner = new TextView(this);
        statusBanner.setTextColor(Color.parseColor("#00cec9"));
        statusBanner.setTextSize(11);
        topHeaderRow.addView(statusBanner, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        notifSwitch = new Switch(this);
        boolean isNotifOn = prefs.getBoolean("notif_enabled", true);
        notifSwitch.setChecked(isNotifOn);
        notifSwitch.setText(isNotifOn ? "🔔 ON " : "🔕 OFF ");
        notifSwitch.setTextColor(isNotifOn ? Color.parseColor("#2ed573") : Color.parseColor("#ff6b81"));
        notifSwitch.setTextSize(11);

        notifSwitch.setOnCheckedChangeListener((buttonView, isChecked) -> {
            prefs.edit().putBoolean("notif_enabled", isChecked).apply();
            notifSwitch.setText(isChecked ? "🔔 ON " : "🔕 OFF ");
            notifSwitch.setTextColor(isChecked ? Color.parseColor("#2ed573") : Color.parseColor("#ff6b81"));
            Toast.makeText(MainActivity.this,
                isChecked ? "🔔 Pattern Notifications ON" : "🔕 Pattern Notifications OFF",
                Toast.LENGTH_SHORT).show();
        });
        topHeaderRow.addView(notifSwitch);
        mainLayout.addView(topHeaderRow);

        patternBanner = new TextView(this);
        patternBanner.setTextColor(Color.parseColor("#ffeaa7"));
        patternBanner.setBackgroundColor(Color.parseColor("#2d3436"));
        patternBanner.setPadding(16, 8, 16, 8);
        patternBanner.setTextSize(12);
        patternBanner.setText("⏳ Connecting to Cooe API...");
        mainLayout.addView(patternBanner);

        urlInput = new EditText(this);
        urlInput.setHint("Search Google or type URL...");
        urlInput.setTextColor(Color.WHITE);
        urlInput.setHintTextColor(Color.GRAY);
        urlInput.setSingleLine(true);
        urlInput.setPadding(20, 14, 20, 14);
        urlInput.setImeOptions(EditorInfo.IME_ACTION_GO);
        mainLayout.addView(urlInput);

        CookieManager.getInstance().setAcceptCookie(true);
        webView = new WebView(this);
        WebSettings ws = webView.getSettings();
        ws.setJavaScriptEnabled(true);
        ws.setDomStorageEnabled(true);
        ws.setDatabaseEnabled(true);
        webView.addJavascriptInterface(new RiskTracker.Bridge(this, prefs, webView), "AndroidBridge");

        webView.setWebViewClient(new WebViewClient() {
            @Override
            public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
                String u = request.getUrl().toString();
                if (isBlockedUrl(u)) {
                    Toast.makeText(MainActivity.this, "⛔ Cooe03 Locked hai!", Toast.LENGTH_SHORT).show();
                    return true;
                }
                urlInput.setText(u);
                return false;
            }

            @Override
            public void onPageStarted(WebView view, String url, Bitmap favicon) {
                if (isBlockedUrl(url)) {
                    view.stopLoading();
                    view.loadUrl("https://google.com");
                    Toast.makeText(MainActivity.this, "⛔ Cooe03 Blocked! Lock abhi chalu hai.", Toast.LENGTH_SHORT).show();
                    return;
                }
                urlInput.setText(url);
            }

            @Override
            public void onPageFinished(WebView view, String url) {
                if (isBlockedUrl(url)) {
                    view.loadUrl("https://google.com");
                    return;
                }
                urlInput.setText(url);
                CookieManager.getInstance().flush();
                if (url.toLowerCase().contains("cooe")) {
                    webView.evaluateJavascript(RiskTracker.getTrackerJS(), null);
                }
            }
        });
        webView.setWebChromeClient(new WebChromeClient());
        mainLayout.addView(webView, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f));
        root.addView(mainLayout);

        lockOverlay = new LinearLayout(this);
        lockOverlay.setOrientation(LinearLayout.VERTICAL);
        lockOverlay.setGravity(Gravity.CENTER);
        lockOverlay.setBackgroundColor(Color.parseColor("#1e272e"));
        lockOverlay.setVisibility(View.GONE);

        lockReasonText = new TextView(this);
        lockReasonText.setTextColor(Color.parseColor("#ff4757"));
        lockReasonText.setTextSize(22);
        lockReasonText.setGravity(Gravity.CENTER);

        lockTimerText = new TextView(this);
        lockTimerText.setTextColor(Color.parseColor("#2ed573"));
        lockTimerText.setTextSize(36);
        lockTimerText.setPadding(20, 30, 20, 20);

        lockOverlay.addView(lockReasonText);
        lockOverlay.addView(lockTimerText);
        root.addView(lockOverlay);
        setContentView(root);

        urlInput.setOnEditorActionListener((v, actionId, event) -> {
            String q = urlInput.getText().toString().trim();
            if (q.isEmpty()) return true;
            if (!q.startsWith("http")) q = (q.contains(".") && !q.contains(" ")) ? "https://" + q : "https://google.com" + q;
            loadSmartUrl(q);
            return true;
        });

        loadSmartUrl("https://google.com");
        startMonitorLoop();
        startDirectApiScanner();
    }

    private void startDirectApiScanner() {
        handler.post(new Runnable() {
            @Override
            public void run() {
                apiExecutor.execute(() -> {
                    RiskTracker.ScanResult res = RiskTracker.fetchAndScan();
                    runOnUiThread(() -> {
                        if (!res.matchAlert.isEmpty()) {
                            patternBanner.setBackgroundColor(Color.parseColor("#00b894"));
                            patternBanner.setTextColor(Color.BLACK);
                            patternBanner.setText(res.matchAlert + " | Series: " + res.liveSeries);
                            if (prefs.getBoolean("notif_enabled", true) && !res.matchAlert.equals(lastAlertSent)) {
                                lastAlertSent = res.matchAlert;
                                pushNotification(res.matchAlert);
                            }
                        } else {
                            lastAlertSent = "";
                            patternBanner.setBackgroundColor(Color.parseColor("#2d3436"));
                            patternBanner.setTextColor(Color.parseColor("#ffeaa7"));
                            patternBanner.setText("📅 " + res.dayName + " (5:30AM) | Live: " + res.liveSeries + " | Rules: " + res.scannedCount);
                        }
                    });
                });
                handler.postDelayed(this, 8000);
            }
        });
    }

    private void createAlertChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
            if (nm != null) {
