<p align="center"><img src="app/src/main/res/mipmap-xxxhdpi/ic_spatial_launcher.png" width="112" alt="krkr XR 应用图标"></p>

# krkr XR

**面向 PICO Space Pro 的吉里吉里（KiriKiri）空间播放器。** 在头显里打开本地游戏，既可以用 2D 窗口游玩，也可以开启 3D 分层，侧身看看立绘与背景之间的视差。

> 首次运行一部作品时，建议先用 **2D 标准启动** 确认能正常进入游戏。**3D 分层** 仍在实验中，效果取决于作品的绘制方式。

## 使用说明

### 安装与准备

- **设备**　支持 PICO Spatial 的头显。当前构建面向 ARM64，最低要求 Android API 35。
- **安装**　已有 APK 时，在头显的文件管理器里打开安装包，按提示完成安装。如果下载的是源码包，请先按[构建步骤](#构建)编译播放器内核和 APK。
- **游戏**　安装包内置 [KRKR XR DEMO](#内置示例来源)。其他作品请自行准备有权运行的吉里吉里游戏，本项目不附带商业游戏。

### 体验内置示例

1. 打开 **krkr XR**，在游戏库点 **体验示例**。无需下载游戏或授予公共存储访问权限。
2. 选择 **2D 标准启动**，或勾选 **3D 分层（实验性）** 后点 **3D 启动**。
3. 点 **开始游戏**，点击画面推进对白。可先听饲养员介绍吉里吉里，或直接选 **试试 3D 视差**。对照左侧小屋和右侧小熊猫，在 3D 分层模式下左右探头，或用指针移动体验。
4. 在对白框点 **存档** 或 **读档**，有三个独立槽位。选 **给它一个击掌！** 可以看到剧情 CG。
5. 下次点游戏库中的 **KRKR XR DEMO** 即可启动。移除记录后，点 **体验示例** 可恢复。

首次打开会在应用私有目录写入约 4.91 MB 的封包，更新或修复时保留同目录下的存档。也可以单独下载 [data.xp3](app/src/main/assets/demos/krkr-xr/data.xp3)，放进单独的可写文件夹，按下方步骤添加。

### 添加游戏

1. 把**整个游戏文件夹**复制到头显，保留原有的文件和子目录。例如，把一部作品放在 `/sdcard/Galgame/示例游戏/`，打开这一层就能看到 `data.xp3`、其他 `.xp3` 封包或 `startup.tjs`。
2. 打开 **krkr XR**。如果书库里已经有这部作品，直接点游戏封面。否则点 **＋ 添加游戏** → **扫描常用目录**。
3. 扫描没有找到时，手动打开作品文件夹，点 **添加此文件夹**。上例应选 `示例游戏`，不要选它的上级目录 `Galgame`。

公共目录无法读取时，可以点 **授权访问**，或用 **系统选择器** 单独选择游戏文件夹。若系统只允许通过选择器读取，应用会将整部游戏复制到私有目录，请预留足够空间。

### 启动与操作

点游戏封面打开启动窗口，选择一种模式。

| 操作 | 2D 标准模式 | 3D 分层模式（实验性） |
| --- | --- | --- |
| 启动 | 直接点 **2D 标准启动**。如果出现 **选择启动封包**，选游戏主封包 | 勾选 **3D 分层（实验性）**，点 **3D 启动** |
| 游玩 | 点画面推进对白或选择选项。展开齿轮菜单可发送 **Enter** 和 **Esc** | 点画面推进对白。展开齿轮菜单可用 **快进**、**游戏菜单** 和 **回看** |
| 退出 | 齿轮 → **返回书库** → **确认返回书库** | 齿轮 → **游戏库** |

**试试 3D**　启动前点 **配置图层** → **自然** → **完成**。进入有立绘的场景后，稍微左右移动头部，观察人物和背景的相对位置。游玩中也可以点齿轮 → **图层** 调整景深。

**切换模式前先在游戏内存档**，再返回书库重新启动。播放器一次只运行一个游戏会话。书库里的 **继续游玩** 会重新打开游戏，进度由游戏自己的存读档系统管理。

## 功能与兼容性

- **本地书库**　自动发现常用目录里的游戏，记录最近游玩和封面。移动游戏后若出现 **目录需修复**，点 **管理** → **重新选择目录**。
- **空间显示**　把背景、立绘和界面分开显示。可只用图层视差，也可在设备上为背景或人物估算深度。若游戏已把画面合成一层，播放器会保留平面显示。
- **已知限制**　部分作品依赖专用插件、特殊启动脚本或视频格式。遇到立绘、菜单或过场显示异常时，建议先用同一作品的 2D 模式对照。

[项目架构](#项目架构) · [构建](#构建) · [开发测试](#开发测试) · [源码导航](#源码导航) · [修改与引用的开源项目](#修改与引用的开源项目) · [第三方声明](THIRD_PARTY_NOTICES.md) · [许可证](#许可证)

## 项目架构

krkr XR 使用一个 Android 应用模块 `:app`。主进程运行 Kotlin 与 Compose 编写的书库和 PICO 空间舞台。两种模式基于同一版 krkrsdl3，分别编译出 2D 和 3D 播放库。

```mermaid
flowchart TD
    A["主进程 · HomeStage 与游戏库"] --> B["内置示例、本地目录或 XP3 封包"]
    B -->|2D| C["独立进程 :classic · ClassicPlayerActivity"]
    C --> D["SDL3 + krkrsdl3_classic"]
    D --> E["PICO 平面窗口显示完整游戏画面"]
    B -->|3D| F["主进程 · KrkrNativeBridge 经 JNI 调用 krkrsdl3_vr"]
    F --> G["LiveFramePipeline 读取背景、人物和界面"]
    G -->|背景和人物| H["设备端深度估计与缓存"]
    H -->|深度网格| I["HomeStage 在 PICO 空间场景中合成"]
    G -->|界面或平面回退| I
```

- **入口与存档保护**　[SpatialApplication](app/src/main/java/com/galgame/portalvr/platform/SpatialApplication.kt) 按进程选择窗口。[书库](app/src/main/java/com/galgame/portalvr/content/GameLibraryScreen.kt)负责导入、选择游戏与启动模式。两种模式共用[跨进程文件锁](app/src/main/java/com/galgame/portalvr/krkr/PlayerSessionLock.kt)，同一时间只允许一个游戏会话运行，避免同时写入存档。
- **2D 播放**　[ClassicPlayerActivity](app/src/main/java/com/galgame/portalvr/platform/ClassicPlayerActivity.kt) 继承 SDLActivity。引擎直接输出完整画面，宿主负责窗口、按键和退出，不需要深度模型。
- **3D 播放**　[JNI 桥](app/src/main/java/com/galgame/portalvr/krkr/KrkrNativeBridge.kt)读取引擎图层并回传点击、悬停等输入。[帧管线](app/src/main/java/com/galgame/portalvr/content/LiveFramePipeline.kt)控制换场和画面更新。[深度估计器](app/src/main/java/com/galgame/portalvr/depth/OnDeviceDepthEstimator.kt)按需推理并复用内存和磁盘缓存。[空间舞台](app/src/main/java/com/galgame/portalvr/content/HomeStage.kt)将纹理贴到网格上，保留平面对白和界面。分层不可靠时可回退到平面合成。

## 构建

当前脚本面向 Windows、PowerShell 和 Android arm64-v8a。需要 Git、可从命令行使用的 tar、JDK 21、Android SDK 35、NDK 28.0.13004108 和 CMake 3.31.1。项目使用 Gradle Wrapper、Android Gradle Plugin 8.13.2 和 PICO Spatial BOM 6.3.4。

将 `JAVA_HOME` 和 `ANDROID_HOME` 指向本机工具链。首次构建需要联网获取锁定版本的上游源码和依赖。先构建两个内核，再运行 Gradle。以下命令在仓库根目录执行。

```powershell
.\kernels\build-android-vr.ps1 -SdkRoot $env:ANDROID_HOME
.\kernels\build-android-classic.ps1 -SdkRoot $env:ANDROID_HOME
.\gradlew.bat :app:assembleDebug
```

确认 `app/src/main/jniLibs/arm64-v8a/` 下生成 `libSDL3.so`、`libkrkrsdl3_classic.so` 和 `libkrkrsdl3_vr.so`。Gradle 只负责打包这些库。跳过内核构建会使播放器无法正常启动。

Debug APK 位于 `app/build/outputs/apk/debug/`。使用 `.\gradlew.bat :app:assembleRelease` 可构建未签名 Release APK。个人签名配置和密钥应保存在仓库外。

在已配置 ADB 的电脑上，连接开启 USB 调试的头显并确认授权后，可以从仓库根目录安装刚刚构建的 Debug APK。

```powershell
adb install -r .\app\build\outputs\apk\debug\app-debug.apk
```

## 开发测试

没有游戏时，可用[合成分层场景](kernels/tests/SpatialDepthProbe/README.md)验证图层与交互。下列命令分别执行本地单元测试和编译设备测试包。

```powershell
.\gradlew.bat :app:testDebugUnitTest
.\gradlew.bat :app:assembleDebugAndroidTest
```

原生诊断仅供测试。`build-android-vr.ps1 -BuildSmoke` 会生成可查询详细图层信息的测试内核。发布前需要重新运行普通的 VR 构建命令。不要将包含游戏画面、目录、设备标识或个人信息的截图、日志和存档附在公开问题中。

## 源码导航

| 目录 | 用途 |
| --- | --- |
| `app/src/main/java/com/galgame/portalvr/content/` | 空间舞台、编辑器、书库界面、图层合成和输入 |
| `app/src/main/java/com/galgame/portalvr/krkr/` | JNI 桥、书库记录与播放会话 |
| `app/src/main/java/com/galgame/portalvr/depth/` | 离线深度推理和缓存 |
| `app/src/main/java/com/galgame/portalvr/platform/` | Android 入口和 2D 播放器 |
| [`demo/`](demo/README.md) 与 [`data.xp3`](app/src/main/assets/demos/krkr-xr/data.xp3) | KRKR XR DEMO 的剧本、打包工具和内置封包 |
| `app/src/test/` 与 `app/src/androidTest/` | 本地测试与设备回归测试 |
| `kernels/patches/` 与 `kernels/tests/` | 固定版本的原生补丁和合成测试素材 |

更多实现细节见[播放管线与缓存](docs/architecture.md)、[3D 内核](kernels/README.md) 和 [2D 内核](kernels/CLASSIC.md)。依赖、字体、模型和素材说明见[第三方声明](THIRD_PARTY_NOTICES.md)。

## 修改与引用的开源项目

感谢 KiriKiri、krkrsdl3、SDL 和以下项目的维护者与贡献者。两种播放模式都基于 krkrsdl3。原生修改以补丁保存，Android 端适配代码直接保存在应用模块中。

### 内置示例来源

**KRKR XR DEMO** 是本项目制作的中文示例，使用 [TJS2 剧本](demo/startup.tjs) 和 [XP3 打包工具](demo/build.py)。主界面、竹林、饲养员、小熊猫和击掌 CG 的插画由 OpenAI 图像生成工具为本示例生成。脚本直接调用吉里吉里引擎，不依赖其他游戏的 XP3。操作、素材说明及重建方法见 [Demo 文档](demo/README.md)。

### 在上游代码基础上的修改

| 上游项目与基线 | 本项目的改动 | 对应源码与声明 |
| --- | --- | --- |
| [krkrsdl3](https://github.com/krkrsdl3/krkrsdl3/tree/78ed4992f43543bf19272117db7889d0bd2dc307) · `78ed4992` | 2D 模式适配 Android 窗口、输入和退出流程。3D 模式增加分层输出、图层变换、点击坐标映射、视频叠加与会话重启。两种模式共用存档、音频和字体修复。 | [原生补丁](kernels/patches/) · [上游声明](app/src/main/assets/licenses/krkrsdl3/krkrsdl3.txt) |
| [krkrsdl3_build](https://github.com/krkrsdl3/krkrsdl3_build/tree/23be2f0b20810824744dbf3ec8f2f1859b52e33f) · `23be2f0b` | 调整 CMake 目标、Android ARM64 编译配置和 vcpkg 依赖清单，分别构建 Classic 与 VR 共享库。 | [Classic 构建](kernels/patches/build-system-classic.patch) · [VR 构建](kernels/patches/build-system.patch) · [共用构建](kernels/patches/build-system-common-save-opus.patch) · [上游声明](app/src/main/assets/licenses/krkrsdl3/krkrsdl3_build.txt) |
| [SDL 3.4.22](https://github.com/libsdl-org/SDL/tree/release-3.4.22) | 修改 Android Java 宿主，让 `SDLActivity` 接入 `ComponentActivity` 和 PICO 空间窗口。保留 SDL 游戏画面与输入，并减少设备和会话日志。 | [本地 Java 源码](app/src/main/java/org/libsdl/app/) · [SDL 声明](app/src/main/assets/licenses/krkrsdl3/sdl3.txt) |

[KRKRCall.java](app/src/main/java/org/tvp/krkrsdl3/KRKRCall.java) 基于 [krkrsdl3 的 Android 桥接代码](https://github.com/krkrsdl3/krkrsdl3/blob/78ed4992f43543bf19272117db7889d0bd2dc307/environ/android/KRKRCall.java) 修改，处理弹出菜单锚点、输入框关闭和 Activity 销毁时的回调。

查阅引擎改动时，可分别查看 [Classic 播放](kernels/patches/engine-classic.patch)、[VR 分层](kernels/patches/engine-vr.patch)、[VR 会话重启](kernels/patches/engine-vr-restart.patch)、[存档与音频](kernels/patches/engine-common-save-opus.patch) 和 [字体渲染](kernels/patches/engine-font.patch)。[VR 构建脚本](kernels/build-android-vr.ps1) 和 [Classic 构建脚本](kernels/build-android-classic.ps1) 记录了各自的补丁应用顺序。

### 引用的项目、模型与工具

- **离线深度估计**使用 [Depth Anything V2 Small](https://huggingface.co/depth-anything/Depth-Anything-V2-Small) 的 [ONNX Community 量化版本](https://huggingface.co/onnx-community/depth-anything-v2-small/tree/4472b7362082ad9968fee890ca0f1e5aca36b93d/onnx)，由 [ONNX Runtime Android 1.20.0](https://github.com/microsoft/onnxruntime/tree/v1.20.0) 在设备上推理。权重来源、输入输出和校验值见[模型说明](app/src/main/assets/models/MODEL_INFO.md)。
- **音频**使用 [Ogg](https://github.com/xiph/ogg)、[Vorbis](https://github.com/xiph/vorbis)、[Opus](https://github.com/xiph/opus) 和 [opusfile](https://github.com/xiph/opusfile)。音频兼容性补丁修改的是引擎的解码接入代码。
- **图像与绘制**使用 [libpng](https://github.com/pnggroup/libpng)、[libspng](https://github.com/randy408/libspng)、[libjpeg-turbo](https://libjpeg-turbo.org/)、[libwebp](https://github.com/webmproject/libwebp)、[libbpg 0.9.8 解码器](https://bellard.org/bpg/)、[PlutoVG](https://github.com/sammycage/plutovg) 和 [GLM](https://github.com/g-truc/glm)。
- **字体与文本**使用 [FreeType](https://freetype.org/)、[SDL_ttf](https://github.com/libsdl-org/SDL_ttf)、[Oniguruma](https://github.com/kkos/oniguruma) 和 [Droid Sans Fallback](app/src/main/assets/licenses/krkrsdl3/DroidSansFallback.txt)。压缩相关依赖包括 [zlib](https://www.zlib.net/)、[bzip2](https://sourceware.org/bzip2/) 和 [Brotli](https://github.com/google/brotli)。
- **构建与测试**使用 [vcpkg](https://github.com/microsoft/vcpkg/tree/0e54c56a29db185d784a3afeb864b8ca822c1866) 固定原生依赖基线，Android 端使用 [Gradle](https://github.com/gradle/gradle)、[Kotlin](https://github.com/JetBrains/kotlin)、[AndroidX](https://android.googlesource.com/platform/frameworks/support/) 和 [JUnit 4](https://github.com/junit-team/junit4)。具体版本见[版本目录](gradle/libs.versions.toml)和[应用依赖](app/build.gradle.kts)。

PICO Spatial SDK 的版本和接入方式见[应用构建配置](app/build.gradle.kts)。各组件的许可和署名请查阅[第三方声明](THIRD_PARTY_NOTICES.md)及[随应用保留的原始许可文件](app/src/main/assets/licenses/krkrsdl3/)。

## 许可证

krkr XR 的原创代码与文档使用 [MIT 许可证](LICENSE)。使用、修改和再分发时请保留版权及许可声明。

引擎及构建补丁、KRKRCall 和 SDL 的适配代码沿用相应上游许可。模型、字体、图标、图片及其他第三方内容的适用范围见[第三方声明](THIRD_PARTY_NOTICES.md)。分发修改过的引擎时，请留意 [krkrsdl3 的补充条款](app/src/main/assets/licenses/krkrsdl3/krkrsdl3.txt)。
