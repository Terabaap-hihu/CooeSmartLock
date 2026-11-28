package com.cooe.smartlock;

import android.annotation.SuppressLint;
import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.View;
import android.view.inputmethod.EditorInfo;
import android.webkit.CookieManager;
import android.webkit.JavascriptInterface;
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
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

public class MainActivity extends AppCompatActivity {
    private WebView webView;
    private EditText urlInput;
    private TextView statusBanner, lockTimerText, lockReasonText;
    private LinearLayout lockOverlay;
    private SharedPreferences prefs;
    private final Handler handler = new Handler(Looper.getMainLooper());

    private static final long LOCK_2LOSS_MS = 120L * 60 * 1000; // 120 Mins
    private static final long LOCK_30SL_MS = 12L * 60 * 60 * 1000; // 12 Hours

    @SuppressLint("SetJavaScriptEnabled")
    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        prefs = getSharedPreferences("CooeSmartPrefs", Context.MODE_PRIVATE);
        checkDailyReset();

        FrameLayout root = new FrameLayout(this);
        LinearLayout mainLayout = new LinearLayout(this);
        mainLayout.setOrientation(LinearLayout.VERTICAL);
        mainLayout.setBackgroundColor(Color.parseColor("#14191e"));

        // Top Risk & Balance Status Banner
        statusBanner = new TextView(this);
        statusBanner.setTextColor(Color.parseColor("#00cec9"));
        statusBanner.setPadding(16, 12, 16, 8);
        statusBanner.setTextSize(12);
        mainLayout.addView(statusBanner);

        // Clean URL Box Only (No Extra Buttons)
        urlInput = new EditText(this);
        urlInput.setHint("Search Google or type URL (e.g. cooe03.in)...");
        urlInput.setTextColor(Color.WHITE);
        urlInput.setHintTextColor(Color.GRAY);
        urlInput.setSingleLine(true);
        urlInput.setPadding(20, 16, 20, 16);
        urlInput.setImeOptions(EditorInfo.IME_ACTION_GO);
        mainLayout.addView(urlInput);

        // WebView Setup with Persistent Cookies
        CookieManager.getInstance().setAcceptCookie(true);
        webView = new WebView(this);
        WebSettings ws = webView.getSettings();
        ws.setJavaScriptEnabled(true);
        ws.setDomStorageEnabled(true);
        ws.setDatabaseEnabled(true);
        webView.addJavascriptInterface(new Bridge(), "AndroidBridge");

