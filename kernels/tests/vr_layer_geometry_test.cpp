#include "../krkrsdl3_build/cpp/environ/VRLayerGeometry.h"
using namespace VRLayerGeometry;

static_assert(OuterWidth==1408 && OuterHeight==808);
static_assert(sourcePadX(1280)==64 && sourcePadY(720)==44);
static_assert(sourcePadX(1920)==96 && sourcePadY(1080)==66);
static_assert(sourcePadX(800)==40 && sourcePadY(600)==37);
static_assert(sourceCoordinate(64,64,1280,64,1280)==64);
static_assert(sourceCoordinate(1343,64,1280,64,1280)==1343);
static_assert(sourceCoordinate(44,44,720,44,720)==44);
static_assert(sourceCoordinate(763,44,720,44,720)==763);
static_assert(sourceCoordinate(63,64,1280,96,1920)==94.75f);
static_assert(sourceCoordinate(64,64,1280,96,1920)==96.25f);
static_assert(!orderConflict(0,1,0,0,100,100,50,50,150,150));
static_assert(orderConflict(2,1,0,0,100,100,50,50,150,150));
static_assert(orderConflict(1,0,-10,-5,10,5,0,0,100,100));
static_assert(!orderConflict(2,1,0,0,50,50,50,50,100,100));
static_assert(!orderConflict(2,1,10,10,10,20,0,0,30,30));

constexpr Pixel red{255,0,0,255}, hiddenGreen{0,255,0,0};
constexpr Pixel half=sampleRgba(red,hiddenGreen,red,hiddenGreen,.5f,0.f,true);
constexpr Pixel straight=sampleRgba(red,hiddenGreen,red,hiddenGreen,.5f,0.f,false);
static_assert(half.r==128 && half.g==0 && half.a==128);
static_assert(straight.r==255 && straight.g==0 && straight.a==128);
constexpr Pixel empty=sampleRgba(hiddenGreen,hiddenGreen,hiddenGreen,hiddenGreen,.25f,.75f,true);
static_assert(empty.r==0 && empty.g==0 && empty.b==0 && empty.a==0);

extern "C" int runGeometryTests(int nativeWidth,int nativeHeight) {
    // Runtime checks across multiple native game resolutions, not only a
    // matching 16:9 1280x720. Core edges remain registered on every axis.
    const int px=sourcePadX(nativeWidth),py=sourcePadY(nativeHeight);
    const float left=sourceCoordinate(PadX-1,PadX,CoreWidth,px,nativeWidth);
    const float right=sourceCoordinate(PadX+CoreWidth,PadX,CoreWidth,px,nativeWidth);
    const float top=sourceCoordinate(PadY-1,PadY,CoreHeight,py,nativeHeight);
    const float bottom=sourceCoordinate(PadY+CoreHeight,PadY,CoreHeight,py,nativeHeight);
    if(!(left<float(px) && right>=float(px+nativeWidth)-.5f &&
         top<float(py) && bottom>=float(py+nativeHeight)-.5f)) return 1;
    const Pixel p=sampleRgba(red,hiddenGreen,hiddenGreen,hiddenGreen,.5f,.5f,true);
    if(p.r!=64 || p.g!=0 || p.b!=0 || p.a!=64) return 2;
    return 0;
}
