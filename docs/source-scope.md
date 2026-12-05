# 源码范围

最后核对：2026-12-04。

基准为 `feature/encoding-integration` 的 `ea644d05657f2350bda1fbabdd972aba3036ccb5`。从当时磁盘文件提取，已纳入来源快照中记录的修改和未跟踪文件。原仓库与集成工作树保持只读。

## 保留范围

| 范围 | 职责 |
|---|---|
| `app/src/main/java/top/xvii/zheguang/ui/MainActivity.kt` | 启动入口与系统分享 |
| `app/src/main/java/top/xvii/zheguang/ui/encoding/` | 编码工作室、参数控件、选片、试压、批量任务、结果与播放 |
| `app/src/main/java/top/xvii/zheguang/encoding/` | 参数、预设、能力探测、解析、颜色/HDR、编码、导出与发布 |
| `app/src/main/java/top/xvii/zheguang/encoding/hardware/` | MediaCodec、编解码器目录与 Surface 管线 |
| `app/src/main/java/top/xvii/zheguang/ffmpeg/` | 当前后端使用的 FFmpegKit/FFprobe 执行、参数、互斥门与日志清理 |
| `app/src/main/java/top/xvii/zheguang/file/` | 当前导入链使用的 URI 与直接读取能力检查 |
| `app/src/main/java/top/xvii/zheguang/logging/FileLogger.kt` | 启动入口实际初始化的日志实现 |
| `app/src/main/java/top/xvii/zheguang/FFmpegLogger.kt` | 当前导入、编码与导出使用的日志门面 |
| `app/src/main/java/top/xvii/zheguang/ui/theme/` | 当前主题与字体 |
| `app/src/main/res/`、`app/src/main/AndroidManifest.xml` | 启动图标、主题、应用名、备份规则与单一启动 Activity |
| `app/src/test/`、`app/src/androidTest/` | 编码流程、URI、执行门、UI 与相关素材测试 |
| `gradle/wrapper/`、`gradlew`、`gradlew.bat` | 原版 Gradle Wrapper |

当前保留 Kotlin 生产文件 49 个、JVM 测试文件 18 个、仪器化 Kotlin 文件 10 个。数量由提取后的文件枚举生成。

## 提取调整

- 工程只包含 `:app`，根工程名为 `video-encoding-studio`。
- 根 Gradle 仅保留 app、Kotlin 与 serialization 插件，移除历史模块和其 KSP、detekt、跨模块 Kover 配置。
- app Gradle 保留现有依赖版本、NDK、打包行为和测试配置，移除本机 Release 签名读取及旧 Lint 基线引用；Release 使用接收方签名。
- 保留原 Manifest 的启动/分享入口及应用资源引用；只保留启动主题引用的 XML 颜色。
- URI 工具保留当前源片读取与显示名查询，裁去未调用的旧输出路径、大小查询及目录解析方法。
- 排除未被当前调用链使用的格式工具、轮转策略、旧主题颜色、对应旧测试与示例测试；排除未被图标 XML 或测试引用的前景位图重复资源。
- 编码后端、参数模型、界面交互与相关最新测试均沿用集成实现。

## 排除范围

不包含 legacy、classifier-core、视频库/分类器/VLM/Shizuku/旧命令界面、旧项目历史文档/脚本/测试资源；不包含 Git 历史、IDE 与代理目录、构建目录、Gradle 缓存、本机 SDK 配置、签名配置/密钥、日志、设备输出或 APK。FFmpegKit 是当前编码后端的运行依赖，已在构建配置中保留。

具体排除文件见 [来源快照](source-snapshot.json)。所有交付文件的实际路径与 SHA-256 见 [文件清单](source-files.sha256)。

## 新项目正式版标识

新项目名称为“折光”，applicationId 为 `top.xvii.zheguang`，版本为 `1.0.0`（versionCode 1）。namespace 与 Kotlin 包路径同步迁移为 `top.xvii.zheguang`，界面和编码实现沿用最新集成工作树。该安装包可与旧产品并存。
