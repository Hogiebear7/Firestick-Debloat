# Replicate the CleanFrame setup on a NEW Fire TV stick

A full runbook to rebuild everything on another stick (e.g. the one at my parents' house).
Deep detail lives in `CLEANFRAME-LAUNCHER.md` (launcher) and `RESTORE-AND-NOTES.md` (debloat); this is
the ordered checklist with the exact commands, including everything done on 2026-12-08.

Throughout, replace **`$IP`** with the new stick's address, e.g. `192.168.1.50:5555`.
adb is at `C:\Users\conor\AppData\Local\Android\Sdk\platform-tools\adb.exe`.
This PC/laptop needs: that Android SDK, Android Studio JBR (for the build), Python + Pillow (for tiles).

---

## 0. What "the full works" is
1. Trackers/bloat disabled + ad/tracker DNS blocking (Private DNS — see step 5; RethinkDNS is the older alt).
2. CleanFrame custom launcher (navy slideshow home, Teko Bold clock, app dock with real logos).
3. Home button returns to CleanFrame (accessibility relauncher).
4. Background photo slideshow — **fits the whole photo** (no crop/stretch) over a **blurred copy of itself**
   that fills the bars (photo-frame look); cross-fades every ~90s (+ optional "magic folder" PC→stick sync).
5. **In-app photo uploader** — phones on the same WiFi open `http://<stick-ip>:8766` to add photos,
   crop/rotate them (new **or already on the TV**, with **↩ revert to original**), ⭐ showcase a curated
   subset, and ▶ show any photo now (step 11b).
6. Now-playing mini player with ⏮ / play-pause / ⏭ controls (press Up on the remote to focus them).
7. Amazon screensaver off, **Fire Stick kept awake** (screen never sleeps), animations sped up.

## 1. Turn on adb on the new stick (on-device, with the remote)
Settings → My Fire TV → About → click the build/serial **7×** to unlock Developer options →
back → **Developer options** → turn ON **ADB debugging** and **Apps from Unknown Sources**.
Find its IP: Settings → My Fire TV → About → Network → IP address.

## 2. Connect
```
adb connect $IP
```
(Accept the on-screen "Allow USB debugging?" prompt on the TV. If it ever shows `unauthorized`, re-accept.)

## 3. Backup first (reversibility)
```
adb -s $IP shell pm list packages > backup-packages.txt
adb -s $IP shell pm list packages -d > backup-disabled-before.txt
```

## 4. Debloat trackers (all reversible: `pm enable <pkg>` to undo)
Disable the ad/telemetry packages that CAN be disabled (Fire OS 8 list):
```
for P in com.amazon.ssmsys com.amazon.device.hybridadidservice com.amazon.client.metrics.api \
         com.amazon.device.wirelessmetrics.service com.amazon.dp.logger com.amazon.hedwig com.amazon.aca ; do
  adb -s $IP shell pm disable-user --user 0 $P
done
```
The 4 **protected** ones can't be disabled (ftvads.deeplinking, device.metrics, device.logmanager,
device.crashmanager) → RethinkDNS blocks them at the DNS layer (next step).
(Exact package names vary by Fire OS version — check with `adb -s $IP shell pm list packages | grep -iE "metric|ads|hybrid|logger"`.)

## 5. Ad/tracker DNS blocking — Private DNS (recommended) or RethinkDNS (older)

**Preferred: Private DNS (DoT).** No app, no VPN slot used, survives reboot AND app reinstall, and it does
**not** break the in-app uploader (step 11b). This is what the karat stick uses — **RethinkDNS was
uninstalled there entirely** (Private DNS replaces it and frees the VPN slot for NordVPN).
```
adb -s $IP shell settings put global private_dns_mode hostname
adb -s $IP shell settings put global private_dns_specifier dns.adguard-dns.com
```
Verify: `adb -s $IP shell ping -c1 doubleclick.net` → should resolve to **127.0.0.1** (blocked), while
`ping -c1 netflix.com` resolves normally (streaming/IPTV unaffected). Turn off = `private_dns_mode off`.
Works alongside NordVPN with no conflict (Nord provides the security tunnel; Private DNS the ad-blocking).

