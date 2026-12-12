#include "../krkrsdl3_build/cpp/environ/VRFramePacing.h"
using namespace VRFramePacing;

static_assert(validPeriod(MinPeriod));
static_assert(validPeriod(DefaultPeriod));
static_assert(validPeriod(13888889)); // 72 Hz
static_assert(validPeriod(MaxPeriod));
static_assert(!validPeriod(MinPeriod - 1));
static_assert(!validPeriod(0));
static_assert(!validPeriod(MaxPeriod + 1));
static_assert(waitAfterWork(MinPeriod, 2000000) == 9111112);
static_assert(waitAfterWork(DefaultPeriod, 2000000) == 14666667);
static_assert(waitAfterWork(MinPeriod, MinPeriod) == 1000000);
static_assert(waitAfterWork(MinPeriod, 100000000) == 1000000);
static_assert(waitAfterWork(MinPeriod, 0) == MinPeriod); // no old debt after overrun
