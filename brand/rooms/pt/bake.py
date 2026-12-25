import sys,json,time,base64,numpy as np
from pathlib import Path
from playwright.sync_api import sync_playwright
H=Path(__file__).parent
JS='''async(a)=>{const c=document.createElement('canvas');const g=c.getContext('webgl2');g.getExtension('EXT_color_buffer_float');g.getExtension('EXT_float_blend');
const sh=(t,s)=>{const x=g.createShader(t);g.shaderSource(x,s);g.compileShader(x);if(!g.getShaderParameter(x,g.COMPILE_STATUS))throw Error(g.getShaderInfoLog(x));return x};
const p=g.createProgram();g.attachShader(p,sh(g.VERTEX_SHADER,`#version 300 es
void main(){gl_Position=vec4(vec2(gl_VertexID%2,gl_VertexID/2)*4.-1.,0,1);}`));g.attachShader(p,sh(g.FRAGMENT_SHADER,a.src));g.linkProgram(p);if(!g.getProgramParameter(p,g.LINK_STATUS))throw Error(g.getProgramInfoLog(p));g.useProgram(p);
const f=g.createFramebuffer();g.bindFramebuffer(g.FRAMEBUFFER,f);const n=[0,1,2,3];n.forEach(i=>{const t=g.createTexture();g.bindTexture(g.TEXTURE_2D,t);g.texStorage2D(g.TEXTURE_2D,1,g.RGBA32F,a.w,a.h);g.framebufferTexture2D(g.FRAMEBUFFER,g.COLOR_ATTACHMENT0+i,g.TEXTURE_2D,t,0)});g.drawBuffers(n.map(i=>g.COLOR_ATTACHMENT0+i));
n.forEach(i=>g.clearBufferfv(g.COLOR,i,[0,0,0,0]));
if(a.shot){const im=new Image;im.src=a.shot;await im.decode();const t=g.createTexture();g.activeTexture(g.TEXTURE0);g.bindTexture(g.TEXTURE_2D,t);g.pixelStorei(g.UNPACK_FLIP_Y_WEBGL,true);g.texImage2D(g.TEXTURE_2D,0,g.SRGB8_ALPHA8,g.RGBA,g.UNSIGNED_BYTE,im);g.generateMipmap(g.TEXTURE_2D);g.texParameteri(g.TEXTURE_2D,g.TEXTURE_MIN_FILTER,g.LINEAR_MIPMAP_LINEAR);g.texParameteri(g.TEXTURE_2D,g.TEXTURE_WRAP_S,g.CLAMP_TO_EDGE);g.texParameteri(g.TEXTURE_2D,g.TEXTURE_WRAP_T,g.CLAMP_TO_EDGE)}
g.uniform1i(g.getUniformLocation(p,'shot'),0);g.uniform2f(g.getUniformLocation(p,'res'),a.w,a.h);g.uniform1i(g.getUniformLocation(p,'plate'),a.plate);const us=g.getUniformLocation(p,'seed0');
g.enable(g.BLEND);g.blendFunc(g.ONE,g.ONE);g.viewport(0,0,a.w,a.h);g.enable(g.SCISSOR_TEST);const T=a.tile,one=new Float32Array(4);
for(let s=0;s<a.passes;s++){g.uniform1ui(us,s+1+a.seed);for(let y=0;y<a.h;y+=T)for(let x=0;x<a.w;x+=T){g.scissor(x,y,T,T);g.drawArrays(g.TRIANGLES,0,3);g.flush();}g.readBuffer(g.COLOR_ATTACHMENT0);g.readPixels(0,0,1,1,g.RGBA,g.FLOAT,one);await new Promise(r=>setTimeout(r))}
const R=[];for(const i of n){g.readBuffer(g.COLOR_ATTACHMENT0+i);const b=new Float32Array(a.w*a.h*4);g.readPixels(0,0,a.w,a.h,g.RGBA,g.FLOAT,b);const h=new Uint8Array(b.buffer);let s='';for(let k=0;k<h.length;k+=32766)s+=btoa(String.fromCharCode.apply(null,h.subarray(k,k+32766)));R.push(s)}
return [R,g.getError()]}'''
def bake(jobs):
    with sync_playwright() as pw:
        b=pw.chromium.launch(executable_path='/usr/bin/chromium',args=['--use-angle=gl-egl','--ignore-gpu-blocklist','--enable-gpu','--disable-gpu-watchdog'])
        out=[]
        for j in jobs:
            t=time.time(); p=b.new_page(); p.set_default_timeout(0)
            src=(H/'common.glsl').read_text(); L=src.split('\n',1); defs=f"#define SPP {j.get('spp',4)}\n#define SHOT {1 if j.get('shot') else 0}\n"+''.join(f'#define {k} {v}\n' for k,v in j['defs'].items())
            full=L[0]+'\n'+defs+L[1]+(H/j['scene']).read_text()+((H/'cam.glsl').read_text() if 'CP' in j['defs'] else (H/'cam2.glsl').read_text() if 'EYE' in j['defs'] else '')+(H/'main.glsl').read_text()
            a=dict(src=full,w=j['w'],h=j['h'],passes=j['passes'],tile=j.get('tile',256),plate=j.get('plate',0),seed=j.get('seed',0),shot=j.get('shot'))
            if a['shot']: a['shot']='data:image/webp;base64,'+base64.b64encode(Path(a['shot']).read_bytes()).decode()
            R,e=p.evaluate(JS,a); n=j['passes']*j.get('spp',4)
            arr=[np.frombuffer(base64.b64decode(r),np.float32).reshape(j['h'],j['w'],4)[::-1]/n for r in R]
            np.savez(H/(j['name']+'.npz'),**{f'a{i}':x.astype(np.float16) for i,x in enumerate(arr)}); print(j['name'],round(time.time()-t,1),'s err',e,flush=True); p.close()
        b.close()
