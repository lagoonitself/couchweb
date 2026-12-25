import { createHole, smooth } from "./hole.js";

const $ = (s, from = document) => from.querySelector(s), $$ = (s, from = document) => [...from.querySelectorAll(s)];
const still = matchMedia("(prefers-reduced-motion: reduce)").matches, clamp = (x, a = 0, b = 1) => Math.min(b, Math.max(a, x)), mix = (a, b, t) => a + (b - a) * t;
const root = document.documentElement, show = $(".show"), stage = $(".stage"), hero = $(".hero"), words = $$(".words .top"), glass = $(".glass"), remote = $(".remote");

// ---- the big button gives this device its own app
const kinds = { android: "Android", windows: "Windows", mac: "Mac", linux: "Linux" }, mine = root.dataset.on;
if (mine) for (const a of $$(".main-get")) { a.href = "/" + mine; if (!a.classList.contains("small")) a.textContent = "Download for " + kinds[mine]; }

// ---- the TV. Its screens are pictures of the real app, and the remote goes between them as it does there.
const FILMS = ["Sintel", "Tears of Steel", "Big Buck Bunny"], tube = $(".tube"), told = $(".sr"), pictures = { home: $("img", tube) };
function picture(name) {
  if (pictures[name]) return pictures[name];
  const img = new Image(1600, 900); img.alt = ""; img.decoding = "async"; img.src = `/screens/tv-${name}.webp`; tube.append(img); return (pictures[name] = img);
}
let where = "home", film = 0, before = "home", timers = [], touched = false;
const name = () => (where === "row" || where === "film" ? where + film : where);
function look() { const next = picture(name()); next.decode?.().catch(() => {}).then(() => { for (const i of Object.values(pictures)) i.classList.toggle("now", i === pictures[name()]); }); }
function act(key) {
  if (where === "menu") { if (key === "right" || key === "back" || key === "ok") where = before; }
  else if (where === "home") { if (key === "down") { where = "row"; film = 0; } else if (key === "left") { before = where; where = "menu"; } else if (key === "ok") { film = 0; where = "playing"; } }
  else if (where === "row") {
    if (key === "right") film = Math.min(2, film + 1); else if (key === "left" && film) film--; else if (key === "left") { before = where; where = "menu"; } else if (key === "up" || key === "back") where = "home"; else if (key === "ok") where = "film";
  } else if (where === "film") { if (key === "back") where = "row"; else if (key === "ok" && film === 0) where = "playing"; }
  else if (key === "back") where = "film";
  look();
}
const say = () => ({ home: "Home", menu: "The menu", row: FILMS[film] + ", in Continue watching", film: FILMS[film], playing: FILMS[film] + " is playing" })[where];
function press(key) { const b = $(`[data-press=${key}]`, remote); b.classList.add("hit"); remote.classList.add("sent"); setTimeout(() => { b.classList.remove("hit"); remote.classList.remove("sent"); }, 180); act(key); }
remote.addEventListener("click", (e) => { const b = e.target.closest("[data-press]"); if (!b) return; touched = true; stop(); press(b.dataset.press); told.textContent = say(); });
const stop = () => { timers.forEach(clearTimeout); timers = []; };
/** Shows itself once. Whoever takes the remote takes over. */
function demo() { if (touched || still || timers.length) return; where = "home"; look(); ["down", "right", "left", "ok", "ok"].forEach((k, i) => timers.push(setTimeout(() => press(k), 1500 + i * 1250))); }
look(); glass.addEventListener("click", () => glass.classList.toggle("open"));

// ---- where the page is, in screens scrolled
const FALL = [0.04, 0.92], AT = [0.78, 2.0, 3.1, 4.2], PARTS = ["tv", "phone", "computer", "all"]; let part = -1, peek = 0;
function go(n) {
  if (n === part) return; part = n; PARTS.forEach((p, i) => stage.classList.toggle("at-" + p, i === n)); words.forEach((w, i) => { w.classList.toggle("on", i === n); w.classList.toggle("over", i < n); });
  clearTimeout(peek); if (n === 0) { for (const s of ["row0", "row1", "film0", "playing"]) picture(s); demo(); } else stop();
  if (n === 1 && !still) { glass.classList.remove("open"); peek = setTimeout(() => glass.classList.add("open"), 1900); }
  if (n === 3) { glass.classList.remove("open"); where = "home"; look(); }
}

