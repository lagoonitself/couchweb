# turns the light passes into the page's pictures
import sys,json,io,numpy as np
from pathlib import Path
from PIL import Image,ImageFilter
import cv2
from tm import aces
pre=sys.argv[1]; O=Path(str(__import__('pathlib').Path(__file__).resolve().parents[3]/'site')); (O/'room').mkdir(exist_ok=True); (O/'scenes').mkdir(exist_ok=True)
def load(n):
    r=np.load(pre+n+'.npz'); return [np.nan_to_num(r[f'a{i}'].astype(np.float32)) for i in range(4)]
def clean(x,h):  # light denoise where it is dark, in the stored (cube root) space
    if h<=0: return x
    e=(np.clip(x,0,1)*255).astype(np.uint8); m=cv2.medianBlur(e.copy(),5); bad=np.abs(e.astype(int)-m).max(2)>24; g=e.max(2)<150; e=np.where((bad&g)[...,None],m,e).astype(np.uint8); d=cv2.fastNlMeansDenoisingColored(e[...,::-1].copy(),None,h,h,5,15)[...,::-1]/255.
    return d
def fill(rgb,a):
    k=a[...,None]; b=cv2.GaussianBlur(rgb*k,(0,0),14); w=cv2.GaussianBlur(a,(0,0),14)[...,None]; near=cv2.GaussianBlur(rgb*k,(0,0),1.5)/np.maximum(cv2.GaussianBlur(a,(0,0),1.5)[...,None],1e-4)
    out=np.where(k>.98,rgb,np.where(k>.02,rgb,np.where(cv2.GaussianBlur(a,(0,0),1.5)[...,None]>.02,near,b/np.maximum(w,1e-3)))); return out
def save(p,arr,q,a=None):
    r=np.random.default_rng(3); h,w=arr.shape[:2]
    n=cv2.resize(r.normal(0,NOISE/255,((h+1)//2,(w+1)//2,3)).astype(np.float32),(w,h),interpolation=cv2.INTER_NEAREST); arr=arr+n  # keeps soft light from stepping
    im=Image.fromarray((np.clip(arr,0,1)*255+.5).astype(np.uint8))
    if a is not None: im.putalpha(Image.fromarray((a*255+.5).astype(np.uint8)))
    im.save(p,quality=q,method=6,use_sharp_yuv=True,alpha_quality=90,exact=True); return p.stat().st_size
def share(B,C,size):
    l=B@np.array([.3,.5,.2],np.float32); s=7
    c=cv2.GaussianBlur(np.minimum(C,l[...,None]),(0,0),s); w=cv2.GaussianBlur(l,(0,0),s)[...,None]+1e-6; r=c/w; r/=np.maximum(r.sum(2,keepdims=True),1e-4)
    return cv2.resize(r,size,interpolation=cv2.INTER_AREA)
H=float(sys.argv[2]) if len(sys.argv)>2 else 0
meta={}; NOISE=1.3
for n in (sys.argv[3] if len(sys.argv)>3 else 'dp'):
    R=load(n+'0'); F=load(n+'1'); al=np.clip(F[0][...,3],0,1); h,w=al.shape; ys=np.where(al.max(1)>.01)[0]; xs=np.where(al.max(0)>.01)[0]
    y0=max(ys[0]-6,0); y1=min(ys[-1]+7,h); x0=max(xs[0]-6,0); x1=min(xs[-1]+7,w); tot=0
    m=dict(size=[w,h],box=[x0/w,y0/h,x1/w,y1/h],s={})
    for k,i in (('lamp',0),('tv',1),('moon',3)):
        r=R[i][...,:3]; f=fill(F[i][...,:3]/np.maximum(al,1e-3)[...,None],al)[y0:y1,x0:x1]
        S=1.0 if k=='lamp' else float(np.percentile(r,99.9)); Sf=float(np.percentile(f,99.9)); m['s'][k]=[round(S,4),round(Sf,4)]
        er=clean(np.cbrt(np.clip(r/S,0,1)),H); ef=clean(np.cbrt(np.clip(f/Sf,0,1)),H)
        tot+=save(O/f'room/{n}-{k}.webp',er,93 if k=='lamp' else 88 if k=='tv' else 82); tot+=save(O/f'room/{n}-sofa-{k}.webp',ef,88 if k!='moon' else 80,al[y0:y1,x0:x1] if k=='lamp' else None)
    full=share(R[1][...,:3],R[2][...,:3],(w//8,h//8)); NOISE_=NOISE; tot+=save(O/f'room/{n}-share.webp',full,90)
    m['sofaShare']=np.round((F[2][...,:3].sum((0,1))/F[2][...,:3].sum()),3).tolist()
    meta[n]=m; print(n,m,tot//1024,'KB')
    a=al[...,None]; c=[R[i][...,:3]*(1-a)+F[i][...,:3] for i in range(4)]; np.savez(pre+n+'_c.npz',*[x.astype(np.float16) for x in c])
cam={'d':dict(cam=[0,1.62,6.6],tv=[0,1.22,.95,.534],win=[-2.55,-.90,2.55,2.20]),'p':dict(cam=[0,1.62,7.6],tv=[0,1.16,.76,.4275],win=[-1.35,-1.50,1.35,4.30])}
for n in meta: meta[n]|=cam[n]; meta[n]['box']=[round(float(v),5) for v in meta[n]['box']]
if len(meta)==2: (O/'room/room-data.js').write_text('/* Written with the pictures of the room: where the camera stood, and how bright each picture is. */\nexport default '+json.dumps(meta).replace(' ','')+';\n')
