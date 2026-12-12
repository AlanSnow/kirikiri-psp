#include "tjsCommHead.h"
#include "TVPScript.h"
#include "TVPPlugin.h"
#include "TVPStorage.h"
#include "TVPWaveManager.h"

#include <SDL3/SDL_filesystem.h>
#include <sys/stat.h>
#include <algorithm>
#include <cstdio>
#include <fstream>
#include <memory>
#include <stdexcept>
#include <string>
#include <vector>

// A standalone Android shell process has no Java AssetManager. SDL's
// Android filesystem fallback dereferences the missing JNI environment when a
// normal POSIX path does not exist. Interpose the public path-info API only
// in this test executable; rename/remove/open still use the real SDL APIs.
extern "C" bool SDL_GetPathInfo(const char* path, SDL_PathInfo* info)
{
    struct stat st{};
    if (stat(path, &st) != 0) return false;
    if (info)
    {
        *info = {};
        info->type = S_ISREG(st.st_mode) ? SDL_PATHTYPE_FILE :
                     S_ISDIR(st.st_mode) ? SDL_PATHTYPE_DIRECTORY : SDL_PATHTYPE_OTHER;
        info->size = st.st_size;
    }
    return true;
}

namespace {
void check(bool ok, const char* message)
{
    if (!ok) throw std::runtime_error(message);
}
bool eval(const char* script)
{
    tTJSVariant result;
    TVPExecuteExpression(ttstr(script), &result);
    return result.AsInteger() != 0;
}
void put(const std::string& path, const char* content)
{
    std::ofstream f(path, std::ios::binary | std::ios::trunc);
    check(bool(f << content), "cannot write fixture");
}
std::string get(const std::string& path)
{
    std::ifstream f(path, std::ios::binary);
    return {std::istreambuf_iterator<char>(f), std::istreambuf_iterator<char>()};
}
void fileTest(const std::string& dir)
{
    // The tests deliberately use a dedicated directory and synthetic files.
    put(dir + "/overwrite.ksd", "old");
    put(dir + "/new.ksd", "new");
    check(eval("Storages.moveFile('new.ksd','overwrite.ksd')"), "overwrite failed");
    check(get(dir + "/overwrite.ksd") == "new" &&
          !std::ifstream(dir + "/new.ksd"), "rename contents not preserved");
    check(!eval("Storages.moveFile('overwrite.ksd','missing-parent/no.ksd')"),
          "invalid destination reported success");
    check(get(dir + "/overwrite.ksd") == "new", "failed move lost source");
    check(eval("Storages.deleteFile('overwrite.ksd')"), "delete failed");
    check(!eval("Storages.isExistentStorage('overwrite.ksd')"), "stale storage cache");
    check(!eval("Storages.deleteFile('overwrite.ksd')"), "missing delete succeeded");
}
void decode(const char* storage, bool strictOpus = true)
{
    std::unique_ptr<tTVPWaveDecoder> decoder(TVPCreateWaveDecoder(ttstr(storage)));
    check(bool(decoder), "no OPUS decoder");
    tTVPWaveFormat format{};
    decoder->GetFormat(format);
    check(format.SamplesPerSec == 48000 && format.Channels == 2 &&
          format.BitsPerSample == 16 && format.Seekable &&
          format.TotalSamples > 9600, "incorrect OPUS format");
    std::vector<short> buf(137 * format.Channels);
    tjs_uint got = 0;
    check(decoder->Render(buf.data(), 137, got) && got == 137, "short render failed");
    check(decoder->SetPosition(2400), "PCM seek failed");
    check(decoder->Render(buf.data(), 137, got) && got == 137, "render after seek failed");
    check(std::any_of(buf.begin(), buf.end(), [](short sample) { return sample > 100 || sample < -100; }),
          "decoded PCM was silent");
    check(decoder->SetPosition(format.TotalSamples - 7), "seek near EOF failed");
    const bool more = decoder->Render(buf.data(), 137, got);
    check(got == 7 && (!strictOpus || !more), "incorrect EOF length");
    std::printf("COMMON_SMOKE_AUDIO_OK %s: %llu frames\n", storage,
                static_cast<unsigned long long>(format.TotalSamples));
}
} // namespace

int main(int argc, char** argv)
{
    if (argc < 2 || argc > 3) return 2;
    try
    {
        std::string dir = argv[1];
        const auto normalized = TVPNormalizeStorageName(ttstr((dir + "/").c_str()));
        TVPSetCurrentDirectory(normalized);
        TVPInitScriptEngine();
        // Exactly the upstream plugin names used by TJS games.
        TVPLoadPlugin(TJS_N("fstat.dll"));
        TVPLoadPlugin(TJS_N("wuopus.dll"));
        TVPLoadPlugin(TJS_N("wuvorbis.dll"));
        fileTest(dir);
        decode("tone.opus");
        TVPAddAutoPath(TVPNormalizeStorageName(ttstr((dir + "/tone.xp3>").c_str())));
        decode("packed.opus");
        decode("mislabeled_vorbis.opus", false);
        decode("mislabeled_wave.opus", false);
        decode("iso_opus.opus");
        // MediaCodec requires the Android process Binder environment.
        // The standalone test defaults to the direct-libopus ISO path;
        // --aac is for environments with an active codec service callback pool.
        if (argc == 3 && std::string(argv[2]) == "--aac")
            decode("iso_aac.opus");
        // Verify malformed data still fails, rather than accepting fake success.
        bool rejected = false;
        try
        {
            std::unique_ptr<tTVPWaveDecoder> d(TVPCreateWaveDecoder(TJS_N("bad.opus")));
        }
        catch (const eTJS&) { rejected = true; }
        check(rejected, "bad OPUS falsely accepted");
        TVPUnloadPlugins();
        // Native storage operations must survive plugin detach, as game finalizers
        // run after TVPUnloadPlugins in both Android kernels.
        fileTest(dir);
        TVPLoadPlugin(TJS_N("wuopus.dll"));
        decode("tone.opus");
        TVPUnloadPlugins();
        std::puts("COMMON_SMOKE_SAVE_AND_OPUS_OK");
        std::fflush(stdout);
        return 0;
    }
    catch (const eTJS& e)
    {
        std::fprintf(stderr, "COMMON_SMOKE_FAIL: %s\n", e.GetMessage().c_str());
    }
    catch (const std::exception& e)
    {
        std::fprintf(stderr, "COMMON_SMOKE_FAIL: %s\n", e.what());
    }
    return 1;
}
