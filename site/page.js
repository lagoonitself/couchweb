import { openRoom } from "./room.js";

const root = document.documentElement, moving = root.classList.contains("moving");
const find = (what, inside = document) => inside.querySelector(what), all = (what, inside = document) => [...inside.querySelectorAll(what)];

/* The main buttons give the visitor's own version. */
const kinds = { android: ["/android", "Download for Android"], windows: ["/windows", "Download for Windows"], mac: ["/mac", "Download for Mac"], linux: ["/linux", "Download for Linux"], tv: ["/tv", "Download for this TV"] }[root.dataset.on];
if (kinds) for (const link of all(".get-it")) { link.href = kinds[0]; if (!link.classList.contains("small")) link.textContent = kinds[1]; else link.setAttribute("aria-label", kinds[1]); }

const between = (value, from, to) => Math.min(1, Math.max(0, (value - from) / (to - from)));
const ease = (t) => t * t * (3 - 2 * t);

const opening = find(".opening"), again = find(".room"), words = find(".words"), pick = find(".pick"), install = find(".install"), off = find(".bedside .after"), bedside = find(".bedside");
const canvas = document.createElement("canvas");
canvas.setAttribute("aria-hidden", "true");

/* The number on the TV, drawn like a page of the app: white on black. */
const number = () => {
  const drawn = document.createElement("canvas"); drawn.width = 1120; drawn.height = 630;
  const pen = drawn.getContext("2d");
  pen.fillStyle = "#0b0b0b"; pen.fillRect(0, 0, 1120, 630);
  pen.fillStyle = "#fff"; pen.textAlign = "center"; pen.textBaseline = "middle";
  pen.font = "500 44px 'Google Sans'"; pen.globalAlpha = .72; pen.fillText("Type this in Downloader", 560, 200);
  pen.globalAlpha = 1; pen.font = "700 212px 'Google Sans'"; pen.fillText("6376406", 560, 355);
  return drawn;
};

const reel = ["b0", "t0", "s0", "b1", "t1", "s3"], films = { s: ["s0", "s1", "s2", "s3"], t: ["t0", "t1", "t2"], b: ["b0", "b1", "b3", "b2"] };
const SHOT = 2.8;
let film = "b", shot = 0, since = 0, lampOn = false, lamp = 0, playing = "", before = "", changed = -9;

