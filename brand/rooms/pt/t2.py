import sys; import bake as K; from tm import *
from pathlib import Path
S=str(__import__('pathlib').Path(__file__).resolve().parents[3]/'site/screens/')
if __name__=="__main__": sp=int(sys.argv[1]); s=float(sys.argv[2]); which=sys.argv[3] if len(sys.argv)>3 else "bd"
B=dict(CP='vec3(.02,.135,.62)',CT='vec3(.0,.092,0)',FOC='.615',AP='.007',GAIN='1.')
D=dict(CP='vec3(.30,.50,1.42)',CT='vec3(.0,.27,0)',FOC='1.46',AP='.010',GAIN='1.')
J={'bed':('bed.glsl',B|dict(W0='vec2(-.313,-.158)',W1='vec2(.223,.177)'),1440,900,'phone-film.webp'),
'bedm':('bed.glsl',B|dict(W0='vec2(-.105,-.137)',W1='vec2(.155,.238)'),786,1133,'phone-film.webp'),
'desk':('desk.glsl',D|dict(W0='vec2(-.375,-.30)',W1='vec2(.735,.394)'),1440,900,'laptop.webp'),
'deskm':('desk.glsl',D|dict(W0='vec2(-.285,-.27)',W1='vec2(.265,.45)'),786,1029,'laptop.webp')}
def comp(n,ka=1,kd=1,kb=1,scr=1):
    r=np.load(n+'.npz'); a=[r[f'a{i}'][...,:3].astype(float) for i in range(4)]
    im=aces(a[0]*ka+a[1]*kb+a[3]*kd)**(1/2.2)+ (np.clip(a[2],0,1)**(1/2.2) if scr else 0)
    return Image.fromarray((np.clip(im,0,1)*255+.5).astype(np.uint8))
if __name__=='__main__':
    K.bake([dict(name=n,scene=v[0],defs=v[1],w=int(v[2]*s),h=int(v[3]*s),passes=sp,shot=S+v[4]) for n,v in J.items() if n[0] in which])
    for n in J:
        if n[0] in which:
            r=np.load(n+'.npz'); print(n,[np.percentile(r[f'a{i}'][...,:3],[50,95]).round(4) for i in range(4)])
    W=Image.new('RGB',(1500,1500)); x=y=h=0
    for n,(ka,kd,kb) in {'bed':(3,1.5,9),'desk':(6,1.6,7),'bedm':(3,1.5,9),'deskm':(6,1.6,7)}.items():
        if n[0] not in which: continue
        i=comp(n,ka,kd,kb); i.thumbnail((748,740)); 
        if x+i.width>1500: x=0;y+=h
        W.paste(i,(x,y)); x+=i.width+3; h=i.height+3
    W.save('../bd.jpg',quality=90)
