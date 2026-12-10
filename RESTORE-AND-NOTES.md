# Firestick debloat — what was done & how to undo it

_Device: Fire TV Stick 4K 1st-gen ("mantis" / AFTMM), Fire OS 6.7.1.1 (Android 7.1.2)._
_IP: 192.168.68.100 · done 2026-11-20/21 over network adb. Nothing permanently deleted — all reversible._

## adb connection (to change anything later)
PC already has adb at `C:\Users\conor\AppData\Local\Android\Sdk\platform-tools\adb.exe`.
On the Firestick: Settings → My Fire TV → Developer options → **ADB Debugging ON**. NordVPN **off** on the PC.
```
adb connect 192.168.68.100:5555      # accept the prompt on the TV
adb devices -l                        # should show 192.168.68.100:5555  device
```
All commands below must be prefixed `adb -s 192.168.68.100:5555 ...`.
(The Xiaomi phone that shows as `171e7320` in `adb devices` is NOT this Firestick — never target it.)

## 1. Trackers disabled (8) — reversible
Disabled with `pm disable-user --user 0`. Full list in `backup-2026-11-20/disabled-by-us.txt`:
hybridadidservice (advertising ID), client.metrics.api, metrics.api, tv.fw.metrics,
wirelessmetrics.service, dp.logger, hedwig, aca.
**Re-enable one:** `adb -s 192.168.68.100:5555 shell pm enable <package>`
**Re-enable all:** loop `pm enable` over that file.

## 2. 5 Amazon-locked trackers — NOT removed (can't, no root)
ftvads.deeplinking, device.metrics, client.metrics, device.logmanager, device.crashmanager.
Amazon hard-protects these. They are instead **DNS-blocked** by RethinkDNS (see #4). Nothing to undo.

## 3. FLauncher (clean launcher) — installed, package `me.efesser.flauncher`
Source: official GitLab release 0.18.0 (APK kept in `apk/flauncher-0.18.0.apk`).
Open it from the Fire TV apps list. It is NOT the default Home — Fire OS 6 hard-locks the Home
button to Amazon's launcher (protected package), so no third-party launcher can capture it without
root. Confirmed by test. FLauncher is just a cleaner screen you open.
**Remove:** `adb -s 192.168.68.100:5555 uninstall me.efesser.flauncher` (or Settings → Applications).

## 4. RethinkDNS (ad/tracker blocking) — installed, package `com.celzero.bravedns`
Source: official GitHub release v0.5.8 universal (`apk/rethink-70.apk`, sha256 verified).
Running on "RDNS Default", which blocks ads/trackers at DNS level (verified: amazon-adsystem,
doubleclick, google-analytics, app-measurement, Amazon device-metrics all → 127.0.0.1;
Netflix/Disney+/YouTube still resolve). Neutralises the 5 locked trackers in #2.
- **Must stay running** to keep blocking. It uses the single VPN slot, so it **cannot run at the
  same time as NordVPN** — turning NordVPN on will stop RethinkDNS's blocking until you switch back.
- **Turn blocking off temporarily:** open RethinkDNS → STOP.
- **Add more/your-own blocklists later:** Configure → DNS (can also point it at your NextDNS with a
  DNS-over-HTTPS entry: `https://dns.nextdns.io/<your-config-id>`).
- **Remove:** `adb -s 192.168.68.100:5555 uninstall com.celzero.bravedns` (or Settings → Applications).

## 5. Fire TV menu toggles (do on the TV, not adb)
Settings → Preferences → Privacy Settings → OFF: Device Usage Data, Collect App Usage Data, Interest-based Ads.
Settings → Preferences → Featured Content → OFF: Allow Video Autoplay, Allow Audio Autoplay (kills the autoplay ad banner).

## Full reset
Factory reset (Settings → My Fire TV → Reset to Factory Defaults) restores everything to stock.
When finished tinkering, you may also turn **ADB Debugging OFF** in Developer options.

## Full "before" backup
`backup-2026-11-20/` — all 229 packages, third-party list, enabled/disabled state, original DNS.
