# 折光项目说明

先试压，再导出。
Android 7.0+ · 1.0.0 · Kotlin / Jetpack Compose

折光是一款在 Android 设备上运行的本地视频编码工具。你可以选择源片、调整输出参数，生成短片段预览，再批量导出成片。

[功能一览](#功能一览) · [从源码构建](#从源码构建) · [验证状态](#验证状态) · [项目文档](#项目文档)

最后核对：2026-12-05。

## 功能一览

| 环节 | 支持内容 |
|---|---|
| 导入 | 系统选片、分享导入、URI 授权及私有副本读取 |
| 参数编辑 | 简化与专业两种界面，共用同一份编码设置；支持保存和加载预设 |
| 软件编码 | H.264 / H.265，画质、码率、目标体积及两遍编码 |
| 硬件编码 | MediaCodec 编码器探测与参数配置 |
| 画面与色彩 | 分辨率、帧率、位深、色彩参数，PQ / HLG 保留及 HDR 到 SDR 映射 |
| 轨道与封装 | 音频、字幕轨道规则，MP4 / MKV 输出 |
| 试压与导出 | 指定片段预览、批量任务、结果检查与成片播放 |

默认导出目录为 `Movies/折光`，也可以通过系统目录选择器指定保存位置。

## 从源码构建

### 准备环境

| 项目 | 要求 |
|---|---|
| JDK | 17 |
| Android SDK | Platform 34、Build Tools 34.0.0 |
| Android NDK | 29.0.14206865 |
| 构建工具 | 仓库自带 Gradle Wrapper 8.5、AGP 8.2.0 |
| 设备系统 | Android 7.0（API 24）及以上 |

配置 `JAVA_HOME` 和 `ANDROID_HOME`。首次构建需联网下载依赖，并接受 Android SDK 许可。

```bash
git clone https://github.com/33clov/zg-7960cefd.git zheguang
cd zheguang
```

### Windows PowerShell

```powershell
.\gradlew.bat :app:testDebugUnitTest
.\gradlew.bat :app:assembleDebug
```

### macOS / Linux

```bash
./gradlew :app:testDebugUnitTest :app:assembleDebug
```

Release 使用 `:app:assembleRelease`，默认生成未签名包；发布签名由构建者单独配置。

主机实际编码样本测试使用 `ENCODING_FFMPEG` 指向本机 FFmpeg，FFprobe 需位于同一目录，并支持 libx264、libx265 和 zscale。未配置该变量时，这组样本测试会按条件跳过。

## 验证状态

| 检查 | 当前记录 |
|---|---|
| JVM 单元测试 | 18 个测试类、54 个用例通过 |
| 主机实际编码样本 | 包含在上述测试中的 3 个用例通过 |
| Release 构建 | R8 压缩、资源裁剪及静态检查通过 |
| 测试 APK | 编译通过 |
| 交付 APK 签名 | v1 / v2 / v3 签名及 ZIP 对齐校验通过 |
| 设备端验证 | 启动验证及仪器化测试尚未完成 |

详细环境、测试范围和设备验证情况见 [验证记录](validation.md)。

## 项目文档

- [文档索引](README.md)
- [源码范围与模块职责](source-scope.md)
- [来源快照与文件对应关系](source-snapshot.json)
- [依赖版本及许可说明](dependencies.md)
- [第三方许可索引](../third_party/README.md)
- [源码 SHA-256 清单](source-files.sha256)

工程仅包含 `:app` 模块。应用包名与命名空间为 `top.xvii.zheguang`，版本为 `1.0.0`（versionCode 1）。

## 开源许可

项目保留 [GPLv3 许可证](../LICENSE)。FFmpegKit 使用 `full-gpl` 变体，各依赖的版权和许可文本见 [第三方许可索引](../third_party/README.md)。
