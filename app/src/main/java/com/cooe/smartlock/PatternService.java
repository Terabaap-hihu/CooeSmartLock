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
    private static final String FG_CHANNEL = "cooe_bg_service";
    private static final String ALERT_CHANNEL = "cooe_pat_alert";
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final ExecutorService executor = Executors.newSingleThreadExecutor();
    private String lastAlert = "";
    private boolean isRunning = false;

    @Override
    public void onCreate() {
        super.onCreate();
        createChannels();
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        Intent openIntent = new Intent(this, MainActivity.class);
        PendingIntent pi = PendingIntent.getActivity(this, 0, openIntent, PendingIntent.FLAG_IMMUTABLE);

        Notification fgNotif = new NotificationCompat.Builder(this, FG_CHANNEL)
                .setContentTitle("Cooe Smart-Lock Active")
                .setContentText("Background 8-sec pattern scanner running...")
                .setSmallIcon(android.R.drawable.ic_dialog_info)
                .setPriority(NotificationCompat.PRIORITY_LOW)
                .setContentIntent(pi)
                .build();

        startForeground(1001, fgNotif);

        if (!isRunning) {
            isRunning = true;
            startLoop();
        }
        return START_STICKY;
    }

    private void startLoop() {
        handler.post(new Runnable() {
            @Override
            public void run() {
                executor.execute(() -> {
                    SharedPreferences prefs = getSharedPreferences("CooeSmartPrefs", Context.MODE_PRIVATE);
                    if (!prefs.getBoolean("notif_enabled", true)) return;

                    RiskTracker.ScanResult res = RiskTracker.fetchAndScan(PatternService.this);
                    if (res != null && !res.matchAlert.isEmpty()) {
                        if (!res.matchAlert.equals(lastAlert)) {
                            lastAlert = res.matchAlert;
                            sendHighAlert(res.matchAlert);
                        }
                    } else {
                        lastAlert = "";
                    }
                });
                handler.postDelayed(this, 8000);
            }
        });
    }

    private void sendHighAlert(String msg) {
        Intent i = new Intent(this, MainActivity.class);
        PendingIntent pi = PendingIntent.getActivity(this, 2, i, PendingIntent.FLAG_IMMUTABLE);

        Notification n = new NotificationCompat.Builder(this, ALERT_CHANNEL)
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

    private void createChannels() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
            if (nm != null) {
                NotificationChannel fg = new NotificationChannel(FG_CHANNEL, "Background Scanner", NotificationManager.IMPORTANCE_LOW);
                nm.createNotificationChannel(fg);

                NotificationChannel al = new NotificationChannel(ALERT_CHANNEL, "Pattern Alerts", NotificationManager.IMPORTANCE_HIGH);
                al.enableVibration(true);
                nm.createNotificationChannel(al);
            }
        }
    }

    @Override
    public void onDestroy() {
        isRunning = false;
        handler.removeCallbacksAndMessages(null);
        executor.shutdownNow();
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }
}
