# 依赖与开源许可

最后核对：2026-12-04。

原项目 LICENSE 已原样保留，为 GNU GPL v3 正文。源码压缩包包含工程源码、Gradle Wrapper 和必要测试素材；Android SDK、JDK、Gradle 发行版、AAR/JAR 运行依赖由构建环境提供或从配置的仓库下载。

## 保持的构建版本

| 项目 | 版本 |
|---|---|
| Gradle Wrapper / AGP | 8.5 / 8.2.0 |
| Kotlin / serialization 插件 | 1.9.24 |
| Compose compiler / BOM / Material3 | 1.5.14 / 2023.10.01 / 1.3.1 |
| Android min / target / compile | 24 / 34 / 34 |
| NDK / Java 编译目标 | 29.0.14206865 / 1.8 |
| core-ktx / lifecycle / activity-compose（声明版本） | 1.12.0 / 2.6.2 / 1.8.1 |
| FFmpegKit full-gpl | dev.ffmpegkit-maintained:ffmpeg-kit-full-gpl:6.0.4 |
| Smart Exception | com.arthenica:smart-exception-java:0.2.1 |
| Coroutines / JSON serialization | 1.7.3 / 1.6.3 |
| Media3 ExoPlayer / UI | 1.2.1 |
| JUnit / Coroutines Test / Mockito | 4.13.2 / 1.7.3 / 5.14.2 |
| AndroidX Test ext / Espresso | 1.1.5 / 3.5.1 |

精确声明以根和 app 构建文件为准；BOM 与传递依赖解析结果及 AAR/JAR SHA-256 见 [实际依赖清单](resolved-dependencies.json)。未升级已有依赖版本。

## 许可及来源

| 组件 | 许可与来源 |
|---|---|
| FFmpegKit full-gpl 6.0.4 及其原生组件 | Maven 元数据声明 GPL v3/LGPL v3；使用 full-gpl 变体。该 AAR 自带组件许可已逐项保存在 [ffmpegkit](../third_party/ffmpegkit/)。[维护仓库](https://github.com/ffmpegkit-maintained/ffmpeg) |
| Smart Exception 0.2.1（含 common 传递依赖） | BSD 3-Clause；[固定版本许可](https://github.com/tanersener/smart-exception/blob/v0.2.1/LICENSE)，已保存原文 |
| AndroidX / Compose / Material3 / Media3 | Apache 2.0；Google Maven 发布元数据及 [AndroidX 源码许可](https://android.googlesource.com/platform/frameworks/support/+/androidx-main/LICENSE.txt) |
| Kotlin / Coroutines / Serialization | Apache 2.0；[Kotlin](https://github.com/JetBrains/kotlin/blob/v1.9.24/license/LICENSE.txt)、[Coroutines](https://github.com/Kotlin/kotlinx.coroutines/blob/1.7.3/LICENSE.txt)、[Serialization](https://github.com/Kotlin/kotlinx.serialization/blob/v1.6.3/LICENSE.txt) |
| Gradle Wrapper | Apache 2.0，保留 Wrapper 文件，附 Gradle 8.5 发行版 LICENSE 与 NOTICE |
| JUnit 4.13.2 | EPL 1.0，附其 JAR 自带 LICENSE-junit.txt |
| Mockito 5.14.2 | MIT，附其 JAR 自带 LICENSE |
| Hamcrest 1.3（JUnit 传递依赖） | BSD，附其 JAR 自带 LICENSE.txt |

[许可索引](../third_party/README.md) 列出所附许可文件。FFmpegKit 的制品 SHA-256 为 `7453e9c43749cd44689d6da49dbb24b5061f74d1c8fe0858e3866a7c5daa4d2c`。原生组件的版权和许可文本沿用该制品，未将这些依赖改为项目自有代码。
