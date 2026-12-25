#define ITM 480
#define ITV 340
#define EPS .0003
#define STEP .85
#define MAXD 6.
bool camRay; bool first=false;
#ifdef PORT
const vec2 PH=vec2(.0368,.0790); const vec2 PS=vec2(.0345,.0768);
#else
const vec2 PH=vec2(.0790,.0368); const vec2 PS=vec2(.0768,.0345);
#endif
const vec3 PP=vec3(0,PH.y+.0085,0);
#ifdef PORT
const vec3 LQ=vec3(.085,.205,-.20);
#else
const vec3 LQ=vec3(.165,.172,-.20);
#endif
const float SR=.088,SH=.058;
float ridge(float v){ return pow(1.-abs(2.*v-1.),2.4); }
float shade(vec3 p){ p-=LQ; float r=SR-.022*(p.y/SH); float d=abs(length(p.xz)-r)*.93-.0014; return max(d,abs(p.y)-SH); }
vec2 map(vec3 p){
  float bt=abs(fract((p.x-.09)/.52+.5)-.5)*.52; float wall=min(p.z+.46,rb(vec3(bt,0,p.z+.46),vec3(.026,1.,.014),.004)); vec2 r=vec2(wall,1.);
  r=u2(r,vec2(rb(p-vec3(.16,-.013,.0),vec3(.46,.013,.40),.005),21.)); r=u2(r,vec2(p.y+.5,20.));
  vec3 q=p-PP; float bb=rb(q,vec3(PH+.01,.03),.01); if(bb<.03){ vec2 k=abs(q.xy)-PH+.0115; float cr=length(max(k,0.))+min(max(k.x,k.y),0.)-.0115; float b=length(max(vec2(cr+.0022,abs(q.z)-.0018),0.))+min(max(cr+.0022,abs(q.z)-.0018),0.)-.0022; r=u2(r,vec2(b,30.));
    float st=rb(p-vec3(0,.0055,0),vec3(PH.x*.55+.008,.0055,.017),.003); st=max(st,-rb(p-vec3(0,.016,0),vec3(.2,.0085,.0046),.0005)); r=u2(r,vec2(st,22.)); } else r.x=min(r.x,bb);
  q=p-LQ; bb=length(vec2(length(q.xz),max(abs(q.y+.06)-.16,0.)))-.125; if(bb<.05){ r=u2(r,vec2(shade(p),50.)); r=u2(r,vec2(cap(p,vec3(LQ.x,.01,LQ.z),LQ-vec3(0,.03,0),.0042),51.)); r=u2(r,vec2(cyl(p-vec3(LQ.x,.007,LQ.z),.050,.007,.003),51.)); } else r.x=min(r.x,bb+.01);
#ifndef PORT
  q=p-vec3(-.165,.034,-.075); bb=length(q)-.06; if(bb<.04){ float w=max(abs(length(q.xz)-.030)-.0016,abs(q.y)-.032)-.0009; w=min(w,cyl(q+vec3(0,.030,0),.028,.003,.001)); w=min(w,length(vec2(length(q.xy-vec2(-.037,0))-.016,q.z))-.0036); r=u2(r,vec2(w*.85,13.)); r=u2(r,vec2(cyl(q-vec3(0,.014,0),.0285,.002,.0005),14.)); } else r.x=min(r.x,bb+.01);
#endif
  if(p.x<-.2){ float bed=rb(p-vec3(-1.05,-.17,.05),vec3(.72,.155,.75),.05); if(bed<.05) bed=(bed-.010*vn(p.xz*9.)-.006*ridge(vn(p.xz*vec2(4.,7.)+vn(p.xz*5.))))*.75; r=u2(r,vec2(bed,2.));
    q=p-vec3(-.62,.07,-.26); q.yz*=rot(-.6); q.xz*=rot(.12); bb=rb(q,vec3(.27,.17,.12),.02); r=u2(r,bb>.05?vec2(bb,3.):vec2((pillow(q,vec2(.235,.145),.08)-.003*ridge(vn(q.xy*vec2(9.,6.))))*.8,3.)); }
  return r; }
