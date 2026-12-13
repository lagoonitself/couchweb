// The TV understands compact cursor frames and normal JSON commands. Combine
// pointer samples per display frame, never queue a backlog of stale positions.
function initTouchpad({ pad, grip, contact, sendFrame, click }) {
  const fingers = new Map();
  const reducedMotion = matchMedia('(prefers-reduced-motion: reduce)');
  let mode, start, last, bounds;
  let dx = 0, dy = 0, scroll = 0, velocity = 0, frame = 0, lastFrame = 0;

  function flush() {
    if (dx || dy) sendFrame('m:' + dx.toFixed(1) + ',' + dy.toFixed(1));
    if (Math.round(scroll)) sendFrame('s:0,' + Math.round(scroll));
    dx = dy = scroll = 0;
  }

  function tick(now) {
    frame = 0;
    if (!fingers.size && Math.abs(velocity) > .05) {
      const dt = Math.min(32, Math.max(0, now - lastFrame));
      lastFrame = now;
      scroll += velocity * dt;
      velocity *= Math.exp(-dt / 145);
      frame = requestAnimationFrame(tick);
    }
    flush();
  }

  function requestFrame() {
    if (!frame) frame = requestAnimationFrame(tick);
  }

  function cancel() {
    cancelAnimationFrame(frame);
    frame = dx = dy = scroll = velocity = 0;
    fingers.clear();
    pad.classList.remove('tracking');
  }

  function averageY() {
    let y = 0;
    for (const point of fingers.values()) y += point.y;
    return y / fingers.size;
  }

  function mark(point) {
    contact.style.transform = 'translate(' + (point.x - bounds.left) + 'px,' + (point.y - bounds.top) + 'px)';
  }

  function down(e) {
    if (e.button !== 0 || (fingers.size && start.target !== e.currentTarget)) return;
    e.currentTarget.setPointerCapture(e.pointerId);
    velocity = 0;
    const point = { x: e.clientX, y: e.clientY, t: e.timeStamp };
    fingers.set(e.pointerId, point);
    if (fingers.size === 1) {
      start = { ...point, target: e.currentTarget };
      last = point;
      mode = start.target === pad ? 'tap' : 'rail';
      if (mode === 'tap') {
        bounds = pad.getBoundingClientRect();
        mark(point);
        pad.classList.add('tracking');
      }
    } else {
      mode = 'scroll';
      last = { y: averageY(), t: point.t };
      pad.classList.remove('tracking');
    }
  }

  function move(e) {
    if (!fingers.has(e.pointerId)) return;
    const point = { x: e.clientX, y: e.clientY, t: e.timeStamp };
    fingers.set(e.pointerId, point);
    const dt = Math.max(4, point.t - last.t);
    if (mode === 'scroll' || mode === 'rail') {
      // Lifting one of two fingers must never turn the other into a click or a move.
      if (mode === 'scroll' && fingers.size < 2) return;
      const y = averageY();
      const delta = (last.y - y) * (mode === 'rail' ? 2.8 : 2.2);
      scroll += delta;
      last = { y, t: point.t };

      velocity = Math.max(-4, Math.min(4, .6 * velocity + .4 * delta / dt));
    } else {
      mark(point);
      const x = point.x - last.x, y = point.y - last.y;
      const distance = Math.hypot(x, y);
      if (mode === 'tap' && distance < 5) return;
      mode = 'move';
      const gain = Math.min(4, 1.25 + 2.5 * distance / dt);
      dx += x * gain;
      dy += y * gain;
      last = point;
    }
    requestFrame();
  }

  function up(e) {
    if (!fingers.delete(e.pointerId)) return;
    if (fingers.size) {
      if (fingers.size > 1) last = { y: averageY(), t: e.timeStamp };
      return;
    }
    pad.classList.remove('tracking');
    if (mode === 'tap' && e.timeStamp - start.t < 400 &&
        Math.hypot(e.clientX - start.x, e.clientY - start.y) < 5) {
      flush();
      click();
    }
    if (reducedMotion.matches || e.timeStamp - last.t > 80) velocity = 0;
    lastFrame = performance.now();
    requestFrame();
  }

  for (const target of [pad, grip]) {
    target.addEventListener('pointerdown', down);
    target.addEventListener('pointermove', move);
    target.addEventListener('pointerup', up);
    target.addEventListener('pointercancel', cancel);
    target.addEventListener('lostpointercapture', e => {
      if (fingers.has(e.pointerId)) cancel();
    });
    target.addEventListener('contextmenu', e => e.preventDefault());
    target.addEventListener('wheel', e => {
      if (e.ctrlKey) return;
      e.preventDefault();
      velocity = 0;
      scroll += e.deltaY * (e.deltaMode === 1 ? 16 : e.deltaMode === 2 ? 480 : 1);
      requestFrame();
    }, { passive: false });
  }
  // Pointer taps are resolved above. Native keyboard and assistive clicks have detail 0.
  pad.addEventListener('click', e => { if (!e.detail) click(); });
  return cancel;
}

// A short press uses the normal click path, including keyboard activation.
// A hold starts repeating after a delay and suppresses the final click.
function bindRepeatingButton(button, fire) {
  let timer, repeated, pointer;
  function stop() {
    clearTimeout(timer);
    pointer = null;
  }
  function repeat() {
    repeated = true;
    fire();
    timer = setTimeout(repeat, button.hasAttribute('data-volume') ? 180 : 120);
  }
  button.addEventListener('pointerdown', e => {
    if (e.button !== 0 || !e.isPrimary) return;
    stop();
    pointer = e.pointerId;
    repeated = false;
    timer = setTimeout(repeat, 380);
  });
  for (const type of ['pointerup', 'pointerleave', 'pointercancel', 'lostpointercapture']) {
    button.addEventListener(type, e => { if (e.pointerId === pointer) stop(); });
  }
  button.addEventListener('contextmenu', e => e.preventDefault());
  button.addEventListener('click', e => { if (!e.detail || !repeated) fire(); });
  return stop;
}
