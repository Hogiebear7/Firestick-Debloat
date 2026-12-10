# CleanFrame launcher for the Firestick (custom-built)

_Built 2026-11-21. A native Android launcher that recreates the CleanFrame look
(Tizen CleanFrame can't run on Fire OS, so this is a faithful rebuild)._

## What it is
- A tiny Android **WebView launcher** APK (`com.conor.cflauncher`, label **"CleanFrame"**).
- Full-screen dark **bridge-at-dusk** wallpaper (the exact CleanFrame `bridge.jpg`), big **Geist**
  clock + date, and a bottom **app dock** of real app banners.
- The dock is an **explicit allow-list** (v15, 2026-12-08): ONLY the packages in the `DOCK` array in
  `LauncherActivity.java` appear, in that exact order. Everything else — Amazon bloat, the dead
  "ambient" screensaver tile (`com.amazon.tv.ftvambient`), Disney+, etc. — simply isn't listed.
  To add/remove/reorder, edit that one array. An app that isn't installed is skipped silently.
  **Order on the karat stick (v15):** TiviMate, Nuvio, Arvio, NordVPN, Downloader, Rethink, YouTube,
  Netflix, Crunchyroll, Sky Glass, ib iptv, Vader. (The display name is the 2nd column of each `DOCK`
  row — e.g. `ar.tvplayer.tv` is shown as **TiviMate**, not its modded "SkrMate" banner.)
- **All 12 tiles are custom** (same house style, each app's REAL logo in the badge) — see the tile
  section below. Vader keeps a drawn "V"; Netflix uses a drawn "N" (its app icon is the full wordmark).
- D-pad: left/right along the dock, **Select** launches, **Up** highlights the gear (opens Fire TV
  Settings). Back does nothing (it's a launcher).

## How you reach it
- **Auto-opens on wake (v5, 2026-11-21):** a sticky foreground `WakeService` listens for
  `SCREEN_ON` and re-opens CleanFrame every time the stick wakes, landing on top of Amazon's
  launcher. Verified: HOME → Amazon launcher, then sleep (keyevent 223) → wake (224) → focused
  activity is back on CleanFrame. A `BootReceiver` does the same after a cold boot.
  - It fires 3× over ~1.2s to win the race against Amazon's launcher resuming first.
  - **Guarded (v6):** on wake it checks (via UsageStats) what was foreground *before* sleep and only
    takes over if that was Amazon's launcher (or CleanFrame itself). If a real app was in front, it's
    left alone — so waking a paused app no longer yanks you to CleanFrame. Verified both ways:
    Amazon launcher → wake → CleanFrame; Downloader → wake → still Downloader.
  - The guard needs the `PACKAGE_USAGE_STATS` appop. It's granted and survives `install -r`, but a
    full **uninstall clears it** — re-grant after any uninstall/reinstall:
    `adb -s 192.168.68.100:5555 shell appops set com.conor.cflauncher android:get_usage_stats allow`
    (if usage data is ever unavailable it safely falls back to always-reopen).
- It's also a registered home activity, but **Fire OS 6 keeps the physical Home button on
  Amazon's launcher** (protected — no third-party launcher can capture it without root; same wall
  as the TV). You can still open **CleanFrame** from Amazon's Apps row any time.
- **Newer Fire OS (Android 10+) — accessibility relauncher (v13, 2026-12-08):** on Fire OS 8 /
  Android 11 (the 2nd-gen 4K "karat" stick, `192.168.68.128`) the wake relaunch above is **blocked**
  by Android's background-activity-start limits, and the exemption can't be granted over adb. So v13
  adds `RelaunchService`, an **AccessibilityService** (those ARE exempt from the limits). It re-opens
  CleanFrame whenever Amazon's launcher comes to the foreground — on **wake, Home press, and app
  exit** — making CleanFrame a near-complete home replacement. Real apps stay open while you use
  them (only the Amazon launcher foregrounding triggers it). Enable once over adb (no root):
  ```
  adb -s <ip>:5555 shell settings put secure enabled_accessibility_services com.conor.cflauncher/com.conor.cflauncher.RelaunchService
  adb -s <ip>:5555 shell settings put secure accessibility_enabled 1
  ```
  **To reach the real Amazon launcher temporarily** (e.g. to install an app):
  `adb -s <ip>:5555 shell settings put secure enabled_accessibility_services ""` (re-enable after).
  Fire OS 6 doesn't need this — the plain wake service works there.
- **Fast:** the `WakeService` keeps the process warm, so a wake *resumes* the existing WebView
  instead of cold-starting it. Cold opens are also faster now — the per-open `clearCache`/`NO_CACHE`
  is gone (cache is busted by `versionCode` instead), and the dock paints instantly from a disk
  cache (`files/apps.json`) while it rebuilds in the background (`getApps` serves cached, then
  `getAppsCached` + `window.onAppsRefresh` swap in the fresh list only if it changed).

## Files (all on this PC)
- Source + build: `C:\Users\conor\Firestick-Debloat\cflauncher\`
  - `AndroidManifest.xml`, `src/.../LauncherActivity.java` (WebView + app-launch bridge)
  - `src/.../WakeService.java` (sticky foreground service: warm process + SCREEN_ON re-open — Fire OS 6)
  - `src/.../RelaunchService.java` (AccessibilityService: home-replacement relaunch — Fire OS 8/A11+)
  - `res/xml/accessibility_config.xml` (accessibility service config)
  - `src/.../BootReceiver.java` (starts the service + opens CleanFrame after a cold boot)
  - `assets/index.html`, `style.css`, `app.js`, `wallpaper.jpg` (CleanFrame bridge), `fonts/Geist-Variable.ttf`
  - `assets/tiles/*.png` — custom dock banners (tivimate, nuvio, arvio, nordvpn, downloader, rethink,
    youtube, netflix, crunchyroll, skyglass, ibiptv, vader)
  - `tools/logos/<pkg>.icon.png` — each app's real logo (dumped from the device; source for the tiles)
  - `tools/generate_tiles.py` — Pillow script that renders the custom banners from those logos
  - `build.sh` — one-shot build (aapt + javac + d8 + zipalign + apksigner)
  - `cf-release.keystore` — **PERSISTENT signing key. Do NOT delete** (losing it means every
    future update needs an uninstall-first, because signatures won't match).
  - `build/cflauncher.apk` — the installed APK (versionCode 17 / 2.3).

## Performance (v8, 2026-11-21)
Device is weak: ARMv7 32-bit, ~122 MB RAM free. A perf pass roughly halved the jank
(gfxinfo, 16 D-pad moves): **janky frames 79% → 44%, median frame 22 ms → 12 ms** (now inside the
60fps budget), Slow-UI-thread 34 → 13. What changed:
- **CSS:** removed all animated `box-shadow` on focus (the #1 jank source); folded the 4 stacked
  full-screen layers (bg+scrim+topglow+vignette) into ONE `#bg` element with layered backgrounds
  (single composited surface); focus is now pure `transform` + a static outline ring; dock promoted
  to one GPU layer (`translate3d` + `will-change`); border-color no longer transitions.
- **JS (app.js):** killed the per-keypress layout thrash — tile centres/dock width are measured once
  at render (and on resize) instead of reading `offsetLeft`/`scrollWidth` every D-pad press; focus
  now re-classes only the 2 changed tiles, not all of them; dock scroll uses `translate3d`.
- Remaining tail hitches (99th ~109 ms) are the ARMv7 WebView ceiling when the wide image dock
  composites during a scroll — diminishing returns past here. A truly native launcher would be the
  only way lower, which Fire OS 6's Home-button lock makes pointless without root anyway.

## Rebuild / change it
```
cd /c/Users/conor/Firestick-Debloat/cflauncher && bash build.sh
adb -s 192.168.68.100:5555 install -r build/cflauncher.apk
adb -s 192.168.68.100:5555 shell am force-stop com.conor.cflauncher
adb -s 192.168.68.100:5555 shell am start -n com.conor.cflauncher/.LauncherActivity
```
- **Change the dock contents/order/names:** edit the single `DOCK` array in `LauncherActivity.java`
  ({package, "Display Name"}, top-to-bottom = left-to-right). That's the whole allow-list.
- **Custom tile art (v15, logo-based):** every dock app has a custom banner in `assets/tiles/`, mapped
  by `overrideTile(pkg)`. Each tile = house-style gradient card + the app's **real logo** in a rounded
  badge + wordmark + sublabel, rendered by `tools/generate_tiles.py`.
  - The real logos live in `tools/logos/<pkg>.icon.png` — pulled straight from each installed app via
    Android's own icon renderer (see the **icon dump helper** below), so they match exactly.
  - To re-skin: edit the `make(...)` calls in `generate_tiles.py` (wordmark / sublabel / accent), then
    `python tools/generate_tiles.py`, then rebuild. A `make()` with no `logo_pkg` falls back to a drawn
    glyph: `play`, `download`, `shield`, `netflixN`, or any single-letter monogram (Vader uses `"V"`,
    Netflix uses `netflixN`). `accent=(r,g,b)` overrides the auto colour sampled from the logo.
  - **Icon dump helper:** `LauncherActivity.dumpIcons()` writes every `DOCK` app's Android-rendered
    icon+banner to `files/icons/`. Trigger it with
    `am start -n com.conor.cflauncher/.LauncherActivity --ez dump_icons true`, then pull with
    `adb exec-out run-as com.conor.cflauncher cat files/icons/<pkg>.icon.png > tools/logos/<pkg>.icon.png`.
    `run-as` needs a **debuggable** build — set `android:debuggable="true"` in the manifest just for the
    dump build, pull, then REMOVE it before the real build (don't ship a debuggable launcher).
  - (Tiles are referenced by `file:///android_asset/tiles/<name>.png`; the dock cache in
    `files/apps.json` holds that path, so after a change relaunch once for the fresh paint.)
- **Background photo slideshow (v17 / 2.3):** the home background is a cross-fading slideshow. Photos
  live in **`/sdcard/Pictures/CleanFrame/`** on the stick (`.jpg/.jpeg/.png/.webp/.bmp`), shown in
  filename order; each holds for `SLIDE_MS` (90 s, one line in `app.js`) then cross-fades (1.4 s, CSS).
  - The user adds their own photos to that folder — no rebuild needed; the launcher picks up changes on
    its next launch/wake (`Bridge.getWallpapers()` lists the folder, `maybeRefreshSlideshow()` restarts
    only when the list actually changed). Ways to get photos in: `adb push <file> /sdcard/Pictures/CleanFrame/`,
    the **Downloader** app, a USB stick + file manager, or "Send files to TV".
  - If the folder is **empty**, the background falls back to the bundled `assets/wallpaper.jpg` (bridge).
  - Needs `READ_EXTERNAL_STORAGE` (granted over adb) + `targetSdk 28` legacy storage on A11, plus the
    WebView file-access settings in `LauncherActivity`. It currently ships seeded with 3 starter gradient
    wallpapers (`01-ocean/02-sunset/03-forest`) so the fade is live out of the box — delete them once the
    user has added their own.
- **"Magic folder" PC → stick photo sync (2026-12-08):** the user drops photos into
  `C:\Users\conor\OneDrive\Desktop\Firestick Photos\` and they mirror to the stick's slideshow folder.
  - `sync-photos.ps1` (in `Firestick-Debloat\`) = one-shot mirror: pushes every local image, deletes
    remote images not present locally; no-ops if the stick is unreachable or the folder is empty
    (never wipes to blank). A `Global\CleanFramePhotoSync` mutex serializes concurrent runs. **Forces
    UTF-8** (`[Console]::OutputEncoding`) so emoji/unicode filenames round-trip — without it, `ls`
    output mangles and stale unicode-named files can't be deleted.
  - `watch-photos.ps1` = background **polling** watcher (every 3s + 2s settle) that runs the sync on
    any change. NB: FileSystemWatcher `-Action` handlers get starved while a background script sleeps,
    so polling is used instead — don't "fix" it back to events.
  - Two scheduled tasks (registered with `Register-ScheduledTask`, per-user, no admin):
    **"CleanFrame Photo Sync"** (every 10 min heartbeat) and **"CleanFrame Photo Watcher"**
    (At-logon → runs the watcher = instant sync). The folder also has `Sync now.bat` (manual push) and
    `_Read me.txt`. Non-image files are ignored by the mirror.
  - To change the folder/stick IP/interval: edit the paths at the top of both `.ps1` files and the
    task's repetition interval. To stop auto-sync: `Unregister-ScheduledTask 'CleanFrame Photo Sync'`
    and `'CleanFrame Photo Watcher'`.
- **Change the base/fallback wallpaper:** replace `assets/wallpaper.jpg`, rebuild.
- WebView caches aggressively — after asset changes, bump `versionCode` in the manifest (the URL is
  already cache-busted with `?v=versionCode`).

### v2.4 (versionCode 18, 2026-12-08) — screensaver, Teko, idle-dim, now-playing, Spotify
- **Fire TV screensaver OFF** (so the slideshow stays on when idle). Not a launcher change — adb:
  `settings put secure screensaver_enabled 0` (+ `screensaver_activate_on_dock 0`,
  `screensaver_activate_on_sleep 0`). Re-enable by setting them back to 1. App is `com.amazon.ftv.screensaver`.
- **Clock + date in Teko Bold:** `assets/fonts/Teko-Variable.woff2` + `@font-face` in style.css;
  `#clock` weight 700, `#date` weight 600 uppercase.
- **Dock auto-minimizes after 10s idle:** `app.js` `DIM_MS=10000`; on timeout `body.dimmed` shrinks +
  lowers the dock (style.css) so the wallpaper shows. Any keydown calls `wake()` → restores + restarts
  the timer.
- **Now-playing mini player** (below the date): `MediaNotificationListener` (empty
  NotificationListenerService) must be **enabled over adb** — use
  `adb shell cmd notification allow_listener com.conor.cflauncher/com.conor.cflauncher.MediaNotificationListener`
  (⚠️ `settings put secure enabled_notification_listeners …` alone does NOT bind the service on
  Fire OS 8 / A11, so the player stays hidden; `cmd notification allow_listener` does. Verify with
  `dumpsys activity services com.conor.cflauncher` → MediaNotificationListener ServiceRecord present).
  This grants the notification access `Bridge.getNowPlaying()` needs for
  `MediaSessionManager.getActiveSessions()`. Shows title/artist/app + album art (cached to `files/np/`)
  of whatever's playing (Spotify, YouTube…); `app.js` polls every 2s, hidden when nothing plays.
  **Controlled by the remote's media keys** (they route to the session automatically — no on-screen
  D-pad controls). Re-grant after uninstall; survives `install -r`.
- **Spotify** in the dock (`com.spotify.tv.android`, last position) with a drawn green tile
  (`generate_tiles.py` glyph `spotify`). The app itself installs from the Amazon Appstore
  (`am start -a android.intent.action.VIEW -d "amzn://apps/android?p=com.spotify.tv.android"`);
  the tile appears once installed (buildAppsJson skips not-installed packages).

## Remove it
`adb -s 192.168.68.100:5555 uninstall com.conor.cflauncher`
(Then Amazon's launcher is your only home again. FLauncher was uninstalled; reinstall from
`apk/flauncher-0.18.0.apk` if ever wanted.)

## Toolchain used (already on this PC)
Android SDK build-tools 35.0.0, platform android-34, Android Studio JBR (JDK 25). No Gradle needed.
