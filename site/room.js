/* The rooms. Their pictures were traced in code, one for each light: the lamp, the screen and the moon.
   Here they are added together again, so every light can dim, change colour and move with the film.
   Walls, tables, the sofa and the screens have their real places, so the camera can travel,
   and the app and the films are drawn on the screens at full sharpness. */
import data from "./room/room-data.js";
import glow from "./films/glow.js";

const VERTEX = `#version 300 es
void main(){ gl_Position = vec4(vec2(gl_VertexID % 2, gl_VertexID / 2) * 4. - 1., 0, 1); }`;
const SHARED = `#version 300 es
precision highp float;
uniform sampler2D now, next; uniform vec2 size; uniform vec3 eye; uniform vec4 view; uniform vec3 left, mid, right, even; uniform vec4 fitNow, fitNext; uniform vec2 show; uniform float time, dim;
out vec4 colour;
vec3 cube(vec3 c){ return c * c * c; }
vec3 film(vec3 x){ return clamp(x * (2.51 * x + .03) / (x * (2.43 * x + .59) + .14), 0., 1.); }
vec3 print(vec3 x){ return pow(film(x), vec3(1. / 2.2)); }
float hash(vec2 p){ vec3 q = fract(vec3(p.xyx) * .1031); q += dot(q, q.yzx + 33.33); return fract((q.x + q.y) * q.z); }
vec3 warm(float p){ return mix(vec3(1., .42, .16), vec3(1.12, .98, .78), smoothstep(0., 7., p)); }
/* where a camera at c, looking through the window w in the plane z, saw the point p */
vec2 seen(vec3 p, vec3 c, vec4 w, float z){ vec2 q = c.xy + (p.xy - c.xy) * (c.z - z) / (c.z - p.z); q = (q - w.xy) / (w.zw - w.xy); return vec2(q.x, 1. - q.y); }
/* a picture on a screen; outside a wide film the screen is black */
vec3 shot(sampler2D s, vec2 f, vec4 fit, float sharp){ vec2 u = fit.xy + f * fit.zw, e = fwidth(u) + 1e-5; vec2 m = clamp(min(u, 1. - u) / e + .5, 0., 1.); return texture(s, clamp(u, .001, .999), sharp).rgb * m.x * m.y; }
void finish(vec3 c, vec2 q, float grain, float edge){ vec2 e = q - .5; c *= 1. - dot(e, e) * edge; colour = vec4(c + (hash(gl_FragCoord.xy + fract(time) * 517.) - .5) * grain, 1); }`;
const ROOM = SHARED + `
uniform sampler2D lamp, tube, moon, share, sLamp, sTube, sMoon, soft, kLamp, kTube, kMoon, kNow, kNext;
uniform vec3 cam, deskEye, deskGlow; uniform vec4 win, tv, box, power, deskWin, desk, kFitNow, kFitNext, deskPower; uniform vec3 gains, sofaGains, softGains, deskGains; uniform float blur, sofaBlur, fade, deskZ, deskOn;
vec3 lights(vec3 l, vec3 t, vec3 m, vec3 s){ return l * power.x * warm(power.x) + t * power.y * (left * s.r + mid * s.g + right * s.b) + m * power.z; }
void main(){
  vec2 q = gl_FragCoord.xy / size; vec2 t = mix(view.xy, view.zw, q);
  vec3 far = vec3(t, -1.); float s = eye.z;
  if (t.y < 0.) s = min(s, -eye.y / t.y); if (t.y > 0.) s = min(s, (2.8 - eye.y) / t.y);
  s = min(s, (3.2 - eye.x * sign(t.x)) / max(abs(t.x), 1e-4));
  vec2 onTv = eye.xy + t * (eye.z - .318) - tv.xy; vec2 d = abs(onTv) - tv.zw;
  float body = eye.z - .495; vec2 low = eye.xy + t * body;
  if (low.y < tv.y - tv.w - .09 && abs(low.x) < tv.z + .22 && low.y > .3) s = min(s, body);
  if (max(d.x, d.y) < .022) s = eye.z - .318;
  vec3 p = eye + far * s; vec3 c = vec3(0);
  float px = (eye.z - .318) * (view.z - view.x) / size.x, rim = px + blur * .36; float inside = clamp(.5 - max(d.x, d.y) / rim, 0., 1.);
  vec2 f = onTv / tv.zw * .5 + .5; f.y = 1. - f.y;
  float open = smoothstep(0., .5, show.y); float lines = show.y * (1. - smoothstep(open * 1.2 - .2, open * 1.2, abs(onTv.y / tv.w)));
  vec3 pic = mix(shot(now, f, fitNow, blur * 6. - .6), shot(next, f, fitNext, blur * 6. - .6), show.x) * lines;
  if (blur < 1.) {
    vec2 v = seen(p, cam, win, .3); float beyond = max(0., v.y - 1.); v = clamp(v, .001, .999);
    c = print(lights(cube(texture(lamp, v).rgb) * gains.x, cube(texture(tube, v).rgb) * gains.y, cube(texture(moon, v).rgb) * gains.z, texture(share, v).rgb)) * exp(-beyond * 20.);
    c = mix(c * fade, max(pic, c * .5 * (1. - show.y)), inside);
    float air = exp(-length(max(d, 0.)) * 3.2) * (1. - inside);
    c += pow(max(even, 0.), vec3(.6)) * air * .10 * show.y * fade;
    float near = eye.z - 2.82;
    if (near > .02) {
      vec2 w = seen(eye + far * near, cam, win, .3); vec2 k = (w - box.xy) / (box.zw - box.xy);
      if (k.x > 0. && k.x < 1. && k.y > 0. && k.y < 1.) {
        vec4 a = sofaBlur < .01 ? texture(sLamp, k) : textureLod(sLamp, k, sofaBlur);
        vec3 z = print(lights(cube(a.rgb) * sofaGains.x, cube(textureLod(sTube, k, sofaBlur).rgb) * sofaGains.y, cube(textureLod(sMoon, k, sofaBlur).rgb) * sofaGains.z, vec3(.25, .5, .25)));
        c = mix(c, z * fade, a.a);
      }
    }
  }
  /* the same room out of focus, as the camera at the desk sees it */
  if (blur > 0.) {
    vec2 v = seen(p, deskEye, deskWin, deskZ); float beyond = max(0., v.y - 1.); v = clamp(v, .002, .998); v.y /= 3.; vec2 h = vec2(0, 1. / 3.);
    vec3 b = print(lights(cube(texture(soft, v).rgb) * softGains.x, cube(texture(soft, v + h).rgb) * softGains.y, cube(texture(soft, v + h * 2.).rgb) * softGains.z, vec3(.25, .5, .25))) * exp(-beyond * 20.);
    vec2 onSofa = eye.xy + t * (eye.z - 2.82); float hidden = smoothstep(.98, .78, onSofa.y);
    b = mix(b, max(b, pic), inside * (1. - hidden));
    c = mix(c, b, blur);
  }
  /* the desk and the computer, nearest of all */
  float near = eye.z - deskZ;
  if (deskOn > 0. && near > .02) {
    vec2 at = eye.xy + t * near; vec3 g = vec3(at, deskZ);
    if (at.y < .716 && t.y < 0.) { float r = (.716 - eye.y) / t.y; vec3 top = eye + far * r; if (top.z < deskZ + .48 && top.z > deskZ) g = top; }
    vec2 v = seen(g, deskEye, deskWin, deskZ);
    if (v.x > 0. && v.x < 1. && v.y > 0. && v.y < 1. || at.y < .7) {
      v = clamp(v, .001, .999); float r = clamp((1.7 - near) * 2.2, 0., 4.) * deskPower.w; vec4 a = textureLod(kLamp, v, r);
      vec3 l = cube(a.rgb) * deskGains.x * deskPower.x * warm(deskPower.x) + cube(textureLod(kTube, v, r).rgb) * deskGains.y * deskPower.y * deskGlow + cube(textureLod(kMoon, v, r).rgb) * deskGains.z * deskPower.z;
      c = mix(c, print(l), a.a);
    }
    vec2 on = at - desk.xy; vec2 e = abs(on) - desk.zw; float w = near * (view.z - view.x) / size.x;
    vec2 u = on / desk.zw * .5 + .5; u.y = 1. - u.y;
    float r = max(0., 1.2 - near) * deskPower.w * 5.;
    c = mix(c, mix(shot(kNow, u, kFitNow, r - .6), shot(kNext, u, kFitNext, r - .6), deskOn - 1.), clamp(.5 - max(e.x, e.y) / w, 0., 1.));
  }
  finish(c * dim, q, .006 + .028 * fade * (1. - deskOn * .25), .5 * fade);
}`;
const NIGHT = SHARED + `
uniform sampler2D lamp, tube, moon;
uniform vec3 cam, gains; uniform vec4 win, screen, power;
void main(){
  vec2 q = gl_FragCoord.xy / size; vec2 t = mix(view.xy, view.zw, q); vec3 far = vec3(t, -1.);
  vec2 at = eye.xy + t * (eye.z - .004) - screen.xy; vec2 d = abs(at) - screen.zw;
  float s = eye.z + .44; if (t.y < 0.) s = min(s, -eye.y / t.y);
  vec2 body = eye.xy + t * eye.z; vec2 m = abs(body - screen.xy) - screen.zw - .0023 + .0115; float shell = length(max(m, 0.)) + min(max(m.x, m.y), 0.) - .0115;
  if (shell < .0008 || (body.y > 0. && body.y < .0125 && abs(body.x) < screen.z * .55 + .0105)) s = eye.z;
  vec2 v = clamp(seen(eye + far * s, cam, win, 0.), .001, .999);
  vec3 l = cube(texture(lamp, v).rgb) * gains.x * power.x * warm(power.x * 1.4) + cube(texture(tube, v).rgb) * gains.y * power.y * even + cube(texture(moon, v).rgb) * gains.z * power.z;
  vec3 c = print(l);
  /* the glass has round corners */
  float round = .0085; vec2 k = d + round; float edge = length(max(k, 0.)) + min(max(k.x, k.y), 0.) - round; float w = (eye.z - .004) * (view.z - view.x) / size.x;
  vec2 f = at / screen.zw * .5 + .5; f.y = 1. - f.y;
  vec3 pic = mix(shot(now, f, fitNow, -.6), shot(next, f, fitNext, -.6), show.x) * show.y;
  c = mix(c, max(pic, c * .6 * (1. - show.y)), clamp(.5 - edge / w, 0., 1.));
  finish(c * dim, q, .006 + .024 * power.w, .45 * power.w);
}`;

