package com.cooe.smartlock;

import android.annotation.SuppressLint;
import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.Color;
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
import android.widget.TextView;
import android.widget.Toast;
import androidx.appcompat.app.AppCompatActivity;
import java.util.Locale;

public class MainActivity extends AppCompatActivity {
    private WebView webView;
    private EditText urlInput;
    private TextView statusBanner, lockTimerText, lockReasonText;
    private LinearLayout lockOverlay;
    private SharedPreferences prefs;
    private final Handler handler = new Handler(Looper.getMainLooper());

    @SuppressLint("SetJavaScriptEnabled")
    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        prefs = getSharedPreferences("CooeSmartPrefs", Context.MODE_PRIVATE);
        RiskTracker.checkDailyReset(prefs);

        FrameLayout root = new FrameLayout(this);
        LinearLayout mainLayout = new LinearLayout(this);
        mainLayout.setOrientation(LinearLayout.VERTICAL);
        mainLayout.setBackgroundColor(Color.parseColor("#14191e"));

        statusBanner = new TextView(this);
        statusBanner.setTextColor(Color.parseColor("#00cec9"));
        statusBanner.setPadding(16, 12, 16, 8);
        statusBanner.setTextSize(12);
        mainLayout.addView(statusBanner);

        urlInput = new EditText(this);
        urlInput.setHint("Search Google or type URL...");
        urlInput.setTextColor(Color.WHITE);
        urlInput.setHintTextColor(Color.GRAY);
        urlInput.setSingleLine(true);
        urlInput.setPadding(20, 16, 20, 16);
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
            if (q.equalsIgnoreCase("testloss")) {
                prefs.edit().putLong("trade_lock_until", System.currentTimeMillis() + 30000).apply();
                webView.loadUrl("https://google.com");
                Toast.makeText(this, "TEST: 30-Sec Cooe03 Lock Chalu!", Toast.LENGTH_LONG).show();
                return true;
            }
            if (q.equalsIgnoreCase("testsl")) {
                prefs.edit().putLong("hard_lock_until", System.currentTimeMillis() + 30000).apply();
                return true;
            }
            if (!q.startsWith("http")) q = (q.contains(".") && !q.contains(" ")) ? "https://" + q : "https://google.com/search?q=" + q;
            loadSmartUrl(q);
            return true;
        });

        loadSmartUrl("https://google.com");
        startMonitorLoop();
    }

    private boolean isBlockedUrl(String url) {
        if (url == null) return false;
        String low = url.toLowerCase();
        // Agar lock active hai aur URL Google Search nahi hai, aur usmein 'cooe' ya 'luckyhit' hai toh block karein
        boolean isGoogleSearch = low.startsWith("https://google.com/search");
        return RiskTracker.isTradingBlocked(prefs) && !isGoogleSearch && (low.contains("cooe") || low.contains("luckyhit"));
    }

    private void loadSmartUrl(String url) {
        if (RiskTracker.isHardLocked(prefs)) return;
        if (isBlockedUrl(url)) {
            Toast.makeText(this, "⛔ 2 Loss Lock Active! Cooe03 band hai.", Toast.LENGTH_LONG).show();
            return;
        }
        webView.loadUrl(url);
    }

    private void startMonitorLoop() {
        handler.postDelayed(new Runnable() {
            @Override
            public void run() {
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
                        "💰 Bal: ₹%.2f | Peak: ₹%.2f | SL(30%%): ₹%.2f | Loss: %d/2%s",
                        curr, peak, peak * 0.70f, losses, tText));
                }
                handler.postDelayed(this, 1000);
            }
        }, 1000);
    }
}
