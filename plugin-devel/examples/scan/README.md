# Scan：四个独立 Android 插件工件

这是设计作者示例的普通本地部分：共享 API、两个贡献和一个具体类 Operation。源码使用正式 SDK 的 `ExtensionPoint`、`Contribution`、`Operation` 和 `PluginContext`；没有测试用 SDK、手写 DS、dispatcher 或生成桥。

从仓库根运行：

```shell
./gradlew -p plugin-devel/examples/scan assemble
```

需要 JDK 21、Android SDK Platform `android-37.0` 和 Build Tools `37.0.0`。SDK 路径使用 `ANDROID_HOME`、`ANDROID_SDK_ROOT`，也可以传 `-PscanAndroidSdk=/absolute/path/to/sdk`。本目录 `gradle.properties` 是示例的显式目标配置，可调整已安装的 `scanCompileSdk`、`scanBuildTools` 和 `scanMinSdk`；minSdk 不代表 Java release。

`pluginManagement.includeBuild` 使用仓库的正式 Android producer。`sdk` composite 直接复用实际 API/operation-ksp 项目的 build script 和源码，局部坐标 `org.lsposed.lsprivilege.local:*:1.0.0` 仅为源码依赖替换，不宣称是已发布 SDK 版本。其 Kotlin 插件线与已提交 producer 的 `2.4.20` 对齐，不依赖工作树的未提交版本升级。

四个模块分别生成：

```text
<module>/build/outputs/android-plugin/<module>-1.0.0-android.jar
<module>/build/outputs/android-plugin/<module>-1.0.0-android.zip
```

每个模块带有自己的普通 `example/scan/<api|trailing|todo|owner>/about.txt` 资源，描述该工件职责；它随 bundle 一起发行，没有为资源检查新增业务 API。

ZIP 中包含本模块独立 Feature、标准 Repository XML 和 Maven 布局的最终 Android 工件。API/owner 明确导出其公开包；贡献实现包保持私有。普通编译依赖不会被自动合并或加入安装集合。四份 Feature 保持四个独立业务身份，运行装配必须同时提供共享 API、两个贡献与 owner，不能把某一份单模块 ZIP 当作完整运行闭包。

接线后的普通调用方式是：

```kotlin
import example.scan.owner.ScanOperations
import org.lsposed.lsprivilege.plugin.api.resolve

val scanner = context.operations.resolve<ScanOperations>()
val findings = scanner.scan("TODO  ", includeTodo = true)
```

这里的 `resolve` 扩展来自 SDK；调用发生在挂起上下文。两个贡献均已绑定时，结果规则为 `todo`、`trailing`；`includeTodo=false` 时仅有 `trailing`。排序和筛选由业务代码负责，owner 没有硬编码贡献实现列表。

根应用构建通过 `includeBuild` 消费同一组正常产物。消费者显式声明四项
`example.scan:<module>:1.0.0` 依赖，并请求 `Category.LIBRARY`、
`Usage.JAVA_RUNTIME`、`LibraryElements.JAR`、`TargetJvmEnvironment.ANDROID`。
四个模块的 `androidPluginBundleElements` 提供这些标准属性，Gradle 选择最终
DEX JAR 并保留其构建任务依赖；无需读取固定 build 路径或手动复制发布 JAR。
运行输入集合应设为非传递，不把 JVM 编译依赖自动当作安装插件。

`sdk` composite 的真实 API/KSP 源码仍位于原目录，但其输出位于本示例的
`sdk/build/projects/`，与根应用相同源码项目的默认 build 目录分离。
这只是两个构建的输出所有权划分，不复制源码，不改变插件业务代码。

当前交付范围是正常工程的声明、标准 bundle/DS/Feature/Repository 与 DEX 构建输入。构建成功不证明 Android Host 已实现该示例的发现、选择、完整集合冻结、调用准入、`PluginContext` 注入或服务调用；这些由后继运行时步骤接线与验证。本例不实现 Container、Attack 或跨进程执行，也不要求作者增加传输 DTO、`Serializable` 或入口类。作者构建是否通过及运行证据由实际验证结果记录，本文不预先宣称通过。
