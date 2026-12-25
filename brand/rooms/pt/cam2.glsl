void camera(vec2 uv,out vec3 o,out vec3 d){ vec2 w=mix(W0,W1,uv); vec3 q=vec3(w,0); float a=rnd()*6.2831853,l=sqrt(rnd())*AP; o=EYE+vec3(cos(a),sin(a),0)*l; d=normalize(q-o); }
