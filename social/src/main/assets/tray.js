// Detour Social: reads the stories bar from Instagram's home page, which is loaded in an
// invisible view. Returns JSON {ok, items:[{name, img, owner, story, watched}]}: just the names,
// profile-picture addresses and story state shown in the bar. Nothing else on the page is read. Evaluated by StoriesRow.kt.
(function () {
  function findTray() {
    var labels = document.querySelectorAll('span, div');
    for (var i = 0; i < labels.length; i++) {
      var l = labels[i];
      if (l.childElementCount > 0 || (l.textContent || '').trim() !== 'Your story') continue;
      // Climb to the horizontally scrolling row that holds all the story bubbles.
      for (var el = l.parentElement, d = 0; el && el !== document.body && d < 12; el = el.parentElement, d++) {
        if (el.querySelectorAll('img').length >= 2 &&
            (el.scrollWidth > el.clientWidth + 20 || el.getBoundingClientRect().width >= window.innerWidth - 2)) {
          return el;
        }
      }
    }
    return null;
  }

  var tray = findTray();
  if (!tray) return JSON.stringify({ ok: false });

  var items = [];
  var seen = {};
  var imgs = tray.querySelectorAll('img');
  for (var i = 0; i < imgs.length; i++) {
    // The bubble around this picture: the largest ancestor that still holds only this one picture.
    var item = imgs[i];
    for (var up = imgs[i].parentElement; up && up !== tray; up = up.parentElement) {
      if (up.querySelectorAll('img').length !== 1) break;
      item = up;
    }
    var name = (item.textContent || '').trim();
    if (!name || seen[name]) continue;
    seen[name] = true;
    // The bubble's label says whose story it is and whether it's been watched:
    // "Story by <name>, seen" / "Story by <name>, not seen". No such label: no story to watch
    // (your own bubble when you haven't posted one).
    var button = imgs[i].closest('[aria-label]');
    var m = /^Story by ([A-Za-z0-9._]{1,30}), (not )?seen$/.exec(button ? button.getAttribute('aria-label') : '');
    items.push({
      name: name,
      img: imgs[i].getAttribute('src') || '',
      owner: m ? m[1] : '',
      story: !!m,
      watched: !!(m && !m[2])
    });
  }
  return JSON.stringify({ ok: true, items: items });
})();
