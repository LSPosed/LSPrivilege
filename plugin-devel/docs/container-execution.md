# Container 执行边界与后端开发

本规范沿用现有 Container、对象图和 kRPC，不引入自动拆分、远程字段、共享堆或额外管理器。

## 执行位置

进入 Container 后，普通代码、普通辅助方法和第三方库调用都在 worker 执行。JNA/JNI 同样在调用发生的进程执行；它们不是自动回 Host 的特殊入口。只有经过 SDK 打包改写的 `Container.Callback` suspend 成员调用才返回本次发起侧的原接收对象。Attack 的发起侧是 App/Host；通用 Container 不把“发起侧”固定成某个进程名。

Callback 方法体中的普通代码仍在发起侧执行，包括它再调用的第三方库或 native 函数。`withContext(IO)` 只换线程，不换进程。App 中直接调用未进入 Container 的普通方法也仍在 App；“普通代码在 worker”不是全局规则。

Callback 的路由绑定在接收实例的精确运行环境，不由协程上下文判断。第三方线程或自行启动的协程调用同一个 worker 实例，仍回到本次发起侧的原实例。worker 准备尚未完成、原接收者未被捕获或运行已经结束时，调用明确失败，不转而执行 worker 方法体，也不改用后续运行。App 原对象仍可按普通 Kotlin 规则使用，不因 worker 结束而失效。

Host 在 Main 读取一次 executeParam，将选中 definition 和参数捕获进原 Container。配置与执行 UI 使用 App 原实例；worker 是恢复副本，未标注字段修改不会自动同步 App。Callback 在发起调用上下文执行，当前 Attack 链回到 Main；重 I/O 应在 Callback 内切适当线程，仍属于 Host。

## 作者约定

- 在 worker 内构造、使用和释放 worker 资源，尤其 JNA proxy、JNI/native 指针、打开文件及有线程/进程归属的客户端。不从 App 捕获已打开的 native 对象，也不通过 Callback 返回指针给另一进程解引用。库的标准 close/free 规则仍由作者遵守。
- Host 专属 UI、交互等待器及缓存字段使用 `@field:Container.Ignore`。实例副本不执行构造器，被排除字段为 JVM 默认值（引用 null、数值零、布尔 false），即使 Kotlin 声明非空也不例外。static 标注被 SDK 拒绝；object/companion 的本地初始化不受控制。
- 访问 Host 专属对象，优先在原实例提供语义完整的 Callback，例如提交结果、请求确认。不要按“外部类/第三方库”一律转发，也不要给每个字段包远程 getter/setter。
- 输入通过 executeParam 明确读取；执行中的临时数据尽量使用局部变量。大数据沿已有资源/文件载荷路径，不无意捕获整个 UI 控制器。Ignore 排除字段边，不会阻止同一对象经其他字段或参数被传输；参数/返回图同样适用排除规则。
- static/object 的状态属于实际进程和定义类加载器。worker 库统计留在 worker；需要 App 汇总时在 Callback 中更新 App 统计。不能按类名把不同插件版本的统计合并成全局实例。
- 回调仍有进程通信与挂起成本；按业务进度批量报告，不逐 native 指令回调。遵守原取消机制，用 finally 清理交互和业务资源；不要自动重试有副作用的回调。

## 完整 Android 后端示例

以下是文档示例，不是新增示例工程或测试插件。使用现有 SDK/KSP/Compose 与作者声明的 JNA 依赖；包身份、presentation 和目标配置仍走唯一 SDK 入口。代码在 Android 源集中使用系统 libc 的 getpid，避免假定 Windows 也有同名库。自带 native 库继续使用原插件打包与精确加载路径。

输入、结果、UI、确认取消、worker native 调用和 Host 结果发布均在下例串起。示例无 Serializable、RPC 接口、AttackSession 或 Container 注入。文案用简单中英分支演示读取 Compose 可观察语言，实际作者可换成自己的资源库。

