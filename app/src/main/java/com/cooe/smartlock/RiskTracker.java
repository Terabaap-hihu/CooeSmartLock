package com.cooe.smartlock;

import android.app.Activity;
import android.content.Context;
import android.content.SharedPreferences;
import android.webkit.JavascriptInterface;
import android.webkit.WebView;
import org.json.JSONArray;
import org.json.JSONObject;
import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.TimeZone;
import java.util.TreeMap;

public class RiskTracker {
    public static final long LOCK_2LOSS_MS = 120L * 60 * 1000;
    public static final long LOCK_30SL_MS = 12L * 60 * 60 * 1000;
    public static final String DUMMY_TOKEN = "Token c2eb0238f9b5bdd99a2e07c39fd4fe0b9ea1936d";
    public static final String DOMAIN = "https://cooe03.in";
    public static final String SHEET_WEBHOOK_URL = "https://script.google.com/macros/s/AKfycbyH0arSknP1e9nSvsTZtr80oAIaL6myuQZE0yib13tz9DhyBTZNA2RBroYpqvieH5Tqzg/exec";

       private static final TreeMap<String, Character> livePeriodMap = new TreeMap<>();
    private static List<Character> cachedSheetPF = new ArrayList<>();
    private static List<Character> cachedSheetTailRB = new ArrayList<>();
    private static char s3LastColor = 0;
    private static int s3CurrRun = 0;
    private static int s3SingleCount = 0;
    private static String activeDayPrefix = "";
    private static long lastSheetSyncMs = 0L;


    public static class StreakBlock {
        public final char pfType; // 'P' ya 'F'
        public final int count;
        public final boolean isRunning;

        public StreakBlock(char pfType, int count, boolean isRunning) {
            this.pfType = pfType;
            this.count = count;
            this.isRunning = isRunning;
        }
    }

    public static class CompressionOutput {
        public final List<Integer> lockedNumbers = new ArrayList<>();
        public final List<StreakBlock> displayBlocks = new ArrayList<>();
    }

    public static class PatternRule {
        public final int[] seq;
        public final int[] leftAllow;
        public final int target;
        public final String record;

        public PatternRule(int[] seq, int[] leftAllow, int target, String record) {
            this.seq = seq;
            this.leftAllow = leftAllow;
            this.target = target;
            this.record = record;
        }