async function start() {
  const room = await openRoom(canvas);
  if (!room) { root.classList.remove("moving"); return; }
  let host = null, shown = 0, clock = performance.now(), slow = 0, lean = [0, 0], wish = [0, 0], dirty = true;
  const stageOf = (section) => find(".stage", section);
  const move = async (section) => {
    if (host === section) return;
    host = section; shown = -1; canvas.classList.remove("on");
    stageOf(section).insertBefore(canvas, find(".still", section).nextSibling);
    await room.fit(); dirty = true;
  };
  const progress = (section) => { const box = section.getBoundingClientRect(); return between(-box.top, 0, box.height - innerHeight || 1); };
  const visible = (section) => { const box = section.getBoundingClientRect(); return box.bottom > 0 && box.top < innerHeight; };

  /* Shows a picture on the TV. A film changes from shot to shot with a cut, as films do. */
  const play = (name, time) => { if (name === playing) return; if (!room.picture(name).made) return; before = playing || name; playing = name; changed = time; };

  const tick = (stamp) => {
    requestAnimationFrame(tick);
    const section = visible(opening) ? opening : visible(again) ? again : null;
    if (!section || document.hidden) return;
    if (section !== host) { move(section); return; }
    const time = stamp / 1000, step = Math.min(.05, (stamp - clock) / 1000), gap = stamp - clock; clock = stamp;
    const target = progress(section);
    if (shown < 0) shown = target;
    shown += (target - shown) * (1 - Math.exp(-step * 9));
    for (const way of [0, 1]) lean[way] += (wish[way] - lean[way]) * (1 - Math.exp(-step * 4));
    const now = { time, lean, step: 0, lamp: 1, tv: 0 };

    if (section === opening) {
      const p = shown;
      now.lamp = 1 - ease(between(p, .02, .3)); now.tv = ease(between(p, .24, .34));
      now.step = ease(between(p, .36, .84)); now.near = between(p, .7, .86); now.fade = 1 - (room.shape === "d" ? 1 : .72) * between(p, .72, .88);
      if (now.tv === 0) { playing = before = "b0"; changed = time; }
      else if (p > .76) play("app", time);
      else if (!reel.includes(playing) || time - changed > SHOT) play(reel[playing === "app" ? 0 : (reel.indexOf(playing) + 1) % reel.length], time);
      const seat = room.place([0, .55, 2.82], 0), here = room.place([0, .55, 2.82], now.step), leave = between(target, .1, .3);
      words.style.opacity = 1 - leave; words.style.visibility = leave === 1 ? "hidden" : "";
      if (seat && here) words.style.transform = `translate3d(0,${(here.y - seat.y) * innerHeight - leave * 14}px,0)`;
    } else {
      const p = shown, end = ease(between(p, .42, .72));
      lamp += ((lampOn ? 1 : 0) - lamp) * (1 - Math.exp(-step * 7));
      now.lamp = Math.max(lamp, end); now.tv = 1;
      if (end > .5) play("code", time);
      else if (!films[film].includes(playing)) { shot = 0; play(films[film][0], time); }
      else if (time - changed > SHOT) { shot = (shot + 1) % films[film].length; play(films[film][shot], time); }
      const first = between(target, .36, .5), second = between(target, .56, .7);
      pick.style.opacity = 1 - first; pick.style.visibility = first === 1 ? "hidden" : ""; install.style.opacity = second; install.style.visibility = second === 0 ? "hidden" : "visible";
    }
    /* A still picture on a screen is dead, so each shot drifts a little. Light from a TV never holds quite still either. */
    const age = time - changed, still = playing === "app" || playing === "code";
    now.now = before || playing; now.next = playing; now.blend = between(age, 0, playing === "app" ? .5 : .09);
    now.zoom = 1.06; now.zoomNext = still ? 1 : 1.015 + age * .012;
    if (!still) now.tv *= .965 + .035 * Math.sin(time * 5.1) * Math.sin(time * 2.3);
    if (room.draw(now)) canvas.classList.add("on");
    /* A slow device gets a smaller picture rather than a stutter. */
    slow = gap > 26 && gap < 200 ? slow + 1 : Math.max(0, slow - .5);
    if (slow > 40) { slow = 0; room.slower(); }
  };

  await document.fonts.load("700 20px 'Google Sans'");
  room.own("code", number(), [[.10, .09, .08], [.22, .20, .18], [.10, .09, .08]]);
  if (moving) { await room.picture("b0").ready; playing = before = "b0"; }
  addEventListener("resize", () => { if (host) room.fit().then(() => { dirty = true; }); });
  if (moving && matchMedia("(hover: hover) and (pointer: fine)").matches) addEventListener("pointermove", (event) => { wish = [(event.clientX / innerWidth - .5) * .22, (.5 - event.clientY / innerHeight) * .1]; }, { passive: true });
  const soon = () => { for (const name of [...reel, "app"]) room.picture(name); };
  if (moving) (window.requestIdleCallback ?? setTimeout)(soon);
  new IntersectionObserver(([seen], watch) => { if (!seen.isIntersecting) return; watch.disconnect(); for (const list of Object.values(films)) for (const name of list) room.picture(name).ready.then(() => { dirty = true; }); }, { rootMargin: "150% 0px" }).observe(again);
  all("[data-film]").forEach((button) => button.addEventListener("click", () => { film = button.dataset.film; all("[data-film]").forEach((one) => one.setAttribute("aria-pressed", one === button)); dirty = true; }));
  find(".switch").addEventListener("click", (event) => { lampOn = !lampOn; event.currentTarget.setAttribute("aria-pressed", lampOn); dirty = true; });
  if (moving) requestAnimationFrame(tick);
  else {
    /* Without motion only the second room is live, and it is drawn once for each choice. */
    const calm = () => {
      requestAnimationFrame(calm);
      const name = films[film][0];
      if (!dirty || host !== again || !room.picture(name).made) return;
      if (room.draw({ time: 0, lean, step: 0, lamp: lampOn ? 1 : 0, tv: 1, now: name, next: name, blend: 1 })) { canvas.classList.add("on"); dirty = false; }
    };
    new IntersectionObserver(([seen], watch) => { if (seen.isIntersecting) { watch.disconnect(); move(again); calm(); } }, { rootMargin: "50% 0px" }).observe(again);
  }
}

/* Once past the opening, the bar gets a shade so words can pass under it. */
new IntersectionObserver(([seen]) => root.classList.toggle("past", !seen.isIntersecting), { rootMargin: "-90px 0px 0px" }).observe(opening);

/* The bedside lamp goes out as you pass it. */
if (moving) {
  let waiting = false;
  const dim = () => { waiting = false; const box = bedside.getBoundingClientRect(); if (box.bottom < 0 || box.top > innerHeight) return; off.style.opacity = ease(between((innerHeight - box.top) / (innerHeight + box.height), .52, .68)); };
  addEventListener("scroll", () => { if (!waiting) { waiting = true; requestAnimationFrame(dim); } }, { passive: true });
  dim();
}
start();
