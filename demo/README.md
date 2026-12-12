# KRKR XR DEMO

这是一个 1600 × 900 的中文吉里吉里示例。把 [data.xp3](../app/src/main/assets/demos/krkr-xr/data.xp3) 放入单独的可写文件夹，在播放器里选择这个文件夹即可。使用 krkr XR 时也可以直接点 **体验示例**。

## 体验

1. 点 **开始游戏**，再点画面进入分支。选择 **吉里吉里是什么？** 了解剧本与封包，或直接选择 **试试 3D 视差**。
2. 在视差讲解中，观察左侧小屋和右侧小熊猫。3D 分层模式下可以左右探头。也可以移动指针，或用左右方向键对照两张立绘的位移。**游戏设置** 可单独关闭指针演示，调整对白字号。
3. 选择 **给它一个击掌！** 看 CG。标题页右上角的 **原画** 可以查看六幅图。
4. 对白框提供 **存档**、**读档**、**设置**、**隐藏** 和 **标题**。三个存档文件位于游戏目录的 `savedata/krkr-xr-1.ksd` 到 `krkr-xr-3.ksd`，只保存当前剧情位置与时间。读档不会执行存档中的代码。隐藏后点击画面即可恢复。

键盘可用 Enter 或空格推进对白，Esc 返回，H 隐藏或显示文字，S 存档，L 读档。指针演示只在讲解段落开启。实际空间视差由 krkr XR 控制。

## 源码与资源

- [startup.tjs](startup.tjs) 是完整入口。脚本直接使用 TJS2 的 Window、Layer 和存储接口，不依赖 KAG、外置插件、网络或额外字体。
- 远景使用 `base`，饲养员和小熊猫分别使用 `charKeeper` 与 `charPanda`。播放器按主景、角色与 UI 三类合成，默认两张立绘共享角色平面。独立图层可在播放器中调整。对白、选项和菜单使用 `message` 前缀。CG 是一幅完整插画。
- 六张原画通过 OpenAI 图像生成工具为本示例制作。界面由本项目的预览稿导出，中文对白由内核绘制。项目的 MIT 许可证适用于脚本和构建工具，图片不在该许可范围内。
- 封包中保留可读脚本、19 个游戏图像文件和 `license.txt`。仓库只保留一套打包后的图像资源，可无损导出游戏实际使用的 PNG、JPEG 文件。

## 重建

在仓库根目录用 Python 3.9 或更高版本运行以下命令。只需要标准库。

```powershell
python demo/build.py --verify
python demo/build.py
```

第一条命令校验 XP3 索引、分段、各文件 Adler-32，检查按当前源码重新打包后能否逐字节重现已提交的 XP3。第二条命令从原有 XP3 读取图像，用当前脚本和项目许可证重建 `demo/out/data.xp3`。修改对白后只需执行第二条。

如需改图，可将图像导出到一个新目录，编辑后从该目录重建。

```powershell
python demo/build.py --extract demo/out/art
python demo/build.py --art demo/out/art --output demo/out/data.xp3
```

更新内置版本时，先验证新包，再用它更新应用资源中的 `data.xp3`，将构建命令输出的 SHA-256 填入 [BundledDemo.kt](../app/src/main/java/com/galgame/portalvr/krkr/BundledDemo.kt)。再次运行 `python demo/build.py --verify` 和 `.\gradlew.bat :app:testDebugUnitTest`。应用会在打开示例时检查并更新封包，保留现有存档。

[设备回归测试](../app/src/androidTest/java/com/galgame/portalvr/BundledDemoIntegrationTest.kt) 在隔离目录验证游戏库恢复、布局分层、选项、存档、重启读档和击掌 CG。它需要已编译的 ARM64 播放器内核。
