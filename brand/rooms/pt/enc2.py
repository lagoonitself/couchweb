import sys,json,re,numpy as np,cv2
sys.argv=[sys.argv[0],sys.argv[1]]
from pathlib import Path; from PIL import Image
src=open('enc.py').read(); exec(src[:src.index("H=float")]); NOISE=1.3; H=2.0
o=sys.argv[1]; p=O/'room/room-data.js'; data=json.loads(re.search(r'default (.*);',p.read_text(),re.S).group(1))
NT={'d':dict(eye=[0,.125,.80],win=[-.232,-.052,.148,.1855],screen=[0,.0453,.0768,.0345]),'p':dict(eye=[0,.150,.95],win=[-.082,-.032,.082,.320],screen=[0,.0875,.0345,.0768])}
DK={'d':dict(eye=[.35,1.55,9.0],win=[-.51,.60,1.07,1.5875],z=7.0,screen=[.55,1.13,.40,.25]),'p':dict(eye=[0,1.75,10.0],win=[-.46,.594,.46,2.57],z=8.0,screen=[0,1.13,.40,.25])}
tot=0
for n in 'dp':
    d=data[n]
    if 's' in d: s=d.pop('s'); d['gains']=[s['lamp'][0],s['tv'][0],s['moon'][0]]; d['sofaGains']=[s['lamp'][1],s['tv'][1],s['moon'][1]]
    d.pop('size',None); d.pop('sofaShare',None)
    a=load('n'+n); g=[]
    for k,i,pc,q in (('lamp',0,99.95,90),('screen',1,99.7,84),('moon',3,99.9,84)):
        r=a[i][...,:3]; S=float(np.percentile(r,pc)); g.append(round(S,5)); tot+=save(O/f'room/{n}-night-{k}.webp',clean(np.cbrt(np.clip(r/S,0,1)),H),q)
    d['night']=NT[n]|dict(gains=g)
    f=load(n+'desk'); al=np.clip(f[0][...,3],0,1); g=[]
    for k,i,pc,q in (('lamp',0,99.9,88),('screen',1,99.8,86),('moon',3,99.9,80)):
        r=fill(f[i][...,:3]/np.maximum(al,1e-3)[...,None],al); S=float(np.percentile(r[al>.5],pc)); g.append(round(S,6)); tot+=save(O/f'room/{n}-desk-{k}.webp',clean(np.cbrt(np.clip(r/S,0,1)),H),q,al if k=='lamp' else None)
    s=load(n+'soft'); L=[]; sg=[]
    for i,pc in ((0,99.9),(1,99.8),(3,99.8)):
        r=s[i][...,:3]; m=cv2.medianBlur(np.cbrt(r).astype(np.float32),5)**3; r=np.where(r>m*1.6,m,r); r=cv2.GaussianBlur(r,(0,0),2.5); S=float(np.percentile(r,pc)); sg.append(round(S,5)); L.append(np.cbrt(np.clip(r/S,0,1)))
    tot+=save(O/f'room/{n}-soft.webp',np.concatenate(L,0),90)
    d['desk']=DK[n]|dict(gains=g,softGains=sg)
p.write_text('/* Written with the pictures of the rooms: where the camera stood, where the screens are, and how bright each picture is. */\nexport default '+json.dumps(data).replace(' ','')+';\n'); print(tot//1024,'KB')
G=json.load(open('../shots.json')); q=O/'films/glow.js'; old=json.loads(re.search(r'default (.*);',q.read_text(),re.S).group(1)); old.pop('app',None); look={k[1:]:v[1] for k,v in G.items() if k[0]=='_'}
for k in list(old):
    if k not in 'stb': old.pop(k)
old|={k:v for k,v in G.items() if k[0]!='_'}; old['look']=look
q.write_text('/* The average light of each picture at the left, middle and right of a screen, and where to look when it is cut tall. Made with the pictures. */\nexport default '+json.dumps(old).replace(' ','')+';\n')
