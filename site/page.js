import { openRoom } from "./room.js";

const root = document.documentElement, moving = root.classList.contains("moving");
const find = (what, inside = document) => inside.querySelector(what), all = (what, inside = document) => [...inside.querySelectorAll(what)];

/* The main buttons give the visitor's own version. */
const kinds = { android: ["/android", "Download for Android"], windows: ["/windows", "Download for Windows"], mac: ["/mac", "Download for Mac"], linux: ["/linux", "Download for Linux"], tv: ["/tv", "Download for this TV"] }[root.dataset.on];
if (kinds) for (const link of all(".get-it")) { link.href = kinds[0]; if (!link.classList.contains("small")) link.textContent = kinds[1]; else link.setAttribute("aria-label", kinds[1]); }

const between = (value, from, to) => Math.min(1, Math.max(0, (value - from) / (to - from)));
const ease = (t) => t * t * (3 - 2 * t);
/* Starts and lands softer, for the camera. */
const glide = (t) => t * t * t * (t * (6 * t - 15) + 10);
/* In from a to b, out from c to d. */
const stay = (p, a, b, c = 1e9, d = 1e9) => ease(between(p, a, b)) * (1 - ease(between(p, c, d)));

/* The night, in hundredths of the window's height. One list, so the order and the lengths are easy to change. */
const T = {
  dim: [4, 46], tvOn: [38, 58], sofa: [54, 68, 100, 114], toTv: [98, 178], app: [160, 170], resume: [212, 224], intoFilm: [212, 240],
  night: 241, fromPhone: [243, 306], lampOut: [312, 338], sleep: [322, 340], asleep: [334, 350, 420, 432], wake: [346, 362], toPhone: [426, 486], play: [438, 450],
  card: [474, 488, 512, 518], names: 518, each: 30, desk: 700, fromDesk: [702, 762], taken: [750, 766, 812, 824], home: [768, 780],
  crane: [818, 896], pick: [888, 902, 956, 968], lampUp: [962, 992], install: [986, 1000], end: 1040,
};
const NAMES = ["te", "ta", "hi", "ml", "kn", "en"];
root.style.setProperty("--length", T.end);

const nightly = find(".night"), stage = find(".stage"), beat = (name) => find(`.${name} .words`);
const words = { hello: beat("hello"), sofa: beat("sofa"), asleep: beat("asleep"), card: beat("tongues"), desk: beat("desk"), pick: beat("pick"), install: beat("install") };
const names = all(".names span"), under = find(".under"), tongues = find(".tongues");
const canvas = document.createElement("canvas");
canvas.setAttribute("aria-hidden", "true");

/* The number on the TV, drawn like a page of the app: white on black. */
const number = () => {
  const drawn = document.createElement("canvas"); drawn.width = 1600; drawn.height = 900;
  const pen = drawn.getContext("2d");
  pen.fillStyle = "#0b0b0b"; pen.fillRect(0, 0, 1600, 900);
  pen.fillStyle = "#fff"; pen.textAlign = "center"; pen.textBaseline = "middle";
  pen.font = "500 62px 'Google Sans'"; pen.globalAlpha = .72; pen.fillText("Type this in Downloader", 800, 286);
  pen.globalAlpha = 1; pen.font = "700 302px 'Google Sans'"; pen.fillText("6376406", 800, 508);
  return drawn;
};

const reel = ["b0", "t0", "s0", "b1", "t1", "s3"], films = { s: ["s0", "s1", "s2", "s3"], t: ["t0", "t1", "t2"], b: ["b0", "b1", "b3", "b2"] };
const SHOT = 2.8;
let film = "b", lampOn = false;

/* What a screen shows. A film goes from shot to shot with a cut, as films do; pages of the app come in softly. */
class Player {
  constructor(first) { this.now = this.next = first; this.at = -9; this.soft = .09; this.blend = 1; this.zoom = this.zoomNext = 1; }
  play(room, name, time, soft = .09) { if (name === this.next || !room.picture(name).made) return; this.now = this.next; this.next = name; this.at = time; this.soft = soft; }
  /* A still picture on a screen is dead, so each shot drifts a little. */
  run(time, drift = true) { const age = time - this.at; this.blend = between(age, 0, this.soft); this.zoom = this.zoomNext; this.zoomNext = drift ? 1.012 + Math.min(age, 8) * .009 : 1; return this; }
}

async function start() {
  const room = await openRoom(canvas);
  if (!room) { root.classList.remove("moving"); return; }
  await document.fonts.load("700 20px 'Google Sans'");
  const code = [[.10, .09, .08], [.22, .20, .18], [.10, .09, .08]];
  return moving ? travel(room, code) : calm(room, code);
}

