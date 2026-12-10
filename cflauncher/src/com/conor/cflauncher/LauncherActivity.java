package com.conor.cflauncher;

import android.app.Activity;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.drawable.Drawable;
import android.os.Bundle;
import android.util.Base64;
import android.view.View;
import android.view.ViewGroup;
import android.webkit.JavascriptInterface;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.RandomAccessFile;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;

public class LauncherActivity extends Activity {

    private WebView web;
    private UploadServer uploadServer;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        hideSystemUi();
        // Keep the Fire Stick's display output alive so it never sleeps/dims on this screen (which
        // would drop the HDMI signal and let the TV power-save). The TV's OWN screensaver is a
        // separate TV-side setting; the slideshow's continuous motion also helps avoid it.
        getWindow().addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        // Keep the process warm and auto-open CleanFrame on wake.
        try { startService(new Intent(this, WakeService.class)); } catch (Exception e) {}

        // One-shot dev helper: `am start -n .../.LauncherActivity --ez dump_icons true` writes each
        // dock app's Android-rendered icon+banner PNG to getExternalFilesDir()/icons/ so the tile
        // generator can use the real logos. No-op on normal launches.
        try {
            if (getIntent() != null && getIntent().getBooleanExtra("dump_icons", false)) dumpIcons();
        } catch (Exception e) {}

        web = new WebView(this);
        web.setLayoutParams(new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setAllowFileAccess(true);
        // Let the page (served from file:///android_asset) load the user's wallpaper photos from
        // file:///sdcard/Pictures/CleanFrame for the background slideshow.
        try { s.setAllowFileAccessFromFileURLs(true); } catch (Exception e) {}
        try { s.setAllowUniversalAccessFromFileURLs(true); } catch (Exception e) {}
        try { wallpaperDir().mkdirs(); } catch (Exception e) {} // create the drop folder if missing
        // Let WebView cache the decoded wallpaper + assets between opens (big cold-start win).
        // Cache is busted by versionCode below, so an app update still reloads fresh assets.
        s.setCacheMode(WebSettings.LOAD_DEFAULT);
        web.setBackgroundColor(0xFF05070D);
        web.setWebViewClient(new WebViewClient());
        web.addJavascriptInterface(new Bridge(), "Android");
        setContentView(web);
        web.loadUrl("file:///android_asset/index.html?v=" + appVersion());

        // Built-in photo uploader: phones on the same WiFi open http://<stick-ip>:8766 in a browser
        // and add slideshow photos. When the set changes, nudge the page to refresh live.
        try {
            uploadServer = new UploadServer(this, wallpaperDir(), new Runnable() {
                public void run() {
                    if (web != null) web.evaluateJavascript(
                            "window.onPhotosChanged&&window.onPhotosChanged()", null);
                }
            }, new Runnable() {
                public void run() {   // "show now": push the chosen photo's file:// URL to the slideshow
                    if (web == null || uploadServer == null) return;
                    String name = uploadServer.consumeShowNow();
                    if (name == null) return;
                    File pf = new File(wallpaperDir(), name);
                    String url = "file://" + pf.getAbsolutePath() + "?v=" + pf.lastModified(); // cache-bust
                    url = url.replace("\\", "/").replace("'", "%27");
                    web.evaluateJavascript("window.cfShowNow&&window.cfShowNow('" + url + "')", null);
                }
            });
            uploadServer.start();
        } catch (Throwable t) { /* no uploader if the socket can't bind */ }
    }

    private int appVersion() {
        try {
            return getPackageManager().getPackageInfo(getPackageName(), 0).versionCode;
        } catch (Exception e) {
            return 1;
        }
    }

    @Override
    public void onResume() {
        super.onResume();
        hideSystemUi();
        if (web != null) web.loadUrl("javascript:window.onLauncherResume&&window.onLauncherResume()");
    }

    @Override
    public void onBackPressed() {
        // A launcher stays put on Back.
    }