**Older alternative: RethinkDNS** (only if you specifically want its firewall):
```
adb -s $IP install apk/rethink-70.apk
adb -s $IP shell monkey -p com.celzero.bravedns 1
```
Then on the TV start the VPN (FLAG_SECURE consent dialog — remote only). **Gotcha:** RethinkDNS's VPN
captures inbound LAN connections, so it **blocks the uploader** unless you exclude CleanFrame
(RethinkDNS → Apps → CleanFrame → Exclude/Bypass). It also hogs the single VPN slot (can't run with NordVPN).
Private DNS avoids both problems — prefer it.

## 6. Build + install CleanFrame
Fastest: install the already-built APK:
```
adb -s $IP install -r cflauncher/build/cflauncher.apk
```
Or rebuild from source (needed if you changed anything): `cd cflauncher && bash build.sh` then install.

> ⚠️ **Back up the signing keystore (`cflauncher/cf-release.keystore`).** Every build is signed with it,
> and Android only lets you update an installed app with an APK signed by the **same** key. If you lose it
> you can't push updates — you'd have to uninstall CleanFrame and reinstall fresh (losing its grants/state).
> Keep an **offline** copy (USB stick / password manager); it is deliberately **excluded** from the GitHub
> source repo and only lives in the local folder and the private backup Release zip.

## 7. ⭐ Grant the 3 services (THE EASY-TO-FORGET STEP)
**These are cleared by every reinstall/update of CleanFrame — re-run them after any `install -r`.**
```
# (a) Home button -> CleanFrame (accessibility relauncher)
adb -s $IP shell settings put secure enabled_accessibility_services com.conor.cflauncher/com.conor.cflauncher.RelaunchService
adb -s $IP shell settings put secure accessibility_enabled 1

# (b) Now-playing player (notification access). NOTE: `settings put ... enabled_notification_listeners`
#     alone does NOT bind on Fire OS 8 — use cmd notification allow_listener:
adb -s $IP shell cmd notification allow_listener com.conor.cflauncher/com.conor.cflauncher.MediaNotificationListener

# (c) Wake guard (reads which app was foreground before sleep)
adb -s $IP shell appops set com.conor.cflauncher android:get_usage_stats allow

# (d) Wallpaper photos: slideshow READS + the in-app uploader WRITES to /sdcard/Pictures/CleanFrame
adb -s $IP shell pm grant com.conor.cflauncher android.permission.READ_EXTERNAL_STORAGE
adb -s $IP shell pm grant com.conor.cflauncher android.permission.WRITE_EXTERNAL_STORAGE
adb -s $IP shell appops set com.conor.cflauncher android:write_external_storage allow
```
Verify: `adb -s $IP shell dumpsys accessibility | grep -i cflauncher` (Bound+Enabled) and press Home →
it should return to CleanFrame. (A ~split-second flash of the Amazon menu first is unavoidable without
root — Home is a protected key; the relauncher snaps back.)

## 8. Keep the screen on (Amazon screensaver + Fire Stick sleep + the TV's own screensaver)
Amazon screensaver OFF (so the slideshow stays on):
```
adb -s $IP shell settings put secure screensaver_enabled 0
adb -s $IP shell settings put secure screensaver_activate_on_dock 0
adb -s $IP shell settings put secure screensaver_activate_on_sleep 0
```
**Fire Stick sleep** is handled *inside the app* — CleanFrame sets `FLAG_KEEP_SCREEN_ON` on its window
(v3.0+), so the stick never dims/sleeps on the home screen (which would drop the HDMI signal). No command
needed. The slideshow also has a slow Ken-Burns drift so the picture is never a static image.

**Burn-in protection inside the app** — two idle stages (v3.2+):
- **Stage 1** (after 10s, `body.dimmed`): the bright white UI — clock, date, music player, app dock and
  gear — fades to ~10% opacity (faint ghost), leaving the drifting slideshow dominant.
- **Stage 2** (after 2 min, `body.deep`): everything fades out **completely** — leaving just the
  slideshow, plus, *only when music is playing*, a faint now-playing player parked in the bottom-left
  corner.
Any remote press restores everything instantly, and that first press only wakes the screen (it won't
launch an app). Timers: `DIM_MS` / `DEEP_MS` in app.js. This lets you keep the TV's own burn-in
screensaver ON as a backstop while rarely triggering it.

**The TV's OWN screensaver is separate** (the stick can't control it). On an LG OLED the ~2-minute
screensaver is under **Settings → All Settings → General → OLED Care → Screen Saver → Off**, and
auto-power-off under **General → Power Saving / Energy Saving → Auto Power Off → Off**. Other TVs have an
equivalent "Screen Saver"/"Energy Saving"/"Auto Standby" toggle to turn off.

