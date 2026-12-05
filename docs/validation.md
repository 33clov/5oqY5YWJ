# 折光验证记录

最后核对：2026-12-04。

## 名称与项目边界

应用名与首页标题统一读取 app_name=折光，工程名为 zheguang，applicationId 与 namespace 为 top.xvii.zheguang，版本为 1.0.0（versionCode 1）。主题、日志标记、默认导出目录 Movies/折光、源码包名与交付文件名已同步修改。

只包含 :app。生产 Kotlin 文件 49 个、JVM 测试文件 18 个、仪器化 Kotlin 文件 10 个，数量由最终文件枚举得到。旧产品界面、分类模块、VLM、Shizuku、Room、历史资料与脚本均已排除。依赖声明版本与提取来源保持一致。

原始集成工作树的文件哈希与 Git 状态核对通过，包括未提交及未跟踪文件。每个来源文件与交付路径、哈希的对应关系见 [来源快照](source-snapshot.json)。

## JVM 单元测试

通过。18 个测试类、54 个用例，失败 0、错误 0、跳过 0；包含 3 个主机 NativeSoftwareSampleTest 实际编码用例。已设置 ENCODING_FFMPEG，使用本机 FFmpeg/FFprobe 验证 x264/x265、两遍编码、帧时间戳及 PQ/HLG 保留和 SDR 映射。

## Release 构建

通过。:app:assembleRelease 完成，R8 压缩、资源裁剪和 Release 静态检查均通过。安装包为 折光-1.0.0-release.apk，大小 42120552 字节，SHA-256 为 `b05090151adbbfe6ec75df5c9b09110fc7b8b33b40cf3deb472d8257fcde6abb`。最终 APK 清单确认应用名称为“折光”，包名为 top.xvii.zheguang，版本为 1.0.0，debuggable=false，启动 Activity 为 top.xvii.zheguang.ui.MainActivity。

## 仪器化测试 APK 编译

通过。:app:assembleDebugAndroidTest 完成。此结果为编译验证。

## 设备启动验证

未完成。第一次临时只读模拟器的数据分区空间不足，无法安装 APK；随后使用独立临时 AVD 和工厂基础数据镜像重试，该临时环境未能完成 Android 系统启动。未在此环境中验证应用启动，也未运行设备端仪器化测试。临时模拟器已停止，现有设备及原 AVD 数据保持不变。

## 签名与包装检查

通过。使用折光专用 RSA 4096 发布证书签名，APK v1/v2/v3 签名验证和 ZIP 对齐检查均通过。证书 SHA-256 指纹为 `49efdd40faf9fa159bb6e4072515848856d9d1e515f1d9e69ddaf7bca8afc9bf`。私钥与口令存于本机独立受限目录，源码和交付包均不包含这些私密文件。

源码 ZIP 已逐文件比对和 CRC 检查。Git/IDE/代理目录、构建缓存、SDK 本机配置、签名密钥、日志、设备产物均未进入源码 ZIP。APK 仅放在源码目录之外的交付目录。文件哈希见 [清单](source-files.sha256)，清单不递归计算自身哈希。

## 验证命令与环境

JDK 17.0.5，Gradle 8.5，AGP 8.2.0，SDK Platform/Build Tools 34，NDK 29.0.14206865。使用已缓存依赖离线执行：

```powershell
.\gradlew.bat --offline --console=plain :app:testDebugUnitTest :app:assembleRelease :app:assembleDebugAndroidTest
```

最终构建退出码 0，BUILD SUCCESSFUL（3m 25s）。保留来源已有的 nullable 平台类型、LocalLifecycleOwner 弃用和一个测试赋值未使用提示；它们未阻止本轮构建与测试。
