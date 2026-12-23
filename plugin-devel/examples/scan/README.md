# Scan：五个独立 Android 插件工件

这是设计作者示例的普通本地部分：共享 API、两个贡献、一个具体类 Operation，以及独立编译的 `scan-caller`；`scan-helper` 是 owner 的私有 Java 库，不形成第六份 Feature。源码使用正式 SDK 的 `ExtensionPoint`、`Contribution`、`Operation` 和 `PluginContext`；没有测试用 SDK、手写 DS、dispatcher 或生成桥。

从仓库根运行：

```shell
./gradlew -p plugin-devel/examples/scan assemble
```

需要 JDK 21、Android SDK Platform `android-37.0` 和 Build Tools `37.0.0`。SDK 路径使用 `ANDROID_HOME`、`ANDROID_SDK_ROOT`，也可以传 `-PscanAndroidSdk=/absolute/path/to/sdk`。本目录 `gradle.properties` 是示例的显式目标配置，可调整已安装的 `scanCompileSdk`、`scanBuildTools` 和 `scanMinSdk`；minSdk 不代表 Java release。

`pluginManagement.includeBuild` 使用仓库的正式 Android producer。`sdk` composite 直接复用实际 API/operation-ksp 项目的 build script 和源码，局部坐标 `org.lsposed.lsprivilege.local:*:1.0.0` 仅为源码依赖替换，不宣称是已发布 SDK 版本。其 Kotlin 插件线与已提交 producer 的 `2.4.20` 对齐，不依赖工作树的未提交版本升级。

五个模块分别生成：

```text
<module>/build/outputs/android-plugin/<module>-1.0.0-android.jar
<module>/build/outputs/android-plugin/<module>-1.0.0-android.zip
```

每个模块带有自己的普通 `example/scan/<api|trailing|todo|owner|caller>/about.txt` 资源，描述该工件职责；它随 bundle 一起发行，没有为资源检查新增业务 API。

ZIP 中包含本模块独立 Feature、标准 Repository XML 和 Maven 布局的最终 Android 工件。API/owner 明确导出其公开包；贡献与 caller 实现包保持私有。普通编译依赖不会被自动合并或加入安装集合。五份 Feature 保持独立业务身份；运行本例 caller 时必须同时提供这五个 bundle，不能把某一份单模块 ZIP 当作完整运行闭包。

接线后的普通调用方式是：

```kotlin
import example.scan.owner.ScanOperations
import org.lsposed.lsprivilege.plugin.api.resolve

val scanner = context.operations.resolve<ScanOperations>()
val findings = scanner.scan("TODO  ", includeTodo = true)
```

这里的 `resolve` 扩展来自 SDK；调用发生在挂起上下文。两个贡献均已绑定时，结果规则为 `todo`、`trailing`；`includeTodo=false` 时仅有 `trailing`。排序和筛选由业务代码负责，owner 没有硬编码贡献实现列表。

`scan-trailing` 使用普通贡献类，`scan-todo` 使用带源码默认参数的 `@Contribution` factory；后者返回公开 `TextCheck` 合同，具体实现类可保持私有。生成器精确绑定该 factory，默认值由 Kotlin `callBy` 执行，作者无需手写调用包装。该路径已在 API31/37 模拟器完成相同聚合用例。

`scan-caller` 的 `ScanCaller` 使用上面的真实类型化调用，并在自身对象中保留 scanner 引用。结果由 owner 中单独标记 `@Operation(id="example.scan.describe")` 的顶层 `describeFindings` 格式化；caller 导入生成的具名扩展后调用 `context.operations.describeFindings(findings)`，函数输入仍是普通 `List<Finding>`。caller 实现共享 Kotlin suspend 函数类型；Host 的 Android 纵切可直接调用该函数，无需反射业务方法或把 `ScanOperations` 编译进 Host。caller 自己的 Context 精确选择 owner 及格式化函数合同，owner 自己的 Context 提供完整贡献集合。

根应用构建通过 `includeBuild` 消费同一组正常产物。消费者显式声明五项
`example.scan:<module>:1.0.0` 依赖，并请求 `Category.LIBRARY`、
`Usage.JAVA_RUNTIME`、`LibraryElements=zip`、`TargetJvmEnvironment.ANDROID`。
五个模块的 `androidPluginDistributionElements` 提供这些属性，Gradle 选择正常
发行 ZIP 并保留其构建任务依赖；无需读取固定 build 路径或手动复制发布 JAR。
运行输入集合应设为非传递，不把 JVM 编译依赖自动当作安装插件。