## 9. Speed-up tweaks
```
# Snappier UI (0.5 = half-speed animations; use 0 for instant/no animation)
adb -s $IP shell settings put global window_animation_scale 0.5
adb -s $IP shell settings put global transition_animation_scale 0.5
adb -s $IP shell settings put global animator_duration_scale 0.5
# Free RAM: disable Amazon Photos (screensaver source, now unused)
adb -s $IP shell pm disable-user --user 0 com.amazon.bueller.photos
```
(Hardware is mid-tier ~1.7GB RAM, so opening heavy apps still has some load time — this removes the
UI sluggishness, not the hardware ceiling.)

## 10. Dock contents + tiles (if the installed apps differ)
Edit `cflauncher/src/.../LauncherActivity.java` → `DOCK` array (package + display name, in order) and
`overrideTile()`. Custom tiles come from `cflauncher/tools/generate_tiles.py` → `python tools/generate_tiles.py`
→ rebuild. Real app logos are dumped on-device with the `dumpIcons()` helper (see CLEANFRAME-LAUNCHER.md).
Not-installed packages are skipped, so you can pre-list apps (e.g. Spotify `com.spotify.tv.android`) and
they appear once installed from the Amazon Appstore.
**Spotify's logo** can't be dumped the usual way, so its real logo is kept at
`cflauncher/tools/logos/com.spotify.tv.android.icon.png` (supplied image, white bg knocked out) and the
generator composites it like the others. **Now-playing transport controls** (⏮/play-pause/⏭) need no
setup beyond the notification-listener grant in step 7b — press Up on the remote while music plays.

## 11. Photo slideshow + optional "magic folder" PC sync
Drop photos into `/sdcard/Pictures/CleanFrame/` (adb push, Downloader, or "Send files to TV").
For the desktop magic folder: copy `sync-photos.ps1` + `watch-photos.ps1`, **edit the `$Stick` IP and
`$Local` folder** at the top of both, then register the two scheduled tasks (see CLEANFRAME-LAUNCHER.md →
"Magic folder" section). The sync forces UTF-8 so emoji filenames work.

## 11b. ⭐ In-app photo uploader (phones add photos, no PC/app)
Built into CleanFrame (needs the **WRITE_EXTERNAL_STORAGE** grant from step 7d + **INTERNET** in the
manifest, both already in the APK). On launch it runs a tiny web server on **port 8766**. Anyone on the
same WiFi opens `http://<stick-ip>:8766` in a phone browser → pick photos → they appear on the slideshow
instantly; the page also lists current photos with a delete button. Nothing to install on the phone.
The phone page is **`assets/upload.html`** (served by `UploadServer.pageBytes()`), so edit it like any asset.

- **Crop / reframe editor (v3.3+, reworked v3.9):** tap **✏️ Edit** (or Rotate/reframe on a new pick) to
  open a crop editor. It shows the **whole photo** (contain) with a **bright 16:9 crop box** over it and
  everything outside the box **dimmed** — at zoom=1 the entire photo fits inside the box (nothing cropped).
  **Zoom in to fill** the box, drag to move, **⟳ Rotate** turns it 90° (and re-fits — no ballooning). Done
  renders **only the box region** to a 1600×900 JPEG (`paintOutput`). Editing is optional; un-edited photos
  upload as-is. (v3.3–3.8 used a cover-fit frame that opened zoomed-in and hid the rest of the photo, and
  rotating a landscape ballooned it — v3.9 switched to contain + dimmed crop box, the standard cropper UX.)