    private void hideSystemUi() {
        getWindow().getDecorView().setSystemUiVisibility(
                View.SYSTEM_UI_FLAG_FULLSCREEN
                        | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                        | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                        | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                        | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
                        | View.SYSTEM_UI_FLAG_LAYOUT_STABLE);
    }

    public class Bridge {

        @JavascriptInterface
        public String getApps() {
            // Serve the last-known dock instantly, then rebuild in the background. The expensive
            // part (querying every package + rendering each banner to PNG) no longer blocks paint.
            String cached = readAppsCache();
            if (cached != null && cached.length() > 2) {
                refreshAppsAsync();
                return cached;
            }
            String fresh = buildAppsJson();
            writeAppsCache(fresh);
            return fresh;
        }

        @JavascriptInterface
        public String getAppsCached() {
            String c = readAppsCache();
            return c != null ? c : "[]";
        }

        private boolean refreshing = false;

        private void refreshAppsAsync() {
            if (refreshing) return;
            refreshing = true;
            new Thread(new Runnable() {
                public void run() {
                    try {
                        String fresh = buildAppsJson();
                        String prev = readAppsCache();
                        if (fresh != null && !fresh.equals(prev)) {
                            writeAppsCache(fresh);
                            runOnUiThread(new Runnable() {
                                public void run() {
                                    if (web != null) web.evaluateJavascript(
                                            "window.onAppsRefresh&&window.onAppsRefresh()", null);
                                }
                            });
                        }
                    } catch (Throwable t) {
                        // a refresh failure just leaves the cached dock in place
                    } finally {
                        refreshing = false;
                    }
                }
            }).start();
        }

        private String buildAppsJson() {
            PackageManager pm = getPackageManager();

            // Resolve every launchable package once (prefer the leanback/TV entry, fall back to phone).
            LinkedHashMap<String, ResolveInfo> resolved = new LinkedHashMap<String, ResolveInfo>();
            String[] cats = {Intent.CATEGORY_LEANBACK_LAUNCHER, Intent.CATEGORY_LAUNCHER};
            for (String cat : cats) {
                Intent it = new Intent(Intent.ACTION_MAIN);
                it.addCategory(cat);
                List<ResolveInfo> ris = pm.queryIntentActivities(it, 0);
                for (ResolveInfo ri : ris) {
                    String pkg = ri.activityInfo.packageName;
                    if (!resolved.containsKey(pkg)) resolved.put(pkg, ri);
                }
            }

            JSONArray arr = new JSONArray();
            for (String[] entry : DOCK) {
                String pkg = entry[0];
                String name = entry[1];
                ResolveInfo ri = resolved.get(pkg);
                if (ri == null) continue; // not installed -> omit
                try {
                    JSONObject o = new JSONObject();
                    o.put("id", pkg);
                    o.put("name", name);
                    String ov = overrideTile(pkg);
                    if (ov != null) {
                        // Custom hand-made banner from assets/tiles/ (see tools/generate_tiles.py).
                        o.put("banner", true);
                        o.put("img", "file:///android_asset/tiles/" + ov);
                    } else {
                        String[] img = loadImg(pm, ri, pkg);
                        o.put("banner", "1".equals(img[0]));
                        o.put("img", img[1]);
                    }
                    arr.put(o);
                } catch (Exception e) { /* skip this tile on JSON error, keep the rest */ }
            }
            return arr.toString();
        }

        @JavascriptInterface
        public void launch(String pkg) {
            try {
                PackageManager pm = getPackageManager();
                Intent i = pm.getLeanbackLaunchIntentForPackage(pkg);
                if (i == null) i = pm.getLaunchIntentForPackage(pkg);
                if (i != null) {
                    i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                    startActivity(i);
                }
            } catch (Exception e) {}
        }

