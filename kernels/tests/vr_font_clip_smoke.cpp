// Arm64 Android smoke for text-clip and localized font selection. Tests the
// actual TJS API, FreeType glyphs, software blend, and native VR UI capture.
#include "../krkrsdl3_build/cpp/environ/android/VRHost.cpp"
#include "TVPFont.h"
#include <cstdio>
#include <cstdlib>

static std::shared_ptr<const VRFrame> snapshot() {
    std::lock_guard<std::mutex> lock(snapshotMutex);
    return latest;
}
static uint8_t alphaAt(const VRFrame& s, int x, int y) {
    return s.pixels[2][(size_t(y)*s.width + x)*4 + 3];
}
static bool verify(const VRFrame& s, bool sourceDefault) {
    if (s.width != 1280 || s.height != 720 ||
        s.pixels[2].size() != size_t(1280)*720*4)
        return false;
    bool ok=true;
    // The script deliberately uses whitespace around an English family and a
    // Japanese family containing an interior space. Both must really select the
    // fixture face, not accidentally happen to resolve to the default.
    const ttstr english("Source Han Sans JP Regular");
    const ttstr japanese(u8"源ノ角ゴシック JP Regular");
    const auto* englishFace=TVPFindFont(english);
    const auto* japaneseFace=TVPFindFont(japanese);
    const auto* defaultFace=TVPFindFont(TVPGetDefaultFontName());
    const bool faceOk=englishFace && japaneseFace && defaultFace &&
        englishFace->Path==japaneseFace->Path &&
        TVPGetBeingFont("  Source Han Sans JP Regular  ")==english &&
        TVPGetBeingFont(japanese)==japanese &&
        TVPGetBeingFont(", Source Han Sans JP Regular")==english &&
        (sourceDefault == (defaultFace->Path==englishFace->Path));
    printf("FONT_CLIP_SMOKE faceAliases=%d\n",faceOk);
    ok &= faceOk;
    for(int row=0;row<5;row++) {
        unsigned covered=0, measuredMismatch=0, manualMismatch=0, intentionallyRemoved=0;
        for(int y=0;y<120;y++) for(int x=0;x<350;x++) {
            const uint8_t ref=alphaAt(s,x+30,y+row*120);
            const uint8_t measured=alphaAt(s,x+430,y+row*120);
            const uint8_t manual=alphaAt(s,x+830,y+row*120);
            // Script manual crop starts (890, drawOriginY+5) and is 350x22.
            const bool keep=x>=60 && y>=35 && y<57;
            covered += ref!=0;
            measuredMismatch += ref!=measured;
            manualMismatch += manual!=(keep ? ref : 0);
            intentionallyRemoved += !keep && ref!=0;
        }
        printf("FONT_CLIP_SMOKE row=%d covered=%u measuredMismatch=%u "
               "manualMismatch=%u intentionalCrop=%u\n",row,covered,measuredMismatch,
               manualMismatch,intentionallyRemoved);
        ok &= covered>0 && measuredMismatch==0 &&
              manualMismatch==0 && intentionallyRemoved>0;
    }
    // Identical strings and sizes from English/localized family lookup.
    unsigned localizedMismatch=0;
    for(int y=0;y<120;y++) for(int x=0;x<350;x++)
        localizedMismatch += alphaAt(s,x+30,y)!=alphaAt(s,x+30,y+360);
    printf("FONT_CLIP_SMOKE localizedMismatch=%u\n",localizedMismatch);
    // Compare the entire missing-face text and shadow in exact boxes, including
    // the upper/lower fringe. Ensure neither row needs pixels outside the box.
    for(int row=0;row<2;row++) {
        const int left=row ? 640 : 0;
        const int height=row ? 68 : 53;
        int first=120,last=-1;
        unsigned ink=0,mismatch=0;
        for(int y=0;y<120;y++) for(int x=0;x<320;x++) {
            const auto reference=alphaAt(s,left+x,600+y);
            const auto actual=alphaAt(s,left+320+x,600+y);
            mismatch += reference!=actual;
            if(reference) {
                first=std::min(first,y);last=std::max(last,y);++ink;
            }
        }
        printf("FONT_CLIP_SMOKE substituteRow=%d ink=%u span=[%d,%d] box=%d mismatch=%u\n",
               row,ink,first,last,height,mismatch);
        ok &= ink>0 && first>0 && last<height-1 && mismatch==0;
    }
    return ok && localizedMismatch==0;
}
int main(int argc,char** argv) {
    if(argc!=2 && argc!=3) return 2;
    const bool sourceDefault=argc==3 && std::string(argv[2])=="--source-default";
    engine=std::thread(worker,std::string(argv[1]),1280,720);
    {
        std::unique_lock<std::mutex> lock(readyMutex);
        if(!readyCv.wait_for(lock,std::chrono::seconds(15),[]{return ready;}) || !started) {
            fprintf(stderr,"FONT_CLIP_SMOKE_START_FAILED: %s\n",status.c_str());
            lock.unlock();stopEngine();return 3;
        }
    }
    std::shared_ptr<const VRFrame> frame;
    for(int i=0;i<50;i++) {
        frame=snapshot();
        if(frame && !frame->wrapperTransition &&
           frame->debug.find("message0")!=std::string::npos) break;
        std::this_thread::sleep_for(std::chrono::milliseconds(100));
    }
    const bool ok=frame && verify(*frame, sourceDefault);
    if(frame) {
        if(FILE* f=fopen((std::string(argv[1])+"/ui.rgba").c_str(),"wb")) {
            fwrite(frame->pixels[2].data(),1,frame->pixels[2].size(),f);
            fclose(f);
        }
    }
    fflush(stdout);
    // This is a pixel regression, not the (separate) restart/shutdown smoke.
    // Isolate native state in a dedicated shell process rather than enter TJS
    // process-global destructors for this font-specific assertion.
    std::_Exit(ok?0:4);
}
