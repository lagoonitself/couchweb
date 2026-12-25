# film shots and app pictures for the middle of the page
from PIL import Image; import numpy as np, json, subprocess, os
from pathlib import Path
O=Path(str(__import__('pathlib').Path(__file__).resolve().parents[2]/'site')); U='https://storage.googleapis.com/shaka-demo-assets/sintel/v-2160p-17000k-libx264.mp4'
# name: second, where the tall cut looks, how bright
S={'face':(345,.565,1),'mist':(395,.42,.8),'te':(115,.25,1),'ta':(400,.70,.62),'hi':(310,.55,.5),'ml':(520,.47,1.25),'kn':(122,.72,1.1),'en':(505,.50,.95)}
lin=lambda a:(a/255.)**2.2
def glow(im):
    a=lin(np.asarray(im.resize((48,27),Image.BOX)).astype(float)); x=(np.arange(48)+.5)/24-1
    return [[round(float(v),3) for v in (a*k[None,:,None]).sum((0,1))/(27*k.sum())] for k in (np.clip(-x,0,1),1-abs(x),np.clip(x,0,1))]
g={}
for n,(t,cx,b) in S.items():
    f=f's4/k{t}.png'
    if not os.path.exists(f): subprocess.run(['ffmpeg','-nostdin','-v','error','-ss',str(t),'-i',U,'-frames:v','1','-y',f])
    im=Image.open(f).convert('RGB'); w,h=im.size
    if b!=1: im=Image.fromarray((np.clip((np.asarray(im)/255.)**2.2*b,0,1)**(1/2.2)*255+.5).astype(np.uint8))
    im.resize((2560,round(2560*h/w)),Image.LANCZOS).save(O/f'films/{n}.webp',quality=78,method=6)
    tw=int(h*.47); x=int(min(max(cx*w-tw/2,0),w-tw)); im.crop((x,0,x+tw,h)).save(O/f'films/{n}-tall.webp',quality=76,method=6)
    g[n]=glow(im); g['_'+n]=[round(w/h,4),round((x+tw/2)/w,4)]; print(n,w,h,(O/f'films/{n}.webp').stat().st_size//1024,(O/f'films/{n}-tall.webp').stat().st_size//1024)
for out,src in (('tv','tv-home'),('phone','mob-film'),('phone-wide','land-home'),('computer','desk-home')):
    im=Image.open(f'cap/{src}.png').convert('RGB'); im.save(O/f'screens/{out}.webp',quality=86,method=6); g[out]=glow(im); print(out,im.size,(O/f'screens/{out}.webp').stat().st_size//1024)
json.dump(g,open('shots.json','w'))