        /** Image files in /sdcard/Pictures/CleanFrame, sorted by name, as file:// URIs.
         *  Showcase rule: if the user has marked any photos "live" (via the uploader page), only those
         *  are returned — a curated wall. If none are marked, all photos are returned (default). */
        @JavascriptInterface
        public String getWallpapers() {
            JSONArray arr = new JSONArray();
            try {
                File dir = wallpaperDir();
                dir.mkdirs();
                java.util.LinkedHashSet<String> live = UploadServer.readLive(dir);
                File[] files = dir.listFiles();
                if (files != null) {
                    java.util.Arrays.sort(files, new java.util.Comparator<File>() {
                        public int compare(File a, File b) {
                            return a.getName().compareToIgnoreCase(b.getName());
                        }
                    });
                    for (File f : files) {
                        if (!f.isFile()) continue;
                        String n = f.getName().toLowerCase();
                        if (n.endsWith(".jpg") || n.endsWith(".jpeg") || n.endsWith(".png")
                                || n.endsWith(".webp") || n.endsWith(".bmp")) {
                            if (!live.isEmpty() && !live.contains(f.getName())) continue; // showcase filter
                            // ?v=<mtime> busts the WebView image cache so an edited/reverted photo
                            // (same path, new content) actually reloads instead of showing the old bytes.
                            arr.put("file://" + f.getAbsolutePath() + "?v=" + f.lastModified());
                        }
                    }
                }
            } catch (Throwable t) { /* return whatever we managed to collect */ }
            return arr.toString();
        }

        /** The address a phone on the same WiFi types into a browser to add photos. "" if unknown. */
        @JavascriptInterface
        public String getUploadUrl() {
            String ip = localIp();
            return ip == null ? "" : ("http://" + ip + ":" + UploadServer.PORT);
        }

        /** Control the active media session from the on-screen player: "playpause" | "next" | "prev". */
        @JavascriptInterface
        public void mediaControl(final String action) {
            runOnUiThread(new Runnable() { public void run() {
                try {
                    android.media.session.MediaSessionManager msm =
                            (android.media.session.MediaSessionManager) getSystemService(Context.MEDIA_SESSION_SERVICE);
                    ComponentName cn = new ComponentName(LauncherActivity.this, MediaNotificationListener.class);
                    java.util.List<android.media.session.MediaController> list = msm.getActiveSessions(cn);
                    android.media.session.MediaController chosen = null;
                    for (android.media.session.MediaController c : list) {   // prefer the playing session
                        android.media.session.PlaybackState ps = c.getPlaybackState();
                        if (ps != null && ps.getState() == android.media.session.PlaybackState.STATE_PLAYING) { chosen = c; break; }
                    }
                    if (chosen == null && !list.isEmpty()) chosen = list.get(0);
                    if (chosen == null) return;
                    android.media.session.MediaController.TransportControls tc = chosen.getTransportControls();
                    if ("next".equals(action)) tc.skipToNext();
                    else if ("prev".equals(action)) tc.skipToPrevious();
                    else {
                        android.media.session.PlaybackState ps = chosen.getPlaybackState();
                        boolean playing = ps != null && ps.getState() == android.media.session.PlaybackState.STATE_PLAYING;
                        if (playing) tc.pause(); else tc.play();
                    }
                } catch (Throwable t) { /* no session / no permission -> ignore */ }
            }});
        }

        @JavascriptInterface
        public void openSettings() {
            try {
                Intent i = new Intent(android.provider.Settings.ACTION_SETTINGS);
                i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                startActivity(i);
            } catch (Exception e) {}
        }