let hole = null, at = scrollY / Math.max(1, innerHeight), last = 0, running = false, onScreen = true;
createHole($("canvas"), still).catch(() => null).then((made) => { hole = made; root.classList.add(made ? "drawn" : "flat"); if (at > 0.3) hole?.settled(); wake(); });
if (!still) {
  const over = (e) => e.target.closest("a, button");
  stage.addEventListener("pointermove", (e) => { if (over(e)) hole?.leave(); else hole?.point(e.clientX, e.clientY); }, { passive: true });
  stage.addEventListener("pointerdown", (e) => { if (!over(e)) { hole?.point(e.clientX, e.clientY); hole?.press(e.clientX, e.clientY); } }, { passive: true });
  for (const k of ["pointerup", "pointercancel"]) addEventListener(k, (e) => { hole?.release(); if (e.pointerType !== "mouse") hole?.leave(); });
  stage.addEventListener("pointerleave", () => hole?.leave());
}
function frame(ms) {
  if (!running) return; const dt = clamp((ms - last) / 1000, 0.001, 0.05), W = stage.clientWidth, H = stage.clientHeight, wide = W >= 768, low = H < 520; last = ms;
  const goal = clamp(scrollY / H, 0, 9); at += (goal - at) * (still ? 1 : 1 - Math.exp(-dt * 14)); const fall = clamp((at - FALL[0]) / (FALL[1] - FALL[0]));
  root.classList.toggle("past", at > 0.3); root.classList.toggle("landed", fall > 0.5); root.classList.toggle("through", fall > 0 && fall < 0.96); root.classList.toggle("beyond", scrollY > show.offsetHeight - H * 0.98);
  const out = smooth(0, 0.3, fall); hero.style.opacity = 1 - out; hero.style.visibility = out >= 1 ? "hidden" : ""; hero.style.transform = still ? "" : `translateY(${(-out * 6).toFixed(2)}vh)`;
  go(AT.findLastIndex((a) => at >= a));
  if (hole) {
    const inside = smooth(0.86, 1, fall), top = H * (low ? 0.23 : wide ? 0.36 : 0.31);
    Object.assign(hole.place, { x: W / 2, y: mix(top, H * 0.56, inside), wide: wide ? H * 0.21 : Math.min(W * 0.45, H * 0.24), from: low ? 0.3 : wide ? 0.5 : 0.47, to: low ? 0.5 : wide ? 0.7 : 0.63 });
    hole.see.fall = still ? (fall > 0.3 ? 1 : 0) : fall; hole.see.rings = 0.1 * smooth(0.7, 1, fall) * (1 - smooth(4.6, 5.1, at)); if (!still) hole.see.travel += dt * 0.5; hole.frame(dt);
  }
  if (still && Math.abs(goal - at) < 0.001) { running = false; return; } requestAnimationFrame(frame);
}
function wake() { if (running || !onScreen || document.hidden) return; running = true; last = performance.now(); requestAnimationFrame(frame); }
new IntersectionObserver(([e]) => { onScreen = e.isIntersecting; root.classList.toggle("beyond", scrollY > show.offsetHeight - innerHeight * 1.06); if (onScreen) wake(); else { running = false; stop(); root.classList.add("past"); } }).observe(stage);
document.addEventListener("visibilitychange", () => (document.hidden ? (running = false) : wake())); addEventListener("scroll", wake, { passive: true }); addEventListener("resize", () => { hole?.resize(); wake(); });
matchMedia("(prefers-reduced-motion: reduce)").addEventListener("change", () => location.reload()); wake();

// ---- the rest comes up one thing after another
const seen = new IntersectionObserver((all) => { for (const e of all) if (e.isIntersecting) { e.target.classList.add("seen"); seen.unobserve(e.target); } }, { rootMargin: "0px 0px -8% 0px" });
for (const x of $$(".extra .say, .extra .pic, .lead, .ontv, dl > div")) { x.classList.add("later"); seen.observe(x); }
