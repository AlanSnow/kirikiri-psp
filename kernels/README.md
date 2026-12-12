# Embedded KiriKiri VR kernel

The VR host embeds krkrsdl3 and TJS2. A dedicated worker renders software
textures with the engine's TVPWindow and tTVPLayerManager. The Android
app consumes layer snapshots through JNI.

## Rebuild (Windows, Android arm64-v8a API 35)

Install Android NDK 28.0.13004108 and CMake 3.31.1 using sdkmanager. With the
Android SDK installed at the usual Windows path, from this folder run:

```powershell
.\build-android-vr.ps1
```

This pins and clones these upstream revisions if the worktrees do not exist:

- krkrsdl3_build: `23be2f0b20810824744dbf3ec8f2f1859b52e33f`
- krkrsdl3 source submodule: `78ed4992f43543bf19272117db7889d0bd2dc307`
- vcpkg baseline: `0e54c56a29db185d784a3afeb864b8ca822c1866`

The script applies the patches in `patches/`, installs the vcpkg manifest
dependencies, configures Ninja Release with software rendering and the Android
toolchain, links with no undefined references, strips debug information, copies
the output libraries to `app/src/main/jniLibs/arm64-v8a/`, and checks all fourteen
JNI exports. No Visual Studio build tools are necessary; the host triplet is
used only for vcpkg's CMake helper ports.

### Experimental spatial gameplay update pacing

The VR session observes the Android display attached to its PICO spatial
window's context and follows its **currently reported** refresh rate, capped at
90 Hz. For example, 60 Hz stays 60, 72 stays 72, and 120 is capped at 90. An
unknown/non-visual context falls back to 60 Hz; we do not infer 90 Hz from a
different display or from a list of supported modes. Display-change events
update both the worker and the snapshot consumer. The observed refresh rate sets a target. Actual frame rate depends on rendering time.

Periods are rounded up in nanoseconds and passed to the VR-only JNI bridge.
The worker runs the existing application/timer pass and input pump once per
iteration before sleeping for the unused budget; stop and rate changes wake
the wait. The Kotlin consumer remains a single serial poll/prepare/commit
pipeline. Work that overruns the budget drops the deadline instead of executing
catch-up frames; a short yield prevents a busy loop. Script time, native
snapshot publication/deduplication, scene-generation gating, and synchronous
input locking before shutdown are unchanged. JNI period validation and the
new symbol check keep the Kotlin and native contracts aligned.

This is a **content update ceiling**, not a request to change headset refresh
mode or a promise of 90 unique game frames per second. Dirty layers can be
unchanged or coalesced, CPU work/depth estimation/texture upload can take longer
than 11.1 ms, and PICO's Spatial Engine and compositor schedule their own
render/display frames (including reusing frames). No public renderer-rate
control was found in the installed Spatial 6.3 SDK. Actual on-device FPS and
frame time still require hardware measurement. The 2D Classic player is not
affected; rebuild the VR kernel without replacing shared SDL using
`build-android-vr.ps1 -KernelOnly -BuildSmoke`. Use `-BuildSmoke` only for native tests. This option enables the detailed layer
snapshot, including layer names and geometry. Run the ordinary build again
before packaging. The ordinary JNI diagnostic response contains only the
three-bit cache reuse mask. Neither build writes the layer tree to logcat.

## Three independently composited layers

During KiriKiri's normal layer completion, visible subtrees are visited in
absolute painter order and routed into three independent RGBA buffers:

- BG: primary's own image + named base/bg/back/cg layers or lowest opaque
  full-stage layer.
- CHAR: remaining mid-level layers, compositing descendant expressions and
  accessories together with their parent layer.
- UI: name hints message/msg/ui/text/dialog/button/sys, or topmost wide layers
  in the stage's lower half.

BG and UI remain in the original stage coordinate system. CHAR uses a padded,
transparent canvas with native-pixel padding scaled from a 1280×720 logical
core (64 pixels left/right, 44 pixels top/bottom). JNI maps this to a
1408×808 foreground bitmap; its core is exactly the rectangle
`[64,44,1344,764)`. The PICO foreground quad uses the 1.408×0.808 m
aperture instead of stretching the core over that aperture.

Only existing engine image data is captured into CHAR padding. Full-stage
structural wrappers can expose real child pixels outside the viewport;
if an alpha layer's own display rectangle ends exactly at a stage edge
but its backing image extends farther, the additional source strips are
captured too. Internal authored clipping rectangles still apply. Missing
pixels remain alpha-zero: no mirroring, outpainting, or synthesized people.
Resampling uses alpha-weighted colors to avoid dark fringes.

