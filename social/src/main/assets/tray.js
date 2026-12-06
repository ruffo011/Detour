// Detour Social: reads the stories bar from Instagram's home page, which is loaded in an
// invisible view. Returns JSON {ok, items:[{name, img}]}: just the names and profile-picture
// addresses shown in the bar. Nothing else on the page is read. Evaluated by StoriesRow.kt.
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
    items.push({ name: name, img: imgs[i].getAttribute('src') || '' });
  }
  return JSON.stringify({ ok: true, items: items });
})();
