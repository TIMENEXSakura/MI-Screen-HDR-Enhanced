#version 450
layout(set=0,binding=0) uniform sampler2D frame;
layout(push_constant) uniform Params {vec4 crop; float hs; int source; int hlg;} params;
layout(location=0) out vec4 color;
#extension GL_GOOGLE_include_directive : require
#include "mapping.glsl"
void main() {
    vec3 s=texture(frame,params.crop.xy+gl_FragCoord.xy*params.crop.zw).rgb;
    color=vec4(encodeHdr(s,params.hs,params.source,params.hlg!=0),1.);
}
