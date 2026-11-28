package com.cooe.smartlock;

import android.app.Activity;
import android.content.SharedPreferences;
import android.webkit.JavascriptInterface;
import android.webkit.WebView;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

public class RiskTracker {
    public static final long LOCK_2LOSS_MS = 120L * 60 * 1000;
    public static final long LOCK_30SL_MS = 12L * 60 * 60 * 1000;

    public static void checkDailyReset(SharedPreferences prefs) {
        String today = new SimpleDateFormat("yyyyMMdd", Locale.getDefault()).format(new Date());
        if (!today.equals(prefs.getString("last_day", ""))) {
            prefs.edit().putString("last_day", today).putFloat("peak_bal", 0f).putInt("loss_count", 0).apply();
        }
    }

    public static boolean isHardLocked(SharedPreferences prefs) {
        return System.currentTimeMillis() < prefs.getLong("hard_lock_until", 0);
    }

    public static boolean isTradingBlocked(SharedPreferences prefs) {
        return isHardLocked(prefs) || System.currentTimeMillis() < prefs.getLong("trade_lock_until", 0);
    }

    public static String formatTime(long ms) {
        long sec = ms / 1000;
        return String.format(Locale.getDefault(), "%02d:%02d:%02d", sec / 3600, (sec % 3600) / 60, sec % 60);
    }

    public static String getTrackerJS() {
        return "(function(){" +
            "if(window._cooeInjected)return; window._cooeInjected=true;" +
            "setInterval(function(){" +
            "  let els = document.querySelectorAll('span, div, p, b, strong');" +
            "  for(let el of els){" +
            "    if(el.children.length === 0){" +
            "      let t = (el.innerText || '').trim();" +
            "      let m = t.match(/^₹\\s*([0-9,]+(?:\\.[0-9]+)?)$/);" +
            "      if(m){" +
            "        let val = parseFloat(m[1].replace(/,/g,''));" +
            "        if(!isNaN(val) && val >= 0){ AndroidBridge.onBalanceUpdate(val); break; }" +
            "      }" +
            "    }" +
            "  }" +
            "}, 1500);" +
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
            "  let rec = curBet.p ? list.find(x=>String(x.period||x.issue||'')===curBet.p) : list[0];" +
            "  if(!rec) return;" +
            "  let win = rec.is_red_win===true?'RED':(rec.is_black_win===true?'BLACK':'');" +
            "  if(!win) return;" +
            "  let isWin = (curBet.c === win); curBet = null;" +
            "  AndroidBridge.onTradeResult(isWin);" +
            "}" +
            "const oFetch = window.fetch;" +
            "window.fetch = async function(...args){" +
            "  let u = String(args[0]?.url || args[0] || '');" +
            "  if(args[1]?.body) parseBet(String(args[1].body));" +
            "  const res = await oFetch.apply(this, args);" +
            "  if(u.match(/luckyhit|records/i)) res.clone().json().then(checkRes).catch(()=>{});" +
            "  return res;" +
            "};" +
            "const oOpen = XMLHttpRequest.prototype.open, oSend = XMLHttpRequest.prototype.send;" +
            "XMLHttpRequest.prototype.open = function(m, u) { this._u = String(u || ''); return oOpen.apply(this, arguments); };" +
            "XMLHttpRequest.prototype.send = function(b) {" +
            "  if (b) parseBet(String(b));" +
            "  this.addEventListener('load', () => { if (this._u?.match(/luckyhit|records/i)) try { checkRes(JSON.parse(this.responseText)); } catch (e) {} });" +
            "  return oSend.apply(this, arguments);" +
            "};" +
            "})();";
    }

    public static class Bridge {
        private final Activity act;
        private final SharedPreferences prefs;
        private final WebView webView;

        public Bridge(Activity act, SharedPreferences prefs, WebView webView) {
            this.act = act;
            this.prefs = prefs;
            this.webView = webView;
        }

        @JavascriptInterface
        public void onBalanceUpdate(float bal) {
            act.runOnUiThread(() -> {
                if (isHardLocked(prefs)) return;
                float peak = prefs.getFloat("peak_bal", 0f);
                if (bal > peak) {
                    peak = bal;
                    prefs.edit().putFloat("peak_bal", peak).apply();
                }
                prefs.edit().putFloat("curr_bal", bal).apply();
                if (peak >= 1f && bal <= (peak * 0.70f)) {
                    prefs.edit().putLong("hard_lock_until", System.currentTimeMillis() + LOCK_30SL_MS).apply();
                }
            });
        }

        @JavascriptInterface
        public void onTradeResult(boolean isWin) {
            act.runOnUiThread(() -> {
                int losses = isWin ? 0 : prefs.getInt("loss_count", 0) + 1;
                prefs.edit().putInt("loss_count", losses).apply();
                if (losses >= 2) {
                    prefs.edit().putLong("trade_lock_until", System.currentTimeMillis() + LOCK_2LOSS_MS).putInt("loss_count", 0).apply();
                    webView.loadUrl("https://google.com");
                }
            });
        }
    }
}
