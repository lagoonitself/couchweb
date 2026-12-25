#define EPS .0012
#define STEP .92
#define MAXD 14.
#ifdef WALL
#define WF -1.
#else
#define WF 1.
#endif
#define FILL .16
bool camRay; bool first=false;
#ifdef WALL
const vec3 TV=vec3(1.7,.95,2.0); const vec2 TS=vec2(.8,.45); const vec3 LP=vec3(-.95,2.50,.40); const float SW=1.; const float PX=9.; const float RZ=8.; const vec3 CAM=vec3(0,1.35,4.);
#elif defined(PORT)
const vec3 TV=vec3(0,1.16,.30); const vec2 TS=vec2(.76,.4275); const vec3 LP=vec3(.93,1.86,.62); const float SW=.80; const float PX=-.98; const float RZ=11.5; const vec3 CAM=vec3(0,1.62,7.6);
#else
const vec3 TV=vec3(0,1.22,.30); const vec2 TS=vec2(.95,.534); const vec3 LP=vec3(1.72,1.50,.75); const float SW=1.12; const float PX=-1.72; const float RZ=10.5; const vec3 CAM=vec3(0,1.62,6.6);
#endif
const float SR=.21,SH=.15;
#ifdef PORT
const vec3 MO=vec3(0,1.13,8.0); const vec3 EY=vec3(0,1.75,10.0);
#else
const vec3 MO=vec3(.55,1.13,7.0); const vec3 EY=vec3(.35,1.55,9.0);
#endif
const vec2 MH=vec2(.40,.25);
vec2 desk(vec3 p){ vec3 q=p-vec3(MO.x,.70,MO.z+.10); vec2 r=vec2(rb(q,vec3(1.05,.016,.38),.005),80.); float b=rb(p-MO-vec3(0,-.08,.05),vec3(.5,.36,.2),.02); if(b>.1) return u2(r,vec2(b,80.));
  q=p-MO; r=u2(r,vec2(rb(q+vec3(0,0,.012),vec3(MH+.007,.012),.005),82.)); r=u2(r,vec2(max(max(abs(q.x)-MH.x,abs(q.y)-MH.y),abs(q.z-.0005)-.001),81.));
  r=u2(r,vec2(rb(q-vec3(0,-.33,-.05),vec3(.032,.10,.006),.003),83.)); r=u2(r,vec2(rb(q-vec3(0,-.4095,-.03),vec3(.12,.0045,.085),.003),83.));
  q=p-vec3(MO.x-.02,.7235,MO.z+.25); vec2 g=q.xz+vec2(.21,.056); vec2 c=vec2(clamp(floor(g.x/.0262),0.,15.),clamp(floor(g.y/.0224),0.,4.)); r=u2(r,vec2(rb(q,vec3(.214,.005,.060),.004),83.)); vec3 k=vec3(g.x-(c.x+.5)*.0262,q.y-.0062,g.y-(c.y+.5)*.0224); r=u2(r,vec2(rb(k,vec3(.0117,.0022,.0098),.0018)*.85,84.));
  q=p-vec3(MO.x-.56,.763,MO.z+.10); b=max(abs(length(q.xz)-.040)-.0022,abs(q.y)-.047)-.0012; b=min(b,cyl(q+vec3(0,.044,0),.039,.003,.001)); b=min(b,length(vec2(length(q.xy-vec2(-.050,0))-.023,q.z))-.0052); r=u2(r,vec2(b*.85,85.)); r=u2(r,vec2(cyl(q-vec3(0,.020,0),.0375,.002,.0005),86.));
  return r; }
