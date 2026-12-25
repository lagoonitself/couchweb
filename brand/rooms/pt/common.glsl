#version 300 es
precision highp float; precision highp int;
uniform vec2 res; uniform vec2 off; uniform uint seed0; uniform int plate; uniform sampler2D shot;
layout(location=0) out vec4 o0; layout(location=1) out vec4 o1; layout(location=2) out vec4 o2; layout(location=3) out vec4 o3;
const float PI=3.14159265;
uint st; float rnd(){ st=st*747796405u+2891336453u; uint w=((st>>((st>>28u)+4u))^st)*277803737u; return float((w>>22u)^w)/4294967296.; }
float h1(vec2 p){ uvec2 q=uvec2(ivec2(floor(p)))*uvec2(1597334673u,3812015801u); uint n=(q.x^q.y)*1597334673u; n^=n>>15; n*=2246822519u; n^=n>>13; return float(n)/4294967295.; }
float vn(vec2 p){ vec2 i=floor(p),f=p-i; f=f*f*(3.-2.*f); return mix(mix(h1(i),h1(i+vec2(1,0)),f.x),mix(h1(i+vec2(0,1)),h1(i+1.),f.x),f.y); }
float fbm(vec2 p){ float a=.5,s=0.; for(int i=0;i<5;i++){ s+=a*vn(p); p=mat2(1.6,1.2,-1.2,1.6)*p+7.3; a*=.5; } return s; }
float rb(vec3 p,vec3 b,float r){ vec3 q=abs(p)-b+r; return length(max(q,0.))+min(max(q.x,max(q.y,q.z)),0.)-r; }
float cyl(vec3 p,float r,float h,float e){ vec2 d=vec2(length(p.xz)-r+e,abs(p.y)-h+e); return min(max(d.x,d.y),0.)+length(max(d,0.))-e; }
float cap(vec3 p,vec3 a,vec3 b,float r){ vec3 q=p-a,c=b-a; return length(q-c*clamp(dot(q,c)/dot(c,c),0.,1.))-r; }
float smin(float a,float b,float k){ float h=max(k-abs(a-b),0.)/k; return min(a,b)-h*h*k*.25; }
mat2 rot(float a){ float c=cos(a),s=sin(a); return mat2(c,-s,s,c); }
float pillow(vec3 p,vec2 s,float t){ vec2 q=clamp(p.xy/s,-1.,1.); float e=(1.-pow(abs(q.x),3.))*(1.-pow(abs(q.y),3.)); vec2 k=abs(p.xy)-s*(1.-.09*(1.-abs(q.yx))*(1.-abs(q.yx))*0.-.07*cos(q.yx*1.57)); float d2=max(k.x,k.y); return max(length(vec2(max(d2,0.),max(abs(p.z)-t*pow(max(e,0.),.45),0.)))-.008, d2-.02)*.6; }
vec2 u2(vec2 a,vec2 b){ return a.x<b.x?a:b; }
struct Mat{ vec3 a; float rough; float f0; float bump; };
bool vis(vec3 a,vec3 n,vec3 b);
