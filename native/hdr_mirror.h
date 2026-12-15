#ifndef HDR_MIRROR_H
#define HDR_MIRROR_H
#include "sha256.h"
#include "hdr_mirror_bytes.h"
/* Nezha API 37 only. A library digest, not an Android version or the fact
 * that two float comparisons were found, establishes the private Output ABI.
 * Both raw and previously repaired screenshot libraries are accepted. */
#define HDR_MIRROR_STOCK "14dfd52dcf9aca821e38357f35e6ecbb0999f0bad14dec26194a5520bd1f4ea6"
static int hdr_mirror_inspect(const unsigned char *data,size_t size,const Elf64_Ehdr *eh,
 size_t clamp,uint32_t old_word,uint32_t new_word,size_t *site){
 if(size!=14410952||clamp>size-4||old_word!=0x360001a0||new_word!=0x1400000d)return 0;
 size_t pos=0; int state=0;
 for(unsigned n=0;n<eh->e_phnum;n++){
  Elf64_Phdr ph;memcpy(&ph,data+eh->e_phoff+n*sizeof(ph),sizeof(ph));
  if(ph.p_type!=PT_LOAD||ph.p_flags!=(PF_R|PF_X)||!span(ph.p_offset,ph.p_filesz,size))continue;
  size_t end=ph.p_offset+ph.p_filesz;
  for(size_t off=(ph.p_offset+3)&~(size_t)3;off+sizeof(mirror_stock)<=end;off+=4){
   uint32_t first=insn(data+off);
   if(first!=insn(mirror_stock)&&first!=insn(mirror_hdr))continue;
   int hit=!memcmp(data+off,mirror_stock,sizeof(mirror_stock))?1:!memcmp(data+off,mirror_hdr,sizeof(mirror_hdr))?2:0;
   if(!hit)continue;
   if(state)return 0;
   pos=off;state=hit;
  }
 }
 if(!state||pos<clamp+4)return 0;
 HdrSha256 hash;char hex[65];hdr_sha_init(&hash);
 hdr_sha_update(&hash,data,clamp);
 hdr_sha_update(&hash,(const unsigned char*)&old_word,4);
 hdr_sha_update(&hash,data+clamp+4,pos-clamp-4);
 hdr_sha_update(&hash,mirror_stock,sizeof(mirror_stock));
 hdr_sha_update(&hash,data+pos+sizeof(mirror_stock),size-pos-sizeof(mirror_stock));
 hdr_sha_final(&hash,hex);
 if(strcmp(hex,HDR_MIRROR_STOCK))return 0;
 *site=pos;return state;
}
#endif
