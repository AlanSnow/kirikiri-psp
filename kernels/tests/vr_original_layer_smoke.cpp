// Real TJS/native rendering and native hit testing on the Android runtime.
#include "../krkrsdl3_build/cpp/environ/android/VRHost.cpp"
#include <cstdio>
#include <functional>
static std::shared_ptr<const VRFrame> snapshot() {
    std::lock_guard<std::mutex> g(snapshotMutex); return latest;
}
static uint32_t pixel(const VRFrame& f,int role,int x,int y) {
    const int w=role==1?f.charWidth():f.width;
    const int h=role==1?f.charHeight():f.height;
    if(role==1){x+=f.charPadX;y+=f.charPadY;}
    if(x<0||y<0||x>=w||y>=h) return 0;
    size_t i=(size_t(y)*w+x)*4;
    if(i+4>f.pixels[role].size()) return 0;
    const auto* p=f.pixels[role].data()+i;
    return uint32_t(p[3])<<24|uint32_t(p[0])<<16|uint32_t(p[1])<<8|p[2];
}
static bool color(const VRFrame& f,int role,int x,int y,uint32_t expected) {
    auto actual=pixel(f,role,x,y);
    if((actual>>24)!=(expected>>24)) return false;
    for(int shift=0;shift<24;shift+=8)
        if(std::abs(int((actual>>shift)&255)-int((expected>>shift)&255))>2) return false;
    return true;
}
static std::shared_ptr<const VRFrame> waitFrame(const std::function<bool(const VRFrame&)>& pred) {
    for(int i=0;i<120;++i) {
        auto f=snapshot();
        if(f && !f->wrapperTransition && pred(*f)) return f;
        std::this_thread::sleep_for(std::chrono::milliseconds(25));
    }
    if(auto f=snapshot()) puts(f->debug.c_str());
    return {};
}
static bool check(bool pass,const char* label) {
    printf("ORIGINAL_LAYER_SMOKE %s=%d\n",label,pass); fflush(stdout); return pass;
}
static const std::string root="/7072696d617279#0/666f7265#0";
static const std::string group=root+"/6368617247726f7570#0";
static const std::string red=group+"/737072697465#0";
static const std::string blue=group+"/737072697465#1";
static const std::string button=root+"/6d65737361676547726f7570#0/627574746f6e#0";
static const std::string overlay=root+"/62675f6f7665726c6179#0";
static bool session(const char* dir,int cycle,std::string& canonical) {
    stopEngine();
    {std::lock_guard<std::mutex> g(snapshotMutex);latest.reset();status="starting";}
    {std::lock_guard<std::mutex> g(pollMutex);valid=0;consumedW=consumedH=0;}
    {std::lock_guard<std::mutex> g(readyMutex);ready=started=false;}
    stop=false;engine=std::thread(worker,std::string(dir),1280,720);
    {
        std::unique_lock<std::mutex> lock(readyMutex);
        if(!readyCv.wait_for(lock,std::chrono::seconds(15),[]{return ready;})||!started) {
            fprintf(stderr,"START FAILED %s\n",status.c_str());return false;
        }
    }
    auto a=waitFrame([](const VRFrame& f){return color(f,1,230,130,0xffff0000)&&
        color(f,1,320,130,0xff0000ff)&&color(f,2,550,335,0xff00ff00)&&color(f,2,60,510,0xff808080);});
    if(!check(bool(a),"base"))return false;
    printf("tree=%s\n",a->originalLayers.c_str());
    if(!check(a->originalLayers.find("\"id\":\""+red+"\",\"name\":\"sprite\",\"depth\":3,\"editable\":true")!=std::string::npos &&
        a->originalLayers.find("\"id\":\""+blue+"\"")!=std::string::npos &&
        a->originalLayers.find("\"id\":\""+overlay+"\"")!=std::string::npos &&
        a->originalLayers.find("\"name\":\"primary\",\"depth\":0,\"editable\":false")!=std::string::npos,
        "realTreeSameNamesHiddenRoot")) return false;
    if(cycle==1) canonical=a->originalLayers;
    if(!check(a->originalLayers==canonical,"stableAcrossRestart")) return false;
    if(!check(!VRSetOriginalTransforms({{red,{NAN,0}}}) && !VRSetOriginalTransforms({{red,{0.4f,0}}}),"invalidRejected")) return false;
    if(!VRSetOriginalTransforms({{red,{2,.05f}},{button,{1.5f,.1f}}}))return false;
    auto b=waitFrame([](const VRFrame& f){return color(f,1,260,125,0xffff0000)&&pixel(f,1,230,130)==0 &&
        color(f,1,320,130,0xff0000ff)&&color(f,2,674,335,0xff00ff00)&&pixel(f,2,550,335)==0;});
    if(!check(bool(b),"nestedPixelsScaleAndMove")) {
        if(auto f=snapshot())printf("pixels red=%08x old=%08x blue=%08x button=%08x old=%08x\n",pixel(*f,1,260,125),pixel(*f,1,230,130),pixel(*f,1,320,130),pixel(*f,2,674,335),pixel(*f,2,550,335));
        return false;
    }
    if(!check(pixel(*b,1,260,99)==0&&color(*b,1,260,101,0xffff0000),"parentClipping"))return false;
    queue({6,678.5f/1280,335.5f/720,0});
    if(!check(bool(waitFrame([](const VRFrame& f){return color(f,2,60,510,0xffffff00);})),"hoverInverse"))return false;
    queue({0,678.5f/1280,335.5f/720,0});
    if(!check(bool(waitFrame([](const VRFrame& f){return color(f,2,60,510,0xffff00ff);})),"clickDownUpInverseAuthorRect"))return false;
    queue({2,0,0,32});
    auto flat=waitFrame([](const VRFrame& f){return f.debug.find("\"orderFallback\":true")!=std::string::npos &&
        color(f,0,660,335,0xff38a060)&&color(f,0,695,335,0xff00ff00)&&color(f,0,260,125,0xffff0000)&&pixel(f,1,260,125)==0;});
    if(!check(bool(flat),"painterFallbackTransformed"))return false;
    queue({2,0,0,32}); queue({2,0,0,82});
    auto separated=waitFrame([](const VRFrame& f){return f.debug.find("\"orderFallback\":false")!=std::string::npos && color(f,2,60,510,0xff808080);});
    if(!check(bool(separated),"separateAgain"))return false;
    if(!VRSetOriginalTransforms({{group,{.5f,.1f}}}))return false;
    auto g=waitFrame([](const VRFrame& f){return color(f,1,403,155,0xffff0000)&&color(f,1,448,155,0xff0000ff)&&pixel(f,1,230,130)==0&&color(f,2,550,335,0xff00ff00);});
    if(!check(bool(g),"groupAndFullReplacement"))return false;
    if(!VRSetOriginalTransforms({}))return false;
    auto restored=waitFrame([&](const VRFrame& f){return f.hash==a->hash&&f.pixels==a->pixels;});
    if(!check(bool(restored),"byteExactRestore"))return false;
    return run.load();
}
int main(int argc,char** argv) {
    if(argc!=2)return 2;
    std::string ids;
    for(int cycle=1;cycle<=2;++cycle) {
        const bool ok=session(argv[1],cycle,ids);stopEngine();
        if(!ok) return 3;
    }
    return 0;
}