        /**
         * Current media session (whatever app is playing — Spotify, YouTube Music, etc.), for the
         * now-playing mini player. Needs notification-listener access (granted over adb). Returns
         * {} when nothing is playing, {"needsPerm":true} if access isn't granted yet.
         */
        @JavascriptInterface
        public String getNowPlaying() {
            try {
                android.media.session.MediaSessionManager msm =
                        (android.media.session.MediaSessionManager) getSystemService(Context.MEDIA_SESSION_SERVICE);
                ComponentName cn = new ComponentName(LauncherActivity.this, MediaNotificationListener.class);
                java.util.List<android.media.session.MediaController> list = msm.getActiveSessions(cn);

                android.media.session.MediaController chosen = null;
                for (android.media.session.MediaController c : list) {   // prefer an actively playing one
                    android.media.session.PlaybackState ps = c.getPlaybackState();
                    if (ps != null && ps.getState() == android.media.session.PlaybackState.STATE_PLAYING) { chosen = c; break; }
                }
                if (chosen == null) {                                    // else a paused/buffering one
                    for (android.media.session.MediaController c : list) {
                        android.media.session.PlaybackState ps = c.getPlaybackState();
                        if (ps != null && (ps.getState() == android.media.session.PlaybackState.STATE_PAUSED
                                || ps.getState() == android.media.session.PlaybackState.STATE_BUFFERING)) { chosen = c; break; }
                    }
                }
                if (chosen == null) { npLastTitle = null; return "{}"; }

                android.media.MediaMetadata md = chosen.getMetadata();
                android.media.session.PlaybackState ps = chosen.getPlaybackState();
                boolean playing = ps != null && ps.getState() == android.media.session.PlaybackState.STATE_PLAYING;

                String title = "", artist = "";
                if (md != null) {
                    title = nz(md.getString(android.media.MediaMetadata.METADATA_KEY_TITLE));
                    if (title.isEmpty()) title = nz(md.getString(android.media.MediaMetadata.METADATA_KEY_DISPLAY_TITLE));
                    artist = nz(md.getString(android.media.MediaMetadata.METADATA_KEY_ARTIST));
                    if (artist.isEmpty()) artist = nz(md.getString(android.media.MediaMetadata.METADATA_KEY_ALBUM_ARTIST));
                }

                JSONObject o = new JSONObject();
                o.put("has", true);
                o.put("playing", playing);
                o.put("title", title);
                o.put("artist", artist);
                o.put("app", labelFor(chosen.getPackageName()));
                o.put("art", npArtFor(md, title));
                return o.toString();
            } catch (SecurityException se) {
                return "{\"needsPerm\":true}";   // notification access not enabled yet
            } catch (Throwable t) {
                return "{}";
            }
        }
    }

    // --- now-playing helpers (album art is cached to a file; re-written only when the track changes) ---
    private String npLastTitle = null;
    private String npArtUrl = "";

    private static String nz(String s) { return s == null ? "" : s; }

    private String labelFor(String pkg) {
        try {
            PackageManager pm = getPackageManager();
            return pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString();
        } catch (Exception e) { return ""; }
    }

    private String npArtFor(android.media.MediaMetadata md, String title) {
        try {
            if (title != null && title.equals(npLastTitle) && !npArtUrl.isEmpty()) return npArtUrl;
            Bitmap bmp = null;
            if (md != null) {
                bmp = md.getBitmap(android.media.MediaMetadata.METADATA_KEY_ALBUM_ART);
                if (bmp == null) bmp = md.getBitmap(android.media.MediaMetadata.METADATA_KEY_ART);
                if (bmp == null) bmp = md.getBitmap(android.media.MediaMetadata.METADATA_KEY_DISPLAY_ICON);
            }
            npLastTitle = title;
            if (bmp == null) { npArtUrl = ""; return ""; }
            File dir = new File(getFilesDir(), "np");
            dir.mkdirs();
            File f = new File(dir, "art_" + Math.abs(("" + title).hashCode()) + ".png");
            if (!f.exists()) {
                FileOutputStream fos = new FileOutputStream(f);
                bmp.compress(Bitmap.CompressFormat.PNG, 90, fos);
                fos.close();
            }
            npArtUrl = "file://" + f.getAbsolutePath();
            return npArtUrl;
        } catch (Throwable t) { return ""; }
    }

