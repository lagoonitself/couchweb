import sys; from bake import bake; import t2
D=dict(W0='vec2(-2.55,-.90)',W1='vec2(2.55,2.20)',MZ='2.6'); P=dict(W0='vec2(-1.35,-1.50)',W1='vec2(1.35,4.30)',MZ='2.6',PORT='1')
s=float(sys.argv[1]); sp=int(sys.argv[2])//4; o=sys.argv[3]
R=lambda x:int(x*s)//2*2
J=[dict(name=o+n+str(k),scene='room.glsl',defs=d,w=R(w),h=R(h),passes=sp if k==0 else sp//2,plate=k) for n,d,w,h in (('d',D,2000,1216),('p',P,900,1934)) for k in (0,1)]
J+=[dict(name=o+n,scene=t2.J[n][0],defs=t2.J[n][1],w=R(w),h=R(h),passes=sp,shot=t2.S+t2.J[n][4]) for n,w,h in (('bed',1920,1200),('bedm',1000,1441),('desk',1920,1200),('deskm',1000,1309))]
J+=[dict(name=o+n,scene='room.glsl',defs=dict(WALL='1',MZ='2.6',W0=a,W1=b),w=R(w),h=R(h),passes=sp//2,plate=0) for n,a,b,w,h in (('wall','vec2(-1.,.82)','vec2(1.,1.93)',1920,1066),('wallm','vec2(-.62,.55)','vec2(.38,1.93)',900,1242))]
only=sys.argv[4].split(',') if len(sys.argv)>4 else None
bake([j for j in J if not only or j['name'][len(o):] in only])