The three spatial planes have fixed back-to-front order BG → CHAR → UI.
When overlapping draw operations have inverted roles in native painter
order, or the top-level/group blend cannot be represented by independent
planes, the capture conservatively emits one normal KRKR-composited BG
and transparent CHAR/UI, marking the frame depth-ineligible. This keeps
the original occlusion instead of displaying a layer in the wrong order.

Optionally put `vr_layers.json` beside `startup.tjs` as a flat mapping of exact
top-level layer names to BG/CHAR/UI (or 0/1/2):

```json
{"base":"BG","char0":"CHAR","message0":"UI"}
```

The native producer publishes immutable snapshots with short mutex-protected
pointer swaps; the JNI consumer copies outside that mutex and tracks whether each
role's 64-bit FNV-1a hash differs from its last successful bitmap update.
Android bitmap row strides and target dimensions are respected. Premultiplied
RGBA is emitted for premultiplied Android bitmaps. Meta values are
`[dirtyMask, flags, width, height]`; flags 1/2/4 mean transition,
background-depth eligibility, and wrapper transition respectively.
The smoke build includes each layer's display `rect` and backing `imageRect`
in stage coordinates, `charOrigin`, `charRestoredSourceLayers`,
`charSpillLTRB` and `charCoreEdgeLTRB` (nonzero-alpha pixel counts for
left/top/right/bottom), and `orderFallback` / `orderReason`. A nonzero
core-edge count but empty corresponding spill suggests the game has no
capturable source pixels there (or an authored clip), rather than a
PICO mesh cropping already captured character imagery.

## Original-layer presentation transforms (VR only)

The bridge publishes the complete actual KRKR tree, including hidden
placeholders and structural nodes, via `getOriginalLayersSafe()`. The JSON
array is pre-order in native painter order: `[{id,name,depth,editable}]`.
IDs encode the ancestry of the UTF-8 layer names and distinguish same-name
siblings by their relative creation order, not object pointers or current
painter order. If a game destroys/recreates or reparents its own layer
structure, matching across those structural changes is not guaranteed.
The primary stage, transition nodes/descendants, descendants of unsupported
blend groups, and unsupported blend nodes are listed but not editable.

`setOriginalLayerTransformsSafe(ids, scales, offsets)` replaces the complete
session configuration (empty arrays clear it). Scale is 0.5 to 2.0 about each
layer's own authored rectangle center; horizontal offset is -1 to 1 times the
original full stage width. Child transforms compose with parent transforms,
and authored parent clipping/order still applies. Unknown IDs are retained
until their matching authored node appears. Invalid arrays, duplicate IDs,
non-finite/out-of-range values are rejected without altering the previous
configuration.

Transforms are applied only to the VR presentation, never to TJS layer
position/image/size, cache geometry, or save files. The worker requests a
window redraw when settings change, including static frames. The native
compositor handles unchanged subtrees; edited descendants are composited
within their parent's presented rectangle using native group blending.
The existing painter-order fallback uses the same transforms while
flattening in correct native order. Normal alpha/opaque/binder grouping is
supported; other blend families are conservatively not editable (additive
alpha may be moved as a whole, but not independently edited inside that
group). The existing transition-hold rules remain in force.

Pointer handling retains native hit-test ordering, alpha/province and
enabled/modal checks, and inverse-maps presentation pixels back to the
author's local coordinates before dispatching layer mouse events. TJS
`getLayerAt` remains in the original authored coordinate space. The edit
configuration and presentation map are session-local, cleared at release
and restart. Classic does not compile the VR path.

`-BuildSmoke` builds `vr_original_layer_smoke` for the synthetic
`tests/original-layer-fixture` game. It checks restart behavior, layer identity,
transformed hit testing, clipping and exact pixel restoration.

## Native input and startup

The bridge supports normalized click and wheel coordinates, tap keys, and held
virtual keys (including Ctrl and Shift). Wheel deltas use KiriKiri units (+120
up, -120 down). The engine applies held transitions before delivering script
callbacks and clears them on shutdown. When no loose startup.tjs exists, the
host selects data.xp3 as the project storage, retaining the containing directory
for patch.tjs and savedata. Commercial-title compatibility requires runtime
testing with a compatible, legitimately obtained game.

## Testing and compatibility

Use the synthetic fixtures in `tests/` for capture, text and foreground
checks. The [spatial depth fixture](tests/SpatialDepthProbe/README.md)
can be opened in the game library. Run Kotlin tests with the Gradle wrapper
at the repository root.

Automatic layer assignment is heuristic. Use `vr_layers.json` for overrides.
A scene can fall back to a single flat composition during transitions or
unsupported blend operations. Games that require Windows plugins or use
nonstandard startup archives may need changes.

## Standard Classic 2D player

The independent upstream SDLActivity player is documented in [CLASSIC.md](CLASSIC.md).
It uses the normal SDL renderer and audio/input lifecycle, never the VR texture split or
depth estimator. Rebuild it with build-android-classic.ps1.