    // Exact dock contents + order. ONLY these packages appear, in this order; everything else
    // (Amazon bloat, the dead "ambient" screensaver tile, Disney+, etc.) is simply not listed.
    // {package, display name}. A package that isn't installed is skipped silently.
    static final String[][] DOCK = {
            {"ar.tvplayer.tv",             "TiviMate"},     // the modded TiviMate build
            {"com.nuvio.tv",               "Nuvio"},
            {"com.arvio.tv.panel",         "Arvio"},
            {"com.nordvpn.android",        "NordVPN"},
            {"com.esaba.downloader",       "Downloader"},
            {"com.celzero.bravedns",       "Rethink"},
            {"com.amazon.firetv.youtube",  "YouTube"},
            {"com.netflix.ninja",          "Netflix"},
            {"com.crunchyroll.crunchyroid","Crunchyroll"},
            {"com.equiptv.xciptvskyglas",  "Sky Glass"},
            {"ib.player",                  "ib iptv"},
            {"com.eggziepanels.vadarapk",  "Vader"},
            {"com.spotify.tv.android",     "Spotify"},      // Fire TV / Android TV Spotify (once installed)
    };

    /** Dev helper: write each dock app's Android-rendered icon+banner PNG to files/icons/. */
    private void dumpIcons() {
        try {
            PackageManager pm = getPackageManager();
            File dir = new File(getFilesDir(), "icons"); // internal: readable via `run-as` on a debuggable build
            dir.mkdirs();
            for (String[] entry : DOCK) {
                String pkg = entry[0];
                try { saveDrawable(pm.getApplicationIcon(pkg), new File(dir, pkg + ".icon.png"), 384); }
                catch (Exception e) {}
                try {
                    Drawable b = pm.getApplicationBanner(pkg);
                    if (b != null) saveDrawable(b, new File(dir, pkg + ".banner.png"), 0);
                } catch (Exception e) {}
            }
        } catch (Exception e) {}
    }

    private void saveDrawable(Drawable d, File f, int sizeOverride) throws Exception {
        if (d == null) return;
        int w = sizeOverride > 0 ? sizeOverride : d.getIntrinsicWidth();
        int h = sizeOverride > 0 ? sizeOverride : d.getIntrinsicHeight();
        if (w <= 0) w = 192;
        if (h <= 0) h = 192;
        Bitmap bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(bmp);
        d.setBounds(0, 0, w, h);
        d.draw(c);
        FileOutputStream fos = new FileOutputStream(f);
        bmp.compress(Bitmap.CompressFormat.PNG, 100, fos);
        fos.close();
        bmp.recycle();
    }

    /** Custom dock banners by package: file in assets/tiles/ (null = use the app's own art). */
    private String overrideTile(String pkg) {
        if ("ar.tvplayer.tv".equals(pkg)) return "tivimate.png";             // TiviMate (SkrMate build)
        if ("com.nuvio.tv".equals(pkg)) return "nuvio.png";                  // Nuvio
        if ("com.arvio.tv.panel".equals(pkg)) return "arvio.png";            // Arvio
        if ("com.nordvpn.android".equals(pkg)) return "nordvpn.png";         // NordVPN
        if ("com.esaba.downloader".equals(pkg)) return "downloader.png";     // Downloader
        if ("com.celzero.bravedns".equals(pkg)) return "rethink.png";        // RethinkDNS
        if ("com.amazon.firetv.youtube".equals(pkg)) return "youtube.png";   // YouTube
        if ("com.netflix.ninja".equals(pkg)) return "netflix.png";           // Netflix
        if ("com.crunchyroll.crunchyroid".equals(pkg)) return "crunchyroll.png"; // Crunchyroll
        if ("com.equiptv.xciptvskyglas".equals(pkg)) return "skyglass.png";  // Sky Glass
        if ("ib.player".equals(pkg)) return "ibiptv.png";                    // ib iptv
        if ("com.eggziepanels.vadarapk".equals(pkg)) return "vader.png";     // Vader
        if ("com.spotify.tv.android".equals(pkg)) return "spotify.png";      // Spotify
        return null;
    }

