#include <wasm_simd128.h>
using U8=unsigned char;
using U32=unsigned int;
using U64=unsigned long long;
using Size=__SIZE_TYPE__;
static constexpr int W=1280,H=720,CW=1408,CH=808;
static U32 bg[W*H],ch[CW*CH],ui[W*H];
static U32 bgOut[W*H],chOut[CW*CH],uiOut[W*H];
static U64 hashes[3];
extern "C" void* memcpy(void* dst,const void* src,Size size) {
    auto* d=(U8*)dst; const auto* s=(const U8*)src;
    for(Size i=0;i<size;++i)d[i]=s[i];
    return dst;
}
extern "C" void init() {
    for(int i=0;i<W*H;i++) {bg[i]=0xff000000u|U32(i*311)&0xffffffu;ui[i]=0;}
    for(int i=0;i<CW*CH;i++)ch[i]=((i%233)<120)?0x7fa06020u:0;
}
extern "C" void mutate(int i) {
    if(i>=0)ui[(502+(i%22))*W+100+(i%300)]=0x80ffffffu ^ U32(i);
}
static U64 extract(const U32* src,U32* out,int w,int h,bool isBg) {
    U64 h1=14695981039346656037ULL ^ U64(h),h2=1099511628211ULL ^ (U64(w)<<32);
    const Size rowBytes=Size(w)*4,rowWords=rowBytes/8;
    for(int y=0;y<h;y++) {
        auto* line=src+Size(y)*w;auto* dst=out+Size(y)*w;
        if(isBg) for(int x=0;x<w;x++) dst[x]=line[x]|0xff000000u;
        else __builtin_memcpy(dst,line,rowBytes);
        auto readWord=[&](Size n) {U64 word; __builtin_memcpy(&word,(const U8*)dst+n*8,8);return word;};
        for(Size q=0;q+1<rowWords;q+=2) {
            h1=(h1^readWord(q))*1099511628211ULL;
            h2=(h2^readWord(q+1))*1099511628211ULL;
        }
        if(rowWords&1)h1=(h1^readWord(rowWords-1))*1099511628211ULL;
        if(w&1)h2=(h2^dst[w-1])*1099511628211ULL;
    }
    return h1^(h2*0x9e3779b97f4a7c15ULL);
}
extern "C" U64 baseline() {
    hashes[0]=extract(bg,bgOut,W,H,true);
    hashes[1]=extract(ch,chOut,CW,CH,false);
    hashes[2]=extract(ui,uiOut,W,H,false);
    return hashes[0]^hashes[1]^hashes[2];
}
#include "../krkrsdl3_build/cpp/environ/VRCaptureRows.h"
static U32 bgSaved[W*H],chSaved[CW*CH],uiSaved[W*H];
static U32 bgOpt[W*H],chOpt[CW*CH],uiOpt[W*H];
static U64 optimizedHashes[3];
static bool ready=false;
extern "C" int memcmp(const void* first,const void* second,Size size) {
    auto* a=(const U8*)first; auto* b=(const U8*)second;
    Size i=0;
    for(;i+16<=size;i+=16) {
        const auto different=wasm_i8x16_ne(wasm_v128_load(a+i),wasm_v128_load(b+i));
        const unsigned mask=wasm_i8x16_bitmask(different);
        if(mask) {const unsigned j=__builtin_ctz(mask);return int(a[i+j])-int(b[i+j]);}
    }
    for(;i<size;++i)if(a[i]!=b[i])return int(a[i])-int(b[i]);
    return 0;
}
static bool refresh(const U32* src,U32* saved,int w,int h) {
    bool same=ready;
    for(int y=0;y<h;y++) if(!VRRefreshSourceRow(saved+Size(w)*y,src+Size(w)*y,Size(w)*4,ready))same=false;
    return same;
}
extern "C" void resetEvidence(){ready=false;}
extern "C" U64 optimized(){
    if(!refresh(bg,bgSaved,W,H))optimizedHashes[0]=extract(bg,bgOpt,W,H,true);
    if(!refresh(ch,chSaved,CW,CH))optimizedHashes[1]=extract(ch,chOpt,CW,CH,false);
    if(!refresh(ui,uiSaved,W,H))optimizedHashes[2]=extract(ui,uiOpt,W,H,false);
    ready=true;
    return optimizedHashes[0]^optimizedHashes[1]^optimizedHashes[2];
}
extern "C" int verify(int frame){
    // Fixed synthetic composition, including a CHAR overscan-only update and
    // an alpha-zero RGB change, which must not be guessed unchanged.
    mutate(frame);
    if(frame%3==0)ch[frame]=0x80f09060u^U32(frame);
    if(frame%4==0)bg[frame]=0xff007000u^U32(frame);
    if(frame%5==0)ui[frame]=U32(frame);
    const auto a=baseline(),b=optimized();
    for(int i=0;i<3;i++) if(hashes[i]!=optimizedHashes[i])return 1;
    if(a!=b)return 2;
    if(memcmp(bgOut,bgOpt,sizeof(bgOut)) || memcmp(chOut,chOpt,sizeof(chOut)) ||
       memcmp(uiOut,uiOpt,sizeof(uiOut)))return 3;
    return 0;
}
