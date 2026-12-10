package com.conor.cflauncher;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/**
 * On cold boot: start the wake-watcher service and open CleanFrame once, so the stick comes up
 * on CleanFrame (landing on top of Amazon's launcher) and then auto-opens on every later wake.
 */
public class BootReceiver extends BroadcastReceiver {

    @Override
    public void onReceive(Context c, Intent i) {
        String a = i.getAction();
        if (Intent.ACTION_BOOT_COMPLETED.equals(a)
                || "android.intent.action.LOCKED_BOOT_COMPLETED".equals(a)) {
            try { c.startService(new Intent(c, WakeService.class)); } catch (Exception e) {}
            try {
                Intent l = new Intent(c, LauncherActivity.class);
                l.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                c.startActivity(l);
            } catch (Exception e) {}
        }
    }
}