        public String getPatternString() {
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < seq.length; i++) {
                if (i > 0) sb.append("-");
                sb.append(seq[i]);
            }
            return sb.toString();
        }
    }

    public static class ScanResult {
        public String dayName;
        public String liveSeries;
        public String matchAlert;
        public int scannedCount;
        public List<StreakBlock> recentBlocks = new ArrayList<>();
    }

    public static Calendar getAdjustedCalendar() {
        Calendar cal = Calendar.getInstance(TimeZone.getTimeZone("Asia/Kolkata"));
        cal.add(Calendar.MINUTE, -330);
        return cal;
    }

    public static String getTodayPeriodPrefix() {
        return new SimpleDateFormat("yyyyMMdd", Locale.ENGLISH).format(getAdjustedCalendar().getTime());
    }

    public static long getToday530AMMillis() {
        Calendar cal = getAdjustedCalendar();
        cal.set(Calendar.HOUR_OF_DAY, 0);
        cal.set(Calendar.MINUTE, 0);
        cal.set(Calendar.SECOND, 0);
        cal.set(Calendar.MILLISECOND, 0);
        cal.add(Calendar.MINUTE, 330);
        return cal.getTimeInMillis();
    }

    public static void checkDailyReset(SharedPreferences prefs) {
        String today = getTodayPeriodPrefix();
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

    public static List<PatternRule> getRulesForDay(int dayOfWeek) {
        List<PatternRule> rules = new ArrayList<>();
        switch (dayOfWeek) {
            case Calendar.SUNDAY:
                rules.add(new PatternRule(new int[]{1, 2, 1, 3}, new int[]{1, 2, 4}, 1, "9/9"));
                rules.add(new PatternRule(new int[]{1, 1, 3, 2}, new int[]{1, 3}, 1, "5/5"));
                rules.add(new PatternRule(new int[]{3, 1, 1, 3}, new int[]{2, 4}, 2, "3/3"));
                break;
            case Calendar.MONDAY:
                rules.add(new PatternRule(new int[]{2, 1, 3, 1}, new int[]{1, 2}, 1, "6/6"));
                rules.add(new PatternRule(new int[]{2, 4, 1, 1}, new int[]{1}, 1, "4/4"));
                rules.add(new PatternRule(new int[]{2, 1, 6}, new int[]{1}, 1, "5/5"));
                rules.add(new PatternRule(new int[]{6, 1, 1}, new int[]{1}, 1, "4/4"));
                rules.add(new PatternRule(new int[]{1, 3, 1, 2}, new int[]{1, 2, 3}, 1, "3/3"));
                break;
            case Calendar.TUESDAY:
                rules.add(new PatternRule(new int[]{4, 1, 2}, new int[]{1, 2}, 1, "4/4"));
                rules.add(new PatternRule(new int[]{1, 1, 4}, new int[]{1, 2}, 1, "4/4"));
                rules.add(new PatternRule(new int[]{2, 3, 1, 1}, new int[]{2, 3}, 1, "3/3"));
                break;
            case Calendar.WEDNESDAY:
                rules.add(new PatternRule(new int[]{5, 1, 1}, new int[]{1, 2}, 1, "4/4"));
                rules.add(new PatternRule(new int[]{1, 1, 2, 2}, new int[]{1, 4}, 1, "4/4"));
                rules.add(new PatternRule(new int[]{3, 1, 2}, new int[]{1}, 1, "4/4"));
                rules.add(new PatternRule(new int[]{1, 3, 1, 2}, new int[]{1, 3, 5, 7}, 1, "4/4"));
                rules.add(new PatternRule(new int[]{1, 3, 3, 1}, new int[]{1, 2, 5}, 1, "3/3"));
                rules.add(new PatternRule(new int[]{2, 2, 3, 1}, null, 1, "3/3"));
                break;
            case Calendar.THURSDAY:
                rules.add(new PatternRule(new int[]{3, 1, 1, 1}, new int[]{1, 2, 3}, 1, "4/4"));
                rules.add(new PatternRule(new int[]{1, 1, 5}, new int[]{1}, 3, "3/3"));
                rules.add(new PatternRule(new int[]{2, 1, 3}, new int[]{1}, 1, "3/3"));
                rules.add(new PatternRule(new int[]{2, 4, 1, 1}, null, 1, "4/4"));
                rules.add(new PatternRule(new int[]{3, 4, 1, 1}, null, 1, "4/4"));
                break;
            case Calendar.FRIDAY:
                rules.add(new PatternRule(new int[]{2, 1, 5}, new int[]{1, 2, 5}, 1, "5/5"));
                rules.add(new PatternRule(new int[]{1, 2, 1, 2}, new int[]{1, 2}, 1, "3/3"));
                rules.add(new PatternRule(new int[]{3, 1, 1, 2}, new int[]{1, 3}, 1, "3/3"));
                rules.add(new PatternRule(new int[]{1, 1, 2, 2}, null, 1, "5/5"));
                break;
            case Calendar.SATURDAY:
                rules.add(new PatternRule(new int[]{3, 3, 2, 1}, new int[]{1, 2}, 1, "4/4"));
                rules.add(new PatternRule(new int[]{1, 3, 3, 1}, null, 1, "3/3"));
                rules.add(new PatternRule(new int[]{1, 1, 3, 3}, new int[]{1, 2}, 1, "3/3"));
                break;
        }
        return rules;
    }

    // Sheet3 (updateSheet3Fast) ke 100% exact logic par aadharit compression
    public static CompressionOutput compressRBExact(List<Character> rbList) {
        CompressionOutput out = new CompressionOutput();
        if (rbList == null || rbList.size() < 3) return out;

        boolean isStarted = false;
        char initColor = 0;
        char lastColor = 0;
        int currRun = 0;
        int singleCount = 0;

        List<Character> pfList = new ArrayList<>();

        for (char ch : rbList) {
            if (ch != 'R' && ch != 'B') continue;

            if (!isStarted) {
                if (initColor == 0) {
                    initColor = ch;
                } else if (ch != initColor) {
                    isStarted = true;
                    lastColor = ch;
                    currRun = 1;
                }
                continue;
            }

            if (ch == lastColor) {
                currRun++;
            } else {
                if (currRun == 1) {
                    singleCount++;
                } else {
                    char res = 'F';
                    if (singleCount <= 1) {
                        res = (currRun % 2 == 0) ? 'P' : 'F';
                    } else {
                        res = (singleCount % 2 == 0 && currRun % 2 == 0) ? 'P' : 'F';
                    }
                    pfList.add(res);
                    singleCount = 0;
                }
                lastColor = ch;
                currRun = 1;
            }
        }

        if (pfList.isEmpty()) return out;

        char pfType = pfList.get(0);
        int pfRun = 1;

        for (int i = 1; i < pfList.size(); i++) {
            char curPF = pfList.get(i);
            if (curPF == pfType) {
                pfRun++;
            } else {
                out.lockedNumbers.add(pfRun);
                out.displayBlocks.add(new StreakBlock(pfType, pfRun, false));
                pfType = curPF;
                pfRun = 1;
            }
        }

        // Aakhiri chal rahi (Running) string ko alag se display ke liye add karein
        out.displayBlocks.add(new StreakBlock(pfType, pfRun, true));
        return out;
    }
    private static synchronized void ensureDayState(String todayPrefix) {
        if (!todayPrefix.equals(activeDayPrefix)) {
            activeDayPrefix = todayPrefix;
            livePeriodMap.clear();
            cachedSheetPF = new ArrayList<>();
            cachedSheetTailRB = new ArrayList<>();
            s3LastColor = 0;
            s3CurrRun = 0;
            s3SingleCount = 0;
            lastSheetSyncMs = 0L;
        }
    }

    private static void syncSheetHistoryImmediate(final String todayPrefix) {
        long now = System.currentTimeMillis();
        if (now - lastSheetSyncMs < 45000L && !cachedSheetPF.isEmpty()) {
            return;
        }
        HttpURLConnection conn = null;
        try {
            URL url = new URL(SHEET_WEBHOOK_URL);
            conn = (HttpURLConnection) url.openConnection();
            conn.setRequestMethod("POST");
            conn.setRequestProperty("Content-Type", "application/json; charset=UTF-8");
            conn.setInstanceFollowRedirects(true);
            conn.setDoOutput(true);
            conn.setConnectTimeout(6000);
            conn.setReadTimeout(6000);

            String body = "{\"action\":\"FETCH_HISTORY\"}";
            try (OutputStream os = conn.getOutputStream()) {
                os.write(body.getBytes(StandardCharsets.UTF_8));
            }

            if (conn.getResponseCode() == 200) {
                BufferedReader br = new BufferedReader(new InputStreamReader(conn.getInputStream()));
                StringBuilder sb = new StringBuilder();
                String line;
                while ((line = br.readLine()) != null) sb.append(line);
                br.close();

                JSONObject json = new JSONObject(sb.toString());
                JSONArray pfArr = json.optJSONArray("pf");
                JSONArray tailArr = json.optJSONArray("tailRB");
                JSONObject s3Obj = json.optJSONObject("s3");

                if (pfArr != null && pfArr.length() > 0 && todayPrefix.equals(activeDayPrefix)) {
                    List<Character> freshPF = new ArrayList<>();
                    for (int i = 0; i < pfArr.length(); i++) {
                        String s = pfArr.optString(i, "");
                        if (!s.isEmpty()) freshPF.add(s.charAt(0));
                    }
                    List<Character> freshTail = new ArrayList<>();
                    if (tailArr != null) {
                        for (int i = 0; i < tailArr.length(); i++) {
                            String s = tailArr.optString(i, "");
                            if (!s.isEmpty()) freshTail.add(s.charAt(0));
                        }
                    }
                    cachedSheetPF = freshPF;
                    cachedSheetTailRB = freshTail;
                    if (s3Obj != null) {
                        String lc = s3Obj.optString("lastColor", "");
                        s3LastColor = lc.isEmpty() ? 0 : lc.charAt(0);
                        s3CurrRun = s3Obj.optInt("currRun", 0);
                        s3SingleCount = s3Obj.optInt("singleCount", 0);
                    }
                    lastSheetSyncMs = System.currentTimeMillis();
                }
            }
        } catch (Exception ignored) {
        } finally {
            if (conn != null) conn.disconnect();
        }
    }

    private static CompressionOutput buildFromSheetPFAndLive(List<Character> uniqueLiveRB) {
        if (cachedSheetPF.isEmpty()) {
            return compressRBExact(uniqueLiveRB);
        }

        List<Character> fullPF = new ArrayList<>(cachedSheetPF);

        // Sheet1 ke tailRB aur Live API ke beech exact match dhoondhkar aage ke naye R/B nikalein
        if (!cachedSheetTailRB.isEmpty() && uniqueLiveRB != null && !uniqueLiveRB.isEmpty()) {
            int maxK = Math.min(cachedSheetTailRB.size(), uniqueLiveRB.size());
            int matchIdx = -1;
            for (int k = maxK; k >= 6; k--) {
                boolean ok = true;
                for (int i = 0; i < k; i++) {
                    if (!cachedSheetTailRB.get(cachedSheetTailRB.size() - k + i).equals(uniqueLiveRB.get(i))) {
                        ok = false;
                        break;
                    }
                }
                if (ok) {
                    matchIdx = k;
                    break;
                }
            }

            if (matchIdx != -1 && matchIdx < uniqueLiveRB.size()) {
                char lastC = s3LastColor;
                int cRun = s3CurrRun;
                int sCnt = s3SingleCount;

                for (int i = matchIdx; i < uniqueLiveRB.size(); i++) {
                    char ch = uniqueLiveRB.get(i);
                    if (lastC == 0) {
                        lastC = ch;
                        cRun = 1;
                    } else if (ch == lastC) {
                        cRun++;
                    } else {
                        if (cRun == 1) {
                            sCnt++;
                        } else {
                            char res = (sCnt <= 1) ? ((cRun % 2 == 0) ? 'P' : 'F') : ((sCnt % 2 == 0 && cRun % 2 == 0) ? 'P' : 'F');
                            fullPF.add(res);
                            sCnt = 0;
                        }
                        lastC = ch;
                        cRun = 1;
                    }
                }
            }
        }

        // Ab pure P/F list se khud number blocks banayein
        CompressionOutput out = new CompressionOutput();
        if (fullPF.isEmpty()) return out;

        char pfType = fullPF.get(0);
        int pfRun = 1;
        for (int i = 1; i < fullPF.size(); i++) {
            char curPF = fullPF.get(i);
            if (curPF == pfType) {
                pfRun++;
            } else {
                out.lockedNumbers.add(pfRun);
                out.displayBlocks.add(new StreakBlock(pfType, pfRun, false));
                pfType = curPF;
                pfRun = 1;
            }
        }
        out.displayBlocks.add(new StreakBlock(pfType, pfRun, true));
        return out;
    }



    public static synchronized ScanResult fetchAndScan(Context ctx) {
        ScanResult out = new ScanResult();
        Calendar adjCal = getAdjustedCalendar();
        int dayOfWeek = adjCal.get(Calendar.DAY_OF_WEEK);
        out.dayName = new SimpleDateFormat("EEEE", Locale.ENGLISH).format(adjCal.getTime());
        List<PatternRule> rules = getRulesForDay(dayOfWeek);
        out.scannedCount = rules.size();
        out.liveSeries = "Waiting...";
        out.matchAlert = "";

        String todayPrefix = getTodayPeriodPrefix();
        ensureDayState(todayPrefix);
        syncSheetHistoryImmediate(todayPrefix);

        HttpURLConnection conn = null;
        try {
            String fullUrl = DOMAIN + "/luckyhit/records?t=" + System.currentTimeMillis() + "&p=1&p_size=150";
            URL url = new URL(fullUrl);
            conn = (HttpURLConnection) url.openConnection();
            conn.setRequestMethod("GET");
            conn.setRequestProperty("Authorization", DUMMY_TOKEN);
            conn.setRequestProperty("Accept", "application/json, text/plain, */*");
            conn.setRequestProperty("Referer", DOMAIN + "/");
            conn.setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android 13) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0.0.0 Mobile Safari/537.36");
            conn.setConnectTimeout(8000);
            conn.setReadTimeout(8000);

            int code = conn.getResponseCode();
            if (code == 200) {
                BufferedReader br = new BufferedReader(new InputStreamReader(conn.getInputStream()));
                StringBuilder sb = new StringBuilder();
                String line;
                while ((line = br.readLine()) != null) sb.append(line);
                br.close();

                String rawJson = sb.toString().trim();
                JSONArray arr = null;
                if (rawJson.startsWith("[")) {
                    arr = new JSONArray(rawJson);
                } else {
                    JSONObject root = new JSONObject(rawJson);
                    arr = root.optJSONArray("queryset");
                    if (arr == null) arr = root.optJSONArray("data");
                }

                if (arr != null && arr.length() > 0) {
                    long start530 = getToday530AMMillis();

                    for (int i = arr.length() - 1; i >= 0; i--) {
                        JSONObject item = arr.getJSONObject(i);
                        String pStr = item.optString("period", item.optString("issue", "")).trim();
                        if (pStr.length() >= 8) {
                            if (!pStr.startsWith(todayPrefix)) continue;
                        } else {
                            long ts = parseTimestamp(item);
                            if (ts > 0 && ts < start530) continue;
                            if (pStr.isEmpty()) pStr = String.valueOf(ts);
                        }

                        if (item.optBoolean("is_red_win", false)) {
                            livePeriodMap.put(pStr, 'R');
                        } else if (item.optBoolean("is_black_win", false)) {
                            livePeriodMap.put(pStr, 'B');
                        }
                    }

                    List<Character> uniqueLiveRB = new ArrayList<>(livePeriodMap.values());
                    CompressionOutput comp = buildFromSheetPFAndLive(uniqueLiveRB);
                    List<Integer> nums = comp.lockedNumbers;

                    if (!comp.displayBlocks.isEmpty()) {
                        int startBlk = Math.max(0, comp.displayBlocks.size() - 10);
                        out.recentBlocks = new ArrayList<>(comp.displayBlocks.subList(startBlk, comp.displayBlocks.size()));
                    }

                    if (!nums.isEmpty()) {
                        StringBuilder ser = new StringBuilder();
                        int startIdx = Math.max(0, nums.size() - 8);
                        for (int k = startIdx; k < nums.size(); k++) {
                            if (k > startIdx) ser.append("-");
                            ser.append(nums.get(k));
                        }
                        out.liveSeries = ser.toString();

                        if (ctx != null) {
                            resolvePendingAlertInSheet(ctx, todayPrefix, nums);
                        }

                        for (PatternRule rule : rules) {
                            int len = rule.seq.length;
                            if (nums.size() >= len) {
                                boolean match = true;
                                int offset = nums.size() - len;
                                for (int j = 0; j < len; j++) {
                                    if (nums.get(offset + j) != rule.seq[j]) {
                                        match = false;
                                        break;
                                    }
                                }
                                if (match && rule.leftAllow != null && rule.leftAllow.length > 0) {
                                    if (offset - 1 < 0) {
                                        match = false;
                                    } else {
                                        int leftVal = nums.get(offset - 1);
                                        boolean leftOk = false;
                                        for (int allowed : rule.leftAllow) {
                                            if (leftVal == allowed) {
                                                leftOk = true;
                                                break;
                                            }
                                        }
                                        if (!leftOk) match = false;
                                    }
                                }
                                                               if (match) {
                                    out.matchAlert = "🔥 MATCH: " + rule.getPatternString() + " -> Next: [" + rule.target + "] (" + rule.record + ")";
                                    if (ctx != null) {
                                        logNewAlertToSheet(ctx, todayPrefix, nums.size(), out.dayName, rule, out.liveSeries);
                                    }
                                    break;
                                }
                            }
                        }
                    }
                }
            } else {
                out.liveSeries = "API Err: " + code;
            }
        } catch (Exception e) {
            out.liveSeries = "Net Err: " + e.getClass().getSimpleName();
        } finally {
            if (conn != null) conn.disconnect();
        }
        return out;
    }

    private static synchronized void logNewAlertToSheet(Context ctx, String dayPrefix, int seqLen, String dayName, PatternRule rule, String liveSeries) {
try {
            SharedPreferences prefs = ctx.getSharedPreferences("CooeSmartPrefs", Context.MODE_PRIVATE);
            String alertId = dayPrefix + "_" + seqLen + "_" + rule.getPatternString();
            String lastLoggedId = prefs.getString("sheet_last_logged_id", "");
            if (alertId.equals(lastLoggedId)) return;

            SimpleDateFormat sdf = new SimpleDateFormat("dd-MM-yyyy hh:mm:ss a", Locale.ENGLISH);
            sdf.setTimeZone(TimeZone.getTimeZone("Asia/Kolkata"));
            String nowStr = sdf.format(new Date());

            JSONObject payload = new JSONObject();
            payload.put("action", "NEW");
            payload.put("id", alertId);
            payload.put("time", nowStr);
            payload.put("day", dayName);
            payload.put("pattern", rule.getPatternString());
            payload.put("target", rule.target);
            payload.put("series", liveSeries);

            postJsonToSheet(payload.toString());

            prefs.edit()
                    .putString("sheet_last_logged_id", alertId)
                    .putString("sheet_pending_id", alertId)
                    .putString("sheet_pending_day", dayPrefix)
                    .putInt("sheet_pending_idx", seqLen)
                    .putInt("sheet_pending_target", rule.target)
                    .apply();
        } catch (Exception ignored) {}
    }

    private static synchronized void resolvePendingAlertInSheet(Context ctx, String todayPrefix, List<Integer> nums) {
        try {
            SharedPreferences prefs = ctx.getSharedPreferences("CooeSmartPrefs", Context.MODE_PRIVATE);
            String pendingId = prefs.getString("sheet_pending_id", "");
            if (pendingId.isEmpty()) return;

            String pendingDay = prefs.getString("sheet_pending_day", "");
            int targetIdx = prefs.getInt("sheet_pending_idx", -1);
            int expectedTarget = prefs.getInt("sheet_pending_target", -1);

            if (!todayPrefix.equals(pendingDay)) {
                prefs.edit().remove("sheet_pending_id").apply();
                return;
            }

            if (targetIdx >= 0 && nums.size() > targetIdx) {
                int actualNum = nums.get(targetIdx);
                String status = (actualNum == expectedTarget) ? "PASS ✅" : "FAIL ❌";

                JSONObject payload = new JSONObject();
                payload.put("action", "UPDATE");
                payload.put("id", pendingId);
                payload.put("actual", String.valueOf(actualNum));
                payload.put("status", status);

                postJsonToSheet(payload.toString());
                prefs.edit().remove("sheet_pending_id").apply();
            }
        } catch (Exception ignored) {}
    }

    private static void postJsonToSheet(final String jsonBody) {
        new Thread(() -> {
            HttpURLConnection conn = null;
            try {
                URL url = new URL(SHEET_WEBHOOK_URL);
                conn = (HttpURLConnection) url.openConnection();
                conn.setRequestMethod("POST");
                conn.setRequestProperty("Content-Type", "application/json; charset=UTF-8");
                conn.setInstanceFollowRedirects(true);
                conn.setDoOutput(true);
                conn.setConnectTimeout(10000);
                conn.setReadTimeout(10000);

                try (OutputStream os = conn.getOutputStream()) {
                    byte[] input = jsonBody.getBytes(StandardCharsets.UTF_8);
                    os.write(input, 0, input.length);
                }
                conn.getResponseCode();
            } catch (Exception ignored) {
            } finally {
                if (conn != null) conn.disconnect();
            }
        }).start();
    }

    private static long parseTimestamp(JSONObject item) {
        try {
            String[] keys = {"created_at", "create_time", "end_time", "time"};
            for (String k : keys) {
                if (item.has(k)) {
                    Object val = item.get(k);
                    if (val instanceof Number) {
                        long v = ((Number) val).longValue();
                        return v < 100000000000L ? v * 1000L : v;
                    }
                }
            }
        } catch (Exception ignored) {}
        return 0;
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
                checkDailyReset(prefs);
                float peak = prefs.getFloat("peak_bal", 0f);
                SharedPreferences.Editor ed = prefs.edit().putFloat("curr_bal", bal);
                if (bal > peak) {
                    peak = bal;
                    ed.putFloat("peak_bal", peak);
                }
                if (peak > 0 && bal <= peak * 0.70f && !isHardLocked(prefs)) {
                    ed.putLong("hard_lock_until", System.currentTimeMillis() + LOCK_30SL_MS);
                }
                ed.apply();
            });
        }

        @JavascriptInterface
        public void onTradeResult(boolean isWin) {
            act.runOnUiThread(() -> {
                checkDailyReset(prefs);
                if (isWin) {
                    prefs.edit().putInt("loss_count", 0).apply();
                } else {
                    int losses = prefs.getInt("loss_count", 0) + 1;
                    SharedPreferences.Editor ed = prefs.edit().putInt("loss_count", losses);
                    if (losses >= 2) {
                        ed.putLong("trade_lock_until", System.currentTimeMillis() + LOCK_2LOSS_MS);
                        ed.putInt("loss_count", 0);
                        webView.loadUrl("https://google.com");
                    }
                    ed.apply();
                }
            });
        }
    }
}
