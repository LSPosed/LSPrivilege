# Container 执行边界与后端开发

本规范沿用现有 Container、对象图和 kRPC，不引入自动拆分、远程字段、共享堆或额外管理器。

## 执行位置

进入 Container 后，普通代码、普通辅助方法和第三方库调用都在 worker 执行。JNA/JNI 同样在调用发生的进程执行；它们不是自动回 Host 的特殊入口。只有经过 SDK 打包改写的 `Container.Callback` suspend 成员调用才返回本次发起侧的原接收对象。Attack 的发起侧是 App/Host；通用 Container 不把“发起侧”固定成某个进程名。

Callback 方法体中的普通代码仍在发起侧执行，包括它再调用的第三方库或 native 函数。`withContext(IO)` 只换线程，不换进程。App 中直接调用未进入 Container 的普通方法也仍在 App；“普通代码在 worker”不是全局规则。

Callback 的路由绑定在接收实例的精确运行环境，不由协程上下文判断。第三方线程或自行启动的协程调用同一个 worker 实例，仍回到本次发起侧的原实例。worker 准备尚未完成、原接收者未被捕获或运行已经结束时，调用明确失败，不转而执行 worker 方法体，也不改用后续运行。App 原对象仍可按普通 Kotlin 规则使用，不因 worker 结束而失效。

Host 在 Main 读取一次 executeParam，同时从应用 Payload/Finish 仓库捕获本次设置并冻结材料，将选中 definition、参数和 AttackScripts 捕获进原 Container。配置与执行 UI 使用 App 原实例；worker 是恢复副本，未标注字段修改不会自动同步 App。Callback 在发起调用上下文执行，当前 Attack 链回到 Main；重 I/O 应在 Callback 内切适当线程，仍属于 Host。

## 作者约定

- 在 worker 内构造、使用和释放 worker 资源，尤其 JNA proxy、JNI/native 指针、打开文件及有线程/进程归属的客户端。不从 App 捕获已打开的 native 对象，也不通过 Callback 返回指针给另一进程解引用。库的标准 close/free 规则仍由作者遵守。
- Host 专属 UI、交互等待器及缓存字段使用 `@field:Container.Ignore`。实例副本不执行构造器，被排除字段为 JVM 默认值（引用 null、数值零、布尔 false），即使 Kotlin 声明非空也不例外。static 标注被 SDK 拒绝；object/companion 的本地初始化不受控制。
- 访问 Host 专属对象，优先在原实例提供语义完整的 Callback，例如提交结果、请求确认。不要按“外部类/第三方库”一律转发，也不要给每个字段包远程 getter/setter。
- 输入通过 executeParam 明确读取；执行中的临时数据尽量使用局部变量。大数据沿已有资源/文件载荷路径，不无意捕获整个 UI 控制器。Ignore 排除字段边，不会阻止同一对象经其他字段或参数被传输；参数/返回图同样适用排除规则。
- static/object 的状态属于实际进程和定义类加载器。worker 库统计留在 worker；需要 App 汇总时在 Callback 中更新 App 统计。不能按类名把不同插件版本的统计合并成全局实例。
- 回调仍有进程通信与挂起成本；按业务进度批量报告，不逐 native 指令回调。遵守原取消机制，用 finally 清理交互和业务资源；不要自动重试有副作用的回调。

## 完整 Diagnose 作者实现

实际内置业务只有一个 `DiagnoseAttackDefinition`，完整源码由以下文件组成。没有额外示例工程、隐藏 helper 或资格发布项：

- [DiagnoseAttack.kt](../../bundled-plugins/diagnose/src/main/kotlin/org/lsposed/lsprivilege/firstparty/diagnose/DiagnoseAttack.kt)：`DiagnoseRequest`、阶段和返回模型、配置／执行 UI、worker 执行和原 App 实例 Callback。配置使用公共 `InputField`，执行内容使用当前 `LocalUiKit`；不嵌套另一套主题。
- [DiagnoseNativeBinding.kt](../../bundled-plugins/diagnose/src/main/kotlin/org/lsposed/lsprivilege/firstparty/diagnose/DiagnoseNativeBinding.kt)：同一插件的 JNA C 映射、两路管道、日志 drain 和清理。proxy、Structure、读缓冲和 fd 均在 worker 创建。
- [Android DiagnosePlatform.kt](../../bundled-plugins/diagnose/src/androidMain/kotlin/org/lsposed/lsprivilege/firstparty/diagnose/DiagnosePlatform.kt) 与 [JVM DiagnosePlatform.kt](../../bundled-plugins/diagnose/src/jvmMain/kotlin/org/lsposed/lsprivilege/firstparty/diagnose/DiagnosePlatform.kt)：当前进程身份的平台实现。
- [diagnose_api.h](../../bundled-plugins/diagnose/src/main/cpp/diagnose_api.h) 与 [diagnose.c](../../bundled-plugins/diagnose/src/main/cpp/diagnose.c)：UID/PID/nonce 往返、native 日志和同步 shell handoff。
- [CMakeLists.txt](../../bundled-plugins/diagnose/src/main/cpp/CMakeLists.txt) 与 [build.gradle.kts](../../bundled-plugins/diagnose/build.gradle.kts)：Android／本机 JVM 的实际构建与唯一 SDK 打包。source-only common 日志和 handoff helper 直接编入插件 DSO，不新增 native runtime。

