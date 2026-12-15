#include <assert.h>
#include <stdint.h>
#include <stddef.h>
#include <stdio.h>
#include <string.h>
struct Output {void *vtable; char reserved[776]; unsigned char name[24]; char padding[216]; char state[1296]; float brightness, white; };
_Static_assert(offsetof(struct Output, state)==1024,"state");
_Static_assert(offsetof(struct Output, name)==784,"name");
extern uintptr_t test_mirror(void *, uintptr_t *, void *);
static void *state(struct Output *o){return o->state;}
int main(void){
    void *vt[36]={0};vt[35]=state;
    struct Output o={.vtable=vt};
    uintptr_t layer=101, lists[]={0,0,55,88};
    const char *names[]={"HDR8888","HDR888","HDR88888","HDR0000","HDR8887","", "StableScreenRecorderCore-display","Display 0"};
    for(size_t i=0;i<sizeof(names)/sizeof(names[0]);i++){
        size_t n=strlen(names[i]);
        memset(o.name,0,24);
        if(n>22){o.name[0]=33;memcpy(o.name+16,&names[i],8);}
        else{o.name[0]=2*n;memcpy(o.name+1,names[i],n);}
        for(unsigned m=0;m<4;m++){
            o.brightness=(m&1)?-1.f:812.f;
            o.white=(m&2)?-1.f:203.f;
            uintptr_t result=test_mirror(&layer,lists,(char*)&o+24);
            assert(result==((i==0||!m)?88:55));
        }
    }
    puts("PASS 32 HDR / SDR / missing nits / unrelated output cases");
}
