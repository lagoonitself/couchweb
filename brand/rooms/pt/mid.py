import sys; from bake import bake
s=float(sys.argv[1]); sp=int(sys.argv[2])//4; o=sys.argv[3]; only=sys.argv[4].split(',') if len(sys.argv)>4 else None
R=lambda x:int(x*s)//2*2
B=[('nd','bed2.glsl',dict(EYE='vec3(0,.125,.80)',AP='.0065',W0='vec2(-.232,-.052)',W1='vec2(.148,.1855)'),1920,1200),
   ('np','bed2.glsl',dict(EYE='vec3(0,.150,.95)',AP='.0065',PORT='1',W0='vec2(-.082,-.032)',W1='vec2(.082,.320)'),900,1932)]
D=dict(MZ='2.6',W0='vec2(-.51,.60)',W1='vec2(1.07,1.5875)',AP='.032'); P=dict(MZ='2.6',PORT='1',W0='vec2(-.46,.594)',W1='vec2(.46,2.57)',AP='.026')
J=[dict(name=o+n,scene=c,defs=d,w=R(w),h=R(h),passes=sp) for n,c,d,w,h in B]
for n,d,w,h in (('d',D,1920,1200),('p',P,900,1934)):
    J+=[dict(name=o+n+'soft',scene='room2.glsl',defs=d,w=R(w*.45),h=R(h*.45),passes=sp),dict(name=o+n+'desk',scene='room2.glsl',defs=d,w=R(w),h=R(h),passes=sp,plate=1)]
bake([j for j in J if not only or j['name'][len(o):] in only])