float shade(vec3 p){ p-=LP; float r=SR-.055*(p.y/SH); float d=abs(length(p.xz)-r)*.97-.003; return max(d,abs(p.y)-SH); }
vec2 sofa(vec3 p){
  p.z-=2.72; vec2 r=vec2(1e9,10.);
  float bb=rb(p-vec3(0,.5,-.35),vec3(SW+.12,.55,.6),.05); if(bb>.25) return vec2(bb,10.);
  float ax=abs(p.x);
  /* the back: a padded panel, bowed at the top */
  vec3 q=p-vec3(0,.47,0); float top=.31+.018*cos(p.x/SW*1.5); q.y*=1.; float back=rb(vec3(q.x,q.y-(top-.31),q.z+.03*q.y),vec3(SW,.31,.105),.065);
  back+=-.004*sin(p.x*9.+sin(p.y*5.))*smoothstep(.2,.5,p.y);
  float seam=min(abs(abs(p.x)-SW*.0),1.); back+=.007*exp(-seam*seam*14000.);
  r=vec2(back,10.);
  float pipe=length(vec2(abs(rb(vec3(q.x,q.y-(top-.31),0),vec3(SW-.004,.306,1.),.065)),abs(q.z+.03*q.y)-.1))-.0075; r=u2(r,vec2(pipe,11.));
  float arm=rb(p-vec3(sign(p.x)*(SW-.02),.36,-.45),vec3(.13,.27,.47),.09); r.x=smin(r.x,arm,.03);
  float base=rb(p-vec3(0,.24,-.45),vec3(SW-.05,.13,.45),.03); r=u2(r,vec2(base,10.));
  float cx=ax-SW*.47; float cu=rb(vec3(cx,p.y-.70+.03*cx*cx*4.,p.z+.215-.12*(p.y-.7)),vec3(SW*.455,.175,.10),.085)-.012*cos(cx*5.)*cos((p.y-.7)*7.); r=u2(r,vec2(cu,10.));
  float seat=rb(vec3(cx,p.y-.43,p.z+.5),vec3(SW*.46,.085,.42),.06); r=u2(r,vec2(seat,10.));
  /* two loose cushions looking over the top */
  vec3 c=p-vec3(-SW*.62,.80,-.30); c.xy*=rot(-.2); c.yz*=rot(-.22); r=u2(r,vec2(pillow(c,vec2(.225,.225),.075),13.));
#ifndef PORT
  /* a throw over the back */
  float bx=p.x-SW*.63; float dn=smoothstep(.80,.45,p.y); float fold=(.010*sin(bx*38.+sin(p.y*3.)*.6)+.007*sin(bx*17.+2.))*(.25+.75*dn)+.012; float len=.36+.02*sin(bx*9.+1.);
  float th=abs(smin(back,cu,.03)-.024-fold)-.006; float lim=max(abs(bx+.02*sin(p.y*7.))-.20*(1.-.10*dn),p.z>-.05?len-p.y:.62-p.y); r=u2(r,vec2(max(th,lim)*.6,12.));
#endif
  float leg=cap(vec3(ax,p.y,abs(p.z+.45)),vec3(SW-.12,.12,.38),vec3(SW-.09,.0,.41),.018); r=u2(r,vec2(leg,14.));
  return r;
}
float leafs(vec3 p){ p-=vec3(PX,.36,.52); float bb=length(vec3(p.x,p.y-.45,p.z))-.72; if(bb>.2) return bb; float d=1e9; for(int i=0;i<11;i++){ float f=float(i),a=f*2.4,h=.52+.42*fract(f*.618),l=.05+.028*fract(f*.37); vec3 q=p; q.xz*=rot(a); q.x-=.045+.012*f*.4; float y=clamp(q.y/h,0.,1.); q.x-=y*y*(.10+.16*fract(f*.71)); q.z-=.03*sin(y*4.+f); float w=l*pow(max(1.-y,0.),.55)*(.55+1.3*y*(1.-y)); float e=length(vec2(max(abs(q.z)-w,0.),max(abs(q.x-abs(q.z)*.25)-.0025,0.))); e=max(e,q.y-h); d=min(d,max(e-.0015,-q.y)*.55); } return d; }
vec2 map(vec3 p){
  /* room */
  float bt=abs(fract(p.x/.52+.5)-.5)*.52; float wall=p.z; if(p.z<.2){ float bat=rb(vec3(bt,p.y-1.4,p.z),vec3(.026,1.4,.014),.004); wall=min(wall,bat); wall=min(wall,rb(p-vec3(0,.07,0),vec3(4.,.07,.02),.006)); wall=min(wall,rb(p-vec3(0,2.62,0),vec3(4.,.045,.03),.01)); }
  vec2 r=vec2(wall,1.); r=u2(r,vec2(min(min(3.2-abs(p.x),2.8-p.y),RZ-p.z),2.)); r=u2(r,vec2(p.y,3.));
  float rg=rb(p-vec3(0,.006,1.75),vec3(1.75,.014,1.0),.01); if(rg<.03) rg-=.004*vn(p.xz*160.); r=u2(r,vec2(rg*.9,4.));
#ifdef WALL
  return r;
#endif
  /* tv and console */
  float b=rb(p-vec3(0,.8,.3),vec3(1.45,.95,.3),.02); if(b<.2){
    r=u2(r,vec2(rb(p-TV,vec3(TS+.014,.018),.008),30.));
    r=u2(r,vec2(max(max(abs(p.x-TV.x)-TS.x,abs(p.y-TV.y)-TS.y),abs(p.z-TV.z-.0175)-.0012),31.));
    r=u2(r,vec2(rb(vec3(abs(p.x)-TS.x*.62,p.y-(TV.y-TS.y-.045),p.z-.3),vec3(.012,.05,.10),.004),30.));
    float ty=TV.y-TS.y-.09; float cw=TS.x+.22; vec3 q=p-vec3(0,ty-.19,.27); float con=rb(q,vec3(cw,.19,.225),.012);
    float sl=abs(fract(p.x/.034)-.5)*.034; if(abs(q.y)<.155&&abs(p.x)<cw-.03) con=max(con,-(max(max(-(q.z-.217),.0055-sl),abs(q.y)-.15)));
    r=u2(r,vec2(con*.85,20.)); r=u2(r,vec2(cap(vec3(abs(p.x),p.y,abs(p.z-.27)),vec3(cw-.16,ty-.38,.15),vec3(cw-.12,0,.18),.016),21.));
    /* books and a vase on the console */
    vec3 k=p-vec3(-(TS.x+.09),ty,.27); r=u2(r,vec2(rb(k-vec3(0,.018,0),vec3(.085,.017,.115),.003),40.)); vec3 k2=k-vec3(.005,.05,0); k2.xz*=rot(.18); r=u2(r,vec2(rb(k2,vec3(.075,.014,.105),.003),41.));
    vec3 v=k-vec3(0,.065,0); float vr=.030+.026*sin(clamp(v.y/.17,0.,1.)*2.9+.35); r=u2(r,vec2(max(abs(length(v.xz)-vr)-.003,abs(v.y-.085)-.085)*.7,42.));
  } else r.x=min(r.x,b);
  /* lamp */
  b=length(vec2(length(p.xz-LP.xz),max(p.y-LP.y-.2,0.)))-.3; if(b<.2){
    r=u2(r,vec2(shade(p)*.95,50.)); r=u2(r,vec2(cap(p,vec3(LP.x,.02,LP.z),LP-vec3(0,.05,0),.0095),51.)); r=u2(r,vec2(cyl(p-vec3(LP.x,.015,LP.z),.135,.015,.006),51.));
    r=u2(r,vec2(length(p-LP)-.032,52.)); } else r.x=min(r.x,b);
  /* plant */
  b=length(vec2(length(p.xz-vec2(PX,.52)),max(p.y-1.4,0.)))-.55; if(b<.2){
    r=u2(r,vec2(leafs(p),60.)); vec3 q=p-vec3(PX,.19,.52); float pr=.135+.025*q.y/.19; r=u2(r,vec2(max(max(length(q.xz)-pr,abs(q.y)-.19),-max(length(q.xz)-pr+.012,-(q.y-.15)))*.9,61.)); } else r.x=min(r.x,b);
  /* picture */
#ifdef NOPIC
  { vec3 q=p-vec3(-1.80,1.74,.022); r=u2(r,vec2(max(rb(q,vec3(.23,.17,.012),.003),-rb(q-vec3(0,0,.012),vec3(.216,.156,.012),.001)),51.)); r=u2(r,vec2(rb(q,vec3(.214,.154,.004),.001),43.)); }
#endif
  r=u2(r,sofa(p)); if(!(camRay&&plate==0)) r=u2(r,desk(p));
  return r;
}
bool isFront(float id){ return id>=80.&&id<90.; }
bool isEmit(float id){ return id==52.; }
void camera(vec2 uv,out vec3 o,out vec3 d){ vec2 w=mix(W0,W1,uv); vec3 q=vec3(w,MO.z); float a=rnd()*6.2831853,l=sqrt(rnd())*(plate==0?AP:.0006); o=EY+vec3(cos(a),sin(a),0)*l; d=normalize(q-o); }
Mat mat(vec3 p,float id){
  if(id==1.) return Mat(vec3(.15,.19,.285)*(.93+.14*fbm(p.xy*3.)),1.,0.,.12);
  if(id==2.) return Mat(p.y>2.7?vec3(.62,.60,.58):vec3(.12,.2,.32),1.,0.,0.);
  if(id==3.){ float pl=floor(p.x/.115); float z=p.z+h1(vec2(pl,3.))*1.9; float bd=floor(z/1.9); float g=fbm(vec2(p.x*46.+pl*9.,z*1.7)); vec3 c=mix(vec3(.20,.105,.055),vec3(.36,.205,.11),g*.8+.3*h1(vec2(pl,bd))); float e=min(abs(fract(p.x/.115)-.5)*-1.+.5,.5)*.115; if(e<.0014||fract(z/1.9)<.0012) c*=.25; return Mat(c,1.,0.,.05); }
  if(id==4.){ vec2 q=p.xz-vec2(0,1.75); float e=max(abs(q.x)-1.75,abs(q.y)-1.0); vec3 c=mix(vec3(.50,.44,.40),vec3(.42,.36,.34),vn(p.xz*90.)); if(abs(e+.12)<.022||abs(e+.19)<.008) c=vec3(.33,.06,.08); return Mat(c,1.,0.,.0); }
  if(id==10.) return Mat(vec3(.44,.034,.058)*(.86+.28*fbm(p.xy*7.+p.z*5.)),1.,0.,.55);
  if(id==11.) return Mat(vec3(.36,.026,.045),1.,0.,.3);
  if(id==12.){ float st=step(.5,fract(p.y*9.+.2))*step(.36,1.); return Mat(mix(vec3(.62,.55,.47),vec3(.12,.24,.40),(abs(p.y-.52)<.028||abs(p.y-.60)<.010)?1.:0.),1.,0.,1.1); }
  if(id==13.) return Mat(vec3(.70,.40,.11),1.,0.,.6);
  if(id==20.||id==21.||id==14.){ float g=fbm(vec2(p.x*3.+p.z*3.,p.y*60.)); return Mat(mix(vec3(.15,.072,.036),vec3(.27,.14,.075),g),.4,.045,.05); }
  if(id==30.) return Mat(vec3(.012),.35,.045,0.);
  if(id==80.){ float g=fbm(vec2(p.x*2.4,p.z*40.)); return Mat(mix(vec3(.13,.062,.031),vec3(.25,.13,.068),g),.42,.04,.05); }
  if(id==81.) return Mat(vec3(.006),.12,.045,0.); if(id==82.) return Mat(vec3(.018),.5,.0,0.); if(id==83.) return Mat(vec3(.10,.10,.105),1.,0.,0.); if(id==84.) return Mat(vec3(.045,.045,.05),1.,0.,0.); if(id==85.) return Mat(vec3(.40,.035,.05),.25,.045,0.); if(id==86.) return Mat(vec3(.04,.018,.008),.08,.04,0.);
  if(id==31.) return Mat(vec3(.006),.09,.05,0.);
  if(id==40.) return Mat(vec3(.55,.16,.12),.8,.03,0.); if(id==41.) return Mat(vec3(.70,.66,.58),.8,.03,0.); if(id==42.) return Mat(vec3(.10,.28,.30),1.,0.,0.);
  if(id==51.) return Mat(vec3(.22,.16,.09),1.,0.,0.);
  if(id==50.) return Mat(vec3(.5,.46,.38),1.,0.,0.);
  if(id==43.){ vec2 q=p.xy-vec2(-1.80,1.74); vec3 c=vec3(.72,.70,.64); if(abs(q.x)<.15&&abs(q.y)<.10){ float h=.018*sin(q.x*19.)+.012*sin(q.x*41.+1.); c=mix(vec3(.75,.36,.16),vec3(.14,.24,.42),smoothstep(-.05,.10,q.y)); if(length(q-vec2(.04,.02))<.026)c=vec3(.85,.62,.30); if(q.y<h-.035)c=vec3(.10,.13,.22); } return Mat(c,1.,0.,0.); }
  if(id==60.){ if(true) return Mat(mix(vec3(.03,.085,.03),vec3(.10,.18,.065),smoothstep(.35,.75,vn(vec2(p.x*20.,p.y*34.)))),1.,0.,0.); return Mat(mix(vec3(.03,.085,.03),vec3(.10,.18,.065),smoothstep(.35,.75,vn(vec2(p.x*20.,p.y*34.)))),.45,.05,0.); }
  if(id==61.) return Mat(vec3(.60,.56,.52),.6,.04,.1);
  return Mat(vec3(.5),1.,0.,0.);
}
float bump(vec3 p,float id){
  if(id==1.) return .006*fbm(p.xy*26.);
  if(id==3.) return .004*fbm(vec2(p.x*90.,p.z*5.));
  if(id==10.||id==11.){ vec2 q=abs(p.z-2.72)>.09||p.y<.74?p.xy:p.xz; return .0011*(sin(q.x*1400.)*sin(q.y*1400.))*.0+.005*fbm(q*14.)+.0016*vn(q*420.); }
  if(id==12.){ vec2 q=vec2(p.x*150.,(p.y+p.z)*110.); return 0.0008*abs(sin(q.x*2.6))*abs(sin(q.y*2.2))+.0016*fbm(p.xy*40.); }
  if(id==13.) return .0022*vn(p.xy*330.)+.004*fbm(p.xy*12.);
  if(id==80.) return .0012*fbm(vec2(p.x*6.,p.z*120.));
  if(id==20.||id==21.) return .002*fbm(vec2(p.x*8.,p.y*150.));
  if(id==61.) return .01*fbm(p.xy*30.);
  return 0.; }