/* Without motion only the last room is live, and it is drawn once for each choice. */
function calm(room) {
  const live = find(".live"), player = new Player("b0"); let dirty = true;
  const draw = () => {
    const name = films[film][0]; if (!dirty || !room.picture(name).made) return;
    player.now = player.next = name; player.blend = 1; player.zoom = player.zoomNext = 1;
    if (room.draw({ set: "room", step: 0, lamp: lampOn ? 1 : 0, tv: 1, main: player, lean: [0, 0], time: 0 })) { canvas.classList.add("on"); dirty = false; }
  };
  new IntersectionObserver(async ([seen], watch) => {
    if (!seen.isIntersecting) return; watch.disconnect();
    live.append(canvas); await room.fit();
    for (const list of Object.values(films)) room.picture(list[0]).ready.then(draw);
    addEventListener("resize", () => room.fit().then(() => { dirty = true; draw(); }));
    choices(() => { dirty = true; draw(); }); draw();
  }, { rootMargin: "60% 0px" }).observe(live);
}

function choices(changed) {
  all("[data-film]").forEach((button) => button.addEventListener("click", () => { film = button.dataset.film; all("[data-film]").forEach((one) => one.setAttribute("aria-pressed", one === button)); changed(); }));
  find(".switch").addEventListener("click", (event) => { lampOn = !lampOn; event.currentTarget.setAttribute("aria-pressed", lampOn); changed(); });
}

function show(element, amount, move = 0) {
  element.style.opacity = amount; element.style.transform = move ? `translate3d(0,${move}px,0)` : "";
  element.style.pointerEvents = amount > .5 ? "auto" : "none";
}

