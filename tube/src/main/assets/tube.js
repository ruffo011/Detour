// Detour Tube page script: hides Shorts, suggested videos and YouTube's own navigation on
// YouTube's mobile website, and stops autoplay into another video. Runs at document start on
// youtube.com and again after each page load (idempotent). Never runs on Google's sign-in pages
// and never reads any form field.
//
// Selectors use YouTube's element names (ytm-…) and link addresses, not its scrambled class
// names, so they survive most redesigns. The app itself (Kotlin) decides which pages may be shown
// at all; this script only tidies up what is on an allowed page.
(function () {
  if (window.__detourTube) { window.__detourTube.apply(); return; }

  if (window.top !== window) {
    window.__detourTube = { apply: function () {}, openSearch: function () { return false; }, refreshBackground: function () {} };
    return;
  }

  var CSS = [
    // YouTube's own bottom bar (Home / Shorts / Subscriptions / You): the app has its own.
    'ytm-pivot-bar-renderer',
    // Shorts shelves and Shorts items anywhere (feeds, search results, channels).
    'ytm-reel-shelf-renderer',
    'ytm-rich-section-renderer:has(ytm-reel-shelf-renderer)',
    'ytm-rich-section-renderer:has(ytm-shorts-lockup-view-model)',
    'ytm-shorts-lockup-view-model',
    'ytm-rich-item-renderer:has(a[href^="/shorts/"])',
    'ytm-video-with-context-renderer:has(a[href^="/shorts/"])',
    'ytm-compact-video-renderer:has(a[href^="/shorts/"])',
    'ytm-item-section-renderer:has(ytm-reel-shelf-renderer)',
    // Suggested videos under a video, and their topic chips.
    'ytm-item-section-renderer[section-identifier="related-items"]',
    'ytm-related-chip-cloud-renderer',
    // The Explore button (compass) and topic chips at the top of feeds.
    'ytm-feed-filter-chip-bar-renderer',
    // Suggestions shown over the end of a video, and the autoplay countdown.
    '.ytp-ce-element', '.ytp-endscreen-content', '.ytp-autonav-endscreen', '.ytp-autonav-endscreen-countdown-overlay',
    '.ytp-suggestion-set', '.ytp-videowall-still', '.ytm-autonav-bar',
    // The row of suggested videos you get by swiping up in full screen.
    'player-fullscreen-controls .fullscreen-controls', '.ytFullscreenVideoRecommendationsHost', 'ytm-endscreen-video-renderer',
    '[data-detour-hidden]'
  ].join(', ') + ' { display: none !important; }' +
    // Without YouTube's bottom bar, drop the space it reserved.
    'ytm-app { padding-bottom: 0 !important; }';

  function addStyle() {
    if (document.getElementById('detour-tube-style')) return;
    var root = document.head || document.documentElement;
    if (!root) return;
    var s = document.createElement('style');
    s.id = 'detour-tube-style';
    s.textContent = CSS;
    root.appendChild(s);
  }

  // A channel's "Shorts" tab (the app also rewrites its address to the Videos tab).
  function hideShortsTabs() {
    var tabs = document.querySelectorAll('[role="tab"], a[href$="/shorts"]');
    for (var i = 0; i < tabs.length; i++) {
      if ((tabs[i].textContent || '').trim() === 'Shorts' || /\/shorts$/.test(tabs[i].getAttribute('href') || '')) {
        tabs[i].setAttribute('data-detour-hidden', '1');
      }
    }
  }

  // The player's Next/Previous video buttons jump to suggested videos, except inside a playlist
  // (where they mean the playlist's next/previous video): hide them outside playlists.
  function hideNextButtons() {
    var inPlaylist = new URLSearchParams(location.search).has('list');
    var buttons = document.querySelectorAll('button[aria-label="Next video"], button[aria-label="Previous video"]');
    for (var i = 0; i < buttons.length; i++) {
      if (inPlaylist) buttons[i].removeAttribute('data-detour-hidden');
      else buttons[i].setAttribute('data-detour-hidden', '1');
    }
  }

  // Debug builds log what's on the page, as counts only.
  var lastReport = '';
  function report() {
    var line = '[detour] page=' + location.pathname +
      ' videos=' + document.querySelectorAll('ytm-video-with-context-renderer, ytm-rich-item-renderer').length +
      ' shortsLeft=' + Array.prototype.filter.call(document.querySelectorAll('ytm-shorts-lockup-view-model, a[href^="/shorts/"]'),
        function (e) { return e.offsetParent !== null; }).length +
      ' relatedShown=' + (document.querySelector('ytm-item-section-renderer[section-identifier="related-items"]') &&
        document.querySelector('ytm-item-section-renderer[section-identifier="related-items"]').offsetParent !== null ? 1 : 0) +
      ' blockedAutoplay=' + blockedAutoplay;
    if (line !== lastReport) { lastReport = line; console.log(line); }
  }

  // The page's background color, so the app's bars match (only sent on change).
  var reportedBg = null;
  function backgroundOf(el) {
    var m = el && /^rgba?\((\d+), (\d+), (\d+)(?:, ([\d.]+))?\)$/.exec(getComputedStyle(el).backgroundColor);
    if (!m || (m[4] !== undefined && parseFloat(m[4]) < 1)) return null;
    return '#' + [m[1], m[2], m[3]].map(function (v) { return ('0' + parseInt(v, 10).toString(16)).slice(-2); }).join('');
  }
  function reportBackground() {
    if (!window.DetourTubeBridge) return;
    var hex = backgroundOf(document.querySelector('ytm-app')) || backgroundOf(document.body) || backgroundOf(document.documentElement);
    if (hex && hex !== reportedBg) {
      reportedBg = hex;
      try { window.DetourTubeBridge.postMessage('bg:' + hex); } catch (e) {}
    }
  }
  function refreshBackground() { reportedBg = null; reportBackground(); }

  // The app's Search tab: press YouTube's own search button.
  function openSearch() {
    var b = document.querySelector('ytm-mobile-topbar-renderer button[aria-label="Search YouTube"]') ||
      document.querySelector('ytm-mobile-topbar-renderer button[aria-label="Search"]');
    if (!b) return false;
    b.click();
    return true;
  }

  // No autoplay into another video: when a video has just ended and you haven't touched the
  // screen, refuse YouTube's jump to a different video. Inside a playlist the next video in that
  // playlist is still allowed (that's what a playlist is for).
  var lastGesture = 0;
  var videoEndedAt = 0;
  var blockedAutoplay = 0;
  ['touchstart', 'mousedown', 'keydown'].forEach(function (t) {
    document.addEventListener(t, function () { lastGesture = Date.now(); }, true);
  });
  document.addEventListener('ended', function (e) {
    if (e.target && e.target.tagName === 'VIDEO') videoEndedAt = Date.now();
  }, true);
  function isAutoplayJump(url) {
    try {
      var next = new URL(url, location.href);
      if (next.pathname !== '/watch' || location.pathname !== '/watch') return false;
      var here = new URLSearchParams(location.search);
      if (next.searchParams.get('v') === here.get('v')) return false;
      if (here.get('list') && next.searchParams.get('list') === here.get('list')) return false;
      var now = Date.now();
      return now - lastGesture > 1500 && videoEndedAt > 0 && now - videoEndedAt < 60000;
    } catch (e) { return false; }
  }

  // Backstop for in-page navigation: refuse to push a blocked address at all.
  function blockedPath(url) {
    try {
      var u = new URL(url, location.href);
      var p = u.pathname.toLowerCase();
      if (p.indexOf('/feed/explore') === 0 || p.indexOf('/feed/trending') === 0) return true;
      if (p === '/shorts' || p === '/shorts/') return true;
    } catch (e) {}
    return false;
  }
  ['pushState', 'replaceState'].forEach(function (name) {
    var original = history[name];
    history[name] = function (state, title, url) {
      if (url != null && blockedPath(url)) return;
      if (url != null && name === 'pushState' && isAutoplayJump(url)) {
        blockedAutoplay++;
        var v = document.querySelector('video');
        if (v) v.pause();
        report();
        return;
      }
      var result = original.apply(this, arguments);
      schedule();
      return result;
    };
  });

  var scheduled = false;
  function apply() {
    addStyle();
    hideShortsTabs();
    hideNextButtons();
    reportBackground();
    report();
  }
  function schedule() {
    if (scheduled) return;
    scheduled = true;
    requestAnimationFrame(function () { scheduled = false; apply(); });
  }

  window.addEventListener('popstate', schedule);
  new MutationObserver(schedule).observe(document.documentElement, { childList: true, subtree: true });
  // YouTube switches dark/light by changing an attribute, not content: watch for that too.
  new MutationObserver(schedule).observe(document.documentElement, { attributes: true, attributeFilter: ['class', 'style', 'dark'] });
  document.addEventListener('DOMContentLoaded', schedule);
  try { matchMedia('(prefers-color-scheme: dark)').addEventListener('change', schedule); } catch (e) {}

  window.__detourTube = { apply: apply, openSearch: openSearch, refreshBackground: refreshBackground };
  schedule();
})();