Android 聚合输入先经既有 `PluginManager.installDistribution` 安装，复用 archive source/stager 和事务锁；标准 Feature、Repository 内容引用、最终 bundle 摘要/大小与 manifest 身份均在 staging 验证。原归档、解包内容和来源事实一起原子发布到 `distributions/<archiveSha256>/`，重装保留首次来源；materializer 使用安装后的 bundle 路径。既有安装纵切已通过两项主机测试及 API 31 模拟器上的原聚合调用单例，覆盖标准解析依赖的实际 Android 初始化与安装后加载；这不是产品 bootstrap、完整管理或冻结/native 能力已完成的证明。

KSP 从同一份声明/shape 事实生成 `META-INF/lsprivilege/declarations.json`，不要求作者再填写目录；接口 Operation、零贡献 EP 也会单独记录，引用外部合同的贡献不会重复声明该合同。Feature task 从最终 DEX JAR 逐项读取资源，按真实 Feature bundle ID 搬运到 `lsprivilege.declarations` OPTIONAL JSON 扩展；多 bundle 与独立 Feature 的归属仍各自保留。Host 通过 `distributionInventory().flatMap { it.declarationCatalog }` 做静态解释，并将 Feature 副本与已验证 bundle 的实际 JSON 投影核对。`Available` 仅表示 schema 可读，不表示 shape 完整或实例 Ready；缺投影、未知版本、格式错误/副本不一致分别保留诊断，不改变标准安装失败语义，不启动业务 Class/SCR，也不做选择、冻结或回退。该投影/目录链已通过真实 SDK 多 bundle 与增量删除资格、两项安装主机测试，以及 API 31 原聚合调用单例；配置缓存保存与复用也已验证。此证据不表示产品 bootstrap、业务选择、冻结或 native 退休已经完成。

`sdk` composite 的真实 API/KSP 源码仍位于原目录，但其输出位于本示例的
`sdk/build/projects/`，与根应用相同源码项目的默认 build 目录分离。
这只是两个构建的输出所有权划分，不复制源码，不改变插件业务代码。

当前源码包含正常 bundle/DS factory/Feature/Repository/DEX 构建输入，以及 caller-private Koin 创建图和 Android typed caller 验证接线。普通对象归调用者持有，不附加逐方法关闭门禁。独立 caller 已在 API37 模拟器通过正常工件构建与类型化聚合调用，实际证据记录在 gl-luo.2；本例也不代表多版本绑定、生产 bootstrap、Container、Attack 或跨进程执行已完成。

顶层 `describeFindings` 的具名 Operation 入口已在 API31 模拟器通过同一聚合用例。caller 实际只直接导入 owner 包，owner 和贡献连接共享 API；不要求不存在的 caller→API 直接 wire。此证据不代表所有函数签名形态已经实现。

标准准备输入另有 metadata 阶段接线：`captureStandardPreparation` 捕获后，caller 先持有无副作用的 `AndroidProviderPreparation` handle，再由 `acquireInputs` 在 Manager 事务中核验并复制 eligible 归档、原 Feature bytes 和 bundle。平台使用正常 `androidPlatformDistributionElements` ZIP 与标准 index/derivation；`startMetadata` 只消费私有只读副本，等齐已知 publication 并核对组件、实际 Class 和 wires，不创建 SDK Context 或普通业务对象。metadata close 在前置服务清理成功且 framework 安全停止后才清 child/source，父根最后；失败保留 handle 可重试。此有限准备链已通过 API31 原组件服务单例：取得副本后删除临时原来源，仍能准备五项 publication、读取资源并完成 ConfigAdmin 更新/读取/删除及准备目录清理；详细证据见 gl-luo.3。不表示普通对象交付或完整物理退休已接通。

冻结路由的当前接线由 `StandardBindingPlan` 消费同一捕获输入及已核验 provider metadata，按每个 provider 自身身份计算 Operation 路由、EP 完整集合和必需构造依赖。原 Android scan 资格从该计划生成 Koin binding，已删除手填 caller→owner/格式化函数及 owner→两贡献的边；歧义、shape 冲突和不可解释候选目录保留冻结诊断，不按发现顺序换候选。原scan现在使用生产AndroidStandardPluginHost与真实Context：PluginIdentity为标准Feature ID/归档SHA，ModuleIdentity为标准bundle ID/内容SHA；不再保留旧SDK测试身份或匿名服务。每publication的configuration来自同一domain记录的精确map，settings为实际可变DataStore，两者不混用。metadata close不成为普通对象失效条件。

