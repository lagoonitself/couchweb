/* Lagoon Music's opening, a black hole whose rings are strings, with the TV from this logo inside it. From lagoon-music's site/hole.js.
   The fall goes into the TV's screen. */
const ROWS = 30, NA = 513, NP = 160, AROUND = 9.424778, INNER = 2.45, TURNS = 2, ROW = 0.06519418, WIDEST = 2.2, LENS = 0.87, TAU = Math.PI * 2;
/** Seconds: the light starts to gather, it is gone, the notes land. */
const IN = 0.22, GONE = 1.18, LAND = 1.32;
const SET = "M74 78H182A24 24 0 0 1 206 102V160A24 24 0 0 1 182 184H74A24 24 0 0 1 50 160V102A24 24 0 0 1 74 78Z M88 28L128 76L168 28";

const HEAD = `#version 300 es
precision highp float;precision highp sampler2D;
float ss(float a,float b,float x){float t=clamp((x-a)/(b-a),0.,1.);return t*t*(3.-2.*t);}
`;
const FULL = `#version 300 es
void main(){vec2 p=vec2(gl_VertexID==1?3.:-1.,gl_VertexID==2?3.:-1.);gl_Position=vec4(p,0,1);}`;
const SPACE = HEAD + `
#define ROWS ${ROWS}
#define NA ${NA}
#define NP ${NP}
#define AROUND ${AROUND}
#define INNER ${INNER}
#define ROW ${ROW}
#define TURNS ${TURNS}.
const float PI=3.14159265,TAU=6.2831853;
out vec4 o;
uniform vec2 uRes,uMid;uniform float uFocal,uAc,uAm;
uniform vec3 uN,uX,uY,uZ;
uniform sampler2D uLut,uSoft;
uniform float uOff[ROWS],uHot,uFar,uShockR,uShockA;
uniform vec4 uTouch;
uniform vec3 uPluck[ROWS];
vec2 L(int i,int j){return texelFetch(uLut,ivec2(clamp(i,0,NA-1),clamp(j,0,NP-1)),0).xy;}
float path(float a,float ph){
  float t=a<uAc?.5-.5*sqrt((uAc-a)/uAc):.5+.5*sqrt(min((a-uAc)/(uAm-uAc),1.));
  float x=t*float(NA-1),y=ph/AROUND*float(NP-1);int i=int(x),j=int(y);float f=x-float(i),g=y-float(j),h=AROUND/float(NP-1);
  vec4 w=vec4(-f*(1.-f)*(1.-f),(2.-5.*f*f+3.*f*f*f),f*(1.+4.*f-3.*f*f),-f*f*(1.-f))*.5;
  vec2 A=L(i-1,j)*w.x+L(i,j)*w.y+L(i+1,j)*w.z+L(i+2,j)*w.w,B=L(i-1,j+1)*w.x+L(i,j+1)*w.y+L(i+1,j+1)*w.z+L(i+2,j+1)*w.w;
  float g2=g*g,g3=g2*g;return (2.*g3-3.*g2+1.)*A.x+(g3-2.*g2+g)*h*A.y+(3.*g2-2.*g3)*B.x+(g3-g2)*h*B.y;}
float disc(vec3 P,float r,vec3 ray){
  float wave=(r-uShockR)/(.5+uShockR*.10),lr=log(r/INNER)/ROW-wave*exp(-wave*wave)*uShockA*.55,th=atan(P.z,P.x),c=P.x/r,s=P.z/r;
  float dx=c*dFdx(s)-s*dFdx(c),dy=c*dFdy(s)-s*dFdy(c),lx=dFdx(lr),ly=dFdy(lr);
  float k=clamp(floor(lr),0.,float(ROWS-1)),f=lr-k,hum=0.;int K=int(k);
  vec3 pl=uPluck[K];if(pl.x>.004){float d=th-pl.y;d-=TAU*round(d/TAU);float e=abs(d)-pl.z*2.6;hum=pl.x*(exp(-e*e*7.)+.55*exp(-abs(d)*1.6));f=clamp(f+.44*hum*sin(abs(d)*26.-pl.z*58.),.001,.999);}
  vec2 q=vec2(-th/TAU*TURNS+uOff[K],(k+f)/float(ROWS)),gx=vec2(-dx*TURNS/TAU,lx/float(ROWS)),gy=vec2(-dy*TURNS/TAU,ly/float(ROWS)),m=vec2(1.5,7.);
  float soft=textureGrad(uSoft,q,gx,gy).r,fine=textureGrad(uSoft,q*m+vec2(.3,.13),gx*m,gy*m).r;soft=soft*.25+fine*fine*(2.6*soft+.35);
  float v=sqrt(.5/max(r-1.,.4)),dop=1./(1.+v*dot(normalize(vec3(-P.z,0,P.x)),ray)*.85);dop*=dop*sqrt(dop);
  float I=(uHot*pow(INNER/r,1.55)+uFar)*mix(dop,1.,ss(3.,9.,r)*.7)*(1.+2.6*hum)+.42*hum;
  float ring=(r-uShockR)/(.35+uShockR*.09),shock=exp(-ring*ring)*uShockA*ss(9.,4.5,r);
  return soft*(1.92*I+2.9*shock)*ss(0.,1.2,lr)*(1.-ss(float(ROWS)-5.,float(ROWS),lr));}
void main(){
  vec2 px=vec2(gl_FragCoord.x,uRes.y-gl_FragCoord.y),d=px-uTouch.xy;float pull=uTouch.z*exp(-dot(d,d)/(uTouch.w*uTouch.w));px=uTouch.xy+d*(1.+pull);
  vec2 s=(px-uMid)/uFocal;vec3 ray=normalize(uZ+uX*s.x-uY*s.y);float ca=dot(ray,-uN),a=acos(clamp(ca,-1.,1.));vec3 e2=normalize(ray+uN*ca);
  float p1=atan(-uN.y,e2.y),col=0.;if(p1<0.)p1+=PI;
  for(int i=0;i<3;i++){if(i==2&&abs(a-uAc)>uAc*.1)break;float ph=p1+float(i)*PI,u=path(a,ph),r=1./max(u,.0101);
    float ok=step(u,1./INNER)*step(1./(INNER*exp(ROW*float(ROWS))),u);
    col+=disc((cos(ph)*uN+sin(ph)*e2)*r,clamp(r,INNER,99.),ray)*ok*(i==0?1.:i==1?.8:.3);}
  float rim=(a-uAc)*uFocal/(uRes.y*.0013);col+=uHot*.13*exp(-rim*rim);
  o=vec4(min(col*(1.+pull*1.4),12.),0,0,1);}`;
