# 第三方组件与素材

[README 中的上游项目与修改说明](README.md#修改与引用的开源项目)列出了上游版本、对应补丁及 Android 适配代码。各组件的许可范围以对应的原始声明为准。

| 组件 | 版本或来源 | 仓库内说明 |
| --- | --- | --- |
| krkrsdl3_build 与 krkrsdl3 | 构建仓库 `23be2f0b`，引擎 `78ed4992` | [原生构建来源](app/src/main/assets/licenses/krkrsdl3/NOTICE.txt)、[构建补丁](kernels/patches/) |
| SDL3 | 3.4.22 | [原始声明](app/src/main/assets/licenses/krkrsdl3/sdl3.txt)。Android Java 层针对空间窗口接入和诊断输出做了修改 |
| 原生编解码、字体与图像依赖 | vcpkg 基线 `0e54c56a`，含 BPG 解码器 | [原始声明目录](app/src/main/assets/licenses/krkrsdl3/) 和 [重建步骤](kernels/CLASSIC.md) |
| Droid Sans Fallback | 来自固定版本的构建仓库 | [字体来源](app/src/main/assets/licenses/krkrsdl3/DroidSansFallback.txt)、[Apache 2.0](app/src/main/assets/licenses/krkrsdl3/Apache-2.0.txt) |
| Depth Anything V2 Small | ONNX 量化模型 | [来源、校验值及模型许可说明](app/src/main/assets/models/MODEL_INFO.md) |
| PICO Spatial、AndroidX 与 ONNX Runtime | Gradle 管理 | [依赖版本](gradle/libs.versions.toml)、[应用依赖](app/build.gradle.kts) |
| Gradle Wrapper | 加载 Gradle 8.13 | [发行配置](gradle/wrapper/gradle-wrapper.properties) |

`app/src/main/assets/galgame/` 下的演示图和 `app/src/main/res/` 下的图标随项目保留。原生组件和模型的许可声明不覆盖这些图片。测试用视频说明见[合成视频](app/src/androidTest/assets/krkr_movie/README.md)。

## 许可范围

根目录的 [MIT 许可证](LICENSE) 适用于 krkr XR 的原创代码和文档。下列内容保留各自的授权条件。

- [引擎补丁](kernels/patches/)中的 `engine-*.patch` 和 [KRKRCall.java](app/src/main/java/org/tvp/krkrsdl3/KRKRCall.java) 沿用 [krkrsdl3 许可](app/src/main/assets/licenses/krkrsdl3/krkrsdl3.txt)。`build-system*.patch` 沿用 [krkrsdl3_build 许可](app/src/main/assets/licenses/krkrsdl3/krkrsdl3_build.txt)。两份许可均含补充条款。分发原本并非基于 KRKRSDL3 开发的商业游戏移植版二进制文件时，若修改了 KRKRSDL3 本身，须按相同条款公开这些修改的完整对应源码。具体范围以原文为准。
- [SDL Android 源码及本项目对它的修改](app/src/main/java/org/libsdl/app/)遵循 [SDL 的 zlib 许可](app/src/main/assets/licenses/krkrsdl3/sdl3.txt)。修改过的文件已在开头标明。
- Gradle Wrapper、Droid Sans Fallback 和随附的 Depth Anything V2 Small 量化模型适用 [Apache License 2.0](app/src/main/assets/licenses/krkrsdl3/Apache-2.0.txt)。版本与来源见上表。
- 分发包含 libbpg 解码器的二进制文件时，还需核对 [LGPL 2.1](app/src/main/assets/licenses/krkrsdl3/LGPL-2.1.txt) 对源码及重新链接的要求。详见 [libbpg 说明](app/src/main/assets/licenses/krkrsdl3/libbpg-README.txt)。
- 图标和演示图片（包括 [KRKR XR DEMO](demo/README.md) 的 AI 生成插画及界面图片）不在根目录 MIT 授权范围内。复用这些素材前请确认相应授权。