```kotlin
package example.nativeprobe

import android.os.Process
import androidx.compose.runtime.*
import androidx.compose.material3.*
import androidx.compose.ui.platform.LocalConfiguration
import com.sun.jna.Library
import com.sun.jna.Native
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import org.lsposed.lsprivilege.plugin.api.Container
import org.lsposed.lsprivilege.plugin.api.Contribution
import org.lsposed.lsprivilege.plugin.api.host.extensionpoint.attack.*

@Contribution(name = "Native process probe", description = "Run a native call in the selected worker.")
class NativeProbe : AttackDefinition<Boolean, Int> {
    interface LibC : Library {
        fun getpid(): Int
    }

    private class Ui {
        var confirmFirst by mutableStateOf(true)
        var question by mutableStateOf(false)
        var message by mutableStateOf("")
        var workerPid by mutableStateOf<Int?>(null)
        var answer: CompletableDeferred<Boolean>? = null
    }

    @field:Container.Ignore private val ui = Ui()
    @field:Container.Ignore override val status = MutableStateFlow(
        AttackStatus(AttackStatusKind.Available)
    )
    private val appPid = Process.myPid()

    override val id = "example.native-probe"
    @get:Composable override val name: String
        get() = if (LocalConfiguration.current.locales[0].language == "zh") "Native 进程检查" else "Native process probe"
    @get:Composable override val description: String
        get() = if (LocalConfiguration.current.locales[0].language == "zh") "在 worker 调用 libc，结果回到 App。" else "Call libc in the worker and report to the App."
    override val executeParam: Boolean get() = ui.confirmFirst

    @Composable override fun ConfigurationContent() {
        Text("Confirm before running / 执行前确认")
        Switch(ui.confirmFirst, onCheckedChange = { ui.confirmFirst = it })
    }

    @Composable override fun Content() {
        Text(ui.message)
        ui.workerPid?.let { Text("Worker PID: $it") }
        if (ui.question) {
            AlertDialog(
                onDismissRequest = { ui.answer?.complete(false) },
                text = { Text("Continue? / 是否继续？") },
                confirmButton = {
                    TextButton(onClick = { ui.answer?.complete(true) }) { Text("Continue / 继续") }
                },
                dismissButton = {
                    TextButton(onClick = { ui.answer?.complete(false) }) { Text("Cancel / 取消") }
                },
            )
        }
    }

    override suspend fun execute(param: Boolean): Int {
        if (param && !confirm()) throw kotlinx.coroutines.CancellationException("User declined")
        currentCoroutineContext().ensureActive()
        report("Calling native / 正在调用 native")
        // 在 worker 加载和调用；不把 JNA proxy 保存到 App 字段或作为结果返回。
        val libc = Native.load("c", LibC::class.java)
        val pid = libc.getpid()
        check(pid != appPid)
        currentCoroutineContext().ensureActive()
        publish(pid)
        return pid
    }

    @Container.Callback
    private suspend fun report(message: String) {
        check(Process.myPid() == appPid)
        ui.message = message
    }

    @Container.Callback
    private suspend fun publish(pid: Int) {
        ui.workerPid = pid
        ui.message = "Completed / 已完成"
    }

    @Container.Callback
    private suspend fun confirm(): Boolean {
        val pending = CompletableDeferred<Boolean>()
        ui.answer = pending
        ui.question = true
        return try {
            pending.await()
        } finally {
            ui.question = false
            ui.answer = null
        }
    }
}
```

系统 libc 的这个调用没有作者分配的 native buffer 需要 free。换成持有 native 资源的库时，在 worker 的 use/try-finally 中使用其正式释放 API；不要照着此例漏掉资源清理。协程取消不会普遍打断正在阻塞的 JNI/JNA 函数；需使用该库提供的中断机制，不承诺注解自动提供 native 抢占取消。

Host 继续使用原调用，作者不写它：

```kotlin
val param = definition.executeParam
container.execute { definition.execute(param) }
```

## 真实 Diagnose 核对

本次为源码与已有证据核对，没有新建测试或重跑设备用例。

- [DiagnoseAttack](../../bundled-plugins/diagnose/src/main/kotlin/org/lsposed/lsprivilege/firstparty/diagnose/DiagnoseAttack.kt)：UI State、status、准备锁均 Ignore；execute 断言 worker PID，普通调用 DiagnoseOperation.run；prepareApp 明确 Callback 且只切 IO，publishReport Callback 更新 App 原状态。prepareApp 是刻意进行 Host 服务准备，不应因为名字含 prepare 就迁到 worker。
- [DiagnoseUiLifecycleDefinition](../../bundled-plugins/diagnose/src/main/kotlin/org/lsposed/lsprivilege/firstparty/diagnose/DiagnoseUiLifecycleDefinition.kt)：status/finished 为 Ignore，执行回调更新原实例；参数读取及进程/线程断言仍沿真实调用链。
- [DiagnoseContainer.verifyLateNative](../../bundled-plugins/diagnose/src/androidMain/kotlin/org/lsposed/lsprivilege/firstparty/diagnose/DiagnoseContainer.kt)：JNI/JNA callable 在 container.execute 内调用，校验 worker PID、版本路径和各版本统计；没有被 Callback 包装成 Host native 调用。底层 callable 的实现继续沿原插件材料与类加载链。
- 上述调用位置符合本规范。appPid 等普通值字段有意传给 worker 做诊断，不应一律加 Ignore。已有 native/多版本证据只证明原具名路径，文档示例没有独立编译或设备执行记录，不能当作新 native 资格通过。

## 内存边界

当前编码器完整编码可达对象图并生成 ByteArray；接收侧完整组装后恢复对象。分片背压限制队列，不是流式对象解码。App 原对象关联在运行期保留；worker 副本、编码缓冲和引用索引会增加峰值。Ignore 和精简输入能降低不必要捕获，但不提供固定内存上限，也不自动分析 execute 的字段访问。此规范不引入 mmap、共享 static 或新的内存管理层。
