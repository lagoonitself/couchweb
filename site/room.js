/* The living room. Its pictures were traced in code, one for each light: the lamp, the TV and the moon.
   Here they are added together again, so every light can dim, change colour and move with the film.
   The walls, the floor and the sofa have their real places, so the camera can move. */
import data from "./room/room-data.js";
import glow from "./films/glow.js";

const VERTEX = `#version 300 es
void main(){ gl_Position = vec4(vec2(gl_VertexID % 2, gl_VertexID / 2) * 4. - 1., 0, 1); }`;
const FRAGMENT = `#version 300 es
precision highp float;
uniform sampler2D lamp, tube, moon, share, sLamp, sTube, sMoon, now, next;
uniform vec2 size; uniform vec3 cam, eye; uniform vec4 view, win, tv, box, power, frame; uniform vec3 left, mid, right, even, zoom; uniform vec2 kTube, kMoon; uniform float time, soft, fade;
out vec4 colour;
vec3 cube(vec3 c){ return c * c * c; }
vec3 film(vec3 x){ return clamp(x * (2.51 * x + .03) / (x * (2.43 * x + .59) + .14), 0., 1.); }
float hash(vec2 p){ vec3 q = fract(vec3(p.xyx) * .1031); q += dot(q, q.yzx + 33.33); return fract((q.x + q.y) * q.z); }
/* where the first camera saw this point */
vec2 seen(vec3 p){ vec2 w = cam.xy + (p.xy - cam.xy) * (cam.z - .3) / (cam.z - p.z); return (w - win.xy) / (win.zw - win.xy); }
vec3 lights(vec3 l, vec3 t, vec3 m, vec3 s){ return l * power.x * mix(vec3(1., .42, .16), vec3(1.12, .98, .78), smoothstep(0., 7., power.x)) + t * power.y * (left * s.r + mid * s.g + right * s.b) + m * power.z; }
void main(){
  vec2 q = gl_FragCoord.xy / size; vec2 t = mix(view.xy, view.zw, q);
  vec3 far = vec3(t, -1.); float s = eye.z;
  if (t.y < 0.) s = min(s, -eye.y / t.y); if (t.y > 0.) s = min(s, (2.8 - eye.y) / t.y);
  s = min(s, (3.2 - eye.x * sign(t.x)) / max(abs(t.x), 1e-4));
  vec2 onTv = eye.xy + t * (eye.z - .318) - tv.xy; vec2 d = abs(onTv) - tv.zw;
  float body = eye.z - .495; vec2 low = eye.xy + t * body;
  if (low.y < tv.y - tv.w - .09 && abs(low.x) < tv.z + .22 && low.y > .3) s = min(s, body);
  if (max(d.x, d.y) < .022) s = eye.z - .318;
  vec2 u = clamp(seen(eye + far * s), .001, .999); vec2 v = vec2(u.x, 1. - u.y);
  vec3 c = lights(cube(texture(lamp, v).rgb), cube(texture(tube, v).rgb) * kTube.x, cube(texture(moon, v).rgb) * kMoon.x, texture(share, v).rgb);
  c = film(c);
  c = pow(c, vec3(1. / 2.2));
  /* the picture on the TV */
  float px = (eye.z - .318) * (view.z - view.x) / size.x; float inside = clamp(.5 - max(d.x, d.y) / px, 0., 1.);
  vec2 f = onTv / tv.zw * .5 + .5; f.y = 1. - f.y;
  vec3 pic = mix(texture(now, (f - .5) / frame.x + .5).rgb, texture(next, (f - .5) / frame.y + .5).rgb, frame.z);
  float open = smoothstep(0., .5, frame.w); pic *= frame.w * (1. - smoothstep(open * 1.2 - .2, open * 1.2, abs(onTv.y / tv.w)));
  c = mix(c * fade, max(pic, c * .5 * (1. - frame.w)), inside);
  /* a little light in the air, around the TV and the lamp */
  float air = exp(-length(max(d, 0.)) * 3.2) * (1. - inside);
  c += pow(max(even, 0.), vec3(.6)) * air * .10 * frame.w * fade;
  /* the sofa, nearer than all of it */
  float near = eye.z - 2.82;
  if (near > .02) {
    vec2 w = seen(eye + far * near); w.y = 1. - w.y; vec2 k = (w - box.xy) / (box.zw - box.xy);
    if (k.x > 0. && k.x < 1. && k.y > 0. && k.y < 1.) {
      float b = soft; vec4 a = textureLod(sLamp, k, b); if (b < .01) a = texture(sLamp, k);
      vec3 z = film(lights(cube(a.rgb) * zoom.z, cube(textureLod(sTube, k, b).rgb) * kTube.y, cube(textureLod(sMoon, k, b).rgb) * kMoon.y, vec3(.25, .5, .25)));
      c = mix(c, pow(z, vec3(1. / 2.2)) * fade, a.a);
    }
  }
  /* at the end the room sinks into the black page below it */
  c *= mix(1., smoothstep(0., .34, q.y), zoom.x * zoom.y);
  vec2 e = q - .5; c *= 1. - dot(e, e) * .5 * (1. - zoom.x);
  c += (hash(gl_FragCoord.xy + fract(time) * 517.) - .5) * (.028 * (1. - zoom.x) + .006);
  colour = vec4(c, 1);
}`;

