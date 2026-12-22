# OSGi 替代资格实验

本夹具验证通用模块加载、DS 组件实例管理和冻结运行隔离能否交给现成 OSGi 实现。
它是独立 Gradle 工程，不引入产品依赖，不修改现有 Operation API，也不构成架构迁移批准。

## 判据与观察

2026-12-22，Gradle 9.9.4，测试 JVM 为 JDK 21；Android 为只读 AVD `GhostLock_6_6_16K`，Android 15 / API 35 / arm64 / 16 KiB 页面。

| 候选 | JVM | Android |
| --- | --- | --- |
| Apache Felix framework 8.1.0 + SCR 2.3.0 | 18 项观察完成 | shell ART 中 framework 启动，外部 DEX 合同 `loadClass` 失败；平台 DexClassLoader 对同一归档成功 |
| Knopflerfish 6.1.5 发行版 / framework 8.0.11 + 自带 SCR 6.0.7 | 多版本和域实例通过；两个不同 `text.target` 都返回 v1 | shell ART 复现相同绑定问题；外部 DEX 加载有效 |
| Knopflerfish framework 8.0.11 + Felix SCR 2.1.30 + promise 1.0.0 | 18 项观察完成 | 独立 APK：targetSdk 35、应用 UID 10208，18 项观察完成，instrumentation result=complete / code=-1 |

18 项不是 18 个产品验收 PASS。`DEFAULT_DS_SELECTS_RANK_INSTEAD_OF_REPORTING_AMBIGUITY`、`DS_DOES_NOT_PROVIDE_CALL_DRAINING` 和 `STALE_JAVA_REFERENCE_IS_NOT_REVOKED` 是成功复现的**反例**。
子 framework 启动还会各输出两条重复的启动/加载观察，最终计数只统计主 probe。

场景包含：相同 bundle symbolic name、相同实现二进制类名的 v1/v2 同时安装；共享合同 Class 身份；A/B 域组件状态隔离；两个调用者分别精确绑定 v1/v2；添加高 ranking v3 不改变精确绑定；默认歧义选择行为；独立旧/新 framework 同时使用 v1/v3；管理 framework 卸载旧 bundle 后，旧运行 framework 继续使用已有实例；调用未结束时 stop/deactivate 的行为；旧对象引用仍可被调用。

## Android 构造与适配

APK 顶层只有 Knopflerfish framework、测试驱动和 instrumentation。合同、所有 provider/consumer、DS 都是 assets 中的独立 DEX 归档，解包到应用私有目录后由 OSGi 加载。测试还断言合同不能从 bootstrap classloader 加载。未编写、替换或 patch 框架的 classloader。

必要适配均在夹具中可见：

- D8 转换并保留 bundle manifest、DS XML 和框架资源；bundle 删除 `.class`，避免偷用 JVM 路径。
- 按 Knopflerfish bundledexify 的方式，将相应 JavaSE EE 条件改成 Android EE 条件，并用实际 `SDK_INT` 声明 framework Android capability。这是打包适配，不是未经处理的 Maven JAR 直接运行。
- 显式使用框架原生 `reference:file:` 安装 URL，并设置 `bundlestorage.dex.reference=true`。由应用在写入内容前将外部代码文件设只读。仅设置该 property、仍用普通 `file:` URL 的 APK 实测发生可写缓存复制，ART 拒绝加载；最终显式 reference URL 的实验通过。
- `listener.n_threads=0` 使用同步框架事件，避免旧 Knopflerfish 异步事件线程残留；不能视为与默认异步模式等价。
- APK `targetSdk=35`。`minSdk=26` / D8 min-api 26 仅是构建设置，**不代表已验证 API 26**；本夹具使用的 Java API 也未做低版本兼容覆盖。

最终应用日志：`APP_CONTEXT targetSdk=35 uid=10208`、`QUALIFICATION_COMPLETE checks=18 platform=Dalvik`；instrumentation 为 `result=complete` / `INSTRUMENTATION_CODE: -1`。三个 framework 均完成 STOPPED 检查。

应用上下文结果由 `build/osgi-qualification/android-app.log` 和 `android-app-instrumentation.log` 留存于仓库根构建目录；不可用构建成功、安装成功或 shell 运行代替 instrumentation 的最终结果。

## 复现

依赖本机 Gradle、JDK 21、Android SDK platform 35 / build-tools 36.1.0，以及已有 Android debug keystore。输出均在本工程 `build/`，不提交二进制。

