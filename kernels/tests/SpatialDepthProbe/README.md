# SpatialDepthProbe — independent KRKR library QA fixture

This fixture deliberately reuses the window/strong-layer-reference pattern from
`../foreground-fixture/startup.tjs` without changing that regression fixture.
All artwork is synthetic and local to this directory. No KAG, XP3, fonts,
plugins, timers, or external assets are required at run time.

## Copy and start (from galgame-portal-vr, PowerShell)

```powershell
adb shell mkdir -p /sdcard/Galgame/SpatialDepthProbe
adb push .\kernels\tests\SpatialDepthProbe\startup.tjs .\kernels\tests\SpatialDepthProbe\background.png .\kernels\tests\SpatialDepthProbe\character.png .\kernels\tests\SpatialDepthProbe\message.png /sdcard/Galgame/SpatialDepthProbe/
```

Open **SpatialDepthProbe** in the game library. If needed, add the copied directory
first. Check **3D 分层（实验性）**, then open **配置图层**. The **自然** preset enables
28 cm of background relief and leaves the character flat. To reproduce the 8 cm
screenshots below, select the character layer, enable its model, and set its strength to 8 cm.
Select **完成**, then **3D 启动**.

The 1280x720 scene stays indefinitely: a gradient landscape and receding walkway,
a teal-clothed person with transparent padding, and a translucent lower text/button
panel. Clicking the small button at normalized stage coordinates roughly (0.84, 0.86)
toggles its amber/green marker only. There is no new page, transition, or BG/CHAR change.

## Expected native evidence

- `primary` + `base` are BG, `charCenter` is CHAR, `message0` is UI, in that painter order.
- `base` is exactly named, full-stage and opaque; there are no non-BG backdrop hints,
  reverse painter-order overlaps, role overrides, or transitions. Expect stable
  `bgDepthEligible:true`, `orderFallback:false`, `wrapperTransition:false`,
  `SEPARATED_BACKGROUND` bit set (`flags=2` on a complete stable snapshot).
- First successful poll should be dirty `7` (all layers). Static frames have no new
  dirty bits; clicking the marker should publish UI only (`4`). The CHAR buffer
  contains actual transparent and partially transparent pixels.
- Confirm each layer moves independently. Return to the library and reopen the game to verify the saved configuration.
