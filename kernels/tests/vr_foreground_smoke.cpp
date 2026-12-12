// Android smoke test for the synthetic foreground-fixture game.
// Like vr_smoke, export host callbacks to observe the real KRKR snapshots.
#include "../krkrsdl3_build/cpp/environ/android/VRHost.cpp"
#include <cstdio>

static std::shared_ptr<const VRFrame> snapshot() {
    std::lock_guard<std::mutex> lock(snapshotMutex);
    return latest;
}
// KRKR's TVP_REVRGB stores RGBA bytes. Return canonical AARRGGBB
// so assertions use the same colors as the TJS fixture.
static uint32_t pixelAt(const VRFrame& frame,int role,int x,int y) {
    const int width=role==1 ? frame.charWidth() : frame.width;
    const int height=role==1 ? frame.charHeight() : frame.height;
    if(role==1) {x+=frame.charPadX; y+=frame.charPadY;}
    if(x<0 || y<0 || x>=width || y>=height) return 0;
    const size_t offset=(size_t(y)*width+x)*4;
    if(offset+4>frame.pixels[role].size()) return 0;
    const auto* p=frame.pixels[role].data()+offset;
    return (uint32_t(p[3])<<24)|(uint32_t(p[0])<<16)|(uint32_t(p[1])<<8)|p[2];
}
static unsigned alphaAt(const VRFrame& frame,int role,int x,int y) {
    return pixelAt(frame,role,x,y)>>24;
}
static bool pixelIs(const VRFrame& frame,int role,int x,int y,uint32_t expected,int tolerance=0) {
    const uint32_t actual=pixelAt(frame,role,x,y);
    // KRKR software alpha blending uses 8-bit fixed-point arithmetic;
    // alpha must be exact but RGB can round down by one per composition.
    bool matches=(actual>>24)==(expected>>24);
    for(int shift=0;shift<24;shift+=8)
        matches &= std::abs(int((actual>>shift)&255)-int((expected>>shift)&255))<=tolerance;
    if(matches) return true;
    fprintf(stderr,"FOREGROUND_SMOKE pixel mismatch role=%d (%d,%d) expected=%08x actual=%08x\n",
            role,x,y,unsigned(expected),unsigned(actual));
    return false;
}
static bool emptyAlpha(const VRRolePixels& rgba) {
    if(rgba.empty()) return false;
    for(size_t i=3;i<rgba.size();i+=4) if(rgba[i]) return false;
    return true;
}
static int runSession(const char* fixture,int cycle) {
    // Mirror nativeStart's session boundary. Require a NEW snapshot each time,
    // never accidentally validate a frame still retained from the last run.
    stopEngine();
    {std::lock_guard<std::mutex> g(snapshotMutex); latest.reset(); status="starting";}
    {std::lock_guard<std::mutex> g(pollMutex); valid=0; consumedW=consumedH=0;}
    {std::lock_guard<std::mutex> g(readyMutex); ready=started=false;}
    stop=false;
    printf("FOREGROUND_SMOKE session=%d starting\n",cycle); fflush(stdout);
    engine=std::thread(worker,std::string(fixture),1280,720);
    {
        std::unique_lock<std::mutex> lock(readyMutex);
        if(!readyCv.wait_for(lock,std::chrono::seconds(15),[]{return ready;}) || !started) {
            fprintf(stderr,"FOREGROUND_SMOKE_START_FAILED: %s\n",status.c_str());
            lock.unlock();stopEngine();return 3;
        }
    }
    std::shared_ptr<const VRFrame> a;
    for(int i=0;i<50;i++) {
        a=snapshot();
        if(a && !a->wrapperTransition && !a->pixels[1].empty() &&
           a->debug.find("charCenter")!=std::string::npos &&
           a->debug.find("message0")!=std::string::npos) break;
        std::this_thread::sleep_for(std::chrono::milliseconds(100));
    }
    bool ok=a && a->width==1280 && a->height==720 &&
        a->charPadX==64 && a->charPadY==44 &&
        a->pixels[1].size()==size_t(1408)*808*4 &&
        a->debug.find("\"orderFallback\":false")!=std::string::npos &&
        alphaAt(*a,1,-16,128)>0 && alphaAt(*a,1,320,-12)>0 &&
        alphaAt(*a,1,1296,220)>0 && alphaAt(*a,1,840,732)>0 &&
        alphaAt(*a,1,1030,736)>0 && alphaAt(*a,1,520,175)==0 &&
        alphaAt(*a,1,-8,430)==0 && alphaAt(*a,1,-60,-40)==0 &&
        alphaAt(*a,1,540,320)>0 && alphaAt(*a,2,540,320)>0 &&
        a->bgDepthEligible &&
        pixelIs(*a,0,540,320,0xff203040) &&
        pixelIs(*a,1,540,320,0xffa02070,1) &&
        pixelIs(*a,2,540,320,0xffe0e0e0,1);
    if(a) printf("FOREGROUND_SMOKE separated=%d %s\n",ok,a->debug.c_str());
    if(!ok) {stopEngine();return 4;}
    queue({0,.5f,.5f,0});
    std::shared_ptr<const VRFrame> b;
    for(int i=0;i<50;i++) {
        b=snapshot();
        if(b && b->debug.find("\"orderFallback\":true")!=std::string::npos) break;
        std::this_thread::sleep_for(std::chrono::milliseconds(100));
    }
    ok=b && !b->bgDepthEligible && b->debug.find("\"orderFallback\":true")!=std::string::npos &&
        emptyAlpha(b->pixels[1]) && emptyAlpha(b->pixels[2]) &&
        b->hash[0]!=a->hash[0] && b->hash[1]!=a->hash[1] && b->hash[2]!=a->hash[2] &&
        // The late BG operation must actually be on top in the flattened frame.
        pixelIs(*b,0,540,320,0xff38a060) &&
        pixelIs(*b,0,590,320,0xffe0e0e0,2) &&
        pixelIs(*b,0,540,280,0xffa02070,2) &&
        pixelIs(*b,0,10,10,0xff203040);
    if(b) printf("FOREGROUND_SMOKE painterFallback=%d %s\n",ok,b->debug.c_str());
    if(!ok) {stopEngine();return 5;}
    // Hide the overlay again. All 3 role snapshots must be restored, not
    // merely repopulated with different pixels after leaving flat fallback.
    queue({0,.5f,.5f,0});
    std::shared_ptr<const VRFrame> c;
    for(int i=0;i<50;i++) {
        c=snapshot();
        if(c && c->debug.find("\"orderFallback\":false")!=std::string::npos) break;
        std::this_thread::sleep_for(std::chrono::milliseconds(100));
    }
    ok=c && c->bgDepthEligible && !c->wrapperTransition &&
        c->debug.find("\"orderFallback\":false")!=std::string::npos &&
        c->hash==a->hash && c->pixels==a->pixels;
    if(c) printf("FOREGROUND_SMOKE separatedAgain=%d %s\n",ok,c->debug.c_str());
    ok = ok && run.load();
    stopEngine();
    return ok && !run.load()?0:6;
}
int main(int argc,char** argv) {
    if(argc!=2) return 2;
    // A repeated compact during startup must not reach the previous game's
    // Layer hooks; all foreground/interaction assertions must also still hold.
    for(int cycle=1; cycle<=3; ++cycle) {
        int code=runSession(argv[1],cycle);
        if(code) return code;
        printf("FOREGROUND_SMOKE session=%d stopped OK\n",cycle); fflush(stdout);
    }
    return 0;
}