```sh
gradle --no-daemon -p tools/tests/osgi-qualification qualifyJvm qualifyHybridJvm

gradle --no-daemon -p tools/tests/osgi-qualification assembleAndroidProbe \
  -PandroidSdk=/path/to/Android/sdk \
  -PdebugKeystore=/path/to/debug.keystore

adb -s YOUR_TEST_DEVICE install --no-incremental -r \
  tools/tests/osgi-qualification/build/android-app/qualification.apk
adb -s YOUR_TEST_DEVICE shell am instrument -w \
  org.lsposed.lsprivilege.osgiprobe/qualification.AndroidProbe
adb -s YOUR_TEST_DEVICE shell run-as org.lsposed.lsprivilege.osgiprobe \
  cat files/qualification.log
```

成功要求 instrumentation `result=complete`、`INSTRUMENTATION_CODE: -1`，日志有 `APP_CONTEXT targetSdk=35 uid=...`，以及所有 framework 成功停止之后的 `QUALIFICATION_COMPLETE checks=18`。`am instrument` 的 shell 退出码本身不是通过判据。

`qualifyKnopflerfishJvm` 用于复现原生 KF DS 的精确绑定失败，预期非零。`dexArtifacts` 仅生成 DEX 外部归档，不代表 Android 运行成功。shell 对照可以使用同一 RuntimeProbe，classpath 只含测试驱动与所选 framework；系统属性 `probe.framework=knopflerfish`、`probe.scr=felix` 选择混合方案，第二个参数 `android-control` 仅运行平台加载器正对照。

## 不能由本实验推出的结论

- 尚未把现有 Kotlin `Operations.resolve<T>()`、KSP 生成代理、`suspend`、异常/取消和 IPC 全链路接到 OSGi；调用者源码不变是可保留 facade 的设计方案，不是已经通过的集成结果。
- 独立 framework 的隔离不替代 Host 的冻结闭包、精确选型和包文件 lease。本实验未删除源包后再延迟加载类/资源，尤其 reference storage 仍要求保留文件。
- 默认 DS 排名选择不满足现有多候选报冲突政策；Host 仍要验证 exact owner、shape 和 caller/domain 选择。
- DS stop/dispose 不会等待业务调用结束，也不会撤销已泄露的 Java 引用。Host 仍需关闭入口、取消/等待、统一失败归因和资源释放顺序。
- 未覆盖真机、其他 Android 版本、JNI/native library、多进程 RunHost、长期内存/文件句柄泄漏及框架事件重入。AVD 结果不是这些项目的验收。KF 的 Archive.needUnpack 遇到嵌套 Bundle-ClassPath 或 Bundle-NativeCode 会要求解包并取消 reference，故本次平铺 DEX 成功不能外推这些包也满足只读加载要求。

## 选型含义

该实验可以支持把“类加载与 bundle wiring”以及“对象创建、依赖注入、DS 实例 dispose”交给原生框架的可行性判断，不能支持把整套 Host 运行管理删除。
Felix 主线没有现成外部 DEX 路线；KF 自带 DS 不满足精确绑定；混合方案受限于 KF 的 OSGi API 版本，只能使用旧 SCR 2.1 系列（SCR 2.2+ 要求更新的 framework API）。这些兼容责任需要计入维护压力，不能仅以删除自研代码行数判断收益。

原始上游产物 SHA-256（身份记录）：

```text
framework.jar (KF 8.0.11) 12b76681ab98028059ee3cbd9be1c2ca16fff3ba3fb0adbaf2b7793b91c091f0
org.apache.felix.scr-2.1.30.jar 9e0ac84a96c0cb53fbf62c1c3b1e2310eebcca9ec62bcd516f68658b7c15cf72
org.apache.felix.framework-8.1.0.jar 85759407c5fab4e020d753e7e32c038c2317cee70ec2c9b9afaa1089d06d0fb7
```

机制来源：[KF 原生 DexArchive](https://github.com/knopflerfish/knopflerfish.org/blob/6.1.5/osgi/framework/src/org/knopflerfish/framework/bundlestorage/dex/DexArchive.java)、[官方 DEX EE 转换](https://github.com/knopflerfish/knopflerfish.org/blob/6.1.5/tools/android/bundledexify/src/org/knopflerfish/tools/bundledexify/Dexifier.java)、[Android target 34+ 动态代码只读要求](https://developer.android.com/about/versions/14/behavior-changes-14#safer-dynamic-code-loading)、[OSGi DS 规范](https://docs.osgi.org/specification/osgi.cmpn/8.1.0/service.component.html)。
