'use strict'
// Desktop layer for the v9 library page (loaded by electron/preload-library.js; index.html itself is unchanged).
// Draws what Android showed as native views (resolver overlay, choice dialogs, toasts) and adds mouse affordances.
;(() => {
  const bridge = window.freedooomDesktop
  if (!bridge) return
  const make = (tag, cls, parent, text) => {
    const n = document.createElement(tag)
    if (cls) n.className = cls
    if (text != null) n.textContent = text
    if (parent) parent.appendChild(n)
    return n
  }

  // ---------------------------------------------------------------- resolver overlay
  const resolver = make('div', 'fd-overlay fd-resolver', document.body)
  resolver.hidden = true
  const rBox = make('div', 'box', resolver)
  make('div', 'spin', rBox)
  const rTitle = make('h2', '', rBox)
  const rStatus = make('div', 'status', rBox)
  const rDetail = make('div', 'detail', rBox)
  const rCancel = make('button', 'cancel', rBox, 'Cancel')
  const rHint = make('div', 'hint', rBox)
  rCancel.onclick = () => bridge.cmd({ cmd: 'back' })
  let focusBeforeOverlay = null

  function showResolver(ev) {
    if (!ev.show) {
      if (!resolver.hidden) {
        resolver.hidden = true
        if (focusBeforeOverlay?.isConnected && dialogs.hidden) focusBeforeOverlay.focus({ preventScroll: true })
      }
      return
    }
    if (resolver.hidden) {
      focusBeforeOverlay = document.activeElement
      resolver.hidden = false
      rCancel.focus({ preventScroll: true })
    }
    if (ev.title != null) rTitle.textContent = ev.title
    if (ev.status != null) rStatus.textContent = ev.status
    if (ev.detail != null) rDetail.textContent = ev.detail
    if (ev.hint != null) rHint.textContent = ev.hint
  }

  // ---------------------------------------------------------------- choice dialogs
  const dialogs = make('div', 'fd-overlay fd-dialog', document.body)
  dialogs.hidden = true
  let dialogId = 0
  function answer(choice) {
    if (!dialogId) return
    const id = dialogId
    dialogId = 0
    dialogs.hidden = true
    bridge.cmd({ cmd: 'dialog', id, choice })
    if (resolver.hidden && focusBeforeOverlay?.isConnected) focusBeforeOverlay.focus({ preventScroll: true })
  }
  function showDialog(ev) {
    if (ev.close) {
      if (ev.id === dialogId) { dialogId = 0; dialogs.hidden = true }
      return
    }
    if (dialogs.hidden && resolver.hidden) focusBeforeOverlay = document.activeElement
    dialogId = ev.id
    dialogs.replaceChildren()
    const box = make('div', 'box', dialogs)
    box.setAttribute('role', 'dialog')
    box.setAttribute('aria-modal', 'true')
    make('h2', '', box, ev.title || '')
    if (ev.message) make('p', '', box, ev.message)
    const opts = make('div', 'opts', box)
    ;(ev.options || []).forEach((label, i) => { make('button', '', opts, label).onclick = () => answer(i) })
    make('button', 'cancel', opts, 'Cancel').onclick = () => answer(-1)
    dialogs.hidden = false
    opts.querySelector('button')?.focus({ preventScroll: true })
  }
  dialogs.addEventListener('mousedown', e => { if (e.target === dialogs) answer(-1) })

  // ---------------------------------------------------------------- toasts
  let toastNode = null
  function toast(text) {
    toastNode?.remove()
    toastNode = make('div', 'fd-toast', document.body, text)
    const node = toastNode
    setTimeout(() => node.remove(), 3500)
  }

  bridge.on(ev => {
    if (ev.event === 'resolver') showResolver(ev)
    else if (ev.event === 'dialog') showDialog(ev)
    else if (ev.event === 'toast') toast(ev.text || '')
  })

  // ---------------------------------------------------------------- keyboard
  window.addEventListener('keydown', e => {
    if (!dialogs.hidden) {
      const buttons = [...dialogs.querySelectorAll('button')]
      const i = buttons.indexOf(document.activeElement)
      if (e.key === 'Escape' || e.key === 'Backspace' || e.key === 'BrowserBack') answer(-1)
      else if (e.key === 'ArrowDown' || e.key === 'ArrowRight' || (e.key === 'Tab' && !e.shiftKey)) buttons[(i + 1) % buttons.length]?.focus()
      else if (e.key === 'ArrowUp' || e.key === 'ArrowLeft' || (e.key === 'Tab' && e.shiftKey)) buttons[(i - 1 + buttons.length) % buttons.length]?.focus()
      else if (e.key === 'Enter' || e.key === ' ') { if (i >= 0) buttons[i].click() }
      else return
      e.preventDefault()
      e.stopImmediatePropagation()
      return
    }
    if (!resolver.hidden && !(e.key === 'F11' || e.key === 'f' || e.key === 'F')) {
      const onCancel = document.activeElement === rCancel
      if (e.key === 'Escape' || e.key === 'Backspace' || e.key === 'BrowserBack') { if (!e.repeat) bridge.cmd({ cmd: 'back' }) }
      else if (e.key === 'Enter' || e.key === ' ') { if (!e.repeat) bridge.cmd({ cmd: onCancel && e.key === ' ' ? 'back' : 'ok' }) }
      else if (e.key === 'Tab') { rCancel.focus(); }
      e.preventDefault()
      e.stopImmediatePropagation()
      return
    }
    const typing = e.target && (e.target.tagName === 'INPUT' || e.target.isContentEditable)
    if (e.key === 'F11' || (!typing && (e.key === 'f' || e.key === 'F') && !e.ctrlKey && !e.metaKey && !e.altKey)) {
      e.preventDefault()
      e.stopImmediatePropagation()
      bridge.window('fullscreen')
    }
  }, true)

  // ---------------------------------------------------------------- mouse
  // A click on a tile opens it straight away; keep mousedown from focusing it first, which would start the
  // TV-style expanding preview and move the row under the pointer.
  document.addEventListener('mousedown', e => {
    if (e.button === 0 && e.target.closest?.('.strip .poster:not(.spot)')) e.preventDefault()
    if (e.button === 3) { e.preventDefault(); document.dispatchEvent(new KeyboardEvent('keydown', { key: 'Escape', bubbles: true })) }
  }, true)
  // Mouse "back" button.
  window.addEventListener('mouseup', e => { if (e.button === 3 || e.button === 4) e.preventDefault() })

  const back = make('button', 'fd-detail-back', document.body)
  back.title = 'Back (Esc)'
  back.setAttribute('aria-label', 'Back to previous page')
  back.innerHTML = '<svg width="22" height="22" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2.3" stroke-linecap="round"><path d="M6 6l12 12M18 6L6 18"/></svg>'
  back.onclick = () => goBack()

  // Rail arrows over the hovered row.
  const prev = make('button', 'fd-rail-arrow prev', document.body)
  const next = make('button', 'fd-rail-arrow next', document.body)
  prev.innerHTML = '<svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2.6" stroke-linecap="round" stroke-linejoin="round"><path d="M15 5l-7 7 7 7"/></svg>'
  next.innerHTML = '<svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2.6" stroke-linecap="round" stroke-linejoin="round"><path d="M9 5l7 7-7 7"/></svg>'
  prev.tabIndex = next.tabIndex = -1
  prev.setAttribute('aria-label', 'Scroll left')
  next.setAttribute('aria-label', 'Scroll right')
  let railStrip = null
  let arrowRaf = 0
  let arrowPending = null
  function scheduleArrows(strip) {
    arrowPending = strip
    if (arrowRaf) return
    arrowRaf = requestAnimationFrame(() => {
      arrowRaf = 0
      placeArrows(arrowPending)
    })
  }
  function placeArrows(strip) {
    railStrip = strip
    if (!strip?.isConnected || strip.closest('[inert],[hidden]')) { prev.classList.remove('on'); next.classList.remove('on'); return }
    // Batch all geometry reads before style writes so scrolling/hover never forces synchronous reflow.
    const r = strip.getBoundingClientRect()
    const page = strip.closest('main,aside')
    const pr = page ? page.getBoundingClientRect() : { top: 0, bottom: innerHeight }
    const sl = strip.scrollLeft
    const cw = strip.clientWidth
    const sw = strip.scrollWidth
    const top = Math.max(r.top, pr.top)
    const height = Math.min(r.bottom, pr.bottom) - top
    if (height < 40) { prev.classList.remove('on'); next.classList.remove('on'); return }
    const arrowW = Math.max(34, innerWidth * 0.034)
    const showPrev = sl > 4
    const showNext = sl + cw < sw - innerWidth * 0.5
    const prevX = Math.max(0, r.left)
    const nextX = Math.min(r.right, innerWidth) - arrowW
    prev.style.height = height + 'px'
    next.style.height = height + 'px'
    prev.style.transform = `translate3d(${prevX}px,${top}px,0)`
    next.style.transform = `translate3d(${nextX}px,${top}px,0)`
    prev.classList.toggle('on', showPrev)
    next.classList.toggle('on', showNext)
  }
  new MutationObserver(() => scheduleArrows(null)).observe(document.querySelector('aside'), { attributes: true, attributeFilter: ['hidden'] })
  window.addEventListener('resize', () => scheduleArrows(railStrip), { passive: true })
  let lastMove = 0
  document.addEventListener('mousemove', e => {
    const now = performance.now()
    if (now - lastMove < 40) return
    lastMove = now
    if (e.target === prev || e.target === next || prev.contains(e.target) || next.contains(e.target)) return
    const strip = e.target.closest?.('.strip')
    if (strip !== railStrip || strip) scheduleArrows(strip)
  }, { passive: true })
  document.addEventListener('mouseleave', () => scheduleArrows(null), { passive: true })
  document.addEventListener('scroll', () => { if (railStrip) scheduleArrows(railStrip) }, { capture: true, passive: true })
  function page(dir) {
    if (!railStrip) return
    const step = Math.max(200, railStrip.clientWidth * 0.72) * dir
    railStrip.scrollBy({ left: step, behavior: 'smooth' })
    setTimeout(() => scheduleArrows(railStrip), 420)
  }
  prev.addEventListener('mousedown', e => e.preventDefault())
  next.addEventListener('mousedown', e => e.preventDefault())
  prev.onclick = () => page(-1)
  next.onclick = () => page(1)

  // Only attach a non-passive wheel listener while Shift is held so normal scrolling stays 100% on the compositor thread.
  let shiftWheelActive = false
  function onShiftWheel(e) {
    if (!e.shiftKey) return
    const strip = e.target.closest?.('.strip')
    if (!strip || Math.abs(e.deltaX) > Math.abs(e.deltaY)) return
    e.preventDefault()
    strip.scrollLeft += e.deltaY
  }
  function setShiftWheel(on) {
    if (on === shiftWheelActive) return
    shiftWheelActive = on
    if (on) document.addEventListener('wheel', onShiftWheel, { passive: false })
    else document.removeEventListener('wheel', onShiftWheel, { passive: false })
  }
  window.addEventListener('keydown', e => { if (e.key === 'Shift') setShiftWheel(true) }, { passive: true })
  window.addEventListener('keyup', e => { if (e.key === 'Shift') setShiftWheel(false) }, { passive: true })
  window.addEventListener('blur', () => setShiftWheel(false), { passive: true })
})()
