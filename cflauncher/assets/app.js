(function () {
  'use strict';
  var dock = document.getElementById('dock');
  var clockEl = document.getElementById('clock');
  var dateEl = document.getElementById('date');
  var apps = [];
  var idx = 0;
  var prevIdx = -1;
  var onGear = false;
  var onAddr = false;     // true while the "Add photos" address line is revealed/focused
  var addrAvail = false;  // whether we have an address to reveal at all
  var downCount = 0;      // consecutive quick Down presses (3 reveals the hidden address)
  var lastDownTs = 0;
  var DOWN_GAP = 700;     // max ms between presses to count as "quick"
  var onNp = false;       // true while the now-playing transport controls are focused
  var npIdx = 1;          // 0 = prev, 1 = play/pause, 2 = next
  var npBtns = null;

  // Cached geometry so D-pad navigation never forces a synchronous reflow (the old code read
  // offsetLeft/scrollWidth on every keypress -> layout thrash -> "Slow UI thread" jank).
  var centers = [];
  var dockW = 0;
  var vw = 0;

  function pad(n) { return (n < 10 ? '0' : '') + n; }
  function tickClock() {
    var d = new Date();
    clockEl.textContent = pad(d.getHours()) + ':' + pad(d.getMinutes());
    var days = ['Sunday','Monday','Tuesday','Wednesday','Thursday','Friday','Saturday'];
    var mon = ['January','February','March','April','May','June','July','August','September','October','November','December'];
    dateEl.textContent = days[d.getDay()] + ', ' + d.getDate() + ' ' + mon[d.getMonth()];
  }

  function esc(s) {
    return (s || '').replace(/[&<>"]/g, function (c) {
      return { '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;' }[c];
    });
  }

  function render() {
    dock.innerHTML = '';
    prevIdx = -1;
    apps.forEach(function (a, i) {
      var t = document.createElement('div');
      t.className = 'tile ' + (a.banner && a.img ? 'banner' : 'icon');
      if (a.banner && a.img) {
        t.innerHTML = '<img class="b" src="' + a.img + '" alt="">';
      } else if (a.img) {
        t.innerHTML = '<img class="i" src="' + a.img + '" alt="">' +
                      '<div class="lbl">' + esc(a.name) + '</div>';
      } else {
        t.className += ' noimg';
        t.innerHTML = '<div class="lbl big">' + esc(a.name) + '</div>';
      }
      t.addEventListener('click', function () { setFocus(i); launch(i); });
      dock.appendChild(t);
    });
    measure();
    setFocus(0);
  }

  // One batched layout read, done only when the dock is (re)built or the window resizes.
  function measure() {
    vw = window.innerWidth;
    dockW = dock.scrollWidth;
    centers = [];
    var tiles = dock.children;
    for (var j = 0; j < tiles.length; j++) {
      centers.push(tiles[j].offsetLeft + tiles[j].offsetWidth / 2);
    }
  }

  function setFocus(i) {
    onGear = false;
    hideAddr();
    blurNp();
    var g = document.getElementById('gear'); if (g) g.classList.remove('focused');
    if (!apps.length) return;
    idx = Math.max(0, Math.min(apps.length - 1, i));
    var tiles = dock.children;
    if (prevIdx >= 0 && tiles[prevIdx]) tiles[prevIdx].classList.remove('focused');
    if (tiles[idx]) tiles[idx].classList.add('focused');
    prevIdx = idx;
    centerFocused();
  }

  function centerFocused() {
    if (!centers.length || centers[idx] == null) return;
    var off = centers[idx] - vw / 2;
    if (off < 0) off = 0;
    var maxOff = dockW - vw;
    if (maxOff < 0) maxOff = 0;
    if (off > maxOff) off = maxOff;
    dock.style.transform = 'translate3d(' + (-off) + 'px,0,0)';
  }

  function focusGear() {
    onGear = true;
    hideAddr();
    blurNp();
    var tiles = dock.children;
    if (prevIdx >= 0 && tiles[prevIdx]) tiles[prevIdx].classList.remove('focused');
    var g = document.getElementById('gear'); if (g) g.classList.add('focused');
  }

  // --- Now-playing transport controls (D-pad focusable when music is in the player) ---
  function npVisibleNow() { return npEl && !npEl.classList.contains('np-hidden'); }
  function setNpFocus(i) {
    if (!npBtns) return;
    npIdx = Math.max(0, Math.min(npBtns.length - 1, i));
    for (var j = 0; j < npBtns.length; j++) {
      if (npBtns[j]) npBtns[j].classList.toggle('focused', j === npIdx);
    }
  }
  function focusNp() {
    if (!npVisibleNow() || !npBtns) return;
    onNp = true; onGear = false; hideAddr();
    var tiles = dock.children;
    if (prevIdx >= 0 && tiles[prevIdx]) tiles[prevIdx].classList.remove('focused');
    var g = document.getElementById('gear'); if (g) g.classList.remove('focused');
    setNpFocus(npIdx);
  }
  function blurNp() {
    onNp = false;
    if (npBtns) for (var j = 0; j < npBtns.length; j++) { if (npBtns[j]) npBtns[j].classList.remove('focused'); }
  }
  function triggerNp() {
    if (!npBtns || !npBtns[npIdx]) return;
    var act = npBtns[npIdx].getAttribute('data-act');
    if (window.Android && Android.mediaControl) Android.mediaControl(act);
    setTimeout(pollNowPlaying, 300); // reflect the new play/pause state promptly
  }

  // The "Add photos" address line is hidden until the user presses D-pad Down (so guests don't
  // see the stick's address). Down reveals + focuses it; Up/Left/Right/Enter leaves it.
  function focusAddr() {
    if (!addrAvail) return;
    onAddr = true; onGear = false;
    var tiles = dock.children;
    if (prevIdx >= 0 && tiles[prevIdx]) tiles[prevIdx].classList.remove('focused');
    var g = document.getElementById('gear'); if (g) g.classList.remove('focused');
    var el = document.getElementById('addr'); if (el) el.classList.add('show', 'focused');
  }
  function hideAddr() {
    onAddr = false;
    var el = document.getElementById('addr'); if (el) el.classList.remove('show', 'focused');
  }

  function launch(i) {
    if (apps[i] && window.Android && Android.launch) Android.launch(apps[i].id);
  }

  document.addEventListener('keydown', function (e) {
    var wasDimmed = document.body.classList.contains('dimmed');
    wake(); // any input un-dims the UI and restarts the idle timer
    var k = e.keyCode;
    if (wasDimmed) { e.preventDefault(); return; } // first press only wakes the screen (no launch/move)
    if (k !== 40) downCount = 0; // any non-Down key breaks the triple-press sequence
    // While the address line is revealed, any key except Down returns to the dock (and hides it).
    if (onAddr) {
      if (k === 40) { e.preventDefault(); return; } // already at the bottom
      hideAddr(); setFocus(idx); e.preventDefault(); return;
    }
    if (onNp) { // focused on the music transport controls
      if (k === 37) { setNpFocus(npIdx - 1); }
      else if (k === 39) { setNpFocus(npIdx + 1); }
      else if (k === 13 || k === 23 || k === 66) { triggerNp(); }
      else if (k === 38) { focusGear(); }             // up -> gear
      else if (k === 40) { blurNp(); setFocus(idx); } // down -> back to dock
      e.preventDefault(); return;
    }
    if (k === 39) { // right
      if (onGear) { e.preventDefault(); return; }
      if (idx >= apps.length - 1) { focusGear(); } else { setFocus(idx + 1); }
      e.preventDefault();
    } else if (k === 37) { // left
      if (onGear) { setFocus(apps.length - 1); } else { setFocus(idx - 1); }
      e.preventDefault();
    } else if (k === 13 || k === 23 || k === 66) { // enter / dpad center
      if (onGear) { if (window.Android && Android.openSettings) Android.openSettings(); }
      else { launch(idx); }
      e.preventDefault();
    } else if (k === 38) { // up -> now-playing controls (if music is playing) else gear
      if (npVisibleNow()) focusNp(); else focusGear();
      e.preventDefault();
    } else if (k === 40) { // down
      if (onGear) { if (npVisibleNow()) focusNp(); else setFocus(idx); e.preventDefault(); }
      else if (addrAvail) { e.preventDefault(); } // the 3-press reveal is counted on keyup
      else { setFocus(idx); e.preventDefault(); }
    }
  });

  // The "three quick Downs" reveal is counted on KEYUP, not keydown. Holding (or a firm press of) the
  // D-pad fires many repeat keydowns but only ONE keyup per physical press — so a single press can't
  // trip it; it genuinely takes three distinct presses within DOWN_GAP of each other.
  document.addEventListener('keyup', function (e) {
    if (e.keyCode !== 40) return;
    if (onGear || onAddr || onNp || !addrAvail) return;
    var now = Date.now();
    downCount = (now - lastDownTs <= DOWN_GAP) ? downCount + 1 : 1;
    lastDownTs = now;
    if (downCount >= 3) { downCount = 0; focusAddr(); }
  });

  window.addEventListener('resize', function () { measure(); centerFocused(); });

  window.onLauncherResume = function () { tickClock(); maybeRefreshSlideshow(); pollNowPlaying(); showAddr(); wake(); };

  // Called by the native side right after a phone adds/removes a photo via the built-in uploader.
  window.onPhotosChanged = function () { maybeRefreshSlideshow(); };

  // Fetch the stick's upload address into the (hidden) hint. It stays hidden until the user presses
  // Down (focusAddr); here we only populate the text and record whether an address exists.
  function showAddr() {
    var el = document.getElementById('addr');
    if (!el) return;
    var url = (window.Android && Android.getUploadUrl) ? (Android.getUploadUrl() || '') : '';
    var slot = el.querySelector('.addr-url');
    if (url && slot) { slot.textContent = url.replace(/^https?:\/\//, ''); addrAvail = true; }
    else { addrAvail = false; hideAddr(); }
  }

  // --- Idle dimming (2 stages). (1) after DIM_MS the bright UI fades to a faint ghost; (2) after
  //     DEEP_MS it fades out completely, leaving only the drifting slideshow — plus, if music is
  //     playing, a faint now-playing player parked bottom-left. Any remote press wakes it (keydown). ---
  var DIM_MS = 10000;       // stage 1: faint ghost
  var DEEP_MS = 120000;     // stage 2: total fade-out (2 min idle)
  var dimTimer = null, deepTimer = null;
  function wake() {
    document.body.classList.remove('dimmed');
    document.body.classList.remove('deep');
    if (dimTimer) clearTimeout(dimTimer);
    if (deepTimer) clearTimeout(deepTimer);
    dimTimer = setTimeout(function () { document.body.classList.add('dimmed'); }, DIM_MS);
    deepTimer = setTimeout(function () { document.body.classList.add('deep'); }, DEEP_MS);
  }

  // --- Now-playing mini player: polls the active media session (Spotify, etc.) ---
  var NP_MS = 2000;
  var npEl, npArt, npTitle, npArtist, npApp, npDot, npSig = null, npInit = false;
  function setupNp() {
    npEl = document.getElementById('np');
    npArt = document.getElementById('np-art');
    npTitle = document.getElementById('np-title');
    npArtist = document.getElementById('np-artist');
    npApp = document.getElementById('np-app');
    npDot = document.getElementById('np-dot');
    npBtns = [document.getElementById('np-prev'), document.getElementById('np-play'), document.getElementById('np-next')];
    npBtns.forEach(function (b) {
      if (!b) return;
      b.addEventListener('click', function () {
        var a = b.getAttribute('data-act');
        if (window.Android && Android.mediaControl) Android.mediaControl(a);
        setTimeout(pollNowPlaying, 300);
      });
    });
    npInit = true;
  }
  function hideNp() {
    if (npEl && !npEl.classList.contains('np-hidden')) { npEl.classList.add('np-hidden'); npEl.classList.remove('playing'); }
    if (onNp) { blurNp(); setFocus(idx); } // music stopped while controls were focused -> back to dock
    npSig = null;
  }
  function pollNowPlaying() {
    if (!npInit) setupNp();
    if (!npEl || !(window.Android && Android.getNowPlaying)) return;
    var d;
    try { d = JSON.parse(Android.getNowPlaying() || '{}'); } catch (e) { d = {}; }
    if (!d || !d.has) { hideNp(); return; }
    var sig = (d.title || '') + '|' + (d.artist || '') + '|' + (d.app || '') + '|' + (d.art || '') + '|' + d.playing;
    if (sig === npSig) return; // nothing changed -> no DOM churn
    npSig = sig;
    npTitle.textContent = d.title || (d.app || 'Now playing');
    npArtist.textContent = d.artist || '';
    npApp.textContent = d.app || '';
    npDot.style.display = (d.artist && d.app) ? '' : 'none';
    if (d.art) { npArt.style.backgroundImage = 'url("' + String(d.art).replace(/"/g, '%22') + '")'; npArt.classList.remove('empty'); }
    else { npArt.style.backgroundImage = ''; npArt.classList.add('empty'); }
    npEl.classList.toggle('playing', !!d.playing);
    npEl.classList.remove('np-hidden');
  }

  // --- Background photo slideshow (cross-fade) ---
  // Photos live in /sdcard/Pictures/CleanFrame on the stick (Bridge.getWallpapers lists them).
  // Drop images in that folder and they join the rotation; no rebuild needed. If the folder is
  // empty we just keep the bundled bridge wallpaper (the #photos base layer).
  var SLIDE_MS = 90000;  // how long each photo shows before fading to the next (fade itself = 1.4s, CSS)
  var phLayers = [document.getElementById('phA'), document.getElementById('phB')];
  var phActive = 0, slideTimer = null, wallpapers = [], wIdx = 0;

  function readWallpapers() {
    if (window.Android && Android.getWallpapers) {
      try { return JSON.parse(Android.getWallpapers() || '[]'); } catch (e) { return []; }
    }
    return [];
  }

  function bgUrl(u) { return 'url("' + String(u).replace(/"/g, '%22') + '")'; }

  // Put a photo on a layer: the sharp fitted copy (.phfg) over a blurred, darkened fill of the same photo
  // (.phbg) that fills the bars. `img` is kept only for call-site compatibility.
  function applySlide(layer, url, img) {
    var bg = layer.querySelector('.phbg');
    var fg = layer.querySelector('.phfg');
    if (bg) bg.style.backgroundImage = bgUrl(url);
    if (fg) fg.style.backgroundImage = bgUrl(url);
  }

  function startSlideshow() {
    wallpapers = readWallpapers();
    if (!wallpapers.length || !phLayers[0]) return; // no user photos -> keep the bundled base image
    wIdx = 0;
    phActive = 0;
    phLayers[1].classList.remove('show');
    var url = wallpapers[0];
    var pre = new Image();
    pre.onload = function () { applySlide(phLayers[0], url, pre); phLayers[0].classList.add('show'); };
    pre.onerror = function () { applySlide(phLayers[0], url, null); phLayers[0].classList.add('show'); };
    pre.src = url;
    if (wallpapers.length > 1) slideTimer = setInterval(nextSlide, SLIDE_MS);
  }

  function nextSlide() {
    if (wallpapers.length < 2) return;
    wIdx = (wIdx + 1) % wallpapers.length;
    var url = wallpapers[wIdx];
    var incoming = phLayers[phActive ^ 1];
    var outgoing = phLayers[phActive];
    var pre = new Image();
    pre.onload = function () {
      applySlide(incoming, url, pre);
      incoming.classList.add('show');
      outgoing.classList.remove('show');
      phActive ^= 1;
    };
    pre.onerror = function () { /* skip a missing/corrupt file; next tick moves on */ };
    pre.src = url;
  }

  // On resume, pick up photos the user has added/removed since last time — but only restart if the
  // list actually changed, so an ordinary wake doesn't reset the rotation.
  function maybeRefreshSlideshow() {
    var list = readWallpapers();
    if (list.join('|') === wallpapers.join('|')) return;
    if (slideTimer) { clearInterval(slideTimer); slideTimer = null; }
    if (phLayers[0]) phLayers[0].classList.remove('show');
    if (phLayers[1]) phLayers[1].classList.remove('show');
    startSlideshow();
  }

  // Called by the native side when someone taps "Show now" on a photo in the phone uploader: jump to
  // that exact photo immediately, hold it for the normal slide period, then carry on with the rotation.
  // Works for any photo, even one not in the current (showcased) set — it's shown once then rotation resumes.
  window.cfShowNow = function (url) {
    if (!url || !phLayers[0]) return;
    var incoming = phLayers[phActive ^ 1];
    var outgoing = phLayers[phActive];
    var pre = new Image();
    pre.onload = function () {
      if (slideTimer) { clearInterval(slideTimer); slideTimer = null; }
      applySlide(incoming, url, pre);
      incoming.classList.add('show');
      outgoing.classList.remove('show');
      phActive ^= 1;
      var i = wallpapers.indexOf(url);
      if (i >= 0) wIdx = i;                 // if it's in the rotation set, continue from here
      if (wallpapers.length > 1) slideTimer = setInterval(nextSlide, SLIDE_MS); // resume after the normal period
    };
    pre.onerror = function () { if (wallpapers.length > 1 && !slideTimer) slideTimer = setInterval(nextSlide, SLIDE_MS); };
    pre.src = url;
  };

  // Called by the native side after a background dock rebuild finds the app list changed.
  window.onAppsRefresh = function () {
    if (!(window.Android && Android.getAppsCached)) return;
    try {
      var next = JSON.parse(Android.getAppsCached() || '[]');
      if (next && next.length) {
        var keep = idx, keepGear = onGear;
        apps = next;
        render();
        if (keepGear) focusGear(); else setFocus(Math.min(keep, apps.length - 1));
      }
    } catch (e) { /* keep the current dock on any parse error */ }
  };

  function loadApps() {
    if (window.Android && Android.getApps) {
      try { apps = JSON.parse(Android.getApps() || '[]'); } catch (e) { apps = []; }
      render();
    } else {
      // Browser-preview fallback: sample tiles so the design can be checked.
      apps = [
        { id: 'a', name: 'Disney+', banner: false, img: sample('#0b1a3a', 'D+') },
        { id: 'b', name: 'Prime Video', banner: false, img: sample('#00a8e1', 'prime') },
        { id: 'c', name: 'TiviMate', banner: false, img: sample('#1f6feb', 'tivi') },
        { id: 'd', name: 'Nuvio', banner: false, img: sample('#7b61ff', 'nuvio') },
        { id: 'e', name: 'Downloader', banner: false, img: sample('#e8590c', 'DL') },
        { id: 'f', name: 'NordVPN', banner: false, img: sample('#3b5bdb', 'N') },
        { id: 'g', name: 'Vader', banner: false, img: sample('#111', 'V') }
      ];
      render();
    }
  }

  function sample(bg, txt) {
    var c = document.createElement('canvas'); c.width = 160; c.height = 160;
    var x = c.getContext('2d'); x.fillStyle = bg; x.fillRect(0, 0, 160, 160);
    x.fillStyle = '#fff'; x.font = '600 44px sans-serif'; x.textAlign = 'center';
    x.textBaseline = 'middle'; x.fillText(txt, 80, 86);
    return c.toDataURL();
  }

  tickClock();
  setInterval(tickClock, 10000);
  loadApps();
  startSlideshow();
  setupNp();
  pollNowPlaying();
  setInterval(pollNowPlaying, NP_MS);
  showAddr();
  wake(); // start the idle-dim countdown
})();
