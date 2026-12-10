package com.conor.cflauncher;

import android.service.notification.NotificationListenerService;

/**
 * Intentionally does nothing on its own. Its only purpose is to be an *enabled* notification
 * listener: MediaSessionManager.getActiveSessions() requires the caller to pass the ComponentName
 * of an enabled NotificationListenerService (or hold the system-only MEDIA_CONTENT_CONTROL perm).
 * Enabling this over adb grants the launcher read access to the active media session so the
 * now-playing mini player can show what's playing.
 *
 * Enable:  settings put secure enabled_notification_listeners \
 *            com.conor.cflauncher/com.conor.cflauncher.MediaNotificationListener
 *          settings put secure notification_listener_access_granted 1   (if present on this Fire OS)
 */
public class MediaNotificationListener extends NotificationListenerService {
    // no-op
}
