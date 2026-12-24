package com.quakesense.ai;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.hardware.Sensor;
import android.hardware.SensorEvent;
import android.hardware.SensorEventListener;
import android.hardware.SensorManager;
import android.media.AudioManager;
import android.media.ToneGenerator;
import android.os.Build;
import android.os.IBinder;
import android.os.PowerManager;
import android.os.VibrationEffect;
import android.os.Vibrator;
import java.util.ArrayList;
import java.util.List;

public class SeismicMonitorService extends Service implements SensorEventListener {
    public static final String ACTION_START = "com.quakesense.ai.START_MONITOR";
    public static final String ACTION_STOP = "com.quakesense.ai.STOP_MONITOR";
    public static final String ACTION_STOP_ALARM = "com.quakesense.ai.STOP_ALARM";
    public static final String EXTRA_GRAVITY = "gravity";
    public static final String EXTRA_MIN_G = "min_g";
    public static final String EXTRA_ALARM_TRIGGERED = "alarm_triggered";
    public static final String EXTRA_ALARM_MSG = "alarm_msg";

    private static final String CH_MONITOR = "qs_monitor_channel";
    private static final String CH_ALARM = "qs_alarm_channel";
    private static final int NOTIF_MONITOR_ID = 2001;
    private static final int NOTIF_ALARM_ID = 2002;
    public static volatile boolean isRunning = false;

    private SensorManager sensorManager;
    private Sensor accelerometer;
    private PowerManager.WakeLock wakeLock;
    private Vibrator activeVibrator;
    private ToneGenerator activeToneGenerator;

    private final List<double[]> buffer = new ArrayList<>();
    private double gravity = 9.80665;
    private double minG = 0.008;
    private long lastAnalyzeMs = 0L;
    private long lastTriggerMs = 0L;

    @Override
    public void onCreate() {
        super.onCreate();
        createChannels();
        sensorManager = (SensorManager) getSystemService(Context.SENSOR_SERVICE);
        if (sensorManager != null) {
            accelerometer = sensorManager.getDefaultSensor(Sensor.TYPE_ACCELEROMETER);
        }
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        String action = intent != null ? intent.getAction() : ACTION_START;
        if (ACTION_STOP.equals(action)) {
            isRunning = false;
            stopAlarmHardware();
            stopSelf();
            return START_NOT_STICKY;
        }
        if (ACTION_STOP_ALARM.equals(action)) {
            stopAlarmHardware();
            NotificationManager nm = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
            if (nm != null) nm.cancel(NOTIF_ALARM_ID);
            return START_STICKY;
        }

        if (intent != null) {
            gravity = intent.getDoubleExtra(EXTRA_GRAVITY, 9.80665);
            minG = intent.getDoubleExtra(EXTRA_MIN_G, 0.008);
        }

        Notification notif = buildMonitorNotification();
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(NOTIF_MONITOR_ID, notif, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC);
        } else {
            startForeground(NOTIF_MONITOR_ID, notif);
        }

