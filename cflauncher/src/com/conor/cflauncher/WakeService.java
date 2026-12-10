package com.conor.cflauncher;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.Service;
import android.app.usage.UsageEvents;
import android.app.usage.UsageStatsManager;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;

/**
 * A tiny sticky foreground service. Two jobs:
 *   1. Stays resident so the launcher process (and its WebView) stay warm -> wake = instant resume.
 *   2. Listens for SCREEN_ON and re-opens CleanFrame when the stick wakes, so you land on
 *      CleanFrame instead of Amazon's launcher. (Home button is still Amazon's -- Fire OS 6
 *      hard-locks it with no root -- but wake is a separate event we CAN catch.)
 *
 * Fire OS 6 == Android 7.1.2 (API 25), which predates the Oreo background-service and the Android 10
 * background-activity-start limits, so starting an activity from here on wake works without root.
 */
public class WakeService extends Service {

    private static final String CH = "cf_wake";
    private final Handler handler = new Handler(Looper.getMainLooper());
    private BroadcastReceiver screenReceiver;

    @Override
    public void onCreate() {
        super.onCreate();
        startForeground(1, buildNote());

        screenReceiver = new BroadcastReceiver() {
            @Override
            public void onReceive(Context c, Intent i) {
                if (Intent.ACTION_SCREEN_ON.equals(i.getAction())) relaunch();
            }
        };
        // SCREEN_ON/OFF can only be registered at runtime from a live process -- never in the manifest.
        registerReceiver(screenReceiver, new IntentFilter(Intent.ACTION_SCREEN_ON));
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        return START_STICKY; // revive us if the system reclaims memory.
    }

    private void relaunch() {
        // Guard: only take over when the thing that was in front before sleep was Amazon's launcher
        // (or CleanFrame itself). If a real app was foreground, leave it alone. Decided ONCE here,
        // before our own relaunches pollute the foreground history.
        if (!shouldReopen()) return;
        // Fire immediately, then twice more to win the race against Amazon's launcher resuming on top.
        launchNow();
        handler.postDelayed(new Runnable() { public void run() { launchNow(); } }, 450);
        handler.postDelayed(new Runnable() { public void run() { launchNow(); } }, 1200);
    }

    /**
     * True if CleanFrame should re-open on this wake. Uses UsageStats to find the last app that was
     * in the foreground. Needs the PACKAGE_USAGE_STATS appop (granted once over adb:
     * `adb shell appops set com.conor.cflauncher android:get_usage_stats allow`). If usage data is
     * unavailable for any reason, we fall back to the old always-reopen behaviour.
     */
    private boolean shouldReopen() {
        try {
            UsageStatsManager usm = (UsageStatsManager) getSystemService(USAGE_STATS_SERVICE);
            if (usm == null) return true;
            long now = System.currentTimeMillis();
            UsageEvents events = usm.queryEvents(now - 60_000L, now);
            if (events == null) return true;
            UsageEvents.Event e = new UsageEvents.Event();
            String lastForeground = null;
            while (events.hasNextEvent()) {
                events.getNextEvent(e);
                if (e.getEventType() == UsageEvents.Event.MOVE_TO_FOREGROUND) {
                    lastForeground = e.getPackageName();
                }
            }
            if (lastForeground == null) return true;                 // no data -> re-open
            if (lastForeground.equals(getPackageName())) return true; // CleanFrame was already front
            if (lastForeground.startsWith("com.amazon.tv.launcher")) return true; // take over Amazon home
            return false; // a real app was foreground -> leave it be
        } catch (Throwable t) {
            return true; // on any error, keep the simple always-reopen behaviour
        }
    }

    private void launchNow() {
        try {
            Intent i = new Intent(this, LauncherActivity.class);
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK
                    | Intent.FLAG_ACTIVITY_REORDER_TO_FRONT
                    | Intent.FLAG_ACTIVITY_SINGLE_TOP);
            startActivity(i);
        } catch (Exception e) { /* nothing actionable if the window manager refuses */ }
    }

    private Notification buildNote() {
        if (Build.VERSION.SDK_INT >= 26) {
            NotificationChannel ch = new NotificationChannel(CH, "CleanFrame", NotificationManager.IMPORTANCE_MIN);
            NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
            if (nm != null) nm.createNotificationChannel(ch);
            return new Notification.Builder(this, CH)
                    .setContentTitle("CleanFrame")
                    .setSmallIcon(android.R.drawable.sym_def_app_icon)
                    .build();
        }
        return new Notification.Builder(this)
                .setContentTitle("CleanFrame")
                .setSmallIcon(android.R.drawable.sym_def_app_icon)
                .setPriority(Notification.PRIORITY_MIN)
                .build();
    }

    @Override
    public void onDestroy() {
        try { if (screenReceiver != null) unregisterReceiver(screenReceiver); } catch (Exception e) {}
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) { return null; }
}
