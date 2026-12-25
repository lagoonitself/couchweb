from PIL import Image; import numpy as np; from pathlib import Path
O=Path(str(__import__('pathlib').Path(__file__).resolve().parents[2]/'site/films')); O.mkdir(exist_ok=True)
sets={'s':['st/s-310.jpg','st/s-345.jpg','st/s-430.jpg','st/s-560.jpg'],'t':['hi/t-420.png','hi/t-210.png','hi/t-540.png'],'b':['hi/b-440.png','hi/b-20.png','hi/b-350.png','hi/b-480.png']}
cx={'st/s-345.jpg':.62,'hi/t-420.png':.75,'hi/t-540.png':.6}
lin=lambda a:(a/255.)**2.2
def glow(im):
    a=lin(np.asarray(im.resize((48,27),Image.BOX)).astype(float)); x=(np.arange(48)+.5)/24-1
    w=[np.clip(-x,0,1),1-abs(x),np.clip(x,0,1)]; return [[round(float(v),3) for v in (a*k[None,:,None]).sum((0,1))/(27*k.sum())] for k in w]
out={}
W=Image.new('RGB',(1300,560)); n=0
for f,l in sets.items():
    out[f]=[]
    for i,p in enumerate(l):
        im=Image.open(p).convert('RGB'); w,h=im.size
        if f=='t': im=im.crop((0,int(h*.085),w,h)); w,h=im.size
        nw=min(w,int(h*16/9)); x=int((w-nw)*cx.get(p,.5)); im=im.crop((x,0,x+nw,min(h,int(nw*9/16)))).resize((1120,630),Image.LANCZOS)
        im.save(O/f'{f}{i}.webp',quality=74,method=6); print(p,(O/f'{f}{i}.webp').stat().st_size//1024); out[f].append(glow(im)); t=im.resize((320,180)); W.paste(t,(n%4*323,n//4*183)); n+=1
W.save('st.jpg')
import json
def lum(p): return glow(Image.open(p).convert('RGB').resize((1120,630)))
out['app']=[lum(str(__import__('pathlib').Path(__file__).resolve().parents[2]/'site/screens/tv-home.webp'))]
Path(str(__import__('pathlib').Path(__file__).resolve().parents[2]/'site/films/glow.js')).write_text('/* The average light of each picture at the left, middle and right of the TV. Made with the pictures. */\nexport default '+json.dumps(out).replace(' ','')+';\n')