const DOWN = HEAD + `
uniform sampler2D uT;uniform vec2 uPx,uRes;uniform float uCut;out vec4 o;
void main(){vec2 p=gl_FragCoord.xy/uRes;float c=texture(uT,p).r*4.+texture(uT,p-uPx).r+texture(uT,p+uPx).r+texture(uT,p+uPx*vec2(1,-1)).r+texture(uT,p+uPx*vec2(-1,1)).r;c/=8.;
if(uCut>0.)c*=ss(uCut*.5,uCut*1.5,c);o=vec4(min(c,8.),0,0,1);}`;
const UP = HEAD + `
uniform sampler2D uT;uniform vec2 uPx,uRes;out vec4 o;
void main(){vec2 p=gl_FragCoord.xy/uRes;float c=texture(uT,p+uPx*vec2(-2,0)).r+texture(uT,p+uPx*vec2(2,0)).r+texture(uT,p+uPx*vec2(0,-2)).r+texture(uT,p+uPx*vec2(0,2)).r;
c+=2.*(texture(uT,p-uPx).r+texture(uT,p+uPx).r+texture(uT,p+uPx*vec2(1,-1)).r+texture(uT,p+uPx*vec2(-1,1)).r);o=vec4(c/12.*.85,0,0,1);}`;
const LAST = HEAD + `
uniform sampler2D uSpace,uGlow,uNotes;uniform vec2 uRes,uHub;
uniform vec4 uHole;uniform vec4 uNote;uniform vec4 uFade;uniform vec3 uRush;uniform vec2 uSpark;uniform float uSeed;out vec4 o;
float h1(float n){return fract(sin(n*91.7)*43758.5453);}
float roll(float x){return x<.75?x:1.-.25*exp(-(x-.75)/.25);}
void main(){vec2 p=vec2(gl_FragCoord.x,uRes.y-gl_FragCoord.y),d=(p-uHub)/uHole.x;float r=length(p-uHub),C=cos(uHole.y),S=sin(uHole.y),c=0.;vec2 q=vec2(C*d.x+S*d.y,-S*d.x+C*d.y)+uHub,u=vec2(q.x,uRes.y-q.y)/uRes;
  if(uHole.z>0.){float in_=step(0.,u.x)*step(u.x,1.)*step(0.,u.y)*step(u.y,1.),e=uHole.w>uRes.y?1.:ss(uHole.w*1.05,uHole.w*.72,r);
    c=roll((texture(uSpace,u).r+texture(uGlow,u).r*.42)*1.08)*in_*uHole.z*(1.-ss(uFade.z,uFade.w,dot(q/uRes,uFade.xy)));
    vec2 n=(q-uNote.xy)/uNote.z+.5;if(n.x>0.&&n.x<1.&&n.y>0.&&n.y<1.){float g=texture(uNotes,n).r,w=clamp(fwidth(g)*.8,.0006,.4);c=mix(c,1.,ss(.5-w,.5+w,g)*uNote.w);}c*=e;}
  if(uRush.x>.002){vec2 b=p-uHub;b.y*=1.12;float R=length(b)/uRes.y+1e-4,th=atan(b.y,b.x)+uRush.z,l=log(R)*9.-uRush.y,s=0.;
    for(int j=0;j<2;j++){float l2=l*(j==0?1.:1.73)+float(j)*.37,id=floor(l2),fr=l2-id,w=.035+.05*h1(id+7.),arc=.35+.65*ss(-.2,.7,sin(th*(1.+floor(h1(id)*3.))+h1(id+3.)*6.283+uRush.z*3.)),e=(fr-.5)/w;s+=exp(-e*e)*pow(h1(id+1.),2.5)*arc;}
    c=max(c,s*uRush.x*ss(.012,.10,R)*(1.-.5*ss(.35,.9,R)));}
  if(uSpark.x>.002){float g=r/uSpark.y;c=max(c,uSpark.x*(exp(-g*g)+.30*exp(-g*.35)));}
  c=clamp(c,0.,1.);float n=fract(sin(dot(floor(gl_FragCoord.xy/1.5)+uSeed,vec2(12.9898,78.233)))*43758.5453)-.5;o=vec4(vec3(c+n*.03*(1.-abs(c-.5)*1.2)),1);}`;

