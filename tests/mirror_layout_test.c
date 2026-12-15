/* Synthetic AArch64 fixtures for the display classifier. No OEM SO required. */
#include <assert.h>
#include <elf.h>
#include <stdint.h>
#include <string.h>
#include <stdio.h>
#include "../native/elf_match.h"
#include "../native/hdr_mirror.h"

static void roundtrip(unsigned nits,unsigned slot,unsigned d,unsigned map,unsigned ctx,unsigned owner){
 uint32_t a[19];memcpy(a,mirror_stock,64);
 a[0]=0xf9400008|(d<<5);a[2]=0xf8686809|(d<<5);a[3]=0x8b080000|(d<<5);
 a[4]=0xf9400129|(slot<<10);a[6]=0xbd400000|(nits<<10);a[10]=a[6]+1024;
 a[7]=0xf9400000|(owner<<5)|d;
 a[13]=0xf9400c00|(ctx<<5)|map;a[15]=a[13]-1024;
 a[16]=0x91000001|(d<<5)|(1234<<10);
 a[17]=0xaa0003e0|(map<<16);a[18]=0x94000031;
 HdrMirror r={0},restored={0};unsigned char b[sizeof(a)];
 assert(mirror_shape((unsigned char*)a,&r));
 assert(r.slot==slot*8&&r.nits==nits&&r.state==1);
 memcpy(b,a,sizeof(b));memcpy(b,r.hdr,64);
 assert(mirror_shape(b,&restored)&&restored.state==2&&restored.delta==-240);
 assert(!memcmp(a,restored.stock,64));
 memcpy(b,r.all,64);
 assert(mirror_shape(b,&restored)&&restored.state==3&&restored.kind==-40);
 assert(!memcmp(a,restored.stock,64));
 a[9]^=32;
 assert(!mirror_shape((unsigned char*)a,&r));
 b[68]^=1;
 assert(!mirror_shape(b,&r));
}
int main(void){
 roundtrip(324,35,26,22,20,19);
 roundtrip(303,40,23,25,21,22);
 roundtrip(380,36,27,24,20,21);
 puts("PASS variable register assignments, nits fields, vtable slots, restore and broken control flow");
}
