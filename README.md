# 折光 1.0.0

最后核对：2026-12-04。

折光是一款本地 Android 视频处理应用，提供简化/专业参数页、选片与分享导入、预设、H.264/H.265 软件编码、MediaCodec 硬件编码、HDR 保留与 SDR 映射、片段试压、批量导出和成片播放。默认保存目录为 Movies/折光。

## 项目与源码

应用名称：折光；版本：1.0.0（versionCode 1）；applicationId 与 namespace：`top.xvii.zheguang`；工程名：`zheguang`。

实现取自 `feature/encoding-integration`，基准提交 `ea644d05657f2350bda1fbabdd972aba3036ccb5`，包含提取时的未提交修改和未跟踪文件。本工程仅包含当前应用的 `:app` 模块。详见 [源码范围](docs/source-scope.md) 和 [来源快照](docs/source-snapshot.json)。

## 构建

环境：JDK 17、Android SDK Platform 34、Build Tools 34.0.0、NDK 29.0.14206865。Gradle Wrapper 8.5，AGP 8.2.0。配置 JAVA_HOME 与 ANDROID_HOME，首次构建需联网下载依赖并接受 SDK 许可。

Windows PowerShell：

```powershell
.\gradlew.bat :app:testDebugUnitTest
.\gradlew.bat :app:assembleRelease
```

macOS/Linux：

```bash
bash ./gradlew :app:testDebugUnitTest :app:assembleRelease
```

主机编码样本测试需要将 ENCODING_FFMPEG 指向本机 FFmpeg，FFprobe 放在同一目录；需支持 libx264、libx265 与 zscale。未设置时这组测试按条件跳过。

Release 默认生成未签名包，由构建者使用自己的发布私钥签名。本次交付的正式 APK 已单独签名，源码包不含私钥、口令或本机 SDK 配置。

## 验证与许可

[验证记录](docs/validation.md) · [依赖说明](docs/dependencies.md) · [许可索引](third_party/README.md) · [LICENSE](LICENSE)