Android Connect 的当前后端在 Felix resolve 后捕获公开已解析 wires，先建齐 connector 自有 loader 节点，再发布不可变访问图；执行类/资源访问时不再查询 Bundle/Wiring 或调用 Bundle.loadClass。Import 原子委派、Require-Bundle 顺序/reexport、类导出过滤与资源枚举沿用原语义；非 Host 节点不保存 Felix 托管 loader。原scan资格现走同一生产createCaller路径：normal provider definitions取得后停止metadata基础设施，单向转移材料删除权，再交付普通对象；原不停/stop两例已因生产必经stop而合并，保留首次资源和业务使用断言。该后端只固定已有 wires，不代表首次动态建线、完整未加载类覆盖、普通对象图 GC、native 终结或材料删除权移交已经完成；真实Context与loader图共同持材料token，URL/connection/source/stream保留其实际材料访问，成功close释放自身持有。API31队列记录只存路径/清理进度，不反持loader或业务对象；实际有live服务需求的高级DS不由normal scan证据自动退休。

`scan-owner` 的可选 `androidPlugin.content` 用途声明把现有 `about.txt` 暴露为
`context.files.open("about")`，英文资源 `example.scan.owner` 提供 `scan.title=Scan Owner`。
producer生成单一bundle投影并由FeatureService写入`lsprivilege.content`；Host核对最终bundle与Feature副本，
缺投影/未知版本/副本不符在实际查询保留LoadFailure，已知无声明才返回Missing。

产品组合入口是AppContainer.preparePluginCaller(domainId, expectedRevision)：调用者先持有handle，
直接createCaller（内部完成输入取得、metadata与plan）并按普通Kotlin类型使用结果；失败保留handle供close重试。
refreshPlugins只刷新同一Manager的管理快照，不关闭已交付对象。标准Run/Attack面板以及新Data/Container worker桥尚未接入；
旧package制造SDK身份的bootstrap与普通Context创建源已退役，独立数据及物理终结职责仍保留。

TodoCheck仍使用源码默认参数的callBy路径。API31 kotlin-reflect的Class缓存是已知loader/token root；
队列清理机制与文件删除/失败重试的局部资格不代表此scan整图已经不可达或完整退休，也不承诺GC时间。

原安装材料另由Manager显式reclaim处理：同ZIP全部真实Feature（含data-only）撤出后，
完整目录在store锁内原子移出published，再按唯一pending路径清理/重试，W/domain保持。
原scan资格在交付普通caller并关闭旧准备handle后，请求撤出五个Feature并实际回收原安装，
随后继续原资源、locale、设置及typed聚合读取；它使用自己的核验副本，不以此宣称私有副本GC或native/worker退休。


已有 Android library 工程也可使用同一 producer。本轮已资格的应用顺序是先应用
`com.android.library`（AGP 9.1.0），再应用 `org.lsposed.lsprivilege.android-plugin`；
这不是任意插件应用顺序的兼容性结论。继续使用同一 `androidPlugin` DSL，
`variant` 默认 `release`，有 flavor 时填写完整 variant 名。AGP 分支不应用 Kotlin/JVM
或创建 Java SourceSet；minSdk 默认取选中 variant，D8 的库输入取实际 AGP bootClasspath
及 compileClasspath。显式提高 `androidPlugin.minSdk` 可收窄目标平台，不能低于 variant。

```kotlin
plugins {
    id("com.android.library") version "9.1.0"
    id("org.lsposed.lsprivilege.android-plugin")
}
androidPlugin {
    variant.set("release")
    exportedPackages.add("example.plugin.api")
}
```

