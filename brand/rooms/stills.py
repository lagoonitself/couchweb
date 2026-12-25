# still versions of the rooms, drawn by the page's own code
from playwright.sync_api import sync_playwright; from PIL import Image; from pathlib import Path; import io
O=Path(str(__import__('pathlib').Path(__file__).resolve().parents[2]/'site'))
S={'still':dict(set='room',lamp=1,tv=0,need=['b0']),'on':dict(set='room',lamp=0,tv=1,need=['b0']),'off':dict(set='room',lamp=.04,tv=0,need=['b0']),
 'night':dict(set='night',lamp=0,screen=1,need=['phone']),'desk':dict(set='desk',lamp=0,tv=1,quiet=.45,need=['b0','computer'])}
with sync_playwright() as pw:
    b=pw.chromium.launch(executable_path='/usr/bin/chromium',args=['--use-angle=gl-egl','--ignore-gpu-blocklist','--enable-gpu'])
    for k,w,h in (('d',1600,973),('p',450,967)):
        p=b.new_page(viewport=dict(width=w,height=h),device_scale_factor=1.25 if k=='d' else 2); p.on('console',lambda m:print(m.text[:300])); p.goto('http://127.0.0.1:8947/404.html')
        for name,st in S.items():
            p.evaluate('''async(st)=>{const {openRoom}=await import('/room.js');const c=document.createElement('canvas');const s=document.createElement('div');s.id='box';document.body.append(s);s.append(c);s.style.cssText='position:fixed;inset:0;z-index:99;background:#000';c.style.cssText='width:100%;height:100%;opacity:1';const r=await openRoom(c);await r.fit();for(const x of ['room','night','desk'])await r.furnish(x).ready;for(const n of st.need)await r.picture(n).ready;const P=n=>({now:n,next:n,blend:0,zoom:1,zoomNext:1});const d=()=>{r.draw({time:0,lean:[0,0],step:0,...st,main:P(st.need[0]),computer:P(st.need[1]??st.need[0])});requestAnimationFrame(d)};d()}''',st)
            p.wait_for_timeout(900); im=Image.open(io.BytesIO(p.locator('#box').screenshot())).convert('RGB')
            f=O/f'room/{k}-{name}.webp'; im.save(f,quality=86,method=6); print(f.name,im.size,f.stat().st_size//1024)
            p.reload()
    b.close()