        acquireWakeLock();
        isRunning = true;
        if (sensorManager != null && accelerometer != null) {
            sensorManager.unregisterListener(this);
            sensorManager.registerListener(this, accelerometer, SensorManager.SENSOR_DELAY_GAME);
        }
        return START_STICKY;
    }

    private void acquireWakeLock() {
        try {
            if (wakeLock == null) {
                PowerManager pm = (PowerManager) getSystemService(Context.POWER_SERVICE);
                if (pm != null) {
                    wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "QuakeSenseAI::SeismicLock");
                }
            }
            if (wakeLock != null && !wakeLock.isHeld()) {
                wakeLock.acquire();
            }
        } catch (Exception ignored) {
        }
    }

    @Override
    public void onDestroy() {
        isRunning = false;
        stopAlarmHardware();
        if (sensorManager != null) {
            sensorManager.unregisterListener(this);
        }
        try {
            if (wakeLock != null && wakeLock.isHeld()) {
                wakeLock.release();
            }
        } catch (Exception ignored) {
        }
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    @Override
    public void onSensorChanged(SensorEvent event) {
        if (event.sensor.getType() != Sensor.TYPE_ACCELEROMETER) return;
        long now = System.currentTimeMillis();
        buffer.add(new double[]{event.values[0], event.values[1], event.values[2]});
        if (buffer.size() > 48) {
            buffer.remove(0);
        }
        if (buffer.size() < 12 || now - lastAnalyzeMs < 200L) return;
        lastAnalyzeMs = now;

        int n = buffer.size();
        int split = Math.min(n - 2, Math.max(4, n / 4));
        double[] mags = new double[n];
        double baseSum = 0.0;
        for (int i = 0; i < n; i++) {
            double[] s = buffer.get(i);
            mags[i] = Math.sqrt(s[0] * s[0] + s[1] * s[1] + s[2] * s[2]);
            if (i < n - split) baseSum += mags[i];
        }
        double baseline = baseSum / (n - split);

        double ltaSum = 0.0, staSum = 0.0, peakG = 0.0;
        for (int i = 0; i < n; i++) {
            double dyn = Math.abs(mags[i] - baseline);
            double g = dyn / 9.80665;
            if (g > peakG) peakG = g;
            if (i < n - split) ltaSum += dyn;
            else staSum += dyn;
        }
        double sta = staSum / split;
        double lta = (ltaSum / (n - split)) + 1e-6;
        double ratio = sta / lta;

        if (ratio >= 2.8 && peakG >= minG && now - lastTriggerMs >= 6000L) {
            // Tilt-shift & oscillation check to reject device handling / single taps
            double firstZ = 0.0, lastZ = 0.0;
            for (int i = 0; i < 4; i++) {
                firstZ += buffer.get(i)[2];
                lastZ += buffer.get(n - 1 - i)[2];
            }
            double tiltShift = Math.abs((lastZ / 4.0) - (firstZ / 4.0)) / 9.80665;
            if (tiltShift > 0.22) {
                lastTriggerMs = now;
                buffer.clear();
                return;
            }
            int zeroCrossings = 0, activeCount = 0;
            double prevSigned = 0.0;
            double floorG = Math.max(0.003, minG * 0.55);
            for (int i = 0; i < n; i++) {
                double sgn = (mags[i] - gravity) / 9.80665;
                if (Math.abs(sgn) >= floorG) activeCount++;
                if (i > 0 && ((sgn > 0 && prevSigned < 0) || (sgn < 0 && prevSigned > 0))) {
                    zeroCrossings++;
                }
                prevSigned = sgn;
            }
            double sustainedRatio = (double) activeCount / n;
            if (zeroCrossings < 3 && sustainedRatio < 0.20) {
                // Wait for more samples before concluding it is a single tap vs. tremor onset
                return;
            }

            lastTriggerMs = now;
            buffer.clear();
            fireLockScreenAlarm(peakG, ratio);
        }
    }

    @Override
    public void onAccuracyChanged(Sensor sensor, int accuracy) {}

    private void fireLockScreenAlarm(double peakG, double staLta) {
        stopAlarmHardware();
        try {
            PowerManager pm = (PowerManager) getSystemService(Context.POWER_SERVICE);
            if (pm != null) {
                @SuppressWarnings("deprecation")
                PowerManager.WakeLock screenLock = pm.newWakeLock(
                        PowerManager.SCREEN_BRIGHT_WAKE_LOCK
                                | PowerManager.ACQUIRE_CAUSES_WAKEUP
                                | PowerManager.ON_AFTER_RELEASE,
                        "QuakeSenseAI::AlarmWake");
                screenLock.acquire(5000L);
            }
        } catch (Exception ignored) {
        }
        try {
            activeVibrator = (Vibrator) getSystemService(Context.VIBRATOR_SERVICE);
            if (activeVibrator != null && activeVibrator.hasVibrator()) {
                long[] pattern = new long[]{0, 400, 150, 400, 150, 600};
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    activeVibrator.vibrate(VibrationEffect.createWaveform(pattern, 0));
                } else {
                    activeVibrator.vibrate(pattern, 0);
                }
            }
        } catch (Exception ignored) {
        }
        try {
            activeToneGenerator = new ToneGenerator(AudioManager.STREAM_ALARM, 95);
            activeToneGenerator.startTone(ToneGenerator.TONE_CDMA_EMERGENCY_RINGBACK, -1);
        } catch (Exception ignored) {
        }

        String msg = String.format(
                "Background AI confirmed earthquake shaking (%.4fg, STA/LTA %.1f). DROP, COVER, and HOLD ON!",
                peakG, staLta);

        Intent fullIntent = new Intent(this, MainActivity.class);
        fullIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        fullIntent.putExtra(EXTRA_ALARM_TRIGGERED, true);
        fullIntent.putExtra(EXTRA_ALARM_MSG, msg);

        PendingIntent pi = PendingIntent.getActivity(
                this, 100, fullIntent,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);

        Notification.Builder nb = (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O)
                ? new Notification.Builder(this, CH_ALARM)
                : new Notification.Builder(this);
        nb.setSmallIcon(android.R.drawable.ic_dialog_alert)
                .setContentTitle("EARTHQUAKE SHAKING DETECTED")
                .setContentText(msg)
                .setCategory(Notification.CATEGORY_ALARM)
                .setPriority(Notification.PRIORITY_MAX)
                .setFullScreenIntent(pi, true)
                .setContentIntent(pi)
                .setAutoCancel(true);

        NotificationManager nm = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
        if (nm != null) {
            nm.notify(NOTIF_ALARM_ID, nb.build());
        }
        try {
            startActivity(fullIntent);
        } catch (Exception ignored) {
        }
    }

    private void stopAlarmHardware() {
        try {
            if (activeVibrator != null) activeVibrator.cancel();
        } catch (Exception ignored) {
        }
        try {
            if (activeToneGenerator != null) {
                activeToneGenerator.stopTone();
                activeToneGenerator.release();
            }
        } catch (Exception ignored) {
        } finally {
            activeToneGenerator = null;
        }
    }

    private Notification buildMonitorNotification() {
        Intent openIntent = new Intent(this, MainActivity.class);
        PendingIntent pi = PendingIntent.getActivity(
                this, 10, openIntent,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);

        Notification.Builder nb = (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O)
                ? new Notification.Builder(this, CH_MONITOR)
                : new Notification.Builder(this);
        return nb.setSmallIcon(android.R.drawable.ic_menu_compass)
                .setContentTitle("QuakeSense AI Shake Monitor Active")
                .setContentText("Monitoring accelerometer in background (even when screen is locked)")
                .setOngoing(true)
                .setContentIntent(pi)
                .build();
    }

    private void createChannels() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            NotificationManager nm = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
            if (nm == null) return;
            NotificationChannel mon = new NotificationChannel(
                    CH_MONITOR, "Seismic Monitor", NotificationManager.IMPORTANCE_LOW);
            nm.createNotificationChannel(mon);

            NotificationChannel alarm = new NotificationChannel(
                    CH_ALARM, "Earthquake Alarms", NotificationManager.IMPORTANCE_HIGH);
            alarm.setBypassDnd(true);
            alarm.setLockscreenVisibility(Notification.VISIBILITY_PUBLIC);
            nm.createNotificationChannel(alarm);
        }
    }
}