const NAMES = "lamp tube moon share sLamp sTube sMoon now next".split(" ");
const mix = (a, b, t) => a + (b - a) * t;

export async function openRoom(canvas) {
  const gl = canvas.getContext("webgl2", { alpha: false, antialias: false, powerPreference: "high-performance" });
  if (!gl) return null;
  const program = gl.createProgram();
  for (const [kind, source] of [[gl.VERTEX_SHADER, VERTEX], [gl.FRAGMENT_SHADER, FRAGMENT]]) {
    const shader = gl.createShader(kind);
    gl.shaderSource(shader, source); gl.compileShader(shader); gl.attachShader(program, shader);
  }
  gl.linkProgram(program);
  if (!gl.getProgramParameter(program, gl.LINK_STATUS)) { console.error(gl.getProgramInfoLog(program)); return null; }
  gl.useProgram(program);
  const at = new Proxy({}, { get: (known, name) => known[name] ??= gl.getUniformLocation(program, name) });
  NAMES.forEach((name, unit) => gl.uniform1i(at[name], unit));

  const texture = (picture, small) => {
    const made = gl.createTexture();
    gl.bindTexture(gl.TEXTURE_2D, made);
    gl.pixelStorei(gl.UNPACK_PREMULTIPLY_ALPHA_WEBGL, false);
    gl.pixelStorei(gl.UNPACK_COLORSPACE_CONVERSION_WEBGL, gl.NONE);
    gl.texImage2D(gl.TEXTURE_2D, 0, gl.RGBA, gl.RGBA, gl.UNSIGNED_BYTE, picture);
    for (const side of [gl.TEXTURE_WRAP_S, gl.TEXTURE_WRAP_T]) gl.texParameteri(gl.TEXTURE_2D, side, gl.CLAMP_TO_EDGE);
    if (small) { gl.generateMipmap(gl.TEXTURE_2D); gl.texParameteri(gl.TEXTURE_2D, gl.TEXTURE_MIN_FILTER, gl.LINEAR_MIPMAP_LINEAR); }
    else gl.texParameteri(gl.TEXTURE_2D, gl.TEXTURE_MIN_FILTER, gl.LINEAR);
    return made;
  };
  const load = async (address, small) => { const picture = new Image(); picture.src = address; await picture.decode(); return texture(picture, small); };

  /* Two rooms were made, a wide one and a tall one. */
  const rooms = {}, pictures = {};
  const furnish = async (name) => rooms[name] ??= Promise.all(["lamp", "tv", "moon", "share", "sofa-lamp", "sofa-tv", "sofa-moon"].map((part) => load(`/room/${name}-${part}.webp`, part.startsWith("sofa"))));
  const picture = (name) => {
    if (!pictures[name]) { pictures[name] = { light: name === "app" ? glow.app[0] : glow[name[0]]?.[name[1]] };
      pictures[name].ready = load(name === "app" ? "/screens/tv-home.webp" : `/films/${name}.webp`, true).then((made) => { pictures[name].made = made; }); }
    return pictures[name];
  };
  const own = (name, drawn, light) => { pictures[name] = { made: texture(drawn, true), light, ready: Promise.resolve() }; };

  let shape = "", parts = null, width = 0, height = 0, scale = 1;
  const fit = async () => {
    const box = canvas.getBoundingClientRect(), wanted = box.width / box.height < 0.8 ? "p" : "d";
    const dots = Math.min(devicePixelRatio || 1, box.width < 800 ? 2 : 1.5) * scale;
    width = Math.max(1, Math.round(box.width * dots)); height = Math.max(1, Math.round(box.height * dots));
    if (canvas.width !== width || canvas.height !== height) { canvas.width = width; canvas.height = height; }
    if (wanted !== shape) { shape = wanted; const made = await furnish(wanted); if (wanted === shape) parts = made; }
  };

  /* What the camera sees at a step (0 in the doorway, 1 at the TV): the edges of the view, as slopes. */
  const view = (step, lean = [0, 0]) => {
    const room = data[shape], [cx, cy, cz] = room.cam, [tx, ty, tw, th] = room.tv, [x0, y0, x1, y1] = room.win;
    const aspect = width / height, full = (x1 - x0) / (y1 - y0);
    /* the same cut as object-fit: cover, resting on the lower edge a little */
    let hw = (x1 - x0) / 2, hh = (y1 - y0) / 2; if (aspect > full) hh = hw / aspect; else hw = hh * aspect;
    const rest = shape === "d" ? 0.62 : 0.5, y = mix(y1 - hh, y0 + hh, rest), end = Math.min(tw, aspect > tw / th ? th * aspect : tw);
    const near = Math.exp(mix(Math.log(hw), Math.log(end), step)), part = (hw - near) / (hw - end || 1);
    const mx = mix((x0 + x1) / 2, tx, part), my = mix(y, ty, part), z = 0.3 + (cz - 0.3) * near / hw;
    const ex = cx + lean[0], ey = cy + lean[1], reach = z - 0.3, up = near / aspect;
    return { eye: [ex, ey, z], view: [(mx - near - ex) / reach, (my - up - ey) / reach, (mx + near - ex) / reach, (my + up - ey) / reach] };
  };

  const light = [[0, 0, 0], [0, 0, 0], [0, 0, 0]];
  const draw = (now) => {
    if (!parts || !width) return false;
    const room = data[shape], { eye, view: edges } = view(now.step, now.lean);
    const first = pictures[now.now], second = pictures[now.next] ?? first;
    if (!first?.made) return false;
    const blend = second.made ? now.blend : 0;
    for (let side = 0; side < 3; side++) for (let tone = 0; tone < 3; tone++) light[side][tone] = mix(first.light[side][tone], (second.light ?? first.light)[side][tone], blend);
    [...parts, first.made, second.made ?? first.made].forEach((made, unit) => { gl.activeTexture(gl.TEXTURE0 + unit); gl.bindTexture(gl.TEXTURE_2D, made); });
    gl.viewport(0, 0, width, height);
    gl.uniform2f(at.size, width, height); gl.uniform3fv(at.cam, room.cam); gl.uniform3fv(at.eye, eye); gl.uniform4fv(at.view, edges);
    gl.uniform4fv(at.win, room.win); gl.uniform4fv(at.tv, room.tv); gl.uniform4fv(at.box, room.box);
    gl.uniform4f(at.power, 11 * now.lamp, now.tv * (shape === "p" ? 78 : 64), mix(3.6, 2.6, now.lamp), 0);
    gl.uniform4f(at.frame, now.zoom ?? 1, now.zoomNext ?? 1, blend, now.tv);
    gl.uniform3fv(at.left, light[0]); gl.uniform3fv(at.mid, light[1]); gl.uniform3fv(at.right, light[2]);
    gl.uniform3f(at.even, ...[0, 1, 2].map((tone) => (light[0][tone] + light[1][tone] * 2 + light[2][tone]) / 4));
    gl.uniform3f(at.zoom, now.near ?? 0, shape === "p" ? 1 : 0, room.s.lamp[1]); gl.uniform2f(at.kTube, ...room.s.tv); gl.uniform2f(at.kMoon, ...room.s.moon);
    gl.uniform1f(at.time, now.time); gl.uniform1f(at.soft, Math.max(0, 4.2 - (eye[2] - 2.82) * 1.25) * (now.step > 0 ? 1 : 0)); gl.uniform1f(at.fade, now.fade ?? 1);
    gl.drawArrays(gl.TRIANGLES, 0, 3);
    return true;
  };
  /* Where a point of the room is on the page, from 0 to 1. The words sit on the sofa with this. */
  const place = (point, step) => { const { eye, view: v } = view(step), s = eye[2] - point[2]; return s < 0.05 ? null : { x: ((point[0] - eye[0]) / s - v[0]) / (v[2] - v[0]), y: 1 - ((point[1] - eye[1]) / s - v[1]) / (v[3] - v[1]), s: 1 / (s * (v[2] - v[0])) }; };
  return { fit, draw, picture, own, place, slower() { if (scale > 0.55) { scale *= 0.8; fit(); } }, get shape() { return shape; } };
}
