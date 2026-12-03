package com.cooe.smartlock;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import androidx.core.app.NotificationCompat;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class PatternService extends Service {
    private static final String CH_BG = "cooe_bg_channel";
    private static final String CH_ALERT = "cooe_alert_channel";
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final ExecutorService executor = Executors.newSingleThreadExecutor();
    private String lastNotifiedAlert = "";

    private final Runnable pollTask = new Runnable() {
        @Override
        public void run() {
            executor.execute(() -> {
                RiskTracker.ScanResult res = RiskTracker.fetchAndScan();
                SharedPreferences prefs = getSharedPreferences("CooeSmartPrefs", Context.MODE_PRIVATE);
                prefs.edit()
                    .putString("pat_day", res.dayName)
                    .putString("pat_series", res.liveSeries)
                    .putString("pat_alert", res.matchAlert)
                    .putInt("pat_count", res.scannedCount)
                    .apply();

                // चेक करें कि यूजर ने नोटिफिकेशन स्विच ON रखा है या नहीं (डिफ़ॉल्ट ON रहेगा)
                boolean isNotifEnabled = prefs.getBoolean("notif_enabled", true);

                if (isNotifEnabled && !res.matchAlert.isEmpty() && !res.matchAlert.equals(lastNotifiedAlert)) {
                    lastNotifiedAlert = res.matchAlert;
                    sendHighAlert(res.matchAlert);
                } else if (res.matchAlert.isEmpty()) {
                    lastNotifiedAlert = "";
                }
            });
            handler.postDelayed(this, 8000); // हर 8 सेकंड में चेक करेगा
        }
    };

    @Override
    public void onCreate() {
        super.onCreate();
        createChannels();
        Intent openIntent = new Intent(this, MainActivity.class);
        PendingIntent pi = PendingIntent.getActivity(this, 0, openIntent, PendingIntent.FLAG_IMMUTABLE);

        Notification bgNotif = new NotificationCompat.Builder(this, CH_BG)
                .setContentTitle("Cooe Smart-Lock Active")
                .setContentText("Background 100% Pattern Scanner chal raha hai...")
                .setSmallIcon(android.R.drawable.ic_dialog_info)
                .setContentIntent(pi)
                .setOngoing(true)
                .build();

        startForeground(101, bgNotif);
        handler.post(pollTask);
    }

    private void sendHighAlert(String msg) {
        Intent openIntent = new Intent(this, MainActivity.class);
        PendingIntent pi = PendingIntent.getActivity(this, 1, openIntent, PendingIntent.FLAG_IMMUTABLE);

        Notification alertNotif = new NotificationCompat.Builder(this, CH_ALERT)
                .setContentTitle("100% PATTERN LOCKED!")
                .setContentText(msg)
                .setStyle(new NotificationCompat.BigTextStyle().bigText(msg))
                .setSmallIcon(android.R.drawable.ic_dialog_alert)
                .setPriority(NotificationCompat.PRIORITY_HIGH)
                .setDefaults(Notification.DEFAULT_ALL)
                .setAutoCancel(true)
                .setContentIntent(pi)
                .build();

        NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        if (nm != null) nm.notify((int) System.currentTimeMillis(), alertNotif);
    }

    private void createChannels() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
            if (nm != null) {
                nm.createNotificationChannel(new NotificationChannel(CH_BG, "Background Scanner", NotificationManager.IMPORTANCE_LOW));
                NotificationChannel high = new NotificationChannel(CH_ALERT, "Pattern Match Alerts", NotificationManager.IMPORTANCE_HIGH);
                high.enableVibration(true);
                nm.createNotificationChannel(high);
            }
        }
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        return START_STICKY;
    }

    @Override
    public void onDestroy() {
        handler.removeCallbacks(pollTask);
        executor.shutdownNow();
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) { return null; }
}
