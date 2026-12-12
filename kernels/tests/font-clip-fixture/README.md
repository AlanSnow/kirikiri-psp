# Font clip smoke

This synthetic TJS/Android arm64 regression is independent of the game, the
portal APK and savedata. It requires a built native VR kernel and an explicitly
selected Android device. Run the fixture on a spare compatible device using:

```powershell
./test-font-clip.ps1 -Device <adb-serial> -SourceHanFontPath <path-to-font>
```

Use Adobe's SIL OFL licensed [SourceHanSansJP-Regular.otf from 1.004R](https://github.com/adobe-fonts/source-han-sans/raw/refs/tags/1.004R/SubsetOTF/JP/SourceHanSansJP-Regular.otf)
(4,480,124 bytes; SHA-256
`cd156d1efe50e67393e31e8d3f607501bed4963a8f5bd43e2818b3986f9d68e6`).
The test uses the exact historical family aliases; newer versions changed
the Windows names. The other font is the bundled DroidSansFallback.ttf.
Neither the fixture nor the test adds any new fonts or assets to the APK.

The test runs the same script with the two fonts separately selected as the
default substitute. It checks:

- English family name with surrounding/interior whitespace and the corresponding
  Japanese full face name resolve to the **same registered font**, not merely
  whichever default font happens to be available.
- Actual UI pixels in a glyph rectangle reported by the rasterizer equal an
  unclipped reference, including synthetic bold/italic and missing-glyph
  fallback. Five different rows must be nonempty.
- Explicit, partial authored clip regions retain precisely the corresponding
  source-mask pixels; the removed pixels remain removed.
- A missing Windows face at size 39 in an actual 53-pixel name bitmap and
  68-pixel dialogue bitmap (drawn at y=7/21, with shadow 2px down/right)
  retains every pixel of the unrestricted reference and leaves both top and
  bottom margins. No layer size, font size, or authored clip is enlarged.

A native snapshot is collected in an isolated process; lifecycle/restart
behavior is covered by the separate restart smoke. The script leaves its
unique shell directory and pulls the two RGBA snapshots for inspection.