vec3 LC=vec3(1.,.55,.23);
void share(float x,out vec3 s){ x=(x-TV.x)/TS.x; s=vec3(clamp(-x,0.,1.),1.-abs(x),clamp(x,0.,1.)); }
void emit(vec3 p,vec3 d,float id,out vec3 el,out vec3 et,out vec3 es,out vec3 em){ el=et=es=em=vec3(0);
  if(id==50.){ float y=(p.y-LP.y)/SH; float dimr=first?.19:0.; el=LC*vec3(1.,1.02,1.1)*1.9*(1.-.35*y*y)*(.94+.06*sin(atan(p.x-LP.x,p.z-LP.z)*60.)); if(length(p.xz-LP.xz)<SR-.055*y) el*=2.2; el*=dimr; }
  if(id==52.&&first) el=LC*16.;
  if(id==81.&&plate==1&&!first){ et=vec3(1); es=vec3(.33); }
  if(id==31.&&plate==0&&!first){ et=vec3(1); share(p.x,es); } }
const vec3 MD=normalize(vec3(-.80,.42,.62));
bool pane(vec3 q){ vec2 w=vec2(q.z-MZ,q.y-1.55); if(abs(w.x)>.52||abs(w.y)>.72) return false; vec2 g=vec2(abs(w.x),abs(fract(w.y/.48+.5)-.5)*.48); return g.x>.022&&g.y>.016; }
void light(vec3 p,vec3 n,vec3 a,inout vec3 A,inout vec3 B,inout vec3 C,inout vec3 D){
  vec3 l; float r2,c;
  if(rnd()<.5){ /* bulb */ vec3 q=LP+normalize(vec3(rnd(),rnd(),rnd())-.5)*.03; l=q-p; r2=dot(l,l); l/=sqrt(r2); c=dot(n,l); if(c>0.&&vis(p,n,q-l*.012)) A+=2.*a/PI*LC*1.15*c/max(r2,.004); }
  else { float an=rnd()*2.*PI,y=(rnd()*2.-1.)*SH; float r=SR-.055*(y/SH)+.006; vec3 ln=vec3(cos(an),.2,sin(an)); vec3 q=LP+vec3(cos(an)*r,y,sin(an)*r); l=q-p; r2=dot(l,l); l/=sqrt(r2); c=dot(n,l); float cl=-dot(ln,l); if(c>0.&&cl>0.&&vis(p,n,q)) A+=2.*a/PI*LC*1.9*c*cl/max(r2,.004)*(2.*PI*r*2.*SH); }
  { vec3 q=vec3(1.6+(rnd()-.5)*1.3,1.5+(rnd()-.5)*1.9,RZ-.1); l=q-p; r2=dot(l,l); l/=sqrt(r2); c=dot(n,l); if(c>0.&&vis(p,n,q)) A+=a/PI*vec3(1.,.62,.32)*FILL*c*l.z/r2*1.3*1.9; }
  { vec2 u=vec2(rnd(),rnd())*2.-1.; vec3 q=plate==1?MO+vec3(u*MH,.0025):TV+vec3(u*TS,.021); vec2 hs=plate==1?MH:TS; l=q-p; r2=dot(l,l); l/=sqrt(r2); c=dot(n,l); if(c>0.&&l.z*WF<0.&&vis(p,n,q)){ float k=c*abs(l.z)/max(r2,.004)*4.*hs.x*hs.y/PI; vec3 s; share(q.x,s); B+=a*k; C+=dot(a,vec3(.3,.5,.2))*k*s; } }
  { vec3 m=normalize(MD+(vec3(rnd(),rnd(),rnd())-.5)*.03); c=dot(n,m); if(c>0.){ float t=(-3.2-p.x)/m.x; vec3 q=p+m*t; if(pane(q)&&vis(p,n,q+vec3(.02,0,0))) D+=a*vec3(.40,.62,1.)*c*1.5; }
    vec3 q=vec3(-3.17,1.55+(rnd()-.5)*1.4,MZ+(rnd()-.5)); l=q-p; r2=dot(l,l); l/=sqrt(r2); c=dot(n,l); if(c>0.&&l.x<0.&&vis(p,n,q)) D+=a*vec3(.35,.55,1.)*c*-l.x/max(r2,.01)*1.4*.22; }
}
vec3 sky(vec3 d){ return vec3(0); }