async function travel(room, code) {
  stage.insertBefore(canvas, stage.children[1]);
  await room.fit();
  const tv = new Player("b0"), hand = new Player("face"), computer = new Player("en");
  let shown = -1, clock = performance.now(), slow = 0, lamp = 0, lean = [0, 0], wish = [0, 0], count = 0;
  const now = () => (scrollY - nightly.offsetTop) / innerHeight * 100;

  /* Pictures are fetched a little before they are needed, in the order of the night. */
  const later = (from, get) => ({ from, get, done: false });
  const needs = [
    later(-1, () => { room.furnish("room"); room.picture("b0"); }), later(0, () => [...reel, "app", "face"].forEach(room.picture)),
    later(20, () => { room.furnish("night"); room.picture("phone"); room.picture("mist"); }), later(240, () => NAMES.forEach(room.picture)),
    later(400, () => { room.furnish("desk"); room.picture("computer"); }), later(560, () => Object.values(films).flat().forEach(room.picture)),
  ];
  let idle = false;
  const fetchFor = (p) => { for (const need of needs) if (!need.done && p >= need.from) { need.done = true; need.get(); } };
  fetchFor(-1); room.own("code", number(), code);
  const calmly = window.requestIdleCallback ?? ((run) => setTimeout(run, 600)); calmly(() => { idle = true; });

  const speak = (p) => {
    /* The words follow the page itself, not the smoothed camera, so they are always where the scroll says. */
    const seat = room.place([0, .55, 2.82], 0), here = room.place([0, .55, 2.82], glide(between(p, ...T.toTv))), sink = seat && here ? (here.y - seat.y) * innerHeight : 0;
    const hello = 1 - ease(between(p, 12, 34));
    show(words.hello, hello, (1 - hello) * -14); show(words.sofa, stay(p, ...T.sofa), sink);
    show(words.asleep, stay(p, ...T.asleep)); show(words.card, stay(p, ...T.card)); show(words.desk, stay(p, ...T.taken));
    show(words.pick, stay(p, ...T.pick)); show(words.install, stay(p, ...T.install));
    const turn = (p - T.names) / T.each, last = NAMES.length;
    names.forEach((name, i) => { const age = turn - i, on = between(age, 0, .06) * (1 - between(age, i === last - 1 ? .9 : .94, 1)); name.style.opacity = on; name.style.scale = on ? .985 + between(age, 0, 1) * .03 : ""; });
    under.style.opacity = stay(p, T.names - 4, T.names + 4, T.desk - 6, T.desk); tongues.style.setProperty("--shade", stay(p, T.card[0], T.card[1], T.desk - 6, T.desk));
    stage.style.setProperty("--end", between(p, T.crane[1], T.crane[1] + 20));
  };

  const tick = (stamp) => {
    requestAnimationFrame(tick);
    const target = now();
    if (document.hidden || target > T.end + 100) return;
    fetchFor(idle ? target : Math.min(target, -1));
    const time = stamp / 1000, gap = stamp - clock, step = Math.min(.05, gap / 1000); clock = stamp;
    if (shown < 0 || Math.abs(target - shown) > 220) shown = target; /* a jump by a link is a cut, not a flight */
    shown += (target - shown) * (1 - Math.exp(-step * 8)); if (Math.abs(target - shown) < .01) shown = target;
    for (const way of [0, 1]) lean[way] += (wish[way] - lean[way]) * (1 - Math.exp(-step * 4));
    const p = shown, scene = { time, lean };
    speak(target);

    if (p < T.night) {
      if (p < T.tvOn[0]) { if (tv.next !== "b0") { tv.now = tv.next = "b0"; } tv.at = time; }
      else if (p > T.resume[0]) tv.play(room, "face", time, .5);
      else if (p > T.app[0]) tv.play(room, "app", time, .5);
      else if (!reel.includes(tv.next)) tv.play(room, "b0", time);
      else if (time - tv.at > SHOT) tv.play(room, reel[(reel.indexOf(tv.next) + 1) % reel.length], time);
      Object.assign(scene, { set: "room", main: tv.run(time, tv.next !== "app"), step: glide(between(p, ...T.toTv)) + glide(between(p, ...T.intoFilm)), lamp: 1 - ease(between(p, ...T.dim)), tv: ease(between(p, ...T.tvOn)), fade: 1 - (room.shape === "d" ? 1 : .7) * ease(between(p, T.app[0], T.toTv[1])) });
    } else if (p < T.desk) {
      const name = Math.floor((p - T.names) / T.each);
      if (name >= 0) hand.play(room, NAMES[Math.min(name, NAMES.length - 1)], time, .06);
      else if (p > T.play[0]) hand.play(room, "mist", time, .5); else if (p > T.sleep[1]) hand.play(room, "phone", time, .01); else hand.play(room, "face", time, .01);
      const asleep = 1 - ease(between(p, ...T.sleep)) + ease(between(p, ...T.wake));
      Object.assign(scene, { set: "night", main: hand.run(time, hand.next !== "phone"), step: 1 - glide(between(p, ...T.fromPhone)) + .1 * ease(between(p, T.wake[0], T.toPhone[0])) + .9 * glide(between(p, ...T.toPhone)), lamp: 1 - ease(between(p, ...T.lampOut)), screen: asleep });
    } else {
      const end = ease(between(p, ...T.lampUp)), craned = between(p, ...T.crane), list = films[film];
      lamp += ((lampOn ? 1 : 0) - lamp) * (1 - Math.exp(-step * 7));
      if (end > .5) tv.play(room, "code", time); else if (!list.includes(tv.next)) tv.play(room, list[0], time); else if (time - tv.at > SHOT) tv.play(room, list[(list.indexOf(tv.next) + 1) % list.length], time);
      if (p > T.home[0]) computer.play(room, "computer", time, .5); else computer.play(room, "en", time, .3);
      Object.assign(scene, { set: craned < 1 ? "desk" : "room", main: tv.run(time, tv.next !== "code"), computer: computer.run(time, computer.next !== "computer"), step: craned < 1 ? 1 - glide(between(p, ...T.fromDesk)) : 0, crane: craned, lamp: Math.max(lamp, end), tv: 1, quiet: .45 + .55 * craned });
    }
    /* Light from a TV never holds quite still. */
    if (scene.tv) scene.quiet = (scene.quiet ?? 1) * (.965 + .035 * Math.sin(time * 5.1) * Math.sin(time * 2.3));
    if (room.draw(scene)) stage.classList.add("live");
    /* A slow device gets a smaller picture rather than a stutter. */
    count++; slow = count > 90 && gap > 26 && gap < 200 ? slow + 1 : Math.max(0, slow - .5);
    if (slow > 40) { slow = 0; room.slower(); }
  };

  addEventListener("resize", () => room.fit());
  if (matchMedia("(hover: hover) and (pointer: fine)").matches) addEventListener("pointermove", (event) => { wish = [(event.clientX / innerWidth - .5) * .22, (.5 - event.clientY / innerHeight) * .1]; }, { passive: true });
  choices(() => {});
  /* Tabbing to a button brings its part of the night to the page. */
  const where = [[words.hello, 0], [words.pick, T.pick[1] + 10], [words.install, T.end]];
  stage.addEventListener("focusin", (event) => { for (const [part, p] of where) if (part.contains(event.target) && +part.style.opacity < .9) scrollTo({ top: nightly.offsetTop + p * innerHeight / 100, behavior: "instant" }); });
  requestAnimationFrame(tick);
}

/* Once past the night, the bar gets a shade so words can pass under it. */
new IntersectionObserver(([seen]) => root.classList.toggle("past", !seen.isIntersecting), { rootMargin: "-90px 0px 0px" }).observe(moving ? nightly : find(".hello"));
start();
