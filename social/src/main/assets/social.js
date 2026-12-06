// Detour Social page script: hides Reels/Explore entry points and "Suggested" sections on
// Instagram's website. Runs at document start on instagram.com and again after each page load
// (idempotent). It never touches login or security-check pages and never reads any form field.
//
// Selectors use link addresses and visible labels, not Instagram's scrambled class names, so
// they survive most redesigns. The app itself (Kotlin) decides which pages may be shown at all;
// this script only tidies up what is on an allowed page.
(function () {
  if (window.__detourSocial) { window.__detourSocial.apply(); return; }

  // Only ever runs in the main view (Instagram doesn't allow its pages in frames anyway).
  if (window.top !== window) {
    window.__detourSocial = { apply: function () {}, openOwnProfile: function () {}, refreshBackground: function () {} };
    return;
  }

  function isQuietPage() {
    var p = location.pathname.toLowerCase();
    return p.indexOf('/accounts/') === 0 || p.indexOf('/challenge/') === 0;
  }

  // Entry points to Reels and the Explore grid (search stays available), plus anything we mark.
  var CSS =
    'a[href="/reels/"], a[href^="/reels/"], ' +
    'a[href="/explore/"], a[href^="/explore/"]:not([href^="/explore/search"]), ' +
    '[data-detour-hidden] { display: none !important; }' +
    // The "Following" title on Home is a back link to Instagram's own home feed (which this app
    // never shows): hide its arrow and make the title plain text.
    'a[href^="/?variant=home"] span:has(> svg[aria-label="Back"]) { display: none !important; }' +
    'a[href^="/?variant=home"] { pointer-events: none !important; }';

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

  // Safety rule: never hide the page's main area or anything holding more than one post, whatever
  // asked for it. (Hiding a too-big container once blanked the whole Home feed.)
  function hide(el) {
    if (!el || el.hasAttribute('data-detour-hidden')) return;
    if (el === document.body || el.tagName === 'MAIN' || el.querySelector('main')) return;
    if (el.tagName !== 'ARTICLE' && el.querySelectorAll('article').length > 1) return;
    el.setAttribute('data-detour-hidden', '1');
  }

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
        // Climb to the section around the heading, but stop before anything that holds posts
        // or is much taller than the screen (that would be the feed itself).
        unit = n;
        for (var up = 0; up < 6; up++) {
          var p = unit.parentElement;
          if (!p || p === document.body || p.tagName === 'MAIN') break;
          if (p.querySelector('article')) break;
          if (p.getBoundingClientRect().height > window.innerHeight * 1.5) break;
          unit = p;
        }
      }
      if (!unit.hasAttribute('data-detour-hidden')) stats.suggested++;
      hide(unit);
    }
  }

  // Feed pages only: a post whose header has a "Follow" button is from an account you don't follow
  // (a suggestion); "Ad"/"Sponsored" is an ad. Not applied on post/comment/like pages, so those
  // stay complete. (Debug builds log what was hidden, as counts only.)
  var stats = { follow: 0, ad: 0, suggested: 0 };
  var lastReport = '';
  function report() {
    var posts = document.querySelectorAll('article');
    var hidden = document.querySelectorAll('article[data-detour-hidden]').length;
    var line = '[detour] page=' + location.pathname + ' posts=' + posts.length + ' hiddenPosts=' + hidden +
      ' byFollow=' + stats.follow + ' byAd=' + stats.ad + ' bySuggested=' + stats.suggested +
      ' hiddenOther=' + (document.querySelectorAll('[data-detour-hidden]').length - hidden);
    if (line !== lastReport) { lastReport = line; console.log(line); }
  }

  function filterHomeFeed() {
    if (location.pathname !== '/') return;
    var posts = document.querySelectorAll('article');
    for (var i = 0; i < posts.length; i++) {
      var a = posts[i];
      if (a.hasAttribute('data-detour-hidden')) continue;
      var controls = a.querySelectorAll('button, div[role="button"], span, a');
      for (var j = 0; j < controls.length && j < 60; j++) {
        var t = (controls[j].textContent || '').trim();
        if (controls[j].childElementCount <= 1 && (t === 'Follow' || t === 'Ad' || t === 'Sponsored' || t === 'Paid partnership')) {
          if (t === 'Follow') stats.follow++; else stats.ad++;
          hide(a);
          break;
        }
      }
    }
  }

  // Your own profile link in Instagram's (hidden) navigation: the link holding your picture.
  // Only ever looks inside that navigation: falling back to the whole page once picked up the
  // profile being *viewed* (another account) as your own.
  function ownProfileLink() {
    var reels = document.querySelector('a[href="/reels/"]');
    if (!reels) return null;
    var scope = null;
    for (var el = reels.parentElement, d = 0; el && d < 10; el = el.parentElement, d++) {
      if (el.querySelector('a[href^="/direct/"]')) { scope = el; break; }
    }
    if (!scope) return null;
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

  // Tell the app the page's background color (only on change), so its own bars match it.
  // Instagram picks dark or light by its own setting, not always the phone's.
  var reportedBg = null;
  function reportBackground() {
    if (!window.DetourSocialBridge || !document.body) return;
    var m = /^rgba?\((\d+), (\d+), (\d+)(?:, ([\d.]+))?\)$/.exec(getComputedStyle(document.body).backgroundColor);
    if (!m || (m[4] !== undefined && parseFloat(m[4]) < 1)) return; // not painted yet
    var hex = '#' + [m[1], m[2], m[3]].map(function (v) { return ('0' + parseInt(v, 10).toString(16)).slice(-2); }).join('');
    if (hex !== reportedBg) {
      reportedBg = hex;
      try { window.DetourSocialBridge.postMessage('bg:' + hex); } catch (e) {}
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

  // Opening a story by its address (which the stories row does) makes Instagram ask "View as
  // <you>? ... will be able to see that you viewed their story" every time. You chose to open
  // it, so press its "View story" button. Only that exact button, only on story pages.
  function confirmStoryView() {
    if (location.pathname.toLowerCase().indexOf('/stories/') !== 0) return;
    var buttons = document.querySelectorAll('div[role="button"], button');
    for (var i = 0; i < buttons.length; i++) {
      var b = buttons[i];
      if (b.childElementCount === 0 && (b.textContent || '').trim() === 'View story' && b.offsetParent) {
        b.click();
        return;
      }
    }
  }

  var scheduled = false;
  function apply() {
    if (isQuietPage()) return;
    addStyle();
    hideInstagramNav();
    hideSuggestions();
    filterHomeFeed();
    hideSearchGrid();
    confirmStoryView();
    reportUsername();
    reportBackground();
    report();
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
  // Instagram switches dark/light by changing a class, not content: watch for that too, so the
  // app's bars follow at once.
  new MutationObserver(schedule).observe(document.documentElement, { attributes: true, attributeFilter: ['class', 'style'] });
  document.addEventListener('DOMContentLoaded', function () {
    new MutationObserver(schedule).observe(document.body, { attributes: true, attributeFilter: ['class', 'style'] });
  });
  try { matchMedia('(prefers-color-scheme: dark)').addEventListener('change', schedule); } catch (e) {}
  document.addEventListener('DOMContentLoaded', schedule);

  // The app calls this after the phone switches dark/light: report the color again even if unchanged.
  function refreshBackground() { reportedBg = null; reportBackground(); }

  window.__detourSocial = { apply: apply, openOwnProfile: openOwnProfile, refreshBackground: refreshBackground };
  schedule();
})();
