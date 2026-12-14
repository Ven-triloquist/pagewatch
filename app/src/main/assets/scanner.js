// PageWatch page scanner. Injected into the page (WebView on the phone, headless Chrome in tests).
// Defines window.__PW once; every call returns plain JSON-able objects.
(function () {
  if (window.__PW) return;

  // Class names that usually mark a status, badge or label.
  var STATUSY = /status|state|avail|online|offline|busy|badge|label|presence|stock|voorraad/i;
  // Statuses that usually mean "the rest of the list is not interesting any more".
  var END_WORDS = /offline|uitverkocht|sold.?out|unavailable|niet.?beschikbaar|out.?of.?stock|gesloten|closed/i;

  function esc(s) { return window.CSS && CSS.escape ? CSS.escape(s) : s.replace(/[^a-zA-Z0-9_-]/g, '\\$&'); }
  function sel(tag, classes) { return tag + classes.map(function (c) { return '.' + esc(c); }).join(''); }
  function text(el) { return (el.textContent || '').replace(/\s+/g, ' ').trim(); }
  function pretty(s) { s = s.replace(/[-_]+/g, ' '); return s.charAt(0).toUpperCase() + s.slice(1); }
  function isEndWord(s) { return END_WORDS.test(s); }

  // Most common short text found on elements carrying this class (e.g. "available" -> "Beschikbaar").
  function labelFor(cls, own) {
    var counts = {};
    var els = document.getElementsByClassName(cls);
    for (var i = 0; i < els.length && i < 400; i++) {
      var t = text(els[i]);
      if (t && t.length <= 30 && els[i].children.length <= 1) counts[t] = (counts[t] || 0) + 1;
    }
    if (own) counts[own] = (counts[own] || 0) + 1;
    var best = null, n = 0;
    for (var k in counts) if (counts[k] > n) { best = k; n = counts[k]; }
    return best;
  }

  // 1. Class families: elements that share a status-like base class and differ in a modifier class,
  //    e.g. <span class="status available"> / <span class="status busy">.
  function classFamilies() {
    var fams = {};
    var all = document.body ? document.body.getElementsByTagName('*') : [];
    for (var i = 0; i < all.length; i++) {
      var el = all[i];
      var cls = Array.prototype.slice.call(el.classList || []);
      if (cls.length < 2 || cls.length > 5) continue;
      var tag = el.tagName.toLowerCase();
      for (var j = 0; j < cls.length; j++) {
        var base = cls[j];
        if (!STATUSY.test(base)) continue;
        var mods = cls.filter(function (c) { return c !== base; }).sort();
        var key = tag + '.' + base;
        var fam = fams[key] || (fams[key] = { base: sel(tag, [base]), options: {}, total: 0 });
        var mkey = mods.join(' ');
        var opt = fam.options[mkey] || (fam.options[mkey] = { selector: sel(tag, [base].concat(mods)), mods: mods, count: 0, own: null });
        opt.count++;
        if (!opt.own) { var t = text(el); if (t && t.length <= 30) opt.own = t; }
        fam.total++;
      }
    }
    var out = [];
    for (var key in fams) {
      var f = fams[key];
      var opts = [];
      for (var m in f.options) {
        var o = f.options[m];
        var label = null;
        for (var x = 0; x < o.mods.length && !label; x++) label = labelFor(o.mods[x], o.own);
        label = label || o.own || pretty(o.mods.join(' '));
        opts.push({ selector: o.selector, text: null, label: label, key: o.mods.join(' '), count: o.count });
      }
      if (opts.length < 2 || opts.length > 12 || f.total < 3) continue;
      opts.sort(function (a, b) { return b.count - a.count; });
      out.push({ kind: 'class', base: f.base, total: f.total, options: opts });
    }
    return out;
  }

  // 2. Text families: the same short text repeated on similar elements, e.g. "Uitverkocht" x 12.
  function textFamilies() {
    var fams = {};
    var all = document.body ? document.body.getElementsByTagName('*') : [];
    for (var i = 0; i < all.length; i++) {
      var el = all[i];
      if (el.children.length) continue;
      var t = text(el);
      if (!t || t.length < 2 || t.length > 30 || /^\d+$/.test(t)) continue;
      var cls = Array.prototype.slice.call(el.classList || []).slice(0, 3);
      var base = sel(el.tagName.toLowerCase(), cls);
      var fam = fams[base] || (fams[base] = { base: base, texts: {}, total: 0 });
      fam.texts[t] = (fam.texts[t] || 0) + 1;
      fam.total++;
    }
    var out = [];
    for (var b in fams) {
      var f = fams[b];
      var keys = Object.keys(f.texts);
      if (keys.length > 8 || f.total < 3 || f.total / keys.length < 2) continue;
      if (/^(a|script|style|option)\b/.test(b)) continue;
      var opts = keys.map(function (k) { return { selector: f.base, text: k, label: k, key: k, count: f.texts[k] }; });
      opts.sort(function (a, b2) { return b2.count - a.count; });
      out.push({ kind: 'text', base: f.base, total: f.total, options: opts });
    }
    return out;
  }

  // 3. Item lists: the same kind of card, row or tile repeated on the page, e.g. 10 news posts or
  //    39 profile tiles. Counted as a whole: "how many items are in the list".
  var SKIP_TAGS = /^(script|style|option|br|span|a|i|b|em|strong|small|img|svg|path|use|g|p|h[1-6]|button|input|label|source|picture|time|figure|noscript|iframe)$/;
  var NOT_KIND = /^(is-|has-)|active|current|selected|hover|open|first|last|odd|even/i;
  function itemFamilies() {
    var groups = {};
    var all = document.body ? document.body.getElementsByTagName('*') : [];
    for (var i = 0; i < all.length; i++) {
      var el = all[i];
      var tag = el.tagName.toLowerCase();
      if (SKIP_TAGS.test(tag) || !el.parentElement) continue;
      if (el.closest('nav,header,footer,aside,form,select,[role="navigation"],[role="menu"],[role="menubar"]')) continue;
      // Classes that name the kind of item, not this one item (drop "post-44642", "is-active", ...).
      var cls = Array.prototype.slice.call(el.classList || []).filter(function (c) { return !/\d/.test(c) && !NOT_KIND.test(c); }).slice(0, 2);
      if (!cls.length && !/^(li|tr|article)$/.test(tag)) continue;
      var s = sel(tag, cls);
      var g = groups[s] || (groups[s] = { base: s, total: 0, linked: 0, chars: 0, parents: [], els: [] });
      g.total++;
      if (el.querySelector('a[href]') || el.closest('a[href]')) g.linked++;
      g.chars += Math.min(text(el).length, 400);
      if (g.parents.indexOf(el.parentElement) < 0) g.parents.push(el.parentElement);
      if (g.els.length < 400) g.els.push(el);
    }
    var out = [];
    for (var k in groups) {
      var gr = groups[k];
      if (gr.total < 3 || gr.total > 400) continue;
      if (gr.linked / gr.total < 0.6 || gr.chars / gr.total < 15) continue;
      if (gr.parents.length > Math.max(3, gr.total / 3)) continue; // one list, not scattered blocks
      out.push(gr);
    }
    // Of nested groups with the same number of items keep the outer one (the card, not its title).
    out = out.filter(function (g1) {
      return !out.some(function (o) {
        return o !== g1 && o.total === g1.total && g1.els.every(function (e) {
          return o.els.some(function (p) { return p !== e && p.contains(e); });
        });
      });
    });
    out.sort(function (a, b) { return b.total * Math.min(b.chars / b.total, 60) - a.total * Math.min(a.chars / a.total, 60); });
    return out.slice(0, 2).map(function (g2) {
      var first = g2.els[0];
      var h = first.querySelector('h1,h2,h3,h4,h5,[class*="title"]');
      return {
        kind: 'items', base: g2.base, total: g2.total, example: text(h || first).slice(0, 70),
        options: [{ selector: g2.base, text: null, label: 'Items', key: 'items', count: g2.total }]
      };
    });
  }

  function matches(opt) {
    var els;
    try { els = document.querySelectorAll(opt.selector); } catch (e) { return 0; }
    if (!opt.text) return els.length;
    var n = 0;
    for (var i = 0; i < els.length; i++) if (text(els[i]) === opt.text) n++;
    return n;
  }

  // ---- "Next page" button ----
  var NEXT_TEXT = /^(›|»|>|→|next|next page|volgende|volgende pagina|meer laden|load more|toon meer|show more|meer)$/i;
  var NEXT_CLASS = /(^|[-_ ])next([-_ ]|$)|caret-right|chevron-right|arrow-right|angle-right/i;
  function disabled(el) {
    return el.matches('[disabled],[aria-disabled="true"],.disabled,.is-disabled') ||
      !!el.closest('[disabled],[aria-disabled="true"],.disabled');
  }
  function visible(el) { var r = el.getBoundingClientRect(); return r.width > 0 && r.height > 0; }
  function findNext() {
    var cands = [];
    var q = document.querySelectorAll('a[rel~="next"],button[rel~="next"],[aria-label]');
    for (var i = 0; i < q.length; i++) {
      var al = q[i].getAttribute('aria-label') || '';
      if (q[i].matches('[rel~="next"]') || /next|volgende|verder/i.test(al)) cands.push(q[i]);
    }
    var all = document.body ? document.body.getElementsByTagName('*') : [];
    for (var j = 0; j < all.length; j++) {
      var el = all[j];
      var c = typeof el.className === 'string' ? el.className : '';
      if (NEXT_CLASS.test(c) || (el.children.length === 0 && NEXT_TEXT.test(text(el)))) cands.push(el);
    }
    for (var k = 0; k < cands.length; k++) {
      var e = cands[k];
      if (!visible(e) || disabled(e)) continue;
      // Pagers that mark the usable arrow with "enabled": skip the arrow without it.
      var peers = e.parentElement ? e.parentElement.querySelectorAll('.enabled') : [];
      if (peers.length && !e.classList.contains('enabled') && !e.closest('.enabled')) continue;
      // Never pick a "previous" arrow.
      if (/prev|left|vorige|terug/i.test((typeof e.className === 'string' ? e.className : '') + ' ' + (e.getAttribute('aria-label') || ''))) continue;
      // A pager made of real links shows its last "next" as plain text: that one does nothing.
      if (!e.closest('a[href],button,[role="button"],[onclick]') && e.parentElement) {
        var links = e.parentElement.querySelectorAll('a[href]');
        var real = false;
        for (var r = 0; r < links.length && !real; r++) real = !/^(#|javascript:)/i.test(links[r].getAttribute('href'));
        if (real) continue;
      }
      return e;
    }
    return null;
  }
  function describe(el) {
    var t = text(el);
    if (t && t.length <= 20) return t;
    var al = el.getAttribute('aria-label');
    if (al) return al;
    return '›';
  }

  window.__PW = {
    // Everything the setup screen needs after "Scan this page".
    discover: function () {
      var cf = classFamilies();
      var labelSet = function (f) { return f.options.map(function (o) { return o.label; }).sort().join('\u0001'); };
      var seen = {};
      cf.sort(function (a, b) { return b.total - a.total; });
      // The same statuses often appear twice (a dot and a text label): keep the bigger group.
      cf = cf.filter(function (f) { var k = labelSet(f); if (seen[k]) return false; seen[k] = true; return true; });
      var classLabels = {};
      cf.forEach(function (f) { f.options.forEach(function (o) { classLabels[o.label] = true; }); });
      // Text groups that only repeat labels already found as classes add nothing.
      var tf = textFamilies().filter(function (f) { return !f.options.every(function (o) { return classLabels[o.label]; }); });
      var fams = cf.concat(tf);
      fams.sort(function (a, b) { return b.total - a.total; });
      // Statuses first when the page has them (status dots on profile tiles); otherwise the list items (news, notices).
      var items = itemFamilies();
      fams = cf.length ? fams.slice(0, 4).concat(items) : items.concat(fams.slice(0, 4));
      fams.forEach(function (f) {
        f.endKey = null;
        f.options.forEach(function (o) { if (!f.endKey && (isEndWord(o.label) || isEndWord(o.key))) f.endKey = o.key; });
      });
      var next = findNext();
      return { url: location.href, title: document.title, families: fams, next: next ? describe(next) : null };
    },
    // opts: [{selector, text}] to count; base: family base selector;
    // endOpt: {selector, text} or null; known: every option seen at setup (for the stop rule)
    count: function (opts, base, endOpt, known) {
      var per = opts.map(matches);
      var sum = per.reduce(function (a, b) { return a + b; }, 0);
      var baseCount = 0;
      try { baseCount = base ? document.querySelectorAll(base).length : 0; } catch (e) {}
      var endCount = endOpt ? matches(endOpt) : 0;
      var knownSum = (known || []).map(matches).reduce(function (a, b) { return a + b; }, 0);
      return { per: per, sum: sum, base: baseCount, end: endCount, known: knownSum, ready: document.readyState };
    },
    // Changes when the list shows other items (used to know a page switch finished).
    signature: function (base) {
      var els = [];
      try { els = document.querySelectorAll(base); } catch (e) {}
      var parts = [];
      for (var i = 0; i < els.length && parts.length < 8; i++) {
        // Walk up to the item (tile/card/row) and use its link, or else its text.
        var node = els[i], a = node.closest('a[href]');
        for (var up = 0; !a && node && up < 8; up++) {
          node = node.parentElement;
          if (node) a = node.querySelector('a[href]');
        }
        parts.push(a ? a.getAttribute('href') : text(node || els[i]).slice(0, 40));
      }
      return parts.join('|') + '#' + els.length;
    },
    hasNext: function () { return !!findNext(); },
    clickNext: function () { var n = findNext(); if (!n) return false; n.click(); return true; }
  };
})();