选中 variant 的公开 AAR provider 提供输入，`classes.jar` 的业务类、KSP 资源和普通
Java 资源经 bndlib Builder 进入原有 D8 → Feature → Repository → ZIP 链；
正常 `androidPlugin` Maven publication 保留 AAR component，并附加 JVM/Android 等工件。
AAR 非代码 payload 按原路径和 bytes 保留；嵌入代码 JAR 保持容器路径，类转为该根 DEX，
其普通资源保留。冲突具名失败，不静默覆盖。当前真实资格含
AGP/KSP、Java 资源和 CMake/NDK 生成的 arm64 ELF JNI payload，并验证 minSdk 34；
这仅证明产物保真，不证明 AAPT 资源运行、Manifest 组件注册、consumer rules 应用或
native 执行。嵌入 Java 库作为普通 Gradle Jar 产物，经 AGP 本地文件依赖进入 AAR `libs/`。
无作者 BCP 时，bnd 输入使用 `.,libs/...`；作者已有标准 `Bundle-ClassPath` 时尊重其选择和顺序，
不强加 root 或 flatten JAR。每个根按真实逻辑 entry/internal class name 建立 D8 program，
其余根只作分析 classpath，各自 DEX 回到原根；嵌入 JAR 的普通资源保持原路径/顺序。
本例 owner 的 `describeFindings` 实际调用 helper，并由 helper 通过自身类的 loader 读取格式资源，
输出与原聚合规则一致。适配器逐条记录处理/仅保留/未知用途，未新增全局能力禁令。
有限构建资格还核对了目录根逻辑路径与真实内部名的区别、缺失根与多 target alias；
MR 有效版本视图与 fragment 扩展类空间未资格，不以保存 bytes 代替支持结论。
作者 bnd 文件仍可声明标准 header；AGP bnd 步骤当前每次重建，未宣称其任意外部
include 输入已形成可缓存闭包。正式产物不包含构建工具的 AGP/KSP/bnd API 类。


`scan-owner` 现在使用正常 AGP library；其私有 `scan-helper` 使用 JDK 21 编译、Java 17 release，
通过非传递 Gradle configuration 的实际 Jar provider 交给 AGP file dependency。
该库没有独立插件声明/Feature，不加入安装或启用集合。其他四个插件仍使用独立 JVM 输入，
SDK 的标准输出和五份 Feature 身份保持不变。

普通 JVM 工程对 AGP producer 的同构建 `project(...)` 编译依赖通过
`androidPluginJvmApiElements` 取得同一 bnd JVM JAR（JAVA_API / JAR / Android环境），
不把 DEX JAR 当编译输入，也不改变 AGP 原 AAR variant。该出口复用普通 `api` 依赖；
本轮验证默认 release 的实际项目依赖，没有声称所有 flavor-specific API 依赖已投影，
也没有声称上传 JVM classifier 就会在外部 Gradle Module Metadata 发布该 variant。
AGP 9.1 按标准把本地 JAR 的 Java 资源合并进 `classes.jar`，`libs/` 保留代码；
因此 helper 资源是逻辑归属，不声明其物理上仍在嵌入 JAR。
原 API31 scan 单例已通过 helper 实际调用/逻辑归属资源读取，并在原安装材料回收后继续使用；
这仍不代表普通对象图GC、MR/fragment或native运行已通过。

同一构建资格另用标准 bnd `-includeresource` 保留一个物理含资源的嵌入 JAR，
核源 JAR → bnd JVM JAR → 最终 DEX JAR 的具体资源 bytes；作者 BCP 只列嵌入根时不自动追加 outer。


基础 JNI smoke 现在沿正常 owner 的 CMake/NDK 产物接通。`bnd.bnd` 使用标准
`Bundle-NativeCode` 声明 arm64 marker；运行时在同次 framework 初始化后、resolve/自有loader创建前，
按实际 native capability aliases 和有效 launch properties 选择 clause。成熟 Parser 保留组内路径与
重复属性 OR，Filter/VersionRange 承接匹配；选择结果一次固定为自有 loader 的精确 basename 路径。
同一 clause 的重复 osversion 范围排名兼容固定 Felix 7.0.5：clause 匹配后按全部声明范围的最高 floor 排名。
例如环境 2.0，A 声明 [1,3) 与 [10,11)，B 声明 [2,3)，选择 A；这不是 Core 8 文字唯一解释的声明。
薄适配没有调用 Felix 内部 native selector API。
选中但缺失的文件延后至实际 load 失败，不能误用后项或系统同名库；未声明名称仍走原回退。
不再从设备 ABI 列表首项推测当前进程，标准 BNC 使用该次 framework 的实际处理器环境。

`FindingFormatter` 首次使用才执行 `System.loadLibrary("scanmarker")` 并校验 JNI 返回 7；
正常 API31 原 scan 单例在 metadata 结束、原安装回收后首次调用，原 typed 聚合结果不变。
native 副本沿用 child/材料 token，caller/loader 持有期间可继续访问，未新增实例缓存或方法 gate。
这只证明单个真实 JNI 的晚加载/调用，不证明同 SONAME 双版本、传递依赖、JNA、native unload、
后台工作终结或完整对象图 GC；原 TodoCheck callBy 的已知 Class cache root 仍保留。
