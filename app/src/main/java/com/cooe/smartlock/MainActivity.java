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
import android.graphics.Typeface;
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
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class MainActivity extends AppCompatActivity {
    private WebView webView;
    private EditText urlInput;
    private TextView statusBanner, patternHeaderText, lockTimerText, lockReasonText;
    private LinearLayout patternBannerBox, seriesBlocksContainer;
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

        // Saaf "Home" Shortcut Button
        TextView homeBtn = new TextView(this);
        homeBtn.setText("🏠 Home");
        homeBtn.setTextColor(Color.WHITE);
        homeBtn.setTextSize(11);
        homeBtn.setTypeface(null, Typeface.BOLD);
        homeBtn.setBackgroundColor(Color.parseColor("#0984e3"));
        homeBtn.setPadding(16, 6, 16, 6);
        LinearLayout.LayoutParams homeParams = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        homeParams.setMargins(0, 0, 14, 0);
        homeBtn.setOnClickListener(v -> loadSmartUrl("https://cooe03.in"));
        topHeaderRow.addView(homeBtn, homeParams);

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

             // Slim Single-Row Pattern Banner (Left: "Sat => Rule: 3" | Right: Stacked P/F Series)
        patternBannerBox = new LinearLayout(this);
        patternBannerBox.setOrientation(LinearLayout.HORIZONTAL);
        patternBannerBox.setGravity(Gravity.CENTER_VERTICAL);
        patternBannerBox.setBackgroundColor(Color.parseColor("#2d3436"));
        patternBannerBox.setPadding(12, 4, 12, 4);

        patternHeaderText = new TextView(this);
        patternHeaderText.setTextColor(Color.parseColor("#ffeaa7"));
        patternHeaderText.setTextSize(11);
        patternHeaderText.setTypeface(null, Typeface.BOLD);
        patternHeaderText.setPadding(0, 0, 12, 0);
        patternHeaderText.setText("⏳...");
        patternBannerBox.addView(patternHeaderText);

        seriesBlocksContainer = new LinearLayout(this);
        seriesBlocksContainer.setOrientation(LinearLayout.HORIZONTAL);
        seriesBlocksContainer.setGravity(Gravity.CENTER_VERTICAL);
        patternBannerBox.addView(seriesBlocksContainer, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        mainLayout.addView(patternBannerBox);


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
                    Toast.makeText(MainActivity.this, "⛔ Site Locked hai!", Toast.LENGTH_SHORT).show();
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
                    Toast.makeText(MainActivity.this, "⛔ Site Blocked! Lock abhi chalu hai.", Toast.LENGTH_SHORT).show();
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
        final float[] touchStartY = {0f};
        webView.setOnTouchListener((v, event) -> {
            switch (event.getAction()) {
                case android.view.MotionEvent.ACTION_DOWN:
                    touchStartY[0] = event.getY();
                    break;
                case android.view.MotionEvent.ACTION_UP:
                    float pullDistance = event.getY() - touchStartY[0];
                    if (webView.getScrollY() == 0 && pullDistance > 220) {
                        Toast.makeText(MainActivity.this, "🔄 Page Refreshing...", Toast.LENGTH_SHORT).show();
                        webView.reload();
                    }
                    break;
            }
            return false;
        });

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
            if (!q.startsWith("http")) {
                q = (q.contains(".") && !q.contains(" ")) ? "https://" + q : "https://google.com" + q;
            }
            loadSmartUrl(q);
            return true;
        });

        loadSmartUrl("https://google.com");
        startMonitorLoop();
        startDirectApiScanner();

        Intent svc = new Intent(this, PatternService.class);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            startForegroundService(svc);
        } else {
            startService(svc);
        }
    }

        private void renderStackedSeries(List<RiskTracker.StreakBlock> blocks, boolean isAlertMode) {
        seriesBlocksContainer.removeAllViews();
        if (blocks == null || blocks.isEmpty()) return;

        for (int i = 0; i < blocks.size(); i++) {
            RiskTracker.StreakBlock blk = blocks.get(i);

            LinearLayout col = new LinearLayout(this);
            col.setOrientation(LinearLayout.VERTICAL);
            col.setGravity(Gravity.CENTER);
            col.setPadding(7, 1, 7, 1);

            TextView pfTv = new TextView(this);
            pfTv.setText(String.valueOf(blk.pfType));
            pfTv.setTextSize(9);
            pfTv.setTypeface(null, Typeface.BOLD);
            pfTv.setGravity(Gravity.CENTER);
            if (isAlertMode) {
                pfTv.setTextColor(blk.pfType == 'P' ? Color.parseColor("#004d00") : Color.parseColor("#8b0000"));
            } else {
                pfTv.setTextColor(blk.pfType == 'P' ? Color.parseColor("#2ed573") : Color.parseColor("#ff6b81"));
            }

            TextView numTv = new TextView(this);
            numTv.setText(String.valueOf(blk.count));
            numTv.setTextSize(13);
            numTv.setTypeface(null, Typeface.BOLD);
            numTv.setGravity(Gravity.CENTER);

            if (blk.isRunning) {
                // Running String ko alag bright box me dikhayein
                numTv.setTextColor(Color.BLACK);
                pfTv.setTextColor(Color.BLACK);
                col.setBackgroundColor(Color.parseColor("#00cec9"));
            } else {
                numTv.setTextColor(isAlertMode ? Color.BLACK : Color.parseColor("#ffeaa7"));
            }

            col.addView(pfTv);
            col.addView(numTv);
            seriesBlocksContainer.addView(col);

            if (i < blocks.size() - 1) {
                TextView dash = new TextView(this);
                dash.setText("-");
                dash.setTextSize(11);
                dash.setTextColor(isAlertMode ? Color.DKGRAY : Color.GRAY);
                dash.setPadding(1, 5, 1, 0);
                seriesBlocksContainer.addView(dash);
            }
        }
    }

    private void startDirectApiScanner() {
        handler.post(new Runnable() {
            @Override
            public void run() {
                apiExecutor.execute(() -> {
                    RiskTracker.ScanResult res = RiskTracker.fetchAndScan(MainActivity.this);
                    runOnUiThread(() -> {
                        String shortDay = (res.dayName != null && res.dayName.length() >= 3)
                                ? res.dayName.substring(0, 3) : "Day";

                        if (!res.matchAlert.isEmpty()) {
                            patternBannerBox.setBackgroundColor(Color.parseColor("#00b894"));
                            patternHeaderText.setTextColor(Color.BLACK);
                            patternHeaderText.setText("🔥 " + shortDay + " => Rule: " + res.scannedCount);
                            renderStackedSeries(res.recentBlocks, true);

                            if (prefs.getBoolean("notif_enabled", true) && !res.matchAlert.equals(lastAlertSent)) {
                                lastAlertSent = res.matchAlert;
                                pushNotification(res.matchAlert);
                            }
                        } else {
                            lastAlertSent = "";
                            patternBannerBox.setBackgroundColor(Color.parseColor("#2d3436"));
                            patternHeaderText.setTextColor(Color.parseColor("#ffeaa7"));
                            patternHeaderText.setText(shortDay + " => Rule: " + res.scannedCount);
                            renderStackedSeries(res.recentBlocks, false);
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
                NotificationChannel ch = new NotificationChannel("cooe_pat_alert", "Pattern Alerts", NotificationManager.IMPORTANCE_HIGH);
                ch.enableVibration(true);
                nm.createNotificationChannel(ch);
            }
        }
    }

    private void pushNotification(String msg) {
        Intent i = new Intent(this, MainActivity.class);
        PendingIntent pi = PendingIntent.getActivity(this, 1, i, PendingIntent.FLAG_IMMUTABLE);
        Notification n = new NotificationCompat.Builder(this, "cooe_pat_alert")
                .setContentTitle("🔥 100% PATTERN LOCKED!")
                .setContentText(msg)
                .setStyle(new NotificationCompat.BigTextStyle().bigText(msg))
                .setSmallIcon(android.R.drawable.ic_dialog_alert)
                .setPriority(NotificationCompat.PRIORITY_HIGH)
                .setDefaults(Notification.DEFAULT_ALL)
                .setAutoCancel(true)
                .setContentIntent(pi)
                .build();
        NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        if (nm != null) nm.notify((int) System.currentTimeMillis(), n);
    }

    private boolean isBlockedUrl(String url) {
        if (url == null) return false;
        String low = url.toLowerCase();
        boolean isGoogleSearch = low.startsWith("https://google.com") || low.startsWith("https://google.com");
        return RiskTracker.isTradingBlocked(prefs) && !isGoogleSearch && (low.contains("cooe") || low.contains("luckyhit"));
    }

    private void loadSmartUrl(String url) {
        if (RiskTracker.isHardLocked(prefs)) return;
        if (isBlockedUrl(url)) {
            Toast.makeText(this, "⛔ 2 Loss Lock Active! Site band hai.", Toast.LENGTH_LONG).show();
            return;
        }
        webView.loadUrl(url);
    }

    private void startMonitorLoop() {
        handler.postDelayed(new Runnable() {
            @Override
            public void run() {
                RiskTracker.checkDailyReset(prefs);
                long now = System.currentTimeMillis();
                long hardUntil = prefs.getLong("hard_lock_until", 0);
                long tradeUntil = prefs.getLong("trade_lock_until", 0);
                float peak = prefs.getFloat("peak_bal", 0f);
                float curr = prefs.getFloat("curr_bal", 0f);
                int losses = prefs.getInt("loss_count", 0);

                if (now < hardUntil) {
                    lockOverlay.setVisibility(View.VISIBLE);
                    lockReasonText.setText("🛑 30% TRAILING SL HIT!\n12 HOURS COMPLETE LOCK");
                    lockTimerText.setText(RiskTracker.formatTime(hardUntil - now));
                } else {
                    lockOverlay.setVisibility(View.GONE);
                    boolean tBlock = now < tradeUntil;
                    String tText = tBlock ? " | 🔒 Lock: " + RiskTracker.formatTime(tradeUntil - now) : "";
                    statusBanner.setText(String.format(Locale.getDefault(),
                        "💰 Bal: ₹%.2f | Peak: ₹%.2f | SL: ₹%.2f | Loss: %d/2%s",
                        curr, peak, peak * 0.70f, losses, tText));
                }
                handler.postDelayed(this, 1000);
            }
        }, 1000);
    }
}