    /** This device's LAN IPv4 address (prefers a private 192.168/10/172 address), or null. */
    private String localIp() {
        try {
            java.util.Enumeration<java.net.NetworkInterface> ifs = java.net.NetworkInterface.getNetworkInterfaces();
            String fallback = null;
            while (ifs != null && ifs.hasMoreElements()) {
                java.net.NetworkInterface ni = ifs.nextElement();
                if (!ni.isUp() || ni.isLoopback()) continue;
                java.util.Enumeration<java.net.InetAddress> addrs = ni.getInetAddresses();
                while (addrs.hasMoreElements()) {
                    java.net.InetAddress a = addrs.nextElement();
                    if (a.isLoopbackAddress() || a instanceof java.net.Inet6Address) continue;
                    String ip = a.getHostAddress();
                    if (ip == null) continue;
                    if (ip.startsWith("192.168.") || ip.startsWith("10.") || ip.startsWith("172.")) return ip;
                    if (fallback == null) fallback = ip;
                }
            }
            return fallback;
        } catch (Throwable t) { return null; }
    }

    /** Folder the user drops wallpaper photos into (for the background slideshow). */
    private File wallpaperDir() {
        return new File(android.os.Environment.getExternalStorageDirectory(), "Pictures/CleanFrame");
    }

    private File appsCacheFile() {
        return new File(getFilesDir(), "apps.json");
    }

    private String readAppsCache() {
        try {
            File f = appsCacheFile();
            if (!f.exists()) return null;
            RandomAccessFile raf = new RandomAccessFile(f, "r");
            byte[] data = new byte[(int) raf.length()];
            raf.readFully(data);
            raf.close();
            return new String(data, "UTF-8");
        } catch (Exception e) {
            return null;
        }
    }

    private void writeAppsCache(String json) {
        try {
            FileOutputStream fos = new FileOutputStream(appsCacheFile());
            fos.write(json.getBytes("UTF-8"));
            fos.close();
        } catch (Exception e) { /* cache is best-effort */ }
    }

    private String[] loadImg(PackageManager pm, ResolveInfo ri, String pkg) {
        Drawable d = null;
        boolean banner = false;
        try { d = pm.getActivityBanner(new ComponentName(pkg, ri.activityInfo.name)); } catch (Exception e) {}
        if (d == null) { try { d = ri.activityInfo.applicationInfo.loadBanner(pm); } catch (Exception e) {} }
        if (d != null) { banner = true; } else { try { d = ri.loadIcon(pm); } catch (Exception e) {} }
        String uri = "";
        if (d != null) { try { uri = toDataUri(d, banner); } catch (Throwable t) { uri = ""; } }
        return new String[]{ banner ? "1" : "0", uri };
    }

    private String toDataUri(Drawable d, boolean banner) {
        int iw = d.getIntrinsicWidth();
        int ih = d.getIntrinsicHeight();
        if (iw <= 0) iw = banner ? 320 : 108;
        if (ih <= 0) ih = banner ? 180 : 108;
        int maxW = banner ? 320 : 128;
        if (iw > maxW) {
            float r = (float) maxW / iw;
            iw = maxW;
            ih = Math.max(1, Math.round(ih * r));
        }
        Bitmap bmp = Bitmap.createBitmap(iw, ih, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(bmp);
        d.setBounds(0, 0, iw, ih);
        d.draw(c);
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        bmp.compress(Bitmap.CompressFormat.PNG, 100, bos);
        bmp.recycle();
        return "data:image/png;base64," + Base64.encodeToString(bos.toByteArray(), Base64.NO_WRAP);
    }
}
