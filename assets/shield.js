(function () {
  if (window.__couchwebInstalled) {
    if (window.__couchweb && window.__couchweb.applyTurbo) window.__couchweb.applyTurbo();
    return;
  }
  window.__couchwebInstalled = true;

  const shieldEnabled = () => window.__couchwebShield !== false;
  const turboEnabled = () => window.__couchwebTurbo !== false;

  // 1. Block window.open popups
  const origOpen = window.open;
  try {
    Object.defineProperty(window, 'open', {
      configurable: true,
      writable: true,
      value: function () {
        if (shieldEnabled()) {
          try { window.CouchWebBridge && window.CouchWebBridge.onBlocked('popup', arguments[0] ? String(arguments[0]) : ''); } catch (_) {}
          return null;
        }
        return origOpen.apply(window, arguments);
      }
    });
  } catch (_) {
    window.open = function () { return shieldEnabled() ? null : origOpen.apply(window, arguments); };
  }

  // 2. Intercept _blank anchor clicks on third-party ad overlays
  document.addEventListener('click', function (e) {
    if (!shieldEnabled()) return;
    let el = e.target;
    while (el && el !== document.documentElement) {
      if (el.tagName === 'A' && el.getAttribute('target') === '_blank') {
        const href = el.href || '';
        if (href && /^https?:/i.test(href)) {
          try {
            const targetHost = new URL(href).hostname;
            const curHost = location.hostname;
            if (targetHost && curHost && !targetHost.endsWith(curHost.split('.').slice(-2).join('.'))) {
              e.preventDefault();
              e.stopImmediatePropagation();
              try { window.CouchWebBridge && window.CouchWebBridge.onBlocked('popup', href); } catch (_) {}
              return;
            }
          } catch (_) {}
          el.removeAttribute('target');
        }
      }
      el = el.parentElement;
    }
  }, true);

  // 3. Cosmetic ad cleanup + TV Turbo CSS (kills GPU-choking blur/backdrop-filter on TV SoCs)
  function injectStyle() {
    if (!document.getElementById('__cw_style')) {
      const style = document.createElement('style');
      style.id = '__cw_style';
      style.textContent = [
        'ins.adsbygoogle, [id^="google_ads"], [id*="ad-banner"], [class*="ad-banner"],',
        '[class*="adsbox"], [class*="ad-container"], [id*="taboola"], [class*="taboola"],',
        '[class*="outbrain"], [class*="mgid"], [class*="popunder"], [id*="popunder"],',
        '#disqus_thread, iframe[src*="doubleclick"], iframe[src*="googlesyndication"],',
        'iframe[src*="exoclick"], iframe[src*="adsterra"], iframe[src*="propeller"], iframe[src*="popads"] {',
        '  display: none !important; visibility: hidden !important; pointer-events: none !important;',
        '}'
      ].join('\n');
      (document.head || document.documentElement).appendChild(style);
    }
    applyTurboStyle();
  }

  function applyTurboStyle() {
    let el = document.getElementById('__cw_turbo');
    if (turboEnabled()) {
      if (!el) {
        el = document.createElement('style');
        el.id = '__cw_turbo';
        // Disabling backdrop-filter & heavy idle blur gives massive FPS boost on ARM TV GPUs
        el.textContent = [
          '*, *::before, *::after {',
          '  backdrop-filter: none !important;',
          '  -webkit-backdrop-filter: none !important;',
          '}',
          'html { scroll-behavior: auto !important; }'
        ].join('\n');
        (document.head || document.documentElement).appendChild(el);
      }
    } else if (el) {
      el.remove();
    }
  }

  // 4. Event-driven click-jack overlay sweeper (MutationObserver, zero periodic polling reflows!)
  let sweepTimer = null;
  function scheduleSweep() {
    if (sweepTimer || !shieldEnabled()) return;
    sweepTimer = setTimeout(function () {
      sweepTimer = null;
      sweepOverlays();
    }, 450);
  }

  function sweepOverlays() {
    if (!shieldEnabled() || !document.body) return;
    const vw = window.innerWidth || 1920;
    const vh = window.innerHeight || 1080;
    const children = document.body.children;
    for (let i = 0; i < children.length; i++) {
      const el = children[i];
      if (!el || (el.tagName !== 'DIV' && el.tagName !== 'A' && el.tagName !== 'SPAN')) continue;
      if (el.dataset && el.dataset.cwChecked) continue;
      const st = getComputedStyle(el);
      if (st.position !== 'fixed' && st.position !== 'absolute') {
        if (el.dataset) el.dataset.cwChecked = '1';
        continue;
      }
      const z = parseInt(st.zIndex, 10) || 0;
      if (z < 999) {
        if (el.dataset) el.dataset.cwChecked = '1';
        continue;
      }
      const r = el.getBoundingClientRect();
      if (r.width < vw * 0.7 || r.height < vh * 0.7) continue;
      if (el.querySelector('video, iframe, input, form, nav')) {
        if (el.dataset) el.dataset.cwChecked = '1';
        continue;
      }
      const bg = st.backgroundColor || '';
      const opacity = parseFloat(st.opacity || '1');
      const isTransparent = opacity < 0.15 || bg === 'transparent' || bg === 'rgba(0, 0, 0, 0)';
      const isEmptyAnchor = el.tagName === 'A' && (el.textContent || '').trim().length < 5;
      if (isTransparent || isEmptyAnchor) {
        el.style.setProperty('display', 'none', 'important');
        el.style.setProperty('pointer-events', 'none', 'important');
        try { window.CouchWebBridge && window.CouchWebBridge.onBlocked('overlay', el.href || el.id || 'overlay'); } catch (_) {}
      } else if (el.dataset) {
        el.dataset.cwChecked = '1';
      }
    }
  }

  function startObserver() {
    injectStyle();
    sweepOverlays();
    if (document.body && typeof MutationObserver !== 'undefined') {
      const obs = new MutationObserver(function (mutations) {
        for (let i = 0; i < mutations.length; i++) {
          if (mutations[i].addedNodes && mutations[i].addedNodes.length > 0) {
            scheduleSweep();
            break;
          }
        }
      });
      obs.observe(document.body, { childList: true });
    }
  }

  if (document.readyState === 'loading') {
    document.addEventListener('DOMContentLoaded', startObserver);
  } else {
    startObserver();
  }

  // 5. Universal video finder, timeline reporter & input helpers
  function findVideos(rootDoc, list) {
    try {
      const vids = rootDoc.querySelectorAll('video');
      for (let i = 0; i < vids.length; i++) list.push(vids[i]);
      const frames = rootDoc.querySelectorAll('iframe');
      for (let i = 0; i < frames.length; i++) {
        try {
          if (frames[i].contentDocument) findVideos(frames[i].contentDocument, list);
        } catch (_) {}
      }
    } catch (_) {}
    return list;
  }

  function pickPrimaryVideo() {
    const vids = findVideos(document, []);
    if (!vids.length) return null;
    vids.sort(function (a, b) {
      const aPlaying = (!a.paused && !a.ended) ? 1 : 0;
      const bPlaying = (!b.paused && !b.ended) ? 1 : 0;
      if (aPlaying !== bPlaying) return bPlaying - aPlaying;
      const ar = a.getBoundingClientRect();
      const br = b.getBoundingClientRect();
      return (br.width * br.height) - (ar.width * ar.height);
    });
    return vids[0];
  }

  function findLargestPlayerIframe() {
    const frames = document.querySelectorAll('iframe');
    let best = null;
    let bestArea = 0;
    for (let i = 0; i < frames.length; i++) {
      const r = frames[i].getBoundingClientRect();
      const area = r.width * r.height;
      if (r.width >= 300 && r.height >= 180 && area > bestArea) {
        bestArea = area;
        best = frames[i];
      }
    }
    return best;
  }

  // Report live video timeline to phone remote (lightweight: only fires when a video is present)
  let lastVideoReport = '';
  setInterval(function () {
    if (!window.CouchWebBridge || !window.CouchWebBridge.onVideoState) return;
    const v = pickPrimaryVideo();
    if (!v || !isFinite(v.duration) || v.duration <= 0) {
      if (lastVideoReport !== 'none') {
        lastVideoReport = 'none';
        try { window.CouchWebBridge.onVideoState(false, false, 0, 0); } catch (_) {}
      }
      return;
    }
    const pos = Math.round((v.currentTime || 0) * 1000);
    const dur = Math.round(v.duration * 1000);
    const playing = !v.paused && !v.ended;
    const sig = playing + ':' + Math.round(pos / 1000) + ':' + Math.round(dur / 1000);
    if (sig !== lastVideoReport) {
      lastVideoReport = sig;
      try { window.CouchWebBridge.onVideoState(true, playing, pos, dur); } catch (_) {}
    }
  }, 900);

  function findScrollableAt(xCss, yCss) {
    let el = document.elementFromPoint(xCss, yCss);
    while (el && el !== document.body && el !== document.documentElement) {
      const st = getComputedStyle(el);
      const oy = st.overflowY;
      if ((oy === 'auto' || oy === 'scroll') && el.scrollHeight > el.clientHeight + 8) {
        return el;
      }
      el = el.parentElement;
    }
    return null;
  }

  window.__couchweb = {
    applyTurbo: applyTurboStyle,

    scroll: function (dx, dy, xCss, yCss) {
      const target = findScrollableAt(xCss || 640, yCss || 360);
      if (target) {
        const before = target.scrollTop;
        target.scrollBy(dx, dy);
        if (target.scrollTop !== before) return 'ok';
      }
      window.scrollBy(dx, dy);
      return 'ok';
    },

    pauseAll: function () {
      const vids = findVideos(document, []);
      for (let i = 0; i < vids.length; i++) {
        try { vids[i].pause(); } catch (_) {}
      }
      return 'ok';
    },

    video: function (action, arg) {
      const v = pickPrimaryVideo();
      if (v) {
        if (action === 'toggle') {
          if (v.paused) v.play().catch(function () {});
          else v.pause();
          return 'ok:video';
        }
        if (action === 'seek') {
          const delta = Number(arg) || 0;
          v.currentTime = Math.max(0, Math.min(v.duration || 1e9, v.currentTime + delta));
          return 'ok:video';
        }
        if (action === 'seek_to') {
          const sec = (Number(arg) || 0) / 1000;
          v.currentTime = Math.max(0, Math.min(v.duration || 1e9, sec));
          return 'ok:video';
        }
        if (action === 'mute') {
          v.muted = !v.muted;
          return 'ok:video';
        }
        if (action === 'fullscreen') {
          if (document.fullscreenElement) {
            document.exitFullscreen().catch(function () {});
          } else {
            const target = v.closest('.jwplayer, .video-js, .plyr, [class*="player"]') || v;
            (target.requestFullscreen || v.requestFullscreen || v.webkitRequestFullscreen || function () {}).call(target);
          }
          return 'ok:video';
        }
      }
      const f = findLargestPlayerIframe();
      if (f) {
        if (action === 'fullscreen') {
          if (document.fullscreenElement) {
            document.exitFullscreen().catch(function () {});
            return 'ok:iframe';
          }
          if (f.requestFullscreen) {
            f.requestFullscreen().catch(function () {});
            return 'ok:iframe';
          }
        }
        const r = f.getBoundingClientRect();
        return 'iframe:' + Math.round(r.left + r.width / 2) + ',' + Math.round(r.top + r.height / 2);
      }
      return 'none';
    },

    focusSearch: function () {
      // 1. Try already-visible search input
      const selectors = [
        'input[type="search"]',
        'input[name="q"]',
        'input[name="search"]',
        'input[name="keyword"]',
        'input[placeholder*="search" i]',
        'input[aria-label*="search" i]',
        'input[type="text"]'
      ];
      for (let s = 0; s < selectors.length; s++) {
        const list = document.querySelectorAll(selectors[s]);
        for (let i = 0; i < list.length; i++) {
          const el = list[i];
          const r = el.getBoundingClientRect();
          if (r.width >= 60 && r.height >= 16 && r.top >= -20 && r.top < window.innerHeight) {
            el.scrollIntoView({ block: 'center' });
            el.focus();
            el.click();
            return 'focused';
          }
        }
      }
      // 2. Otherwise click a search toggle button/icon to reveal the search input
      const btnSelectors = [
        'button[aria-label*="search" i]',
        'a[aria-label*="search" i]',
        '[class*="search-btn" i]',
        '[class*="search-icon" i]',
        '[id*="search" i] button',
        'a[href*="/search"]'
      ];
      for (let s = 0; s < btnSelectors.length; s++) {
        const btn = document.querySelector(btnSelectors[s]);
        if (btn) {
          const r = btn.getBoundingClientRect();
          if (r.width > 10 && r.height > 10) {
            btn.click();
            setTimeout(function () {
              const inp = document.querySelector('input[type="search"], input[placeholder*="search" i], input[type="text"]');
              if (inp) inp.focus();
            }, 250);
            return 'opened';
          }
        }
      }
      return 'none';
    },

    typeText: function (text, submit) {
      let el = document.activeElement;
      if (!el || (el.tagName !== 'INPUT' && el.tagName !== 'TEXTAREA' && !el.isContentEditable)) {
        this.focusSearch();
        el = document.activeElement;
      }
      if (!el || (el.tagName !== 'INPUT' && el.tagName !== 'TEXTAREA' && !el.isContentEditable)) {
        const candidates = document.querySelectorAll('input[type="search"], input[type="text"], input:not([type]), textarea');
        for (let i = 0; i < candidates.length; i++) {
          const r = candidates[i].getBoundingClientRect();
          if (r.width > 40 && r.height > 15) { el = candidates[i]; break; }
        }
      }
      if (!el) return 'none';
      el.focus();
      if (el.isContentEditable) {
        el.textContent = text;
        el.dispatchEvent(new Event('input', { bubbles: true }));
      } else if (el.tagName === 'INPUT' || el.tagName === 'TEXTAREA') {
        const proto = el.tagName === 'TEXTAREA' ? HTMLTextAreaElement.prototype : HTMLInputElement.prototype;
        const setter = Object.getOwnPropertyDescriptor(proto, 'value');
        if (setter && setter.set) setter.set.call(el, text);
        else el.value = text;
        el.dispatchEvent(new Event('input', { bubbles: true }));
        el.dispatchEvent(new Event('change', { bubbles: true }));
      } else {
        return 'none';
      }
      if (submit) {
        const form = el.form || (el.closest && el.closest('form'));
        el.dispatchEvent(new KeyboardEvent('keydown', { key: 'Enter', code: 'Enter', keyCode: 13, which: 13, bubbles: true }));
        el.dispatchEvent(new KeyboardEvent('keypress', { key: 'Enter', code: 'Enter', keyCode: 13, which: 13, bubbles: true }));
        el.dispatchEvent(new KeyboardEvent('keyup', { key: 'Enter', code: 'Enter', keyCode: 13, which: 13, bubbles: true }));
        if (form) {
          try { form.requestSubmit ? form.requestSubmit() : form.submit(); } catch (_) {}
        }
      }
      return 'ok';
    },

    clearInput: function () {
      const el = document.activeElement;
      if (el && (el.tagName === 'INPUT' || el.tagName === 'TEXTAREA')) {
        const proto = el.tagName === 'TEXTAREA' ? HTMLTextAreaElement.prototype : HTMLInputElement.prototype;
        const setter = Object.getOwnPropertyDescriptor(proto, 'value');
        if (setter && setter.set) setter.set.call(el, '');
        else el.value = '';
        el.dispatchEvent(new Event('input', { bubbles: true }));
        return 'ok';
      }
      return 'none';
    }
  };
})();
