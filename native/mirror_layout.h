#ifndef MI_HDR_MIRROR_LAYOUT
#define MI_HDR_MIRROR_LAYOUT
/* Validate the local compositor's data model before using the small,
 * reversible HDR accounting profile. All references are ELF virtual addresses.
 * Never infer a field from the Android version or a marketing model name. */
typedef struct {
 const unsigned char *data;
 size_t size;
 const Elf64_Ehdr *eh;
 Elf64_Shdr tables;
 FunctionSymbol get_name,brightness,update,kind,get_id;
} MirrorElf;

static int64_t mirror_i64(const unsigned char *p){
 int64_t v;memcpy(&v,p,8);return v;
}
static int mirror_symbols(MirrorElf *m){
 const Elf64_Ehdr *eh=m->eh;
 if(eh->e_shentsize!=sizeof(Elf64_Shdr)||!eh->e_shnum||eh->e_shstrndx>=eh->e_shnum||
    !span(eh->e_shoff,eh->e_shnum*sizeof(Elf64_Shdr),m->size))return 0;
 const unsigned char *sections=m->data+eh->e_shoff;
 Elf64_Shdr labels;memcpy(&labels,sections+eh->e_shstrndx*sizeof(labels),sizeof(labels));
 if(!span(labels.sh_offset,labels.sh_size,m->size))return 0;
 int display=0;
 for(unsigned i=0;i<eh->e_shnum;i++){
  Elf64_Shdr sh;memcpy(&sh,sections+i*sizeof(sh),sizeof(sh));
  if(!span(sh.sh_offset,sh.sh_size,m->size))continue;
  if(sh.sh_type==SHT_PROGBITS&&span(sh.sh_name,sizeof(".data.rel.ro"),labels.sh_size)&&
     !memcmp(m->data+labels.sh_offset+sh.sh_name,".data.rel.ro",sizeof(".data.rel.ro"))){
   if(m->tables.sh_size)return 0;
   m->tables=sh;
  }
  if(sh.sh_type!=SHT_DYNSYM||sh.sh_entsize!=sizeof(Elf64_Sym)||sh.sh_link>=eh->e_shnum)continue;
  Elf64_Shdr strings;memcpy(&strings,sections+sh.sh_link*sizeof(strings),sizeof(strings));
  if(strings.sh_type!=SHT_STRTAB||!span(strings.sh_offset,strings.sh_size,m->size))return 0;
  for(size_t k=0;k+sizeof(Elf64_Sym)<=sh.sh_size;k+=sizeof(Elf64_Sym)){
   Elf64_Sym sym;memcpy(&sym,m->data+sh.sh_offset+k,sizeof(sym));
   if(ELF64_ST_TYPE(sym.st_info)!=STT_FUNC||sym.st_shndx==SHN_UNDEF||!sym.st_size||sym.st_name>=strings.sh_size)continue;
   const char *name=(const char *)m->data+strings.sh_offset+sym.st_name;
   if(!memchr(name,0,strings.sh_size-sym.st_name))return 0;
   FunctionSymbol *slot=NULL;
   if(!strcmp(name,"_ZNK7android17compositionengine4impl6Output7getNameEv"))slot=&m->get_name;
   else if(!strcmp(name,"_ZN7android17compositionengine4impl6Output20setDisplayBrightnessEff"))slot=&m->brightness;
   else if(strstr(name,"_ZN7android14SurfaceFlinger14updateHdrInfosE")==name)slot=&m->update;
   else if(!strcmp(name,"_ZTv0_n32_NK7android17compositionengine4impl7Display5getIdEv"))display=1;
   else if(!strcmp(name,"_ZNK7android17compositionengine4impl7Display9isVirtualEv"))slot=&m->kind;
   else if(!strcmp(name,"_ZNK7android17compositionengine4impl7Display5getIdEv"))slot=&m->get_id;
   if(!slot)continue;
   size_t off;
   if(slot->length||!code_range(m->data,m->size,eh,sym.st_value,sym.st_size,&off))return 0;
   *slot=(FunctionSymbol){name,sym.st_value,sym.st_size,off};
  }
 }
 return display&&m->tables.sh_size>=1024&&m->get_name.length>=8&&m->brightness.length>=16&&m->update.length>=32;
}
static int mirror_table_ref(const MirrorElf *m,uint64_t addr,size_t n,size_t *out){
 if(addr<m->tables.sh_addr||!span(addr-m->tables.sh_addr,n,m->tables.sh_size))return 0;
 *out=m->tables.sh_offset+(addr-m->tables.sh_addr);return 1;
}
/* Resolve updateHdrInfos' visible-layer callback. Require an actual reference
 * to the classifier in this method, not just an isolated pair of float loads. */
