package com.conor.cflauncher;

import android.accessibilityservice.AccessibilityService;
import android.content.Intent;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.view.accessibility.AccessibilityEvent;

/**
 * Keeps CleanFrame as the effective home screen on Fire OS 8 / Android 11.
 *
 * On Android 10+ a background service can no longer start an activity (background-activity-start
 * limits), so WakeService's SCREEN_ON relaunch is silently blocked on this OS. Accessibility
 * services, however, ARE exempt from those limits -- so this one watches for Amazon's launcher
 * coming to the foreground (on wake, Home press, or after you back out of an app) and jumps
 * CleanFrame straight back on top.
 *
 * No root. Enabled once over adb:
 *   settings put secure enabled_accessibility_services \
 *       com.conor.cflauncher/com.conor.cflauncher.RelaunchService
 *   settings put secure accessibility_enabled 1
 *
 * To reach the normal Amazon launcher temporarily (e.g. to install an app), turn this off:
 *   settings put secure enabled_accessibility_services ""
 */
public class RelaunchService extends AccessibilityService {

    private static final String AMAZON_HOME = "com.amazon.tv.launcher";
    private final Handler handler = new Handler(Looper.getMainLooper());
    private long lastRelaunch = 0L;

    @Override
    public void onAccessibilityEvent(AccessibilityEvent event) {
        if (event == null) return;
        if (event.getEventType() != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) return;
        CharSequence pkg = event.getPackageName();
        if (pkg == null) return;
        String p = pkg.toString();
        // Only act when Amazon's launcher takes the foreground. A real app (or CleanFrame itself)
        // coming forward is left completely alone.
        if (!p.startsWith(AMAZON_HOME)) return;

        long now = SystemClock.uptimeMillis();
        if (now - lastRelaunch < 1500L) return; // debounce: never thrash in a tight loop
        lastRelaunch = now;

        // A short delay lets the launcher finish resuming so our window lands cleanly on top of it.
        handler.postDelayed(new Runnable() {
            public void run() { relaunch(); }
        }, 120);
    }

    private void relaunch() {
        try {
            Intent i = new Intent(this, LauncherActivity.class);
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK
                    | Intent.FLAG_ACTIVITY_REORDER_TO_FRONT
                    | Intent.FLAG_ACTIVITY_SINGLE_TOP);
            startActivity(i);
        } catch (Exception e) { /* window manager refused; nothing actionable */ }
    }

    @Override
    public void onInterrupt() { }
}