bool isFront(float i){ return i==30.||i==22.||i==21.||i==13.||i==14.; } bool isEmit(float i){ return false; }
Mat mat(vec3 p,float id){
  if(id==1.) return Mat(vec3(.15,.19,.285),1.,0.,0.); if(id==2.) return Mat(vec3(.36,.045,.07),1.,0.,0.); if(id==3.) return Mat(vec3(.50,.47,.45),1.,0.,0.);
  if(id==20.) return Mat(vec3(.2,.11,.06),1.,0.,0.); if(id==21.||id==22.){ float g=fbm(vec2(p.x*5.,p.z*95.+p.y*60.)); return Mat(mix(vec3(.13,.062,.031),vec3(.27,.14,.075),g),.42,.04,.05); }
  if(id==30.) return Mat(vec3(.014),.3,.045,0.); if(id==50.) return Mat(vec3(.5,.46,.38),1.,0.,0.); if(id==51.) return Mat(vec3(.20,.13,.06),1.,0.,0.);
  if(id==13.) return Mat(vec3(.12,.26,.32),.22,.045,0.); return Mat(vec3(.04,.018,.008),.08,.04,0.); }
float bump(vec3 p,float id){ return id==21.?.0006*fbm(vec2(p.x*12.,p.z*300.)):0.; }
vec3 LC=vec3(1.,.55,.23);
void emit(vec3 p,vec3 d,float id,out vec3 el,out vec3 et,out vec3 es,out vec3 em){ el=et=es=em=vec3(0);
  if(id==50.){ float y=(p.y-LQ.y)/SH; el=LC*vec3(1.,1.02,1.1)*1.9*(1.-.35*y*y)*(first?.19:1.); if(length(p.xz-LQ.xz)<SR-.022*y) el*=2.2; }
  if(id==30.&&!first){ vec3 q=p-PP; if(q.z>.003&&abs(q.x)<PS.x&&abs(q.y)<PS.y) et=vec3(1); } }
void light(vec3 p,vec3 n,vec3 a,inout vec3 A,inout vec3 B,inout vec3 C,inout vec3 D){ vec3 l; float r2,c;
  { vec2 u=vec2(rnd(),rnd())*2.-1.; vec3 q=PP+vec3(u*PS,.0042); l=q-p; r2=dot(l,l); l/=sqrt(r2); c=dot(n,l); if(c>0.&&l.z<0.&&vis(p,n,q+vec3(0,0,.0008))) B+=a/PI*c*-l.z/max(r2,.00004)*4.*PS.x*PS.y; }
  if(rnd()<.5){ vec3 q=LQ+normalize(vec3(rnd(),rnd(),rnd())-.5)*.012; l=q-p; r2=dot(l,l); l/=sqrt(r2); c=dot(n,l); if(c>0.&&vis(p,n,q)) A+=2.*a/PI*LC*.19*c/max(r2,.0006); }
  else { float an=rnd()*2.*PI,y=(rnd()*2.-1.)*SH; float r=SR-.022*(y/SH)+.003; vec3 ln=normalize(vec3(cos(an),.3,sin(an))); vec3 q=LQ+vec3(cos(an)*r,y,sin(an)*r); l=q-p; r2=dot(l,l); l/=sqrt(r2); c=dot(n,l); float cl=-dot(ln,l); if(c>0.&&cl>0.&&vis(p,n,q)) A+=2.*a/PI*LC*1.9*c*cl/max(r2,.0006)*(2.*PI*r*2.*SH); }
  { vec3 q=vec3(-1.5+(rnd()-.5)*.3,1.0+(rnd()-.5)*.6,.7+(rnd()-.5)*.6); l=q-p; r2=dot(l,l); l/=sqrt(r2); c=dot(n,l); if(c>0.&&vis(p,n,q)) D+=a/PI*vec3(.35,.55,1.)*c/r2; } }
vec3 sky(vec3 d){ return vec3(0); }
