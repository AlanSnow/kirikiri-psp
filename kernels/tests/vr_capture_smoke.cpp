#include "../krkrsdl3_build/cpp/environ/android/VRHost.cpp"
#include <cstdio>
#include <functional>
static std::shared_ptr<const VRFrame> snap(){
    std::lock_guard<std::mutex> g(snapshotMutex);return latest;
}
static uint32_t pixel(const VRFrame& f,int role,int x,int y){
    if(role==1){x+=f.charPadX;y+=f.charPadY;}
    const int w=role==1?f.charWidth():f.width,h=role==1?f.charHeight():f.height;
    if(x<0||y<0||x>=w||y>=h)return 0;
    const size_t o=(size_t(y)*w+x)*4;
    if(o+4>f.pixels[role].size())return 0;
    auto* p=f.pixels[role].data()+o;
    return uint32_t(p[3])<<24|uint32_t(p[0])<<16|uint32_t(p[1])<<8|p[2];
}
static bool near(uint32_t a,uint32_t b) {
    if((a>>24)!=(b>>24))return false;
    for(int i=0;i<24;i+=8)if(std::abs(int((a>>i)&255)-int((b>>i)&255))>2)return false;
    return true;
}
static bool mask(const VRFrame& f,int m) {
    return f.debug.find("\"captureReusedMask\":"+std::to_string(m))!=std::string::npos;
}
static std::shared_ptr<const VRFrame> next(const std::shared_ptr<const VRFrame>& prior,int key,
        const std::function<bool(const VRFrame&)>& pred) {
    if(key>=0)queue({2,0,0,key});
    for(int i=0;i<120;++i){
        auto f=snap();
        if(f && f!=prior && pred(*f))return f;
        std::this_thread::sleep_for(std::chrono::milliseconds(25));
    }
    if(auto f=snap())puts(f->debug.c_str());
    return {};
}
static bool check(bool value,const char* what){
    printf("CAPTURE_SMOKE %s=%d\n",what,value);fflush(stdout);return value;
}
static bool session(const char* dir){
    stopEngine();
    {std::lock_guard<std::mutex> g(snapshotMutex);latest.reset();}
    {std::lock_guard<std::mutex> g(readyMutex);ready=started=false;}
    stop=false;engine=std::thread(worker,std::string(dir),1280,720);
    {
        std::unique_lock<std::mutex> lock(readyMutex);
        if(!readyCv.wait_for(lock,std::chrono::seconds(15),[]{return ready;})||!started)return false;
    }
    auto a=next({},-1,[](const VRFrame& f){
        return f.width==1280 && f.height==720 && near(pixel(f,2,61,511),0xffff0000) &&
               (pixel(f,1,1291,111)>>24)>=127 && (pixel(f,1,1291,111)>>24)<=128;
    });
    if(!check(bool(a),"base"))return false;
    auto b=next(a,65,[](const VRFrame& f){return near(pixel(f,2,61,511),0xff00ff00);});
    if(!check(b && b->pixels[0].sharesStorage(a->pixels[0]) && b->pixels[1].sharesStorage(a->pixels[1]) &&
        !b->pixels[2].sharesStorage(a->pixels[2]) && (mask(*b,3)||mask(*b,7)),"uiOnlyReusesBGCHAR"))return false;
    auto c=next(b,90,[](const VRFrame& f){return mask(f,7);});
    if(!check(c && c->pixels[0].sharesStorage(b->pixels[0]) && c->pixels[1].sharesStorage(b->pixels[1]) &&
        c->pixels[2].sharesStorage(b->pixels[2]),"staticInvalidation"))return false;
    auto d=next(c,66,[&](const VRFrame& f){return f.pixels==a->pixels && f.hash==a->hash;});
    if(!check(bool(d),"textExactRestore"))return false;
    auto e=next(d,67,[](const VRFrame& f){return near(pixel(f,1,1291,111),0xff0000ff);});
    if(!check(e && e->pixels[0].sharesStorage(d->pixels[0]) && e->pixels[2].sharesStorage(d->pixels[2]) &&
        !e->pixels[1].sharesStorage(d->pixels[1]) && (mask(*e,5)||mask(*e,7)),"overscanOutsideDamage"))return false;
    auto f=next(e,68,[&](const VRFrame& f){return f.pixels==a->pixels && f.hash==a->hash;});
    if(!check(bool(f),"overscanRestore"))return false;
    auto flat=next(f,69,[](const VRFrame& f){return f.debug.find("\"orderFallback\":true")!=std::string::npos;});
    if(!check(flat && mask(*flat,0) && pixel(*flat,0,61,511)==0xff38a060 &&
        pixel(*flat,2,61,511)==0,"painterFallback"))return false;
    auto restored=next(flat,69,[&](const VRFrame& f){return f.pixels==a->pixels && f.hash==a->hash;});
    if(!check(bool(restored),"fallbackRestore"))return false;
    auto renamed=next(restored,70,[](const VRFrame& f){
        return near(pixel(f,1,61,511),0xffff0000) && pixel(f,2,61,511)==0;
    });
    if(!check(renamed && renamed->originalLayers.find("\"name\":\"charRenamed\"")!=std::string::npos,"dynamicNameReclassification"))return false;
    auto again=next(renamed,71,[&](const VRFrame& f){return f.pixels==a->pixels && f.hash==a->hash;});
    if(!check(bool(again),"renameRestore"))return false;
    auto bg=next(again,72,[](const VRFrame& f){return pixel(f,0,101,101)==0xff607080;});
    if(!check(bg && bg->pixels[1].sharesStorage(again->pixels[1]) && bg->pixels[2].sharesStorage(again->pixels[2]),"smallBG"))return false;
    auto bgRestore=next(bg,73,[&](const VRFrame& f){return f.pixels==a->pixels && f.hash==a->hash;});
    if(!check(bool(bgRestore),"bgRestore"))return false;
    auto moved=next(bgRestore,74,[](const VRFrame& f){return pixel(f,1,1180,111)>>24;});
    if(!check(moved && !(pixel(*moved,1,1291,111)>>24),"authoredMove"))return false;
    auto moveRestore=next(moved,75,[&](const VRFrame& f){return f.pixels==a->pixels && f.hash==a->hash;});
    if(!check(bool(moveRestore),"moveRestore"))return false;
    auto translucent=next(moveRestore,76,[](const VRFrame& f){return (pixel(f,2,61,511)>>24)>=126 && (pixel(f,2,61,511)>>24)<=128;});
    if(!check(bool(translucent),"opacityInvalidation"))return false;
    auto opacityRestore=next(translucent,77,[&](const VRFrame& f){return f.pixels==a->pixels && f.hash==a->hash;});
    return check(bool(opacityRestore),"opacityRestore");
}
int main(int argc,char** argv){
    if(argc!=2)return 2;
    for(int i=0;i<2;++i){bool ok=session(argv[1]);stopEngine();if(!ok)return 3;}
    return 0;
}

