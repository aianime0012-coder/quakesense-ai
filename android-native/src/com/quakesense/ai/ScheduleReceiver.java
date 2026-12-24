package com.quakesense.ai;

import android.app.AlarmManager;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Build;
import java.util.Calendar;

public class ScheduleReceiver extends BroadcastReceiver {
    public static final String ACTION_SCHEDULE_START = "com.quakesense.ai.SCHEDULE_START";
    public static final String ACTION_SCHEDULE_STOP = "com.quakesense.ai.SCHEDULE_STOP";

    private static final String PREFS = "qs_schedule_prefs";
    private static final String KEY_ENABLED = "enabled";
    private static final String KEY_START_H = "start_h";
    private static final String KEY_START_M = "start_m";
    private static final String KEY_END_H = "end_h";
    private static final String KEY_END_M = "end_m";
    private static final String KEY_GRAVITY = "gravity";
    private static final String KEY_MIN_G = "min_g";

    private static final int REQ_START = 3001;
    private static final int REQ_STOP = 3002;

    @Override
    public void onReceive(Context context, Intent intent) {
        if (context == null || intent == null) return;
        SharedPreferences prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        if (!prefs.getBoolean(KEY_ENABLED, false)) return;

        String action = intent.getAction();
        double gravity = Double.longBitsToDouble(
                prefs.getLong(KEY_GRAVITY, Double.doubleToRawLongBits(9.80665)));
        double minG = Double.longBitsToDouble(
                prefs.getLong(KEY_MIN_G, Double.doubleToRawLongBits(0.008)));

        if (ACTION_SCHEDULE_START.equals(action)) {
            startMonitorService(context, gravity, minG);
            scheduleNextAlarms(context, prefs);
        } else if (ACTION_SCHEDULE_STOP.equals(action)) {
            stopMonitorService(context);
            scheduleNextAlarms(context, prefs);
        } else if (Intent.ACTION_BOOT_COMPLETED.equals(action)) {
            int sh = prefs.getInt(KEY_START_H, 22);
            int sm = prefs.getInt(KEY_START_M, 0);
            int eh = prefs.getInt(KEY_END_H, 7);
            int em = prefs.getInt(KEY_END_M, 0);
            if (isNowWithinWindow(sh, sm, eh, em)) {
                startMonitorService(context, gravity, minG);
            }
            scheduleNextAlarms(context, prefs);
        }
    }

    public static void saveAndSchedule(
            Context context,
            boolean enabled,
            int startHour,
            int startMin,
            int endHour,
            int endMin,
            double gravity,
            double minG) {
        SharedPreferences prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        prefs.edit()
                .putBoolean(KEY_ENABLED, enabled)
                .putInt(KEY_START_H, startHour)
                .putInt(KEY_START_M, startMin)
                .putInt(KEY_END_H, endHour)
                .putInt(KEY_END_M, endMin)
                .putLong(KEY_GRAVITY, Double.doubleToRawLongBits(gravity))
                .putLong(KEY_MIN_G, Double.doubleToRawLongBits(minG))
                .apply();

        cancelAlarms(context);
        if (enabled) {
            scheduleNextAlarms(context, prefs);
        }
    }

    public static boolean isNowWithinWindow(int startHour, int startMin, int endHour, int endMin) {
        Calendar cal = Calendar.getInstance();
        int nowTotal = cal.get(Calendar.HOUR_OF_DAY) * 60 + cal.get(Calendar.MINUTE);
        int startTotal = startHour * 60 + startMin;
        int endTotal = endHour * 60 + endMin;
        if (startTotal == endTotal) return true;
        if (startTotal < endTotal) {
            return nowTotal >= startTotal && nowTotal < endTotal;
        }
        return nowTotal >= startTotal || nowTotal < endTotal;
    }

    private static void startMonitorService(Context context, double gravity, double minG) {
        Intent svc = new Intent(context, SeismicMonitorService.class);
        svc.setAction(SeismicMonitorService.ACTION_START);
        svc.putExtra(SeismicMonitorService.EXTRA_GRAVITY, gravity);
        svc.putExtra(SeismicMonitorService.EXTRA_MIN_G, minG);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            context.startForegroundService(svc);
        } else {
            context.startService(svc);
        }
    }

    private static void stopMonitorService(Context context) {
        Intent svc = new Intent(context, SeismicMonitorService.class);
        svc.setAction(SeismicMonitorService.ACTION_STOP);
        context.startService(svc);
    }

    private static void cancelAlarms(Context context) {
        AlarmManager am = (AlarmManager) context.getSystemService(Context.ALARM_SERVICE);
        if (am == null) return;
        am.cancel(buildPendingIntent(context, ACTION_SCHEDULE_START, REQ_START));
        am.cancel(buildPendingIntent(context, ACTION_SCHEDULE_STOP, REQ_STOP));
    }

    private static void scheduleNextAlarms(Context context, SharedPreferences prefs) {
        AlarmManager am = (AlarmManager) context.getSystemService(Context.ALARM_SERVICE);
        if (am == null) return;
        int sh = prefs.getInt(KEY_START_H, 22);
        int sm = prefs.getInt(KEY_START_M, 0);
        int eh = prefs.getInt(KEY_END_H, 7);
        int em = prefs.getInt(KEY_END_M, 0);

        long nextStart = computeNextTriggerMillis(sh, sm);
        long nextStop = computeNextTriggerMillis(eh, em);

        scheduleAlarm(am, nextStart, buildPendingIntent(context, ACTION_SCHEDULE_START, REQ_START));
        scheduleAlarm(am, nextStop, buildPendingIntent(context, ACTION_SCHEDULE_STOP, REQ_STOP));
    }

    private static void scheduleAlarm(AlarmManager am, long triggerAtMillis, PendingIntent pi) {
        boolean canExact = Build.VERSION.SDK_INT < Build.VERSION_CODES.S || am.canScheduleExactAlarms();
        if (canExact && Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAtMillis, pi);
        } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAtMillis, pi);
        } else {
            am.set(AlarmManager.RTC_WAKEUP, triggerAtMillis, pi);
        }
    }

    private static PendingIntent buildPendingIntent(Context context, String action, int reqCode) {
        Intent i = new Intent(context, ScheduleReceiver.class);
        i.setAction(action);
        return PendingIntent.getBroadcast(
                context, reqCode, i,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
    }

    private static long computeNextTriggerMillis(int hour, int minute) {
        Calendar cal = Calendar.getInstance();
        cal.set(Calendar.HOUR_OF_DAY, hour);
        cal.set(Calendar.MINUTE, minute);
        cal.set(Calendar.SECOND, 0);
        cal.set(Calendar.MILLISECOND, 0);
        if (cal.getTimeInMillis() <= System.currentTimeMillis()) {
            cal.add(Calendar.DAY_OF_YEAR, 1);
        }
        return cal.getTimeInMillis();
    }
}
