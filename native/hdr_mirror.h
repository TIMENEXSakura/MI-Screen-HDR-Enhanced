#ifndef HDR_MIRROR_H
#define HDR_MIRROR_H
#include "hdr_mirror_bytes.h"
#include "mirror_layout.h"

typedef struct {
 size_t pos;
 uint32_t stock[16],hdr[16],all[16];
 int state,delta,kind;
 unsigned slot,nits;
 const char *reason;
} HdrMirror;

static uint32_t mirror_operand(uint32_t w,unsigned shift,unsigned mask,unsigned v){
 return (w&~(mask<<shift))|((v&mask)<<shift);
}
/* Decode either direction into the same typed layout. The original form
 * reconstructed here must compare byte-for-byte. No caller-supplied offsets. */
static int mirror_shape(const unsigned char *p,HdrMirror *r){
 uint32_t first=insn(p);
 int fixed=(first&~0x3e0u)==0xd1006000u;
 if(!fixed&&(first&~0x3e0u)!=0xf9400008u)return 0;
 int global=!fixed&&insn(p+48)==0x7a400920;
 unsigned display=rn(first),map=rd(insn(p+(fixed?16:global?56:60)));
 unsigned owner=rn(insn(p+(fixed?12:28))),sets=rn(insn(p+(fixed?56:global?52:60)));
 unsigned regs[]={display,map,owner,sets};
 for(unsigned i=0;i<4;i++){
  if(regs[i]<19||regs[i]>28)return 0;
  for(unsigned j=0;j<i;j++)if(regs[i]==regs[j])return 0;
 }
 unsigned slot=(insn(p+(fixed?8:16))>>10)&4095,nits=(insn(p+24)>>10)&4095;
 if(slot<16||slot>64||nits<32||nits>=4095)return 0;
 r->slot=slot*8;r->nits=nits;r->state=fixed?2:global?3:1;
 memcpy(r->stock,mirror_stock,64);memcpy(r->hdr,mirror_hdr,64);
 uint32_t *a=r->stock,*b=r->hdr;
 #define MREG(w,shift,v) w=mirror_operand(w,shift,31u,v)
 #define MIMM(w,v) w=mirror_operand(w,10,4095u,v)
 MREG(a[0],5,display);MREG(a[2],5,display);MREG(a[3],5,display);
 MIMM(a[4],slot);MIMM(a[6],nits);MIMM(a[10],nits+1);
 MREG(a[7],5,owner);MREG(a[7],0,display);
 MREG(a[13],5,sets);MREG(a[15],5,sets);MREG(a[13],0,map);MREG(a[15],0,map);
 MREG(b[0],5,display);MIMM(b[2],slot);b[3]=a[7];
 MIMM(b[6],nits);MIMM(b[7],nits+1);
 MREG(b[4],0,map);MREG(b[9],0,map);MREG(b[10],0,map);
 MREG(b[13],16,map);MREG(b[14],10,map);MREG(b[14],5,sets);
 MREG(b[15],0,map);MREG(b[15],5,map);
 memcpy(r->all,mirror_virtual,64);
 memcpy(r->all,a,32);
 MIMM(r->all[8],nits+1);
 MREG(r->all[13],10,map);MREG(r->all[13],5,sets);
 MREG(r->all[14],0,map);MREG(r->all[14],16,map);
 if(global){
  r->kind=(int)signed_bits((insn(p+36)>>12)&511,9);
  r->all[9]=mirror_operand(r->all[9],12,511u,(unsigned)r->kind);
 }
 #undef MREG
 #undef MIMM
 if(fixed){
  r->delta=(int)signed_bits((insn(p+32)>>12)&511,9);
  b[8]=mirror_operand(b[8],12,511u,(unsigned)r->delta);
 }
 if(memcmp(p,fixed?b:global?r->all:a,64))return 0;
 /* Both inputs feed the same sequence-key insertion after the choice. */
 return (insn(p+64)&0xffc003ff)==(0x91000001u|(display<<5))&&
        insn(p+68)==(0xaa0003e0u|(map<<16))&&
        (insn(p+72)&0xfc000000u)==0x94000000u;
}
static int hdr_mirror_inspect(const unsigned char *data,size_t size,const Elf64_Ehdr *eh,HdrMirror *out){
 MirrorElf m={.data=data,.size=size,.eh=eh};
 out->reason="unrecognized_layout";
 if(!mirror_symbols(&m)){out->reason="missing_layout_evidence";return 0;}
 unsigned count=0;
 for(unsigned n=0;n<eh->e_phnum;n++){
  Elf64_Phdr ph;memcpy(&ph,data+eh->e_phoff+n*sizeof(ph),sizeof(ph));
  if(ph.p_type!=PT_LOAD||(ph.p_flags&(PF_X|PF_W))!=PF_X||!span(ph.p_offset,ph.p_filesz,size))continue;
  size_t end=ph.p_offset+ph.p_filesz;
  for(size_t pos=(ph.p_offset+3)&~(size_t)3;pos+80<=end;pos+=4){
   uint32_t op=insn(data+pos)&~0x3e0u;
   if(op!=0xf9400008u&&op!=0xd1006000u)continue;
   if(insn(data+pos+20)!=0xd63f0120)continue;
   HdrMirror r={.pos=pos};
   if(!mirror_shape(data+pos,&r))continue;
   if(!mirror_callback(&m,pos)){out->reason="callback_not_verified";continue;}
   if(!mirror_nits(&m,r.nits)){out->reason="brightness_fields_differ";continue;}
   int delta=0,kind=0;
   if(!mirror_name_delta(&m,r.slot,&delta,&kind)||(r.state==2&&r.delta!=delta)||
      (r.state==3&&(!kind||r.kind!=kind))){
    out->reason="display_layout_differs";continue;
   }
   if(++count>1){out->reason="ambiguous_layout";return 0;}
   r.delta=delta;r.hdr[8]=mirror_operand(r.hdr[8],12,511u,(unsigned)delta);
   r.kind=kind;
   if(kind)r.all[9]=mirror_operand(r.all[9],12,511u,(unsigned)kind);
   *out=r;
  }
 }
 if(!count)return 0;
 out->reason="validated_call_and_display_layout";
 return out->state;
}
#endif