static int mirror_callback(const MirrorElf *m,size_t pos){
 const unsigned char *p=m->data+m->update.offset;
 for(size_t k=0;k+8<=m->update.length;k+=4){
  uint32_t a=insn(p+k),b=insn(p+k+4);
  if((a&0x9f000000)!=0x90000000||(b&0xffc00000)!=0x91000000||rd(a)!=rn(b)||rd(b)!=rd(a))continue;
  uint64_t page=(m->update.address+k)&~UINT64_C(4095);
  int64_t pages=signed_bits(((a>>29)&3)|(((a>>5)&0x7ffff)<<2),21);
  uint64_t ref=page+pages*4096+((b>>10)&4095);
  size_t t,start;
  if(!mirror_table_ref(m,ref,56,&t))continue;
  uint64_t entry=mirror_i64(m->data+t+48);
  if(!code_range(m->data,m->size,m->eh,entry,4,&start)||start>=pos||pos-start>3072)continue;
  if(!code_range(m->data,m->size,m->eh,entry,pos-start+80,&start))continue;
  int sentinel=0;
  for(size_t j=start;j<pos;j+=4){
   uint32_t op=insn(m->data+j);
   if(op==0xd65f03c0||op==0xd65f0bff||op==0xd65f0fff){sentinel=0;break;}
   if(op==0x1e3e1008)sentinel=1; /* -1.0f sentinel in s8 */
  }
  if(sentinel)return 1;
 }
 return 0;
}
static int mirror_virtual_kind(const MirrorElf *m,int state){
 if(m->kind.length<16||m->get_id.length<20)return 0;
 const unsigned char *k=m->data+m->kind.offset,*id=m->data+m->get_id.offset;
 if(insn(k)==0xd503245f){if(m->kind.length<20)return 0;k+=4;}
 if(insn(id)==0xd503245f){if(m->get_id.length<24)return 0;id+=4;}
 if((insn(k)&0xffc003ffu)!=0xb9400008||insn(k+4)!=0x7100011f||
     insn(k+8)!=0x1a9f07e0||insn(k+12)!=0xd65f03c0||
     insn(k)!=insn(id)||insn(id+4)!=0x71000d1f||
     (insn(id+8)&0xff00001f)!=0x54000002||(insn(id+12)&0xffc003ff)!=0xf9400000||
     insn(id+16)!=0xd65f03c0)return 0;
 int field=(int)((insn(k)>>10)&4095)*4;
 if((int)((insn(id+12)>>10)&4095)*8+8!=field)return 0;
 int diff=field-state;
 return diff>=-256&&diff<=-4?diff:0;
}
static int mirror_name_delta(const MirrorElf *m,unsigned state_slot,int *delta,int *kind){
 const unsigned char *name=m->data+m->get_name.offset;
 size_t n=m->get_name.length;
 if(n==12&&insn(name)==0xd503245f){name+=4;n-=4;}
 if(n!=8||(insn(name)&0xffc003ff)!=0x91000000||insn(name+4)!=0xd65f03c0)return 0;
 int member=(insn(name)>>10)&4095;
 if(member<24||state_slot<128||state_slot>512)return 0;
 const unsigned char *t=m->data+m->tables.sh_offset;
 size_t bytes=m->tables.sh_size;
 unsigned found=0;
 for(size_t j=state_slot+16;j+state_slot+8<=bytes;j+=8){
  size_t fn;int64_t top=mirror_i64(t+j-16);
  if(top>=-512||top< -16384||mirror_i64(t+j-8)!=0||mirror_i64(t+j-state_slot-16)!=top)continue;
  if(!code_range(m->data,m->size,m->eh,mirror_i64(t+j+state_slot),28,&fn))continue;
  const unsigned char *q=m->data+fn;
  if(insn(q)==0xd503245f)q+=4;
  if(insn(q)!=0xf9400008||insn(q+4)!=(0xd1000108u|((state_slot+16)<<10))||
     insn(q+8)!=0xf9400108||insn(q+12)!=0x8b080008||
     (insn(q+16)&0xffc003ff)!=0x91000100||insn(q+20)!=0xd65f03c0)continue;
  int distance=member-(int)((insn(q+16)>>10)&4095);
  /* Only a concrete Display subobject has the adjacent getId dispatch
   * group with these base offsets. Do not accept a different adjustment. */
  for(size_t h=j+state_slot+48;h+8<=bytes&&h-j<=2048;h+=8){
   if(mirror_i64(t+h-40)!=top-24||mirror_i64(t+h-32)!=top-24||
      mirror_i64(t+h-24)!=-24||mirror_i64(t+h-16)!=top-24||mirror_i64(t+h-8)!=0)continue;
   if(distance< -256||distance> -24||distance%8||++found!=1)return 0;
   *delta=distance;
   *kind=mirror_virtual_kind(m,member-distance);
  }
 }
 return found==1;
}
static int mirror_nits(const MirrorElf *m,unsigned brightness){
 const unsigned char *p=m->data+m->brightness.offset;
 if(brightness<32||brightness>=4095)return 0;
 for(size_t k=0;k+8<=m->brightness.length;k+=4){
  uint32_t a=insn(p+k),b=insn(p+k+4);
  if((a&0xffc00000)==0xbd000000&&(b&0xffc00000)==0xbd000000&&rn(a)==rn(b)&&rd(a)!=rd(b)&&
    ((a>>10)&4095)==brightness+1&&((b>>10)&4095)==brightness)return 1;
 }
 return 0;
}
#endif
