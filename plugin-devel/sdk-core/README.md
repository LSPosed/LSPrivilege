# SDK 核心与非 Gradle 接入

`sdk-core` 是现有 SDK 的实现库，不是第二个插件入口。Gradle 作者仍只使用
`org.lsposed.lsprivilege.plugin-sdk` 和 `lsprivilegePlugin`。核心不依赖 Gradle API；
Maven、Ant 等工具可调用同一核心，当前没有专用扩展。

本页身份字段、合同级 Merkle 与 PluginEnv 已接入同一 SDK／Host 生成与加载链；合同边界见[原设计](../../tools/engineering/openspec/changes/felix-connect-plugin-runtime/design.md)。Android／JVM 主源码和真实 Diagnose JVM 捕获已验证；设备／worker 证据按原任务单独记录，不以旧身份的历史证据代替。

## 生成与编译

1. 调用 `PluginEnvironmentSources.generate(authorPackage, groupPackage, pluginId, modulesJson, outputDirectory)`，
   为使用 Host 能力的代码模块提供同源 `PluginEnv` 源码。Gradle 已在目标编译前接入此输出；
   非 Gradle 构建把它与业务源码放入同一次编译。生成包名由 `packageName` 返回，IDE 可直接导入，
   无作者绑定代码或额外声明。纯资源模块不生成入口。
2. 用标准 KSP2 命令行 `com.google.devtools.ksp.cmdline.KSPJvmMain` 运行
   `lsprivilege-operation-ksp` 处理器及其运行依赖。传入实际源码、已解析编译类路径、
   JDK、Kotlin 语言版本和生成目录。处理器输出声明目录、factory 与函数绑定源码。
3. 用 Kotlin JVM 编译器编译原源码及生成源码。通过
   `-Xplugin=<sdk-core.jar>` 加载同一 factory/default-method 编译器扩展；
   本版扩展对应 Kotlin 2.5.0。成员函数的 context 参数使用标准 Kotlin 编译选项。
   编译器自身的依赖与插件业务 classpath 分开提供，不把 Gradle 当运行依赖。
4. 将编译出的 class、Kotlin module metadata、生成资源及作者资源放入普通 JAR。
   编译引用材料只用于编译，不复制进消费者的运行 JAR。

