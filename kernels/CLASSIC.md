# Classic 2D kernel (Android arm64)

The classic 2D route is a real upstream krkrsdl3 SDL application, not the VR
kernel displaying a flattened copy of its three planes. It loads
`libSDL3.so` and `libkrkrsdl3_classic.so` in the private `:classic`
Android process and enters the ordinary `SDL_main` / `SDL_AppInit` /
`SDL_AppEvent` / `SDL_AppIterate` / `SDL_AppQuit` lifecycle. The
`ClassicPlayerActivity` subclasses SDL's own `SDLActivity`. SDL's
`SDLSurface` is the actual game display and input surface. The PICO Activity
hosts the original SDL view hierarchy at full size in a planar window. Its
top-center settings gear is a separate PICO Augment. Opening settings and
confirming exit leave the SDL viewport and its touch coordinates intact.
The classic Activity draws its window decorations in software to avoid a
spatial compositor stall observed on PICO OS 6.3. SDL still presents directly
to its independent SurfaceView through its native renderer.

## Upstream pins, build and differences

- [krkrsdl3_build](https://github.com/krkrsdl3/krkrsdl3_build), 0.0.7,
  `23be2f0b20810824744dbf3ec8f2f1859b52e33f`.
- [krkrsdl3](https://github.com/krkrsdl3/krkrsdl3),
  `78ed4992f43543bf19272117db7889d0bd2dc307`.
- [vcpkg](https://github.com/microsoft/vcpkg) baseline
  `0e54c56a29db185d784a3afeb864b8ca822c1866`; SDL **3.4.22**.
  Its Android Java files are copied from the same SDL release rather than the
  older 3.4.12 Java files in the upstream build repo. The local SDLActivity
  uses ComponentActivity and a content-installation hook for the PICO host.
- BPG decoder 0.9.8, fetched with a SHA-512 pin by the upstream CMake file.
- NDK 28.0.13004108, API 35, CMake 3.31.1, Ninja Release.

From this directory, rebuild with PowerShell:

```powershell
.\build-android-classic.ps1
```

With no dependency cache, the script installs the pinned manifest. For an
incomplete existing cache use `-InstallDependencies`. It archives the exact
upstream source commits into a separate ignored staging directory and applies
`patches/build-system-classic.patch` and `patches/engine-classic.patch` there.
The VR implementation and its source patches are never applied to this target.
It verifies the native SDL entry point, Java JNI bindings and absence of the
VR JNI bridge before copying the stripped arm64 library. It also checks that
an existing packaged SDL library is byte-identical to the same stripped
cache binary rather than silently changing the VR engine's SDL dependency.

This build uses the upstream CPU layer compositor (software backend) and
its ordinary SDL_Renderer/streaming texture display path. SDL's installed
Android video driver and GLES2 GPU renderer are enabled, and the window uses
vsync and the upstream centered aspect-preserving letterbox transform.
It does not perform three-layer extraction, Bitmap/JNI frame polling,
per-layer upload to Java, ONNX inference, depth meshes, or VR rendering.
Actual renderer selection and frame timing depend on the device.

### Standard 2D refresh-rate target (90 Hz)

`ClassicRefreshRate` requests an advertised **90 Hz** mode (including nominal
fractional 90 Hz), without deliberately changing the display resolution. If
the current display has no such mode at its current resolution, it requests
the highest advertised rate below 90 Hz; if there is no suitable mode it
leaves the choice to Android. On API 35 it sets the Activity's
`WindowManager.LayoutParams.preferredRefreshRate` and the actual SDL
`Surface`'s `setFrameRate` with `FRAME_RATE_COMPATIBILITY_DEFAULT` and
`CHANGE_FRAME_RATE_ONLY_IF_SEAMLESS`. This is reapplied after surface
recreation and changes to the Activity's display. The window request is made
before SDL starts its native main thread. These APIs are preferences, not a
guarantee that a PICO compositor/virtual display will switch modes. See the
[Android window API](https://developer.android.com/reference/android/view/WindowManager.LayoutParams#preferredRefreshRate)
and [Surface API](https://developer.android.com/reference/android/view/Surface#setFrameRate(float,%20int,%20int)).

The existing native library does **not** impose a 60 fps cap on the ordinary
game loop:

- Pinned [krkrsdl3 `sdl3_app.cpp`](https://github.com/krkrsdl3/krkrsdl3/blob/78ed4992f43543bf19272117db7889d0bd2dc307/environ/sdl3/sdl3_app.cpp)
  calls `Application->Run()` and `TVPRenderOnce()` on every `SDL_AppIterate`;
  the renderer uses `SDL_SetRenderVSync(..., TVPSettings.vsync)` (`-vsync=1`).
- [SDL 3.4.22 generic callbacks](https://github.com/libsdl-org/SDL/blob/release-3.4.22/src/main/generic/SDL_sysmain_callbacks.c)
  have no default callback-rate limit; Android runs this native callback
  loop. Adding a fixed 11 ms delay would compete with hardware vsync.
  [SDL GLES2](https://github.com/libsdl-org/SDL/blob/release-3.4.22/src/render/opengles2/SDL_render_gles2.c)
  sets the EGL swap interval. [SDL render fallback](https://github.com/libsdl-org/SDL/blob/release-3.4.22/src/render/SDL_render.c)
  uses the desktop display's rate when hardware vsync cannot be used, and
  falls back to 60 only if no valid rate is known. The latter interval is
  calculated during renderer creation; it is not a 60 fps limit on GLES2
  presentation. Platforms where EGL vsync fails may therefore pace below 90.
- `TVPTimer::ProgressAllTimer` progresses by elapsed ticks, not presentation
  count. Script-specified timer intervals, E-mote's 60 Hz time units, and
  Android MediaCodec's actual video timestamps/rates remain unchanged.
  `TVPWindow::ShowWindowAsModal` has an unrelated 30 ms nested modal-loop
  interval; `sdl3_input.cpp`'s 16 ms desktop input dialog delay is not linked
  in this Android target (the Android input box is Java-backed).

There is no native patch or native rebuild required for the normal 2D loop's
90 Hz request. The pinned classic/SDL library SHA256 values below are
unchanged. `ClassicRefreshRateTest` verifies 90 Hz mode selection, fractional
90 Hz, fallback, resolution preservation and missing/invalid modes (5/5 host
unit tests, `:app:testDebugUnitTest --tests com.galgame.portalvr.ClassicRefreshRateTest`).
Use device presentation timestamps to measure delivered FPS. Unit tests
cover refresh-rate selection only.

The build sets USE_RENDER_GL=OFF, USE_RENDER_VK=OFF
and USE_FFMPEG=OFF: the dedicated OpenGL/Vulkan engine compositors are not
compiled; SDL still provides the standard display renderer, and the upstream
Android NDK MediaCodec video backend is compiled instead of FFmpeg. The
normal SDL shared audio device/streams and SDL Android AAudio/OpenSLES drivers
are compiled and used (no dummy audio hint, no VR-specific audio path).

The [Classic patch](patches/engine-classic.patch) adapts the engine to Android. The build also applies the shared [save and audio](patches/engine-common-save-opus.patch) and [font rendering](patches/engine-font.patch) patches. The Classic changes include the following.
- generic TJS object-pool capacity/reset correction (also present in the
  separately verified VR build);
- JNI receiver name/asset manager null guard for the portal's Activity;
- Android fullscreen/landscape, and native real mouse support alongside
  upstream finger-to-mouse gestures, disabling SDL synthetic duplicate input;
- SDL_QUIT during Android Activity destruction returns success so the regular
  SDL_AppQuit cleanup runs without opening a close-query dialog on a destroyed
  Activity; native wheel events use the SDL pointer coordinates.

The Java host resolves the game entry before SDL's main thread begins and
binds the original upstream font asset via AAssetManager when loading the
libraries. No per-frame Kotlin/Java engine work occurs. Upstream KRKRCall
menus and input boxes remain, with a real attached popup anchor and dialog
dismissal signaling before Activity teardown. Physical and Bluetooth
keyboard events use the original SDL translation; upstream gestures support
tap, hover by dragging, long-press drag, dual-finger right click or scroll,
and three-finger native menu. Android Back opens a return-to-library
confirmation. Once the Activity exits, the private classic process is not
reused, avoiding stale process-global TJS/SDL/plugin state.

## Launch contract

Start an explicit Intent to
`com.galgame.portalvr.platform.ClassicPlayerActivity` with string extra
`game_id` from the portal library. The Activity reads
`KrkrLibraryStore.refresh(false)`, validates the record, and passes either
the directory (loose startup.tjs), data.xp3, startup.xp3, or a single XP3
archive as argv[1]. Files remain where they are; engine savedata remains under
the game directory. Multi-archive games with a nonstandard entry archive name
cannot be guessed and need a game-specific startup selection.

Manifest: nonexported Activity, `android:process=":classic"`,
`android:screenOrientation="sensorLandscape"`, fullscreen/no-action-bar
theme, configChanges including keyboard, orientation, screenSize, screenLayout,
smallestScreenSize, uiMode, density, and `android:enableOnBackInvokedCallback="false"`.
The Application must not launch the spatial runtime in the classic process.
The launching portal marks play history in its own process.

## Known limits

The build checks the exported symbols. Audio, cutscenes, menus and startup
behavior still depend on the game's supported plugins and file formats.

Third-party notices, including the original engine/build licenses, SDL,
dependency license files, BPG LGPL notice and font license, are in
`app/src/main/assets/licenses/krkrsdl3/`. Source revisions and patches
above provide reproducible source and relinking instructions.