const clamp = (x, a = 0, b = 1) => Math.min(b, Math.max(a, x)), mix = (a, b, t) => a + (b - a) * t, ease = (dt, k) => 1 - Math.exp(-dt * k);
export const smooth = (a, b, x) => { const t = clamp((x - a) / (b - a)); return t * t * (3 - 2 * t); };
const unit = (v) => { const l = Math.hypot(...v) || 1; return v.map((x) => x / l); };

/** Draws on [canvas]. Gives null where the browser can't, and the still picture stays. */
export async function createHole(canvas, still) {
  const gl = canvas.getContext("webgl2", { alpha: false, antialias: false, powerPreference: "high-performance" });
  if (!gl) return null;
  const bright = gl.getExtension("EXT_color_buffer_float") || gl.getExtension("EXT_color_buffer_half_float");
  if (!bright) return null;

  // The graphics chip builds all four at once, while the page goes on.
  const patient = gl.getExtension("KHR_parallel_shader_compile");
  const built = [SPACE, DOWN, UP, LAST].map((fragment) => {
    const id = gl.createProgram();
    for (const [type, text] of [[gl.VERTEX_SHADER, FULL], [gl.FRAGMENT_SHADER, fragment]]) { const s = gl.createShader(type); gl.shaderSource(s, text); gl.compileShader(s); gl.attachShader(id, s); }
    gl.linkProgram(id); return id;
  });
  if (patient) while (!gl.isContextLost() && !built.every((id) => gl.getProgramParameter(id, patient.COMPLETION_STATUS_KHR))) await new Promise((go) => setTimeout(go, 16));
  if (!built.every((id) => gl.getProgramParameter(id, gl.LINK_STATUS))) return null;
  const [space, down, up, last] = built.map((id) => {
    const places = {}, at = (n) => (n in places ? places[n] : (places[n] = gl.getUniformLocation(id, n)));
    return {
      use: () => gl.useProgram(id),
      set: (n, ...v) => gl[`uniform${v.length}f`](at(n), ...v),
      floats: (n, v) => gl.uniform1fv(at(n), v), threes: (n, v) => gl.uniform3fv(at(n), v),
      texture: (n, unit, t) => { gl.activeTexture(gl.TEXTURE0 + unit); gl.bindTexture(gl.TEXTURE_2D, t); gl.uniform1i(at(n), unit); },
    };
  });
  function texture(small, large, wrap) {
    const t = gl.createTexture(); gl.activeTexture(gl.TEXTURE7); gl.bindTexture(gl.TEXTURE_2D, t);
    gl.texParameteri(gl.TEXTURE_2D, gl.TEXTURE_MIN_FILTER, small); gl.texParameteri(gl.TEXTURE_2D, gl.TEXTURE_MAG_FILTER, large);
    gl.texParameteri(gl.TEXTURE_2D, gl.TEXTURE_WRAP_S, wrap); gl.texParameteri(gl.TEXTURE_2D, gl.TEXTURE_WRAP_T, wrap);
    return t;
  }
  function target(w, h) {
    const t = texture(gl.LINEAR, gl.LINEAR, gl.CLAMP_TO_EDGE), f = gl.createFramebuffer();
    gl.texImage2D(gl.TEXTURE_2D, 0, gl.RGBA16F, w, h, 0, gl.RGBA, gl.HALF_FLOAT, null);
    gl.bindFramebuffer(gl.FRAMEBUFFER, f); gl.framebufferTexture2D(gl.FRAMEBUFFER, gl.COLOR_ATTACHMENT0, gl.TEXTURE_2D, t, 0);
    return { t, f, w, h };
  }

  gl.bindVertexArray(gl.createVertexArray()); gl.pixelStorei(gl.UNPACK_ALIGNMENT, 1);
  const draw = () => gl.drawArrays(gl.TRIANGLES, 0, 3);

  const paths = texture(gl.NEAREST, gl.NEAREST, gl.CLAMP_TO_EDGE);
  gl.texImage2D(gl.TEXTURE_2D, 0, gl.RG32F, NA, NP, 0, gl.RG, gl.FLOAT, null);

  let seed = 7; const chance = () => (seed = (seed * 16807) % 2147483647) / 2147483647;
  const start = new Float32Array(ROWS);
  /* Rows of made-up letters, pressed together along the orbit until only light is left. */
  const rings = texture(gl.LINEAR_MIPMAP_LINEAR, gl.LINEAR, gl.REPEAT);
  {
    const row = 85, sheet = document.createElement("canvas"); sheet.width = 128; sheet.height = row * ROWS;
    const x = sheet.getContext("2d", { alpha: false }); x.fillRect(0, 0, 128, sheet.height); x.scale(128 / 4096, 1); x.fillStyle = "#fff"; x.font = "700 54px sans-serif";
    for (let r = 0; r < ROWS; r++) {
      let at = chance() * 60;
      while (at < 3796) {
        let words = "";
        for (let n = 3 + ((chance() * 5) | 0); n--;) { for (let k = 2 + ((chance() * 6) | 0); k--;) words += "aeionrstlmkhdpgyub"[(chance() * 18) | 0]; words += " "; }
        const wide = x.measureText(words).width; if (at + wide > 4096) break;
        x.globalAlpha = (140 + 115 * chance()) / 255; x.fillText(words, at, r * row + row * 0.53 + 19); at += wide + 44 + chance() * 90;
      }
      start[r] = chance();
    }
    gl.texImage2D(gl.TEXTURE_2D, 0, gl.R8, gl.RED, gl.UNSIGNED_BYTE, sheet); gl.generateMipmap(gl.TEXTURE_2D);
  }
  /* The notes as distances to their edge, so they stay sharp however close they come. */
  const notes = texture(gl.LINEAR, gl.LINEAR, gl.CLAMP_TO_EDGE);
  {
    const size = 512, pad = Math.round(512 * 0.14), side = size + pad * 2, far = 1e20, sheet = document.createElement("canvas"); sheet.width = sheet.height = side;
    const x = sheet.getContext("2d"); x.translate(pad, pad); x.scale(size / 256, size / 256); x.lineWidth = 19; x.lineCap = x.lineJoin = "round"; x.stroke(new Path2D(SET));
    const px = x.getImageData(0, 0, side, side).data, outside = new Float64Array(side * side), inside = new Float64Array(side * side);
    for (let i = 0; i < side * side; i++) { const a = px[i * 4 + 3] / 255, q = 0.5 - a; outside[i] = a === 0 ? far : a === 1 ? 0 : Math.max(0, q) ** 2; inside[i] = a === 0 ? 0 : a === 1 ? far : Math.max(0, -q) ** 2; }
    const f = new Float64Array(side), v = new Int32Array(side), z = new Float64Array(side + 1);
    const line = (grid, from, step) => {
      let k = 0; for (let q = 0; q < side; q++) f[q] = grid[from + q * step]; v[0] = 0; z[0] = -far; z[1] = far;
      for (let q = 1; q < side; q++) { let s; do { const r = v[k]; s = (f[q] - f[r] + q * q - r * r) / (q - r) / 2; } while (s <= z[k] && --k > -1); k++; v[k] = q; z[k] = s; z[k + 1] = far; }
      k = 0; for (let q = 0; q < side; q++) { while (z[k + 1] < q) k++; grid[from + q * step] = f[v[k]] + (q - v[k]) ** 2; }
    };
    for (const g of [outside, inside]) { for (let i = 0; i < side; i++) line(g, i, side); for (let i = 0; i < side; i++) line(g, i * side, 1); }
    const field = new Float32Array(side * side); for (let i = 0; i < field.length; i++) field[i] = clamp((Math.sqrt(inside[i]) - Math.sqrt(outside[i])) / (size * 0.11) * 0.5 + 0.5);
    // Softened a little, or the outline shows its pixels when the page flies between the notes.
    const row = new Float32Array(side); for (let n = 0; n < 2; n++) for (const [along, over] of [[1, side], [side, 1]]) for (let j = 0; j < side; j++) {
      const o = j * over, at = (i) => field[o + clamp(i, 0, side - 1) * along]; for (let i = 0; i < side; i++) row[i] = (at(i - 2) + at(i + 2) + 4 * (at(i - 1) + at(i + 1)) + 6 * at(i)) / 16; for (let i = 0; i < side; i++) field[o + i * along] = row[i];
    }
    gl.texImage2D(gl.TEXTURE_2D, 0, gl.R16F, side, side, 0, gl.RED, gl.FLOAT, field);
  }

  // ---- size
  let w = 1, h = 1, scale = 1, detail = 1, scene = null, glow = [];
  function size() {
    for (const x of [scene, ...glow]) if (x) { gl.deleteTexture(x.t); gl.deleteFramebuffer(x.f); }
    const sw = Math.max(16, Math.round(w * detail)), sh = Math.max(16, Math.round(h * detail));
    scene = target(sw, sh); glow = [2, 3, 4, 5, 6].map((n) => target(Math.max(2, sw >> n), Math.max(2, sh >> n)));
  }
  function resize() {
    const box = canvas.getBoundingClientRect(); if (!box.width) return;
    scale = Math.min(2, devicePixelRatio || 1); w = canvas.width = Math.round(box.width * scale); h = canvas.height = Math.round(box.height * scale);
    detail = Math.min(1, Math.sqrt(1_600_000 / (w * h))); size();
  }

  // ---- light, followed round the hole for a camera this far away
  const bent = new Float32Array(NA * NP * 2); let worked = -1, edge = 0.2;
  function bend(far) {
    if (Math.abs(far - worked) < 0.004) return; worked = far;
    const u0 = 1 / far, f = Math.sqrt(1 - u0), b = Math.min(1, 2.598076 * f / far), step = AROUND / (NP - 1) / 2;
    edge = Math.min(far > 1.5 ? Math.asin(b) : Math.PI - Math.asin(b), WIDEST - 0.05);
    for (let i = 0; i < NA; i++) {
      const s = i / (NA - 1) * 2 - 1, a = Math.max(s < 0 ? edge * (1 - s * s) : edge + (WIDEST - edge) * s * s, 1e-3);
      let u = u0, v = u0 * f * Math.cos(a) / Math.sin(a), over = false;
      for (let j = 0, k = i * 2; j < NP; j++, k += NA * 2) {
        bent[k] = u; bent[k + 1] = v; if (over) continue;
        for (let n = 0; n < 2; n++) { const c = v + step * 0.5 * (1.5 * u * u - u); u += step * c; v = c + step * 0.5 * (1.5 * u * u - u); }
        if (u > 1.4) { u = 1.4; v = 0; over = true; } else if (u < -0.03) { u = -0.03; v = 0; over = true; }
      }
    }
    gl.activeTexture(gl.TEXTURE7); gl.bindTexture(gl.TEXTURE_2D, paths); gl.texSubImage2D(gl.TEXTURE_2D, 0, 0, 0, NA, NP, gl.RG, gl.FLOAT, bent);
  }

  // ---- the pointer. Lengths are CSS pixels until they are drawn.
  const turned = new Float32Array(ROWS), plucks = new Float32Array(ROWS * 3), heard = new Float32Array(ROWS * 3); for (let i = 2; i < plucks.length; i += 3) plucks[i] = 9;
  const hand = { near: false, holding: false, x: 0, y: 0, bx: 0, by: 0, px: 0, py: 0, yaw: 0, tip: 0, pull: 0, charge: 0, sx: 0, sy: 0, ring: -1 };
  let away = [0, 0, 1], across = [1, 0, 0], above = [0, 1, 0], ahead = [0, 0, -1], now = 0, began = 0, shockAt = -9, shockBy = 0, spin = 0, orbit = 0, hit = false;
  const place = { x: 0, y: 0, wide: 100, from: 0.55, to: 0.72 };
  const see = { fall: 0, rings: 0, travel: 0 };
  let fall = 0;

  function shock(by) { shockAt = now; shockBy = by; for (let i = 0; i < ROWS; i++) { plucks[i * 3] = 0.55 * by * Math.exp(-i * 0.05); plucks[i * 3 + 1] += i * 0.7; plucks[i * 3 + 2] = -i * 0.018; } }
  function under(px, py) {
    const f = (h / scale) * LENS, sx = (px - place.x) / f, sy = (py - place.y) / f, ray = unit(ahead.map((v, i) => v + across[i] * sx - above[i] * sy));
    const c = -(ray[0] * away[0] + ray[1] * away[1] + ray[2] * away[2]), a = Math.acos(clamp(c, -1, 1)), side = unit(ray.map((v, i) => v + away[i] * c));
    let round = Math.atan2(-away[1], side[1]); if (round < 0) round += Math.PI;
    const t = a < edge ? 0.5 - 0.5 * Math.sqrt((edge - a) / edge) : 0.5 + 0.5 * Math.sqrt(Math.min((a - edge) / (WIDEST - edge), 1));
    const gx = t * (NA - 1), gy = round / AROUND * (NP - 1), i = clamp(gx | 0, 0, NA - 2), j = clamp(gy | 0, 0, NP - 2), at = (i, j) => bent[(j * NA + i) * 2];
    const u = mix(mix(at(i, j), at(i + 1, j), gx - i), mix(at(i, j + 1), at(i + 1, j + 1), gx - i), gy - j); if (u <= 0) return null;
    const row = Math.log(1 / u / INNER) / ROW; if (row < 0 || row >= ROWS) return null;
    return [row | 0, Math.atan2(Math.cos(round) * away[2] + Math.sin(round) * side[2], Math.cos(round) * away[0] + Math.sin(round) * side[0])];
  }
  function pluck(px, py, by) {
    const u = under(px, py); if (!u || u[0] === hand.ring) return; hand.ring = u[0];
    plucks[u[0] * 3] = Math.max(0.35, by * (1 - 0.012 * u[0])); plucks[u[0] * 3 + 1] = u[1]; plucks[u[0] * 3 + 2] = 0;
  }
  const awake = () => !still && see.fall < 0.05 && now - began > LAND;

  // ---- every frame
  function step(dt) {
    hand.pull += ((hand.near ? 1 : 0) - hand.pull) * ease(dt, hand.near ? 9 : 5); hand.charge += ((hand.holding ? 1 : 0) - hand.charge) * ease(dt, hand.holding ? 1.9 : 11);
    hand.bx += (hand.x - hand.bx) * ease(dt, 11); hand.by += (hand.y - hand.by) * ease(dt, 11);
    const slip = ease(dt, 3.2); hand.yaw += hand.px * 1.3 * slip; hand.tip += hand.py * 0.8 * slip; hand.px *= 1 - slip; hand.py *= 1 - slip;
    hand.yaw *= Math.exp(-dt * 0.8); hand.tip = clamp(hand.tip, -0.5, 0.6) * Math.exp(-dt * 0.9);
    const give = (h / scale) * 0.0106, held = hand.near ? 1 : 0;
    hand.sx += (clamp((hand.x - place.x) * 0.05, -give, give) * held - hand.sx) * ease(dt, 7); hand.sy += (clamp((hand.y - place.y) * 0.05, -give, give) * held - hand.sy) * ease(dt, 7);
    for (let i = 0; i < plucks.length; i += 3) { if (plucks[i + 2] >= 0) plucks[i] *= Math.exp(-dt * 1.9); plucks[i + 2] += dt; }
  }
  function drawHole(t) {
    const far = fall > 0 ? Math.max(1.25, 12.9 * Math.exp(-2.5 * fall * fall * (1 + 0.6 * fall))) : 12.9 + Math.sin(now * 0.7) * 0.1 - 1.5 * hand.charge;
    const lean = clamp(0.5 + hand.tip * 0.8, 0.03, 1.1), roll = -0.16 + hand.yaw * 0.12, turn = orbit + hand.yaw, flash = t > LAND ? Math.exp(-(t - LAND) * 2.8) : 0, breath = 0.5 + 0.5 * Math.sin(now * 1.05);
    away = [Math.cos(lean) * Math.cos(turn), Math.sin(lean), Math.cos(lean) * Math.sin(turn)]; ahead = away.map((v) => -v);
    const level = unit([-ahead[2], 0, ahead[0]]), stand = [level[1] * ahead[2] - level[2] * ahead[1], level[2] * ahead[0] - level[0] * ahead[2], level[0] * ahead[1] - level[1] * ahead[0]];
    across = level.map((v, i) => v * Math.cos(roll) + stand[i] * Math.sin(roll)); above = stand.map((v, i) => v * Math.cos(roll) - level[i] * Math.sin(roll));
    bend(far);
    for (let i = 0; i < ROWS; i++) { const r = INNER * Math.exp((i + 0.5) * ROW), x = start[i] + spin * 1.05 * r ** -1.5 * TURNS / TAU * 2.2; turned[i] = x - Math.floor(x); }
    for (let i = 0; i < plucks.length; i += 3) { heard[i] = plucks[i + 2] < 0 ? 0 : plucks[i]; heard[i + 1] = plucks[i + 1]; heard[i + 2] = Math.max(0, plucks[i + 2]); }
    const k = scene.h / h, c = k * scale, wave = now - shockAt;
    gl.bindFramebuffer(gl.FRAMEBUFFER, scene.f); gl.viewport(0, 0, scene.w, scene.h); gl.disable(gl.BLEND); gl.clearColor(0, 0, 0, 1); gl.clear(gl.COLOR_BUFFER_BIT);
    // Nothing is drawn where the words stand.
    const part = fall === 0; if (part) { const below = clamp(Math.floor((1 - place.to - 0.02) * scene.h), 0, scene.h - 1); gl.enable(gl.SCISSOR_TEST); gl.scissor(0, below, scene.w, scene.h - below); }
    space.use(); space.texture("uLut", 0, paths); space.texture("uSoft", 1, rings);
    space.set("uRes", scene.w, scene.h); space.set("uMid", place.x * c, place.y * c); space.set("uFocal", scene.h * LENS); space.set("uAc", edge); space.set("uAm", WIDEST);
    space.set("uN", ...away); space.set("uX", ...across); space.set("uY", ...above); space.set("uZ", ...ahead); space.floats("uOff", turned); space.threes("uPluck", heard);
    space.set("uHot", 1.55 + 0.18 * breath + 0.9 * flash + 1.1 * hand.charge + 1.5 * fall); space.set("uFar", 0.12 + 0.16 * flash);
    space.set("uShockR", wave < 1.8 ? 2.2 + wave * 12 : 0); space.set("uShockA", wave < 1.8 ? 2.6 * shockBy * Math.exp(-wave * 2.1) : 0);
    space.set("uTouch", hand.bx * c, hand.by * c, hand.pull * (hand.holding ? 0.7 : 0.32) * (1 - smooth(0, 0.2, fall)), h * 0.147 * k); draw();
    if (part) gl.disable(gl.SCISSOR_TEST);
    down.use(); let from = scene;
    glow.forEach((to, i) => { gl.bindFramebuffer(gl.FRAMEBUFFER, to.f); gl.viewport(0, 0, to.w, to.h); down.texture("uT", 0, from.t); down.set("uPx", 1 / from.w, 1 / from.h); down.set("uRes", to.w, to.h); down.set("uCut", i ? 0 : 1); draw(); from = to; });
    up.use(); gl.enable(gl.BLEND); gl.blendFunc(gl.ONE, gl.ONE);
    for (let i = glow.length - 1; i > 0; i--) { const a = glow[i], b = glow[i - 1]; gl.bindFramebuffer(gl.FRAMEBUFFER, b.f); gl.viewport(0, 0, b.w, b.h); up.texture("uT", 0, a.t); up.set("uPx", 0.5 / a.w, 0.5 / a.h); up.set("uRes", b.w, b.h); draw(); }
    gl.disable(gl.BLEND);
  }

  let slow = 0;
  function measure(dt) { slow = dt > 0.024 ? slow + 1 : Math.max(0, slow - 0.25); if (slow > 16 && detail > 0.42) { detail *= 0.8; slow = 0; size(); } }

  function frame(dt) {
    dt = Math.min(dt, 0.05); now += dt; const t = still ? 99 : now - began;
    if (!still) measure(dt);
    fall += (see.fall - fall) * (still ? 1 : ease(dt, 12)); if (Math.abs(see.fall - fall) < 0.0006) fall = see.fall;
    step(dt);
    const gather = clamp((t - IN) / (GONE - IN)), open = clamp((t - LAND + 0.02) / 0.66), grown = 1 - (1 - open) ** 4;
    const big = fall > 0 ? 1 : Math.max(0.004, grown * 1.1 - 0.1 * smooth(0.55, 1, open)), turn = fall > 0 ? 0 : (1 - grown) * -1.3 * (1 - smooth(0.5, 0.72, open));
    if (!hit && t >= LAND) { hit = true; if (!still) shock(1); }
    if (!still) { spin += dt * (1.15 + 7 * (1 - smooth(LAND, LAND + 0.9, t)) + 3 * hand.charge + 5 * fall); orbit += dt * (0.11 + 0.6 * (1 - smooth(LAND, LAND + 0.8, t))); }
    const seen = (open > 0 || fall > 0) && fall < 0.995; if (seen) drawHole(t);
    gl.bindFramebuffer(gl.FRAMEBUFFER, null); gl.viewport(0, 0, w, h); last.use();
    last.texture("uSpace", 0, scene.t); last.texture("uGlow", 1, glow[0].t); last.texture("uNotes", 2, notes);
    last.set("uRes", w, h); last.set("uHub", place.x * scale, place.y * scale);
    last.set("uHole", big, turn, seen ? 1 - smooth(0.86, 0.99, fall) : 0, open >= 0.82 || fall > 0 ? h * 9 : mix(w * 0.5 * big, h * 2.2, smooth(0.62, 0.82, open) ** 2));
    const since = Math.max(0, now - shockAt), pop = 1 + 0.1 * Math.exp(-since * 7) * shockBy * Math.sin(Math.min(1, since * 7) * 3.14), breath = 0.5 + 0.5 * Math.sin(now * 1.05);
    last.set("uNote", (place.x + hand.sx) * scale, (place.y + hand.sy) * scale, place.wide * scale * 1.28 * (1 + 0.012 * breath) * (1 - 0.09 * hand.charge) * pop * Math.exp(5.4 * fall * fall), 1 - smooth(0.8, 0.94, fall));
    const gone = smooth(0, 0.3, fall) * 2; last.set("uFade", 0, 1, place.from + gone, place.to + gone);
    // On the way in the rings rush to the point; falling, they rush past; behind the phone they travel outwards with the beat.
    if (fall > 0) { const by = 1.1 * smooth(0.12, 0.6, fall) * (1 - smooth(0.8, 1, fall)); last.set("uRush", Math.max(by, see.rings), 13 * fall * fall + 3 * fall + see.travel, 1.4 * fall); }
    else last.set("uRush", still ? 0 : smooth(0.02, 0.4, gather) * (1 - smooth(GONE - 0.1, GONE, t)), -(15 * gather ** 3 + 5 * gather), -3.4 * gather * gather);
    const spark = t >= LAND || fall > 0 ? 0 : smooth(0.05, 0.2, t) * (0.55 + 0.45 * Math.sin(t * 41) * Math.sin(t * 23)) + 1.8 * gather ** 6 * (t < GONE ? 1 : Math.max(0, 1 - (t - GONE) * 14));
    last.set("uSpark", spark, (1.1 + 2.2 * gather ** 5) * h / 852); last.set("uSeed", still ? 0 : ((now * 24) | 0) % 97); draw();
  }

  resize(); drawHole(0);
  return {
    place, see, frame, resize,
    /** Begin where the notes are already there, for someone who comes back in the middle of the page. */
    settled() { began = now - 9; hit = true; },
    point(x, y) {
      if (!awake()) { hand.near = false; return; }
      const dx = x - hand.x, dy = y - hand.y, far = Math.hypot(dx, dy), first = !hand.near;
      if (first) { hand.near = true; hand.ring = -1; if (hand.pull < 0.05) { hand.bx = x; hand.by = y; } }
      else { hand.px += dx / (w / scale); hand.py += dy / (h / scale); if (!hand.holding) { const n = clamp((far / 4) | 0, 1, 12); for (let i = 1; i <= n; i++) pluck(hand.x + dx * i / n, hand.y + dy * i / n, clamp(0.35 + far / 60, 0.35, 1)); } }
      hand.x = x; hand.y = y;
    },
    press(x, y) { if (awake() && Math.hypot(x - place.x, y - place.y) < (h / scale) * 0.125) hand.holding = true; },
    release() { if (hand.holding) { hand.holding = false; shock(clamp(0.35 + hand.charge)); } },
    leave() { hand.near = false; if (hand.holding) this.release(); },
  };
}