作者实现的实际签名为：

```kotlin
override suspend fun execute(param: DiagnoseRequest, scripts: AttackScripts): DiagnoseReport
```

`T` 仍属于作者。`AttackScripts.payload` 和 `finish` 是各自完整的 shell 内容，首个参数均为 `scripts.directory`；可以分别 spawn，也可以像 Diagnose 一样直接串接后交给 native。`materials` 是已冻结输入，Container 在 worker 解码时将它们写入本次物理 workspace 的目录，再提供 `directory`。作者不解析 App 私有路径，不重新读取 Payload/Finish 仓库，不手工创建 PluginEnv／Context。

公共组件的真实 import 为 `org.lsposed.lsprivilege.plugin.ui.component.InputField` 与 `org.lsposed.lsprivilege.plugin.ui.kit.LocalUiKit`。唯一插件 SDK 自动将 `:plugin-devel:ui-api` 接为 compileOnly，插件直接调用公共组件即可；不用把公共 UI、Compose 或 Miuix 复制进插件发行物。Host 在原配置页／执行 Dialog 中提供当前 kit、主题和资源，插件沿 `LocalUiKit.current` 继承同一 Material／Miuix 选择；实际最小调用见上方 Diagnose 的 `ConfigurationContent` 与 `Content`，不另建主题或管理入口。

两脚本共享该目录中的 `result.glr1`。Payload 写入精确 run/generation 和有序 Payload 事实后关闭自己的 fd9，不提前写 complete。Finish 先严格检查该前缀并从事实恢复 required 依赖，再独立打开 fd9 追加 Finish 与 handoff/complete；先执行 Finish、缺少前缀或前缀损坏都会失败，不能补造成功。结果始终由同一 [RootScriptResultCodec](../api/src/main/kotlin/org/lsposed/lsprivilege/plugin/api/host/extensionpoint/attack/script/RootScriptResultCodec.kt) 按冻结计划解释。

Host 的实际入口仍由框架负责：

```kotlin
val param = definition.executeParam
// Host captures current Payload/Finish definitions and freezes their materials once.
val scripts = prepareAttackScripts(context, payload, finish)
container.execute { definition.execute(param, scripts) }
```

上面省略 Host 自身的生命周期处理；作者不实现这段。具体 owner 和失败处理见 [AttackRuntimeHost](../../shared/src/jvmSharedMain/kotlin/org/lsposed/lsprivilege/plugin/host/AttackRuntimeHost.kt) 与 [AndroidAttackScripts](../../shared/src/androidMain/kotlin/org/lsposed/lsprivilege/data/rootscript/AndroidAttackScripts.kt)。普通对象继续按原 Kotlin／材料 owner 规则持有，不恢复 AttackSession 或会话关闭强制失效规则。

## 取消、日志与证据边界

同步 native 区域等待原 helper 完成 spawn／waitpid／reap，随后关闭借出的写端、drain 到 EOF，再释放管道和工作目录。Callback 交付失败或取消不停止日志 drain，避免 child 写满管道后与 caller 互等。取消不自动抢占任意阻塞 JNI/JNA，也不表示 detached payload 子孙由框架统一管理；插件仍遵守其原有资源合同。

新的真实用例位于 [DiagnoseAppContainerRunOwnerDeviceTest](../../androidApp/src/androidTest/kotlin/org/lsposed/lsprivilege/data/plugin/DiagnoseAppContainerRunOwnerDeviceTest.kt)，只运行无害自定义 Payload/Finish，分别核对 native 身份、实际日志、GLR1 顺序和原实例 UI 回调。源代码、构建、主机测试和真机运行是不同证据；旧 fixture 的 native／多版本资格不算此次新 Diagnose 已通过，实际结果仍记录在原任务。

## 内存边界

当前编码器完整编码可达对象图并生成 ByteArray；接收侧完整组装后恢复对象。分片背压限制队列，不是流式对象解码。App 原对象关联在运行期保留；worker 副本、编码缓冲和引用索引会增加峰值。Ignore 和精简输入能降低不必要捕获，但不提供固定内存上限，也不自动分析 execute 的字段访问。此规范不引入 mmap、共享 static 或新的内存管理层。
