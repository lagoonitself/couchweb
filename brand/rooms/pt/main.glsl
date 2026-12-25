#ifndef ITM
#define ITM 220
#define ITV 140
#endif
#ifndef CAP
#define CAP .05
#endif
vec3 nrm(vec3 p,float e){ vec2 k=vec2(1,-1); return normalize(k.xyy*map(p+k.xyy*e).x+k.yyx*map(p+k.yyx*e).x+k.yxy*map(p+k.yxy*e).x+k.xxx*map(p+k.xxx*e).x); }
bool march(vec3 o,vec3 d,float mx,out float t,out float id){ t=0.; for(int i=0;i<ITM;i++){ vec2 h=map(o+d*t); if(h.x<EPS*(1.+t*.3)){ id=h.y; return true; } t+=h.x*STEP; if(t>mx) return false; } id=map(o+d*t).y; return t<mx; }
bool vis(vec3 a,vec3 n,vec3 b){ vec3 o=a+n*EPS*6.; vec3 d=b-o; float l=length(d); d/=l; float t=0.; for(int i=0;i<ITV;i++){ float h=map(o+d*t).x; if(h<EPS*.5) return false; t+=h*STEP; if(t>l-EPS*5.) return true; } return false; }
vec3 cosd(vec3 n){ float a=rnd()*2.*PI,z=rnd()*2.-1.; return normalize(n+vec3(sqrt(1.-z*z)*vec2(cos(a),sin(a)),z)*.999); }
void main(){
  ivec2 px=ivec2(gl_FragCoord.xy); st=uint(px.x)*1973u+uint(px.y)*9277u*7919u+seed0*26699u; rnd(); rnd();
  vec3 A=vec3(0),B=vec3(0),C=vec3(0),D=vec3(0); float al=0.; const int N=SPP;
  for(int s=0;s<N;s++){
    vec2 uv=(gl_FragCoord.xy+vec2(rnd()+rnd(),rnd()+rnd())*.75-.75+.0)/res; vec3 o,d; camera(uv,o,d);
    vec3 b=vec3(1); bool sp=true; float w1=1.;
    camRay=true;
    for(int k=0;k<7;k++){
      float t,id; bool hit=march(o,d,MAXD,t,id);
      if(k==0&&plate==1){ if(!hit||!isFront(id)){ break; } al+=1.; }
      camRay=false;
      if(!hit){ if(sp){ D+=b*sky(d); } break; }
      vec3 p=o+d*t; 
      first=(k==0); vec3 el,et,es,em; emit(p,d,id,el,et,es,em);
      if(sp){ A+=b*el; B+=b*et; if(SHOT==1){ if(k==0) C+=es; } else C+=dot(b,vec3(.3,.5,.2))*es; D+=b*em; }
      if(isEmit(id)) break;
      Mat m=mat(p,id); vec3 n=nrm(p,EPS*1.5+t*.0002);
      if(m.bump>0.){ float e=.0012; float h0=bump(p,id); vec3 g=vec3(bump(p+vec3(e,0,0),id),bump(p+vec3(0,e,0),id),bump(p+vec3(0,0,e),id))-h0; g/=e; g-=n*dot(g,n); n=normalize(n-g*m.bump); }
      if(dot(n,d)>0.) n=normalize(n-d*(dot(n,d)*1.05));
      float c=clamp(-dot(n,d),0.,1.); float F=m.f0+(1.-m.f0)*pow(1.-c,5.)*(1.-m.rough); if(m.f0<=0.)F=0.;
      if(rnd()<F){ vec3 r=reflect(d,n); r=normalize(r+(cosd(n)-n)*m.rough*m.rough*1.2); if(dot(r,n)<=0.) r=reflect(d,n); d=r; o=p+n*EPS*6.; sp=true; continue; }
      vec3 a=b*m.a; { vec3 A0=A,B0=B,D0=D; light(p,n,a,A,B,C,D); if(k>0){ A=A0+min(A-A0,vec3(CAP)); B=B0+min(B-B0,vec3(CAP)); D=D0+min(D-D0,vec3(CAP)); } }
      d=cosd(n); o=p+n*EPS*6.; sp=false; b=a;
      if(k>2){ float q=clamp(max(b.x,max(b.y,b.z))*1.5,.05,1.); if(rnd()>q) break; b/=q; }
    }
  }
  A=min(A,vec3(40.*float(N))); o0=vec4(A,al); o1=vec4(min(B,vec3(40.*float(N))),1); o2=vec4(C,1); o3=vec4(D,float(N));
}