- **Edit photos already on the TV (v3.8+):** every photo in the "On the TV now" grid has an **✏️ Edit**
  button that opens the same crop editor on the existing photo. Done **overwrites it in place** (same
  filename → its showcase ⭐ state and list position are kept). Server routes: `GET /photo?name=` serves
  the full-res current file into the editor (same-origin, so the canvas isn't tainted); `POST /edit?name=`
  (raw JPEG body) overwrites the file via `editInPlace()` then refreshes the slideshow.
- **Non-destructive edits + revert (v4.0+):** the first time a photo is edited, `editInPlace()` copies the
  true original into a hidden **`.cf-orig/<name>`** backup (same filename; `getWallpapers` skips directories
  so it never shows on the TV). The editor then shows a gold **↩ Revert to original** button for any photo
  that has a backup (`/list` returns an `orig` flag) → `POST /revert?name=` (`revertToOriginal`) copies the
  backup back over the file, keeping the backup for repeat reverts. Deleting a photo also deletes its backup.
  There's also a **⤢ Reset** button in the editor that resets the current framing (zoom/pan/rotate) to the
  whole photo before saving. NOTE: a photo edited **before** v4.0 has no backup — re-add it from the phone.
- **Stale-image cache fix (v4.1+):** overwriting a photo in place keeps the same `file://` path, so the TV's
  WebView showed the OLD cached bytes after an edit/revert. Fix: `getWallpapers()` and the show-now URL now
  append **`?v=<file.lastModified()>`** to each `file://` URL, so changed content gets a new cache key and
  reloads. (Chromium WebView loads `file://…jpg?v=123` fine and ignores the query for the file lookup.)
- **Auto-downscale uploads (v4.2+):** full-res phone photos (3000–4000px) are far bigger than the 1920×1080
  TV. When the WebView minifies them that hard it rasterises the layer in **tiles**, and the tile seams show
  as a faint **grid** over smooth areas (walls, sky, cabinet fronts). Fix: `UploadServer.normalizeImage()`
  caps every upload at **1920px on the long edge** (`MAX_EDGE`) and re-encodes JPEG q90, baking in EXIF
  rotation (via `exifRotation()`), so there's no heavy minification and no seams — and it slashes memory/decode
  load on the stick. Called right after each save in `handleUpload()`. Images already ≤1920 are left untouched
  (better quality; the WebView honours their EXIF). The editor's own output is 1600×900, already safe.
  NOTE: this only fixes **new** uploads; photos added before v4.2 stay oversized until re-added or overwritten
  with a downscaled copy (e.g. pull → PIL `ImageOps.exif_transpose` + resize to 1920 long edge → push back).
  **VERIFIED on-device (karat, 2026-12-10):** the exact photo that showed the worst seams (a cabinet front with
  a smooth pale surface) renders completely clean after the fix — magnified screencap of that surface shows no
  grid; the 25 pre-existing oversized photos were also downscaled + pushed back (folder 53 MB → 13 MB).
- **⭐ Showcase (v3.3+):** tap any photo in the "On the TV now" grid to star it. When **any** photo is
  starred, the TV plays **only** starred photos (the rest stay saved but hidden); star none and it plays
  them all. Stored in a hidden `.cf-live.json` in the photo folder — `UploadServer.readLive()` is shared
  with `LauncherActivity.getWallpapers()`, which applies the filter.
- **▶ Show now (v3.4+):** each grid photo has a Show-now button — puts that exact photo on the TV
  immediately for the normal slide period, then rotation resumes (works even for a non-showcased photo).
  Route `POST /shownow` → `UploadServer.consumeShowNow()` → `web.cfShowNow(url)` in app.js.
- **Photo framing (v3.7+):** the slideshow **fits the whole photo** to the screen (no crop, no stretch)
  over a **blurred, darkened copy of the same photo** that fills the bars — the digital-photo-frame look.
  Each slide is two stacked divs: `.phfg` (sharp, `background-size:contain`) over `.phbg`
  (`cover` + `filter:blur(28px) brightness(.5) scale(1.12)`); `applySlide()` sets the same URL on both.
  An exact-16:9 photo fills the frame so the blur is hidden. To make a photo fill the screen, reframe it
  in the uploader's editor (outputs 16:9). The blur recomputes only on slide change (~90s), cheap on the stick.

- **Finding the address:** CleanFrame shows it on screen, but **hidden by default** — press **Down on the
  remote 3 times quickly** (from the app row) to reveal the `📷 Add photos → <ip>:8766` chip; Up/Left/Right
  or opening an app hides it again. (Hidden so visitors don't see the address.)
- **Pin the IP:** the stick's DHCP address can change on reboot — set a DHCP reservation on the router so
  the address stays put (otherwise the on-screen chip always shows the current one anyway).
- **If a phone can't reach it:** something is capturing inbound LAN traffic — almost always a VPN. Private
  DNS (step 5) is fine; **RethinkDNS/NordVPN block it** unless CleanFrame is excluded from the VPN.
  (adb on 5555 still works through a VPN because adbd is a system daemon, not an app behind the tunnel.)
- Test from the PC: `curl http://<stick-ip>:8766/list` should return a JSON list of filenames.

## 12. Make CleanFrame the default home (optional)
```
adb -s $IP shell cmd package set-home-activity com.conor.cflauncher/.LauncherActivity
```
(Fire OS still reserves Home, so step 7a's accessibility relauncher is what actually makes Home land on
CleanFrame; this just sets the default home record.)

---
### Quick re-grant reminder
After ANY CleanFrame reinstall, the device "forgets" the grants in **step 7** (accessibility, notification
listener, usage stats, read+write storage). If Home stops returning to CleanFrame, the now-playing player
goes blank, or phone uploads stop saving, re-run step 7. (Private DNS from step 5 is NOT cleared by a
reinstall — it's a system setting.)

---

## Appendix A — LG TV (webOS) privacy hardening / debloat

**Separate from the Fire Stick** — this is the TV itself, done entirely through on-TV menus (no adb; the
stick can't drive the TV). Done on an **LG OLED77C54LA (C5, 2025, webOS 25)** on 2026-12-09. No-root; every
step is reversible. This removes ~90% of the "spyware" (ACR content-snooping + ad personalisation + telemetry).

**Rooting is NOT worth it** on a 2025 C5 that's been online — the exploit only works on un-updated factory
firmware, and rooting a TV is brick-risky. Skip it. (To double-check anyway: Settings → Support → About This
TV for the firmware, cross-ref CanI.RootMy.TV.)

### A1. On-TV privacy settings (do these with the remote)
Menu wording varies slightly by webOS year, but on a C5:
1. **ACR / Live Plus OFF** — Settings → All Settings → General → System → Additional Settings → **Live Plus → Off**.
   (This is the big one — it's the automatic content recognition that watches what's on screen.)
2. **Withdraw data consents** — Settings → All Settings → Support → Privacy & Terms → **User Agreements** →
   uncheck **Viewing Information** and **Interest-Based Advertisement** (keep only what's strictly required).
3. **Limit ad tracking / reset ad ID** — in the same Advertisement/Ads section, turn on **Limit Ad Tracking**.
4. **Screen Saver Promotion OFF** and **Home promotions/content recommendations OFF** (Home Settings).

### A2. DNS-level ad/telemetry blocking (AdGuard DNS)
Points the TV at a filtering resolver that refuses LG's ad/telemetry domains. Same AdGuard service the Fire
Stick uses (`94.140.14.14` = AdGuard "Default", ads + trackers).

**Router-level is best but often not possible** — on this house it wasn't:
- The **Virgin Media Fibre Hub** (main router, `192.168.0.x`) **locks DNS** — its DHCP page has no DNS field.
- A **TP-Link Deco M4R** mesh runs its own `192.168.68.x` network (where the TV + sticks live), but the
  **Deco app on budget models hides the custom-DNS field** — so neither router could do it.

So set it **on the TV directly**:
1. Settings → All Settings → General → **Network** → **Wi-Fi Connection** → select your network → **Advanced**.
2. Note the current **IP / Subnet / Gateway / DNS** (e.g. `192.168.68.100 / 255.255.255.0 / 192.168.68.1`).
3. Turn **OFF "Set Automatically."** The IP / Subnet / Gateway fields keep their current values — **leave them**.
4. Change **only the DNS** field to **`94.140.14.14`** → **Connect / Save**.
5. Verify: normal apps (YouTube/Netflix) still load = DNS resolving fine. If the TV won't reconnect, tick
   **"Set Automatically"** back on to undo instantly (fully reversible).

**Caveat:** this gives the TV a **static IP** (step 3 fixes it). If it ever can't get online after a router
reboot, that's an IP clash — re-tick "Set Automatically" to fix. A DHCP reservation on the router avoids it.
LG's DNS field takes **one** address; `94.140.14.14` alone is fine. Don't try to DNS-block LG's time-sync
(`lgtvsdp.com`) or app-store (`lgappstv.com`) hosts or you'll break the clock / Content Store — AdGuard's
default list already leaves those alone.
