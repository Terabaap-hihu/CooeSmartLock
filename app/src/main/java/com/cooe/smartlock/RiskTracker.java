package com.cooe.smartlock;

import android.app.Activity;
import android.content.SharedPreferences;
import android.webkit.JavascriptInterface;
import android.webkit.WebView;
import org.json.JSONArray;
import org.json.JSONObject;
import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.TimeZone;

public class RiskTracker {
    public static final long LOCK_2LOSS_MS = 120L * 60 * 1000;
    public static final long LOCK_30SL_MS = 12L * 60 * 60 * 1000;

    // आपका डमी अकाउंट टोकन और API URL (30-Sec Live Records)
    public static final String DUMMY_TOKEN = "Token c2eb0238f9b5bdd99a2e07c39fd4fe0b9ea1936d";
    public static final String RECORDS_API = "https://cooe03.in";

    public static class PatternRule {
        public final int[] seq;       // पैटर्न अंक (जैसे {2, 1, 5})
        public final int[] leftAllow; // पहले अंक के ठीक बाएं आने वाले मान्य अंक
        public final int target;      // अगला संभावित अंक
        public final String record;   // पास रिकॉर्ड (जैसे "5/5")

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
        public String matchAlert; // खाली अगर कोई मैच नहीं, वरना अलर्ट टेक्स्ट
        public int scannedCount;
    }

    // 1. सुबह 5:30 AM के हिसाब से दिन और कट-ऑफ टाइम निकालना
    public static Calendar getAdjustedCalendar() {
        Calendar cal = Calendar.getInstance(TimeZone.getTimeZone("Asia/Kolkata"));
        cal.add(Calendar.MINUTE, -330); // 5 घंटे 30 मिनट पीछे ले जाएं
        return cal;
    }

    public static long getToday530AMMillis() {
        Calendar cal = getAdjustedCalendar();
        cal.set(Calendar.HOUR_OF_DAY, 0);
        cal.set(Calendar.MINUTE, 0);
        cal.set(Calendar.SECOND, 0);
        cal.set(Calendar.MILLISECOND, 0);
        cal.add(Calendar.MINUTE, 330); // वापस आज सुबह 5:30 AM पर लाएं
        return cal.getTimeInMillis();
    }

    public static void checkDailyReset(SharedPreferences prefs) {
        String today = new SimpleDateFormat("yyyyMMdd", Locale.getDefault()).format(getAdjustedCalendar().getTime());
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

    // 2. सख्त दिन-वार पैटर्न लिस्ट (Strict Day-Only 28 Patterns)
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
                rules.add(new PatternRule(new int[]{2, 2, 3, 1}, null, 1, "3/3")); // पहले से 4-अंक लॉक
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

    // 3. डबल-कम्प्रेशन इंजन: R/B लिस्ट -> P/F -> फाइनल नंबर सीरीज
    public static List<Integer> compressRBtoNumbers(List<Character> rbList) {
        List<Integer> numbers = new ArrayList<>();
        if (rbList == null || rbList.size() < 3) return numbers;

        // स्टेप A: लगातार एक जैसे रंगों के रन्स (Runs) बनाएं
        class Run { char c; int len; Run(char c, int len) { this.c = c; this.len = len; } }
        List<Run> runs = new ArrayList<>();
        char cur = rbList.get(0);
        int count = 1;
        for (int i = 1; i < rbList.size(); i++) {
            if (rbList.get(i) == cur) {
                count++;
            } else {
                runs.add(new Run(cur, count));
                cur = rbList.get(i);
                count = 1;
            }
        }
        // ध्यान दें: सबसे आखिरी अधूरा रन (count) जानबूझकर नहीं जोड़ा गया क्योंकि रंग अभी बदला नहीं है!

        // स्टेप B: पहला कम्प्रेशन (Single Ignore + Zig-Zag Plus Rule) -> P / F
        List<Character> pfList = new ArrayList<>();
        int chainSum = 0;
        for (int i = 0; i < runs.size(); i++) {
            Run r = runs.get(i);
            if (r.len == 1) {
                boolean prevBig = (i > 0 && runs.get(i - 1).len >= 2);
                boolean nextBig = (i + 1 < runs.size() && runs.get(i + 1).len >= 2);
                if (chainSum == 0 && prevBig && nextBig) {
                    // दो बड़े ग्रुपों के बीच फँसा अकेला R/B -> इग्नोर!
                    continue;
                } else {
                    // ज़िग-ज़ैग चेन -> आपस में जुड़ेगा
                    chainSum += 1;
                }
            } else {
                // बड़ा ग्रुप (>=2) मिला
                int total = chainSum + r.len;
                chainSum = 0;
                pfList.add((total % 2 == 0) ? 'P' : 'F');
            }
        }

        if (pfList.size() < 2) return numbers;

        // स्टेप C: दूसरा कम्प्रेशन (P/F से नंबर सीरीज, आखिरी अधूरा P/F छोड़कर)
        char curPF = pfList.get(0);
        int pfCount = 1;
        for (int i = 1; i < pfList.size(); i++) {
            if (pfList.get(i) == curPF) {
                pfCount++;
            } else {
                numbers.add(pfCount);
                curPF = pfList.get(i);
                pfCount = 1;
            }
        }
        return numbers;
    }

    // 4. API से डेटा लाकर आज के दिन के पैटर्न स्कैन करना
    public static ScanResult fetchAndScan() {
        ScanResult out = new ScanResult();
        Calendar adjCal = getAdjustedCalendar();
        int dayOfWeek = adjCal.get(Calendar.DAY_OF_WEEK);
        out.dayName = new SimpleDateFormat("EEEE", Locale.ENGLISH).format(adjCal.getTime());
        List<PatternRule> rules = getRulesForDay(dayOfWeek);
        out.scannedCount = rules.size();
        out.liveSeries = "Waiting...";
        out.matchAlert = "";

        try {
            URL url = new URL(RECORDS_API + System.currentTimeMillis());
            HttpURLConnection conn = (HttpURLConnection) url.openConnection();
