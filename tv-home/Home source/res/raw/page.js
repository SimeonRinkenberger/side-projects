// Lets the voice app read the page and act on it by number. Called as (this)(action, number, text).
(function (act, n, text) {
  var d = document, w = window, vh = w.innerHeight, vw = w.innerWidth;
  var CONTROL = 'a[href],button,input,select,textarea,summary,video,[role=button],[role=link],[role=tab],[role=menuitem],[role=option],[role=checkbox],[role=switch],[contenteditable=""],[contenteditable=true],[onclick]';
  var SECRET = /pass(word|code)|card.?num|\bcv[vc]\b|security code|social security|\bssn\b|one.?time.?code|\bpin\b/i;
  // Buttons that spend money, sign in or out, or send something: the person presses those.
  var THEIRS = /^(buy|purchase|pay|rent|order|place (your )?order|check ?out|proceed to|subscribe|start .{0,20}trial|donate|delete|remove account|sign (in|up|out)|log ?(in|out)|create .{0,12}account|send|post|publish|submit|confirm|add (a )?card)\b/i;
  var THEIR_LINKS = /^(buy|purchase|check ?out|place (your )?order|subscribe|delete|sign out|log ?out)\b|^(rent|pay|order)\b.*[$€£]/i;

  function squash(s) { return (s || '').replace(/\s+/g, ' ').trim(); }
  function typed(e) { return e.isContentEditable || e.tagName == 'TEXTAREA' || e.tagName == 'INPUT' && !/^(button|submit|reset|checkbox|radio|range|color|file|image)$/i.test(e.type); }
  function name(e) {
    var l = e.getAttribute('aria-label') || e.labels && e.labels[0] && e.labels[0].innerText || typed(e) && e.placeholder || e.innerText || e.title || '';
    if (!squash(l)) { var i = e.querySelector && e.querySelector('img[alt],[aria-label],[title]'); l = i ? i.alt || i.getAttribute('aria-label') || i.title : e.type == 'submit' || e.type == 'button' ? e.value : e.name || ''; }
    return squash(l).slice(0, 110);
  }
  function secret(e) { return e.type == 'password' || /^(cc-|one-time|current-pass|new-pass)/.test(e.autocomplete || '') || SECRET.test([e.name, e.id, e.placeholder, name(e)].join(' ')); }
  function theirs(e) { var l = name(e); return l.length < 45 && (e.tagName == 'A' ? THEIR_LINKS : THEIRS).test(l) || e.type == 'submit' && e.form && [].some.call(e.form.elements, secret); }
  function shown(e, r, s) { return r.width > 2 && r.height > 2 && s.visibility == 'visible' && +s.opacity > 0.05; }

  // A player that's getting its video. One that hasn't been started also has none yet, but isn't fetching any.
  function buffering(m) { return m.readyState < 3 && (!m.paused || m.networkState == 2); }

  // Whether it has finished loading, and something that changes whenever the page does.
  if (act == 'pulse') {
    var seen = function (e) {
      var r = e.getBoundingClientRect();
      return r.bottom > 0 && r.top < vh && r.right > 0 && r.left < vw && shown(e, r, getComputedStyle(e)) && (!e.checkVisibility || e.checkVisibility({ checkOpacity: true }));
    };
    var words = squash(d.body && d.body.innerText), players = [].filter.call(d.querySelectorAll('video'), function (m) { return m.offsetWidth > 200 && seen(m); });
    var waiting = !words && !d.querySelector('a[href],button,input,video,iframe,canvas') || players.some(buffering)
      || [].some.call(d.querySelectorAll('[aria-busy=true],[role=progressbar]:not([aria-valuenow]),[class*=spin i],[class*=load i],[class*=skeleton i],[class*=shimmer i],[class*=pulse i]'), function (e) {
        var c = e.getAttribute('class') || '', r = e.getBoundingClientRect();
        if (/^(BODY|HTML|A|BUTTON)$/.test(e.tagName) || squash(e.innerText).length > 60) return false;
        return (e.matches('[aria-busy=true],[role=progressbar]') || /(^|[-_\s])(spin|spinner|loader|loading|skeleton|shimmer)([-_\s]|$)/i.test(c) || /(^|\s)animate-pulse(\s|$)/.test(c) && r.width > 60 && r.height > 30) && seen(e);
      });
    return (waiting ? 'busy ' : '') + d.readyState + ' ' + d.getElementsByTagName('*').length + ' ' + words.length + ' ' + players.map(function (m) { return m.paused; }) + ' ' + location.href;
  }

  // A player that's running takes its bar off the page. One made-up mouse move brings it back, for the look that follows and,
  // so a menu opened from it doesn't shut in between, for the next step too.
  function wake() {
    var m = [].filter.call(d.querySelectorAll('video'), function (m) { return !m.paused && m.offsetWidth > vw / 2; })[0];
    if (m) [0, 9].forEach(function (by) {
      var r = m.getBoundingClientRect(), x = r.left + r.width / 2 + by, y = r.top + r.height / 2 + by;
      var o = { bubbles: true, cancelable: true, composed: true, view: w, clientX: x, clientY: y, screenX: x, screenY: y, pointerType: 'mouse' }, t = d.elementFromPoint(x, y) || m;
      t.dispatchEvent(new PointerEvent('pointermove', o)); t.dispatchEvent(new MouseEvent('mousemove', o));
    });
    return !!m;
  }
  if (act == 'wake') {
    clearInterval(w.__couchWake);
    var left = 4;
    if (wake()) w.__couchWake = setInterval(function () { if (!left--) clearInterval(w.__couchWake); else wake(); }, 2000);
    return wake() ? 'woke' : 'ok';
  }

  if (act == 'look') {
    var refs = w.__couch = [], names = w.__couchNames = [], out = [], size = 0, more = 0, line = '';
    var flush = function () { line = squash(line); if (line && size < 7000) { out.push(line.slice(0, 300)); size += line.length; } line = ''; };
    // Something else on top, such as a cookie notice.
    var covered = function (e, r) {
      if (r.top < 0 || r.bottom > vh || r.left < 0 || r.right > vw) return false;
      var t = d.elementFromPoint(r.left + r.width / 2, r.top + r.height / 2);
      return !!t && !e.contains(t) && !t.contains(e) && !(t.closest && t.closest('label'));
    };
    var control = function (e, r) {
      var l = name(e), t = e.tagName, kind = typed(e) ? 'box' : t == 'A' || e.getAttribute('role') == 'link' ? 'link' : t == 'SELECT' ? 'menu' : t == 'VIDEO' ? 'video' : 'button';
      if (kind == 'video') l = buffering(e) ? 'still loading' : e.paused ? 'paused' : 'playing';
      if (!l && kind != 'box') return false;
      if (refs.length >= 130 || size > 7000) { more++; return true; }
      refs.push(e); names.push(name(e));
      var v = secret(e) ? ' (private: they fill this in)' : kind == 'box' ? ' = "' + squash(e.isContentEditable ? e.innerText : e.value).slice(0, 80) + '"'
        : kind == 'menu' ? ' = "' + squash(e.selectedOptions[0] && e.selectedOptions[0].text) + '" of ' + [].slice.call(e.options, 0, 25).map(function (o) { return squash(o.text); }).join(', ')
        : e.checked || e.getAttribute('aria-checked') == 'true' || e.getAttribute('aria-selected') == 'true' ? ' (on)' : e.disabled ? ' (disabled)' : '';
      if (covered(e, r)) v += ' (covered)';
      flush(); line = '[' + refs.length + '] ' + kind + ' ' + l + v; flush();
      return true;
    };
    var walk = function (e, inside) {
      if (/^(SCRIPT|STYLE|NOSCRIPT|TEMPLATE|SVG|HEAD)$/i.test(e.tagName)) return;
      var s = getComputedStyle(e); if (s.display == 'none') return;
      var r = e.getBoundingClientRect(), v = shown(e, r, s), near = r.bottom > -vh / 2 && r.top < vh * 2.5 && r.right > -vw && r.left < vw * 2;
      if (e.tagName == 'IFRAME') { if (v && near && r.width > 200 && r.height > 120) { flush(); line = '(A frame from ' + ((e.src || '').split('/')[2] || 'this site') + ', which can\'t be read)'; flush(); } return; }
      var c = v && (e.matches(CONTROL) || s.cursor == 'pointer' && !inside && r.height < vh / 2);
      if (c && !near) { more++; return; }
      var took = c && control(e, r);
      var block = !/^inline/.test(s.display);
      if (block && !took) flush();
      [].forEach.call((e.shadowRoot || e).childNodes, function (k) {
        if (k.nodeType == 1) walk(k, inside || took);
        else if (k.nodeType == 3 && v && near && !took && !inside && squash(k.data)) line += ' ' + k.data;
      });
      if (block) flush();
    };
    if (d.body) walk(d.body, false);
    flush();
    var h = Math.max(d.documentElement.scrollHeight, d.body ? d.body.scrollHeight : 0);
    return JSON.stringify({ title: d.title, url: location.href, at: h > vh ? Math.round(100 * w.scrollY / (h - vh)) : 100, more: more, text: out.join('\n') });
  }

  if (act == 'scroll') {
    var s = d.elementFromPoint(vw / 2, vh / 2), by = n * vh * 0.85;
    while (s && s != d.body && s != d.documentElement) {
      if (/(auto|scroll)/.test(getComputedStyle(s).overflowY) && s.scrollHeight > s.clientHeight + 40) { var b = s.scrollTop; s.scrollTop += by; if (s.scrollTop != b) return 'ok'; }
      s = s.parentElement;
    }
    w.scrollBy({ top: by, behavior: 'instant' });
    return 'ok';
  }

  var e = (w.__couch || [])[n - 1];
  if (e && !e.isConnected && w.__couchNames && w.__couchNames[n - 1]) { // the bar left and came back: the same button, made anew
    e = [].filter.call(d.querySelectorAll(CONTROL), function (c) { return c.tagName == e.tagName && name(c) == w.__couchNames[n - 1]; })[0];
    if (e) w.__couch[n - 1] = e;
  }
  if (!e || !e.isConnected) return 'gone';
  if (act == 'show') { e.scrollIntoView({ block: 'center', inline: 'center', behavior: 'instant' }); return 'ok'; }
  if (act == 'point') {
    var r = e.getClientRects()[0] || e.getBoundingClientRect();
    var x = Math.min(vw - 2, Math.max(1, r.left + r.width / 2)), y = Math.min(vh - 2, Math.max(1, r.top + r.height / 2)), t = d.elementFromPoint(x, y);
    return JSON.stringify({ x: x, y: y, label: name(e), theirs: theirs(e) || secret(e), hit: !!t && (e.contains(t) || t.contains(e) || !!t.closest('label')) });
  }
  if (act == 'press') { e.click(); return 'ok'; }
  if (act == 'fill' || act == 'fillenter') {
    if (secret(e)) return 'private';
    if (act == 'fillenter' && e.form && [].some.call(e.form.elements, secret)) return 'theirs'; // Enter would sign in or pay
    if (e.tagName == 'SELECT') {
      var o = [].filter.call(e.options, function (o) { return squash(o.text).toLowerCase() == squash(text).toLowerCase(); })[0];
      if (!o) return 'nochoice';
      e.value = o.value; e.dispatchEvent(new Event('input', { bubbles: true })); e.dispatchEvent(new Event('change', { bubbles: true }));
      return 'ok';
    }
    if (!typed(e)) return 'notbox';
    e.focus();
    if (e.isContentEditable) d.execCommand('selectAll'); else e.select();
    d.execCommand('insertText', false, text);
    if (!e.isContentEditable && e.value != text) { // some boxes ignore that
      Object.getOwnPropertyDescriptor(e.tagName == 'TEXTAREA' ? w.HTMLTextAreaElement.prototype : w.HTMLInputElement.prototype, 'value').set.call(e, text);
      e.dispatchEvent(new Event('input', { bubbles: true })); e.dispatchEvent(new Event('change', { bubbles: true }));
    }
    return 'ok';
  }
  return 'unknown';
})
