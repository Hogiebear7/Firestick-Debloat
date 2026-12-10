# Firestick-Debloat / CleanFrame

Tooling and notes for de-bloating Amazon Fire TV sticks and running **CleanFrame**, a self-built
Android WebView launcher (`com.conor.cflauncher`) that replaces the Amazon home screen with a clean
photo-slideshow home, a Teko-font clock, and an app dock.

## What's here

- **[REPLICATE-ON-NEW-STICK.md](REPLICATE-ON-NEW-STICK.md)** — the full runbook: debloat + DNS steps,
  installing CleanFrame on a new stick, the in-app photo uploader, and the LG TV hardening appendix.
- **[CLEANFRAME-LAUNCHER.md](CLEANFRAME-LAUNCHER.md)** — CleanFrame design/build notes.
- **[RESTORE-AND-NOTES.md](RESTORE-AND-NOTES.md)** — restore notes.
- **`cflauncher/`** — the launcher source (non-Gradle: `build.sh` = aapt + javac + d8 + apksigner),
  assets (`index.html`, `app.js`, `style.css`, `upload.html`, tile logos, fonts), and Java in
  `src/com/conor/cflauncher/`.
- **`sync-photos.ps1` / `watch-photos.ps1`** — PC → stick photo "magic folder" sync.

## Build

```sh
cd cflauncher
bash build.sh        # outputs build/cflauncher.apk, signed with cf-release.keystore
```

## Not in this repo

- **`cf-release.keystore`** — the app signing key (kept private/local only; required to build signed
  updates — back it up safely).
- Screenshots, the `apk/` folder, and prior backups — these live in the full-backup zip attached to
  the repo's Release, not in source.
