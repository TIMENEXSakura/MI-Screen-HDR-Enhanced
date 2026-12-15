// Both renderers work in linear BT.2020, in units of 203 nit reference white.
const float m1=2610./16384.,m2=2523./32.,c1=3424./4096.,c2=2413./128.,c3=2392./128.;
vec3 encodeHdr(vec3 s,float hs,int source,bool hlg) {
    vec3 v;
    if(source==1) {
        vec3 p=pow(clamp(s,0.,1.),vec3(1./m2));
        v=pow(max(p-c1,vec3(0.))/(c2-c3*p),vec3(1./m1))*(10000./203.);
    } else if(source==2) {
        vec3 scene=mix(s*s/3.,(exp((s-.55991073)/.17883277)+.28466892)/12.,greaterThan(s,vec3(.5)));
        v=scene*pow(max(dot(scene,vec3(.2627,.678,.0593)),0.),.2)*(1000./203.);
    } else {
        vec3 rgb=source==3?s*(80./203.):mix(s/12.92,pow(max((s+.055)/1.055,vec3(0.)),vec3(2.4)),greaterThan(s,vec3(.04045)));
        if(source==4)
            v=mat3(.753833,.045744,-.001210,.198597,.941777,.017602,.047570,.012479,.983608)*rgb;
        else
            v=mat3(.627404,.069097,.016392,.329283,.919540,.088013,.043313,.011363,.895595)*rgb;
    }
    // Preserve diffuse white and hue. Roll highlights off towards the HS limit.
    if(hlg)hs=min(hs,1000./203.);
    float peak=max(max(v.r,v.g),v.b);
    float knee=1.+(hs-1.)*.65;
    if(peak>knee) {
        float delta=peak-knee;
        v*=(knee+delta*(hs-knee)/(delta+hs-knee))/peak;
    }
    if(hlg){
        // Inverse BT.2100 system gamma for a 1000 nit HLG reference display.
        vec3 displayRgb=max(v,vec3(0.))*(203./1000.);
        float luma=max(dot(displayRgb,vec3(.2627,.678,.0593)),1e-7);
        vec3 scene=clamp(displayRgb*pow(luma,-1./6.),0.,1.);
        return mix(sqrt(3.*scene),.17883277*log(max(12.*scene-.28466892,vec3(1e-7)))+.55991073,
                   greaterThan(scene,vec3(1./12.)));
    }
    vec3 y=pow(max(v,vec3(0.))*(203./10000.),vec3(m1));
    return pow((c1+c2*y)/(1.+c3*y),vec3(m2));
}
