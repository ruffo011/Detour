// Detour Social page script: hides Reels/Explore entry points and "Suggested" sections on
// Instagram's website. Runs at document start on instagram.com and again after each page load
// (idempotent). It never touches login or security-check pages and never reads any form field.
//
// Selectors use link addresses and visible labels, not Instagram's scrambled class names, so
// they survive most redesigns. The app itself (Kotlin) decides which pages may be shown at all;
// this script only tidies up what is on an allowed page.
(function () {
  if (window.__detourSocial) { window.__detourSocial.apply(); return; }

  function isQuietPage() {
    var p = location.pathname.toLowerCase();
    return p.indexOf('/accounts/') === 0 || p.indexOf('/challenge/') === 0;
  }

  // Entry points to Reels and the Explore grid (search stays available), plus anything we mark.
  var CSS =
    'a[href="/reels/"], a[href^="/reels/"], ' +
    'a[href="/explore/"], a[href^="/explore/"]:not([href^="/explore/search"]), ' +
    '[data-detour-hidden] { display: none !important; }';

  var SUGGESTED = /^(suggested for you|suggested posts|suggested reels|suggested threads|suggestions for you|more from instagram)$/i;

  function addStyle() {
    if (document.getElementById('detour-social-style')) return;
    var root = document.head || document.documentElement;
    if (!root) return;
    var s = document.createElement('style');
    s.id = 'detour-social-style';
    s.textContent = CSS;
    root.appendChild(s);
  }

  function hide(el) { if (el && !el.hasAttribute('data-detour-hidden')) el.setAttribute('data-detour-hidden', '1'); }

  // Instagram's own bottom/side navigation: the smallest block holding both the Reels and the
  // Messages links, plus the fixed bar frame around it (otherwise an empty strip stays on screen).
  // Detour Social has its own native navigation instead.
  function hideInstagramNav() {
    var reels = document.querySelectorAll('a[href="/reels/"]');
    for (var i = 0; i < reels.length; i++) {
      var el = reels[i];
      for (var depth = 0; el && depth < 8; depth++, el = el.parentElement) {
        if (el.querySelector && el.querySelector('a[href^="/direct/"]')) {
          if (el.getBoundingClientRect().height < 160) hide(el);
          break;
        }
      }
      // Walk further up to the fixed frame pinned to the bottom of the screen.
      for (var up = reels[i].parentElement, d = 0; up && up !== document.body && d < 12; up = up.parentElement, d++) {
        var cs = getComputedStyle(up);
        if (cs.position === 'fixed' || cs.position === 'sticky') {
          var r = up.getBoundingClientRect();
          if (r.height < 200 && r.bottom >= window.innerHeight - 4) hide(up);
          break;
        }
      }
    }
  }

  // "Suggested for you" units in the feed and on profiles.
  function hideSuggestions() {
    var nodes = document.querySelectorAll('span, h2, h3, div[role="heading"]');
    for (var i = 0; i < nodes.length; i++) {
      var n = nodes[i];
      if (n.childElementCount > 1) continue;
      var text = (n.textContent || '').trim();
      if (!SUGGESTED.test(text)) continue;
      var unit = n.closest('article');
      if (!unit) {
        unit = n;
        for (var up = 0; up < 5 && unit.parentElement && unit.parentElement !== document.body; up++) unit = unit.parentElement;
      }
      hide(unit);
    }
  }

  // Home only: keep the stories bar and posts from people you follow. A post whose header has a
  // "Follow" button is from an account you don't follow (a suggestion); "Sponsored" is an ad.
  // Not applied on post/comment/like pages, so those stay complete.
  function filterHomeFeed() {
    if (location.pathname !== '/') return;
    var posts = document.querySelectorAll('article');
    for (var i = 0; i < posts.length; i++) {
      var a = posts[i];
      if (a.hasAttribute('data-detour-hidden')) continue;
      var controls = a.querySelectorAll('button, div[role="button"], span, a');
      for (var j = 0; j < controls.length && j < 60; j++) {
        var t = (controls[j].textContent || '').trim();
        if (controls[j].childElementCount <= 1 && (t === 'Follow' || t === 'Sponsored' || t === 'Paid partnership')) {
          hide(a);
          break;
        }
      }
    }
  }

  // Your own profile link in Instagram's (hidden) navigation: the link holding your picture.
  function ownProfileLink() {
    var reels = document.querySelector('a[href="/reels/"]');
    var scope = document;
    if (reels) {
      for (var el = reels.parentElement, d = 0; el && d < 10; el = el.parentElement, d++) {
        if (el.querySelector('a[href^="/direct/"]')) { scope = el; break; }
      }
    }
    var links = scope.querySelectorAll('a[href]');
    for (var i = 0; i < links.length; i++) {
      var href = links[i].getAttribute('href') || '';
      if (/^\/[A-Za-z0-9._]{1,30}\/$/.test(href) && links[i].querySelector('img')) return links[i];
    }
    return null;
  }

  // Tell the app which account is logged in, for its Profile tab (only on change).
  var reportedUser = null;
  function reportUsername() {
    if (!window.DetourSocialBridge) return;
    var link = ownProfileLink();
    if (!link) return;
    var name = link.getAttribute('href').replace(/\//g, '');
    if (name && name !== reportedUser) {
      reportedUser = name;
      try { window.DetourSocialBridge.postMessage('username:' + name); } catch (e) {}
    }
  }

  function openOwnProfile() {
    var link = ownProfileLink();
    if (link) location.href = link.getAttribute('href');
  }

  // On the search page, only results (people) show: hide the Explore grid of post tiles.
  function hideSearchGrid() {
    if (location.pathname.toLowerCase().indexOf('/explore/search') !== 0) return;
    var tiles = document.querySelectorAll('main a[href^="/p/"], main a[href^="/reel/"]');
    for (var i = 0; i < tiles.length; i++) hide(tiles[i]);
  }

  var scheduled = false;
  function apply() {
    if (isQuietPage()) return;
    addStyle();
    hideInstagramNav();
    hideSuggestions();
    filterHomeFeed();
    hideSearchGrid();
    reportUsername();
  }
  function schedule() {
    if (scheduled) return;
    scheduled = true;
    requestAnimationFrame(function () { scheduled = false; apply(); });
  }

  // Backstop for in-page navigation: refuse to push a blocked address at all.
  function blockedPath(url) {
    try {
      var p = new URL(url, location.href).pathname.toLowerCase();
      if (p.indexOf('/reels') === 0) return true;
      if (p.indexOf('/explore') === 0 && p.indexOf('/explore/search') !== 0) return true;
      if (p.indexOf('/explore/search/keyword') === 0) return true;
    } catch (e) {}
    return false;
  }
  ['pushState', 'replaceState'].forEach(function (name) {
    var original = history[name];
    history[name] = function (state, title, url) {
      if (url != null && blockedPath(url)) return;
      var result = original.apply(this, arguments);
      schedule();
      return result;
    };
  });
  window.addEventListener('popstate', schedule);

  new MutationObserver(schedule).observe(document.documentElement, { childList: true, subtree: true });
  document.addEventListener('DOMContentLoaded', schedule);

  window.__detourSocial = { apply: apply, openOwnProfile: openOwnProfile };
  schedule();
})();