KSP 的参数及启动依赖遵循[官方命令行文档](https://kotlinlang.org/docs/ksp-command-line.html)。
这不免除 Android D8、平台库或所选 Kotlin 编译器的要求。

## 合同和编译视图

原位调整后的核心接入使用 `OperationReferenceArtifacts.generate(input, apiOutput, compileOutput, modulesJson, identityJson)`；命令行同源读取身份 JSON，不用冒号拼接的旧 GAV 推断身份：

```text
lsprivilege-sdk producer.jar api.jar compile-only.jar identity.json
```

命令行形式使用默认 `main` 模块；多模块接入调用上述库接口并提供相同模块描述。
identity.json 输入 authorPackage、groupPackage、id 和整数 versionCode；contractHash 由公开合同投影生成。已有完整 producer identity 时可省略额外身份输入，同时提供时逐字段一致；运输 GAV／target 不替代它们。

- `api.jar` 只含自动生成的 Operation 合同 class 和原始来源信息。
- `compile-only.jar` 在原提供方类型材料中用 canonical 合同替换同名 Operation，保留
  DTO、支持类及 Kotlin module metadata。编译时使用这一份确定视图及其解析依赖，
  不再同时加入原始提供方 JAR，也无需再把 `api.jar` 加一次。
- Gradle 发布 `<plugin-id>-<target>-references`：主 JAR 为编译视图，`api` classifier
  为纯合同，POM/module metadata 提供编译依赖。消费者使用 `compileOnly`；运行材料
  仍通过原插件包依赖选择。仓库内对应 `<target>PluginReferenceElements`。

## 打包

`PluginBundleBuilder(...).build()` 接受普通文件、解析后的依赖事实、模块/身份/业务声明
及平台工具路径；Gradle 的 `AndroidDexBundleTask` 仅收集这些输入并调用它。
非 Gradle 适配也传入同样事实，不需要伪造 project path、configuration、task 或 Maven 运输坐标。运输 producer facts 缺省为空，不进入身份或合同根。
库提供默认 JDK 子进程执行；构建工具可以传入自己的进程执行回调以保持取消语义。

作者只在原入口声明三个独立命名字段与一个 `Long` 版本；contractHash 自动生成：

```kotlin
lsprivilegePlugin {
    authorPackage = "dev.alice"
    groupPackage = "org.ghostlock.diagnostics"
    id = "probe"
    versionCode = 42L
    presentation {
        versionName = "1.2.0"
        author = "Alice"
        description = "Local diagnostic operations"
    }
}
```

构建系统无关核心取得同样四项 identity 输入，再添加生成的 contractHash。presentation 的 `author`、`description` 继续为必填展示字段；它们不提供身份。现有展示模型的 versionCode 只投影同一身份版本，不允许再手填第二份数值。versionName 仅显示，缺省显示 versionCode 的十进制文本。Maven GAV 与 target 保留在原组件／材料事实中，不从其 group 或文件名猜作者包名和插件组。

推荐使用发布分支完整 Git 历史的 `git rev-list --count HEAD` 作为 `Long` 型 `versionCode`；本仓库三个 bundled 插件与 App 共用根构建取得的提交数。发布时应使用完整历史并避免回退或重写发布分支；不同分支提交数不保证可比。SDK 不依赖 Git，其他构建系统也可自行计算并传入版本号。非详情页面统一展示 `versionName (versionCode)`。

可选动态展示由作者实现
`PluginInfo`，KSP 自动生成唯一 `presentation.info` 的精确 factory 事实；它不能补齐
缺失的必填静态字段，也不改变材料身份或版本排序值。

包内 `META-INF/lsprivilege/api.jar` 与独立合同产物同源；
`runtime-types.jar` 承接原投影的精确运行类型材料，Android 对该运行根使用 D8。
Host 继续使用原精确材料与类加载链，不从编译视图复制 DTO 或第三方依赖。
当前 plugin.conf 格式为 3；五项身份经原格式门要求旧插件重建，不维护临时未部署的中间格式。旧包／旧记录缺少作者包名或插件组时，原入口保留记录并具名说明需要重建／重新选择，不猜新增字段、不丢原资源内容。

当前验证覆盖真实 Diagnose 源码的 KSP/factory/成员函数绑定、独立外部 Gradle 消费、
合同与包内产物一致，以及原 Host 多版本/冻结调用。没有据此声称 Maven/Ant 专用扩展、
所有 Kotlin 签名形态或第三方兼容实现生成均已完成。

## Host 环境与普通实例

Operation、contribution、PluginInfo 的实现从本代码模块生成的 `PluginEnv` 取得环境，
构造器与发布 factory 不接收 Host 的 `PluginContext`／`PluginModule` 参数。
普通业务依赖仍由原精确 factory 构造，class／object 继续由作者选择。

完整插件身份为 `(authorPackage, groupPackage, id, versionCode: Long, contractHash)`，模块再加逻辑 module id。三个命名层级分别保留，不拼成旧 group／artifact。分发路径以 `@group`／`@plugin` 分隔独立层级，包名继续按分段保留；这些固定目录名不能由合法包名段产生，不因移动命名边界发生碰撞。完全一致只允许替换或不安装，不能并行；target／ZIP／JAR 内容摘要不构成另一个身份。原安装状态记录当前材料，旧捕获保持原材料。

contractHash 的输入只含原已支持的公开 Operation／extension point／contribution 合同规范投影及关联公开类型／ResourceReader schema；实现体、生成 factory、资源、展示信息、producer／来源／时间戳、平台与包顺序排除。当前 declarations.json 与 API JAR 都含非合同信息，不能整份 hash。公开叶子的规范化在原 sdk-core／D8 前完成，同合同 Android／JVM 同值；按稳定合同标识排序，每个合同声明及其关联公开类型形成规范叶子；采用 RFC 9162 的叶／内部节点域分隔与非填充树形，根写入 identity.contractHash。空集合使用同规范的空树根。无树数据库、增量缓存或 proof 协议；不允许手填 hash 或用材料摘要代替。

`PluginEnv.context` 在同一捕获、隔离域和精确插件内共用，提供 operations、extensions、
manifest、resourceLibrary、artifacts，以及原精确 release 聚合的 files／localization。
`PluginEnv.module` 提供精确 identity、settings、storage、logger，保留原模块路径与日志来源。
Host ResourceLibrary 与包内文件是两个原有能力，不新增统一 resources 包装。
PluginInfo 的 displayName／description／icon 以及 ProviderDefinition.open 都使用无参入口；
清单视图复用精确插件的懒构造 PluginInfo 实例，语言变化仍重新求展示文本。

生成入口由自己的模块 loader 加载，经 SDK 内部接口访问原捕获 runtime；它没有可切换的全局
Context。原打包链按生成来源标记把编译后的入口移入所属代码模块，原 main 定义随之移除，
纯 Operation 合同 JAR 不含该入口。引用别模块入口仍受原固定依赖可见性约束。
更新、禁用或撤出不会把旧对象的入口改到新版本。Container 即使只静态调用 PluginEnv，
也沿闭包精确类来源携带旧环境事实，并在恢复对象或执行业务代码前绑定；不靠静态字段传输。

## Container 与后端开发

执行位置、Callback/Ignore 使用规范与完整 Android native 后端示例见[Container 执行边界](../docs/container-execution.md)。普通代码进入 Container 后在 worker 执行，只有 Callback 返回发起侧；JNA/JNI 不自动转发。