        webView.setWebViewClient(new WebViewClient() {
            @Override
            public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
                String u = request.getUrl().toString();
                if (isTradingBlocked() && u.toLowerCase().contains("cooe03")) {
                    Toast.makeText(MainActivity.this, "Cooe03 Locked! Baki sites chala sakte hain.", Toast.LENGTH_SHORT).show();
                    return true;
                }
                urlInput.setText(u);
                return false;
            }

            @Override
            public void onPageFinished(WebView view, String url) {
                urlInput.setText(url);
                CookieManager.getInstance().flush();
                if (url.toLowerCase().contains("cooe03")) {
                    injectTrackerScript();
                }
            }
        });
        webView.setWebChromeClient(new WebChromeClient());
        mainLayout.addView(webView, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f));
        root.addView(mainLayout);

        // 12-Hour Complete Lock Screen (30% Trailing SL Hit)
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
                if (q.contains(".") && !q.contains(" ")) {
                    q = "https://" + q;
                } else {
                    q = "https://google.com" + q;
                }
            }
            loadSmartUrl(q);
            return true;
        });

        // Start on Google Home Page
        loadSmartUrl("https://google.com");
        startMonitorLoop();
    }

    private void loadSmartUrl(String url) {
        if (isHardLocked()) return;
        if (isTradingBlocked() && url.toLowerCase().contains("cooe03")) {
            Toast.makeText(this, "2 Loss Lock Active! Cooe03 band hai, Google/YouTube chalayein.", Toast.LENGTH_LONG).show();
            return;
        }
        webView.loadUrl(url);
    }

    private void checkDailyReset() {
        String today = new SimpleDateFormat("yyyyMMdd", Locale.getDefault()).format(new Date());
        String savedDay = prefs.getString("last_day", "");
        if (!today.equals(savedDay)) {
            prefs.edit()
                .putString("last_day", today)
                .putFloat("peak_bal", 0f)
                .putInt("loss_count", 0)
                .apply();
        }
    }

    private boolean isHardLocked() {
        return System.currentTimeMillis() < prefs.getLong("hard_lock_until", 0);
    }

    private boolean isTradingBlocked() {
        return isHardLocked() || System.currentTimeMillis() < prefs.getLong("trade_lock_until", 0);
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
                float slLimit = peak * 0.70f;
                int losses = prefs.getInt("loss_count", 0);

                if (now < hardUntil) {
                    lockOverlay.setVisibility(View.VISIBLE);
                    lockReasonText.setText("🛑 30% TRAILING SL HIT!\n12 HOURS COMPLETE LOCK");
                    lockTimerText.setText(formatTime(hardUntil - now));
                } else {
                    lockOverlay.setVisibility(View.GONE);
                    boolean tBlock = now < tradeUntil;
                    String tText = tBlock ? " | 🔒 Cooe03 Lock: " + formatTime(tradeUntil - now) : "";
                    statusBanner.setText(String.format(Locale.getDefault(),
                        "💰 Bal: ₹%.0f | Peak: ₹%.0f | SL(30%%): ₹%.0f | Loss: %d/2%s",
                        curr, peak, slLimit, losses, tText));
                }
                handler.postDelayed(this, 1000);
            }
        }, 1000);
    }

    private String formatTime(long ms) {
        long sec = ms / 1000;
        return String.format(Locale.getDefault(), "%02d:%02d:%02d", sec / 3600, (sec % 3600) / 60, sec % 60);
    }

    private void injectTrackerScript() {
        String js = "(function(){" +
            "if(window._cooeInjected)return; window._cooeInjected=true;" +
            "function scanBal(){" +
            "  let txt = document.body.innerText || '';" +
            "  let m = txt.match(/(?:Balance|Wallet|₹|INR)\\s*[:\\-]?\\s*([0-9,]+(?:\\.[0-9]+)?)/i);" +
            "  if(m && m){" +
            "    let val = parseFloat(m.replace(/,/g,''));" +
            "    if(val > 0) AndroidBridge.onBalanceUpdate(val);" +
            "  }" +
            "}" +
            "setInterval(scanBal, 2500);" +
            "let curBet = null;" +
            "function parseBet(raw){" +
            "  try{" +
            "    let d = raw.trim().startsWith('{') ? JSON.parse(raw) : Object.fromEntries(new URLSearchParams(raw));" +
            "    let a = +(d.amount||d.money||d.bet_amount||d.total_amount||d.price||0);" +
            "    let sel = String(d.color||d.select||d.selection||d.bet_type||d.type||'').toUpperCase();" +
            "    let c = ['R','RED','1','TRUE','BIG'].includes(sel)?'RED':(['B','BLACK','2','FALSE','SMALL'].includes(sel)?'BLACK':'');" +
            "    if(a>0 && c) curBet = {p:String(d.period||d.issue||''), c:c};" +
            "  }catch(e){}" +
            "}" +
            "function checkRes(data){" +
            "  let list = data?.queryset || data?.data || (Array.isArray(data)?data:[]);" +
            "  if(!list.length || !curBet) return;" +
            "  let rec = curBet.p ? list.find(x=>String(x.period||x.issue||'')===curBet.p) : list;" +
            "  if(!rec) return;" +
            "  let win = rec.is_red_win===true?'RED':(rec.is_black_win===true?'BLACK':'');" +
            "  if(!win) return;" +
