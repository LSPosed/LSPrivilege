# SDK 核心与非 Gradle 接入

`sdk-core` 是现有 SDK 的实现库，不是第二个插件入口。Gradle 作者仍只使用
`org.lsposed.lsprivilege.plugin-sdk` 和 `lsprivilegePlugin`。核心不依赖 Gradle API；
Maven、Ant 等工具可调用同一核心，当前没有专用扩展。

## 生成与编译

1. 用标准 KSP2 命令行 `com.google.devtools.ksp.cmdline.KSPJvmMain` 运行
   `lsprivilege-operation-ksp` 处理器及其运行依赖。传入实际源码、已解析编译类路径、
   JDK、Kotlin 语言版本和生成目录。处理器输出声明目录、factory 与函数绑定源码。
2. 用 Kotlin JVM 编译器编译原源码及生成源码。通过
   `-Xplugin=<sdk-core.jar>` 加载同一 factory/default-method 编译器扩展；
   本版扩展对应 Kotlin 2.5.0。成员函数的 context 参数使用标准 Kotlin 编译选项。
   编译器自身的依赖与插件业务 classpath 分开提供，不把 Gradle 当运行依赖。
3. 将编译出的 class、Kotlin module metadata、生成资源及作者资源放入普通 JAR。
   编译引用材料只用于编译，不复制进消费者的运行 JAR。

KSP 的参数及启动依赖遵循[官方命令行文档](https://kotlinlang.org/docs/ksp-command-line.html)。
这不免除 Android D8、平台库或所选 Kotlin 编译器的要求。

## 合同和编译视图

调用 `OperationReferenceArtifacts.generate(input, apiOutput, compileOutput, modulesJson, releaseJson)`，
或使用发行包的命令行入口：

```text
lsprivilege-sdk producer.jar api.jar compile-only.jar group:artifact:version:variant
```

命令行形式使用默认 `main` 模块；多模块接入调用上述库接口并提供相同模块描述。
已有 producer identity 时可省略最后一个参数；同时提供时必须一致。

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
非 Gradle 适配也传入同样事实，不需要伪造 project path、configuration 或 task。
库提供默认 JDK 子进程执行；构建工具可以传入自己的进程执行回调以保持取消语义。

`presentationJson` 必须提供有符号 64 位整数 `versionCode` 和非空白 `author`、
`description`；Gradle 的 `lsprivilegePlugin.presentation` 通过同一核心校验这些字段。
`versionName` 仅用于展示，缺省可显示 `release.version`。

推荐使用发布分支完整 Git 历史的 `git rev-list --count HEAD` 作为 `Long` 型 `versionCode`；本仓库三个 bundled 插件与 App 共用根构建取得的提交数。发布时应使用完整历史并避免回退或重写发布分支；不同分支提交数不保证可比。SDK 不依赖 Git，其他构建系统也可自行计算并传入版本号。非详情页面统一展示 `versionName (versionCode)`。

可选动态展示由作者实现
`PluginInfo`，KSP 自动生成唯一 `presentation.info` 的精确 factory 事实；它不能补齐
缺失的必填静态字段，也不改变材料身份或版本排序值。

包内 `META-INF/lsprivilege/api.jar` 与独立合同产物同源；
`runtime-types.jar` 承接原投影的精确运行类型材料，Android 对该运行根使用 D8。
Host 继续使用原精确材料与类加载链，不从编译视图复制 DTO 或第三方依赖。
`plugin.conf` 本版格式为 2；格式 1 明确要求重新构建，不做开发期包格式迁移。

当前验证覆盖真实 Diagnose 源码的 KSP/factory/成员函数绑定、独立外部 Gradle 消费、
合同与包内产物一致，以及原 Host 多版本/冻结调用。没有据此声称 Maven/Ant 专用扩展、
所有 Kotlin 签名形态或第三方兼容实现生成均已完成。

## Container 与后端开发

执行位置、Callback/Ignore 使用规范与完整 Android native 后端示例见[Container 执行边界](../docs/container-execution.md)。普通代码进入 Container 后在 worker 执行，只有 Callback 返回发起侧；JNA/JNI 不自动转发。