const mix = (a, b, t) => a + (b - a) * t, clamp = (v, a = 0, b = 1) => Math.min(b, Math.max(a, v));
const smooth = (t) => t * t * (3 - 2 * t);
const PARTS = { room: ["lamp", "tv", "moon", "share", "sofa-lamp", "sofa-tv", "sofa-moon"], desk: ["soft", "desk-lamp", "desk-screen", "desk-moon"], night: ["night-lamp", "night-screen", "night-moon"] };
const APP = { app: ["tv", "tv"], phone: ["phone-wide", "phone"], computer: ["computer", "computer"] };

export async function openRoom(canvas) {
  const gl = canvas.getContext("webgl2", { alpha: false, antialias: false, powerPreference: "high-performance" });
  if (!gl) return null;
  const build = (source, names) => {
    const program = gl.createProgram();
    for (const [kind, text] of [[gl.VERTEX_SHADER, VERTEX], [gl.FRAGMENT_SHADER, source]]) {
      const shader = gl.createShader(kind);
      gl.shaderSource(shader, text); gl.compileShader(shader); gl.attachShader(program, shader);
      if (!gl.getShaderParameter(shader, gl.COMPILE_STATUS)) throw new Error(gl.getShaderInfoLog(shader));
    }
    gl.linkProgram(program); gl.useProgram(program);
    const places = {}, at = (name) => places[name] ??= gl.getUniformLocation(program, name);
    names.forEach((name, unit) => gl.uniform1i(at(name), unit));
    return { use: () => gl.useProgram(program), set: (values) => { for (const name in values) { const value = values[name]; if (typeof value === "number") gl.uniform1f(at(name), value); else gl[`uniform${value.length}fv`](at(name), value); } } };
  };
  let living, night;
  try {
    living = build(ROOM, ["lamp", "tube", "moon", "share", "sLamp", "sTube", "sMoon", "now", "next", "soft", "kLamp", "kTube", "kMoon", "kNow", "kNext"]);
    night = build(NIGHT, ["lamp", "tube", "moon", "now", "next"]);
  } catch (error) { console.error(error); return null; }

  const texture = (picture) => {
    const made = gl.createTexture();
    gl.bindTexture(gl.TEXTURE_2D, made);
    gl.pixelStorei(gl.UNPACK_PREMULTIPLY_ALPHA_WEBGL, false);
    gl.pixelStorei(gl.UNPACK_COLORSPACE_CONVERSION_WEBGL, gl.NONE);
    gl.texImage2D(gl.TEXTURE_2D, 0, gl.RGBA, gl.RGBA, gl.UNSIGNED_BYTE, picture);
    for (const side of [gl.TEXTURE_WRAP_S, gl.TEXTURE_WRAP_T]) gl.texParameteri(gl.TEXTURE_2D, side, gl.CLAMP_TO_EDGE);
    gl.generateMipmap(gl.TEXTURE_2D); gl.texParameteri(gl.TEXTURE_2D, gl.TEXTURE_MIN_FILTER, gl.LINEAR_MIPMAP_LINEAR);
    return made;
  };
  const load = async (address) => { const picture = new Image(); picture.src = address; await picture.decode(); const made = texture(picture); return { made, aspect: picture.naturalWidth / picture.naturalHeight }; };
  const nothing = document.createElement("canvas"); nothing.width = nothing.height = 1; const black = texture(nothing);

  /* Every room was made twice, a wide one and a tall one. */
  const rooms = {}, pictures = {};
  let shape = "", width = 0, height = 0, scale = 1;
  const furnish = (part, name = shape) => {
    const key = name + part;
    if (!rooms[key]) { rooms[key] = { made: null }; rooms[key].ready = Promise.all(PARTS[part].map((one) => load(`/room/${name}-${one}.webp`))).then((all) => { rooms[key].made = all.map((one) => one.made); }).catch(() => { delete rooms[key]; }); }
    return rooms[key];
  };
  /* A film's shot, or a page of the app. On a tall page the shots that fill it come as sharper tall cuts. */
  const TALL = new Set(["mist", "te", "ta", "hi", "ml", "kn"]);
  const picture = (name) => {
    const tall = shape === "p", app = APP[name], cut = tall && TALL.has(name), key = name + (cut || app ? shape : "");
    if (!pictures[key]) {
      const one = pictures[key] = { light: app ? glow[app[tall ? 1 : 0]] : glow[name] ?? glow[name[0]]?.[name[1]], app: !!app, look: cut ? .5 : glow.look[name] ?? .5 };
      one.ready = load(app ? `/screens/${app[tall ? 1 : 0]}.webp` : `/films/${name}${cut ? "-tall" : ""}.webp`).then((made) => { Object.assign(one, made); }).catch(() => { delete pictures[key]; });
    }
    return pictures[key];
  };
  const own = (name, drawn, light) => { const one = { made: texture(drawn), aspect: drawn.width / drawn.height, light, app: true, look: .5, ready: Promise.resolve() }; pictures[name] = one; };

  const fit = async () => {
    const box = canvas.getBoundingClientRect(), wanted = box.width / box.height < 0.8 ? "p" : "d";
    const dots = Math.min(devicePixelRatio || 1, 2) * scale;
    width = Math.max(1, Math.round(box.width * dots)); height = Math.max(1, Math.round(box.height * dots));
    if (canvas.width !== width || canvas.height !== height) { canvas.width = width; canvas.height = height; }
    if (wanted !== shape) { shape = wanted; await furnish("room").ready; }
  };

  /* The camera. A place to stand is an eye and the edges of the view, as slopes. */
  const stand = (eye, win, plane, rest) => {
    const [x0, y0, x1, y1] = win, aspect = width / height, full = (x1 - x0) / (y1 - y0), reach = eye[2] - plane;
    /* the same cut as object-fit: cover */
    let hw = (x1 - x0) / 2, hh = (y1 - y0) / 2; if (aspect > full) hh = hw / aspect; else hw = hh * aspect;
    const x = mix(x0 + hw, x1 - hw, rest[0]), y = mix(y1 - hh, y0 + hh, rest[1]);
    return { eye, view: [(x - hw - eye[0]) / reach, (y - hh - eye[1]) / reach, (x + hw - eye[0]) / reach, (y + hh - eye[1]) / reach] };
  };
  /* Moves from a place towards a screen until the screen holds the page (0 to 1), and on until it fills it (to 2).
     As a whole, 0 to 1 goes all the way at an even pace. */
  const approach = (from, [sx, sy, sw, sh], plane, step, whole = false) => {
    if (step <= 0) return from;
    const aspect = width / height, reach = from.eye[2] - plane, v = from.view;
    const hw = (v[2] - v[0]) / 2 * reach, cx = from.eye[0] + (v[0] + v[2]) / 2 * reach, cy = from.eye[1] + (v[1] + v[3]) / 2 * reach;
    const hold = Math.max(sw, sh * aspect), fill = Math.min(sw, sh * aspect) * (whole ? .9 : .996);
    const h = Math.exp(whole ? mix(Math.log(hw), Math.log(fill), step) : step <= 1 ? mix(Math.log(hw), Math.log(hold), step) : mix(Math.log(hold), Math.log(fill), step - 1));
    const part = clamp((hw - h) / (hw - hold || 1)), mx = mix(cx, sx, part), my = mix(cy, sy, part), near = reach * h / hw;
    const ex = mix(from.eye[0], mix(from.eye[0], sx, .6), part), ey = mix(from.eye[1], mix(from.eye[1], sy, .6), part);
    return { eye: [ex, ey, plane + near], view: [(mx - h - ex) / near, (my - h / aspect - ey) / near, (mx + h - ex) / near, (my + h / aspect - ey) / near] };
  };
  const pan = (a, b, t, rise = t) => ({ eye: [mix(a.eye[0], b.eye[0], t), mix(a.eye[1], b.eye[1], rise), mix(a.eye[2], b.eye[2], t)], view: a.view.map((v, i) => mix(v, b.view[i], t)) });
  const lean = (place, [x, y], plane) => { if (!x && !y) return place; const reach = place.eye[2] - plane, v = place.view; return { eye: [place.eye[0] + x, place.eye[1] + y, place.eye[2]], view: [v[0] - x / reach, v[1] - y / reach, v[2] - x / reach, v[3] - y / reach] }; };

  /* Puts a film on the part of a screen the page shows: whole and wide on a wide one, filling a tall one.
     Because it follows the page, a shot that fills it looks the same on every screen, and the cut between rooms can't be seen. */
  const frame = (one, place, [sx, sy, sw, sh], plane, zoom) => {
    if (!one?.made) return [0, 0, 1, 1];
    if (one.app) return [0, 0, 1, 1];
    const reach = place.eye[2] - plane, v = place.view, u = (x) => (place.eye[0] + x * reach - sx) / sw * .5 + .5, w = (y) => .5 - (place.eye[1] + y * reach - sy) / sh * .5;
    const x0 = clamp(u(v[0])), x1 = clamp(u(v[2])), y0 = clamp(w(v[3])), y1 = clamp(w(v[1])), rw = Math.max(x1 - x0, .01), rh = Math.max(y1 - y0, .01);
    const seen = rw * sw / (rh * sh), wide = smooth(clamp((seen - .95) / .4)) * (one.aspect > 2 ? 1 : 0);
    let kx = seen < one.aspect ? seen / one.aspect : 1, ky = seen > one.aspect ? one.aspect / seen : 1; /* fill */
    const grow = Math.exp(mix(0, Math.log(Math.max(1 / kx, 1 / ky)), wide)) / zoom; kx *= grow; ky *= grow;
    const cx = kx < 1 ? clamp(one.look, kx / 2, 1 - kx / 2) : .5;
    return [cx - kx / 2 - x0 * kx / rw, .5 - ky / 2 - y0 * ky / rh, kx / rw, ky / rh];
  };
  const blendLight = (a, b, t) => [0, 1, 2].map((side) => [0, 1, 2].map((tone) => mix(a.light[side][tone], b.light[side][tone], t)));
  const average = (l) => [0, 1, 2].map((tone) => (l[0][tone] + l[1][tone] * 2 + l[2][tone]) / 4);
  const pair = (player) => { const a = picture(player.now), b = picture(player.next); if (!a.made && !b.made) return null; return a.made ? [a, b.made ? b : a, b.made ? player.blend : 0] : [b, b, 0]; };
  const bind = (list) => list.forEach((made, unit) => { gl.activeTexture(gl.TEXTURE0 + unit); gl.bindTexture(gl.TEXTURE_2D, made ?? black); });

  const places = () => {
    const d = data[shape];
    return { sofa: stand(d.cam, d.win, .3, shape === "d" ? [.5, .62] : [.5, .5]), desk: stand(d.desk.eye, d.desk.win, d.desk.z, [.5, .5]), night: stand(d.night.eye, d.night.win, 0, [.5, .5]) };
  };

  /* now: { set, step, lamp, tv, main, lean, ... } */
  const draw = (now) => {
    if (!width || !shape) return false;
    const d = data[shape], stands = places(), main = pair(now.main); if (!main) return false;
    const light = blendLight(main[0], main[1], main[2]), base = { size: [width, height], time: now.time, dim: now.dim ?? 1, left: light[0], mid: light[1], right: light[2], even: average(light) };
    gl.viewport(0, 0, width, height);
    if (now.set === "night") {
      const parts = furnish("night").made; if (!parts) return false;
      const n = d.night, place = lean(approach(stands.night, n.screen, .004, now.step, true), now.lean.map((v) => v * .09 * (1 - clamp(now.step))), .004);
      bind([...parts, main[0].made, main[1].made]); night.use();
      night.set({ ...base, eye: place.eye, view: place.view, cam: n.eye, win: n.win, screen: n.screen, gains: n.gains, power: [now.lamp * 5, now.screen * 5.5, mix(1.7, .9, now.lamp), 1 - clamp(now.step - .6, 0, 1)],
        fitNow: frame(main[0], place, n.screen, .004, now.main.zoom), fitNext: frame(main[1], place, n.screen, .004, now.main.zoomNext), show: [main[2], now.screen] });
    } else {
      const parts = furnish("room").made; if (!parts) return false;
      const atDesk = now.set === "desk", more = atDesk ? furnish("desk").made : null; if (atDesk && !more) return false;
      const k = d.desk, travel = now.crane ?? 0;
      let place;
      if (atDesk) place = travel > 0 ? pan(stands.desk, stands.sofa, smooth(travel), smooth(clamp(travel * 1.6))) : approach(stands.desk, k.screen, k.z, now.step, true);
      else place = approach(stands.sofa, d.tv, .318, now.step);
      place = lean(place, now.lean.map((v) => v * (atDesk && travel < .5 ? .25 : 1) * (1 - clamp(now.step))), atDesk && travel < .5 ? k.z : .3);
      const other = atDesk ? pair(now.computer) : null; if (atDesk && !other) return false;
      bind([...parts, main[0].made, main[1].made, ...(more ?? []), other?.[0].made, other?.[1].made]); living.use();
      const near = place.eye[2] - 2.82;
      living.set({ ...base, eye: place.eye, view: place.view, cam: d.cam, win: d.win, tv: d.tv, box: d.box, gains: d.gains, sofaGains: d.sofaGains,
        power: [11 * now.lamp, now.tv * (shape === "p" ? 78 : 64) * (now.quiet ?? 1), mix(3.6, 2.6, now.lamp), 0], show: [main[2], now.tv],
        fitNow: frame(main[0], atDesk ? stands.sofa : place, d.tv, .318, now.main.zoom), fitNext: frame(main[1], atDesk ? stands.sofa : place, d.tv, .318, now.main.zoomNext),
        blur: atDesk ? 1 - smooth(clamp((travel - .25) / .6)) : 0, sofaBlur: atDesk ? 0 : Math.max(0, 4.2 - near * 1.25) * (now.step > 0 ? 1 : 0), fade: now.fade ?? 1,
        deskEye: k.eye, deskWin: k.win, deskZ: k.z, desk: k.screen, softGains: k.softGains, deskGains: k.gains, deskGlow: other ? average(blendLight(other[0], other[1], other[2])) : [0, 0, 0],
        deskPower: [5 * now.lamp, 26, 6, travel > 0 ? 1 : 0], deskOn: atDesk ? 1 + other[2] * .9999 : 0,
        kFitNow: other ? frame(other[0], place, k.screen, k.z, now.computer.zoom) : [0, 0, 1, 1], kFitNext: other ? frame(other[1], place, k.screen, k.z, now.computer.zoomNext) : [0, 0, 1, 1] });
    }
    gl.drawArrays(gl.TRIANGLES, 0, 3);
    return true;
  };
  /* Where a point of the living room is on the page, from 0 to 1. Words sit on the sofa with this. */
  const place = (point, step) => { const at = approach(places().sofa, data[shape].tv, .318, step), s = at.eye[2] - point[2], v = at.view; return s < 0.05 ? null : { x: ((point[0] - at.eye[0]) / s - v[0]) / (v[2] - v[0]), y: 1 - ((point[1] - at.eye[1]) / s - v[1]) / (v[3] - v[1]) }; };
  return { fit, draw, picture, furnish, own, place, slower() { if (scale > 0.5) { scale *= 0.82; fit(); } }, get shape() { return shape; } };
}
