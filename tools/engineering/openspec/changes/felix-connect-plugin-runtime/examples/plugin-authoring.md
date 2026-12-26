# 通用lambda Container与插件贡献：完整调用链设计示例

本例是设计文档中的完整目标用法，不是独立可执行example工程，也不代表新默认直连链已实现或验证。真实测试业务统一放bundled-plugins/diagnose，不将本例整套改名搬入；独立Provider保持真实插件。普通业务声明到Android产物已有局部构建资格，通用Container与完整Host调用链仍待验证。它取代先前手写ScanRun、ScanRequest/ScanReport及OperationRef查表的示例；没有v1 Flow/BackendSpec，也不依赖协程Flow。Container是通用执行环境，不是Operation专用执行器。

## 0. 作者只需要知道的模型

- 普通接口/Operation照常本地调用，扩展点由多个贡献实现。
- 跨进程写`container.execute { ... }`；lambda可调用任意目标环境可执行的普通方法，不要求Operation注解。
- 原返回类型直接返回。普通数据类不写Serializable、不手写传输DTO、方法引用或入口类。
- 工具生成代码入口、捕获/返回映射；对象图交成熟库。捕获值是副本，SDK运行句柄按冻结身份在目标环境重绑定，不是共享Host堆。

Operation、ExtensionPoint、Contribution明确区分业务能力、扩展合同和具体贡献；普通内部接口不自动发布。已有SDK包含这些业务标记及PluginContext/resolve/具名extensions入口；通用lambda Container与下面精简的Attack合同尚待接线，不能把完整片段当当前可运行产品。默认作者不重复写Component/Activate/Reference，薄适配把明确发布列表与构造事实写入同源声明目录，Host从精确Bundle/revision加载生成定义并交caller私有Koin；默认不经DS服务中转。

## 1. 插件与文件

| 工件 | 源码/包 | 依赖 |
| --- | --- | --- |
| scan-api | Contracts.kt，example.scan.api | SDK |
| scan-trailing | TrailingSpacesCheck.kt，example.scan.trailing | scan-api |
| scan-todo | TodoCheck.kt，example.scan.todo | scan-api |
| scan-owner | ScanOperations.kt、ScanAttack.kt，example.scan.owner | scan-api、SDK |
| Host或另一个插件 | 调用片段 | scan-api、scan-owner的公开Operation类型、SDK |

各实现导入example.scan.api.*与org.lsposed.lsprivilege.plugin.api.*；省略package/import，不把API和实现放同包。两个检查插件各自构建和独立安装。标准Feature/Repository描述与平台工件由成熟构建集成生成，业务声明只薄投影为明确目录及definitionProvider入口；显式高级DS输入单独保留；作者维护正常项目身份和依赖，不另写组件类名注册清单。通用lambda需要工具编译其来源模块；标准Android构建入口已有实现；Container执行适配尚待资格，不把KSP声明翻译当lambda body转换，也不编造已发布插件版本。

## 2. 共享合同：一个扩展点、普通数据类

```kotlin
const val CHECKS_ID = "example.scan.checks"

data class Finding(val ruleId: String, val message: String)

@ExtensionPoint(id = CHECKS_ID, cardinality = MULTIPLE)
interface TextCheck {
    fun inspect(text: String): List<Finding>
}

val CHECKS = ExtensionPointName(CHECKS_ID, TextCheck::class.java)

```

Finding既可本地使用，也作为lambda结果跨进程返回，不加Serializable/Parcelize/ForyStruct等传输标记。无参缺失的val data class是codec必测正例，不以拒绝它算通过。

## 3. 两个独立contribution

TrailingSpacesCheck.kt：

```kotlin
@Contribution(point = CHECKS_ID, id = "example.scan.trailing")
class TrailingSpacesCheck : TextCheck {
    override fun inspect(text: String): List<Finding> =
        if (text.endsWith(" ")) listOf(Finding("trailing", "存在尾空格"))
        else emptyList()
}
```

TodoCheck.kt：

```kotlin
@Contribution(point = CHECKS_ID, id = "example.scan.todo")
class TodoCheck : TextCheck {
    override fun inspect(text: String): List<Finding> =
        if ("TODO" in text) listOf(Finding("todo", "包含TODO标记"))
        else emptyList()
}
```

新增第三个贡献不修改owner实现列表或Host源码；新执行采用新管理选择，旧执行保持冻结集合。

若TodoCheck另实现内部DebugDetails接口，发布列表仍只有已声明的TextCheck；不自动发布DebugDetails。接口导出和服务发布是两件事，薄适配不据此控制包可见性。一个实现有多个已声明合同但意图不明确时，用point等现有明确选择信息消歧，不把所有接口一起发布。此说明不增加作者默认代码。

## 4. 聚合服务：沿用现有具名点查询

```kotlin
@Operation(id = "example.scan.local")
class ScanOperations(private val context: PluginContext) {
    suspend fun scan(text: String, includeTodo: Boolean): List<Finding> =
        context.extensions.extensions(CHECKS)
            .flatMap { it.inspect(text) }
            .filter { includeTodo || it.ruleId != "todo" }
            .sortedBy { it.ruleId }
}
```

Operation只在实现上标一次，不拆接口、不加Contribution；调用者编译依赖其公开具体类型。框架负责实例化/注入，业务实例归调用者持有；整个对象图不可达后按JVM/ART GC回收，不再为final/suspend方法生成关闭准入桥，也不要求call块。现有对象及其冻结依赖不因管理变化而强制失效；具体框架持有关系仍须验证。此处保留既有具名点查询；唯一类型点可简化为`context.extensions<TextCheck>()`，多用途歧义仍显式指定点，不靠类型猜选择。

排序/过滤是业务代码；SDK负责完整固定集合与服务使用关系，不让owner手写OSGi引用释放。某贡献抛异常时本例直接失败，不忽略；MULTIPLE空集合可返回空，但已选必需贡献丢失不能静默缩短集合。

## 5. 普通调用与Container调用

本地两行，无编码、无进程创建：

```kotlin
val scanner = context.operations.resolve<ScanOperations>()
val local = scanner.scan("TODO  ", includeTodo = true)
```

显式跨进程，仍调用同一个普通方法：

```kotlin
val input = "TODO  "
val includeTodo = true
val workerContext = context
val remote: List<Finding> = container.execute {
    val scanner = workerContext.operations.resolve<ScanOperations>()
    scanner.scan(input, includeTodo)
}
```

input/includeTodo是捕获快照；workerContext是已知SDK句柄，工具/运行时按冻结caller身份重绑定为worker Context，不序列化App runtime。worker取得自己的scanner和两项贡献，Host scanner实例不会被复制或远程代理调用。两次结果都应包含todo和trailing，排序一致；includeTodo=false只留下trailing。

捕获已有SDK Operation实例也应通过已知身份适配重绑定，但不能假装它把原业务对象可变状态搬过去；需状态时传普通数据。示例在body里resolve让执行位置最清楚，并非限制必须这么写。

Container完全不依赖Operation的例子：

```kotlin
fun wordCount(text: String): Int = text.split(' ').count { it.isNotEmpty() }

val count: Int = container.execute {
    val normalized = "one  two".trim()
    wordCount(normalized)
}
```

结果是2。wordCount无需任何注解；lambda多语句、局部变量和普通库调用照常。普通/suspend方法、可空/泛型返回按同一工具链资格验证，不是只许一条Operation调用的DSL。

## 6. Attack入口同步减负

旧AttackDefinition<Q,R>.operation及AttackSession.getQ不是通用Container的前提，不能在别处强迫作者补RootOperation。候选SDK合同如下（SDK代码，不算每个插件作者手写成本）：

```kotlin
interface Container {
    suspend fun <R> execute(block: suspend () -> R): R
}
interface AttackDefinition<R> {
    val id: String
    fun open(context: PluginContext): AttackSession<R>
}
interface AttackSession<R> {
    suspend fun execute(container: Container): R
    fun onResult(result: R)
}
```

与资源选择相关的既有业务入口在正式API中按需保留；这里只列本例需要的最小合同。UI类型从Q/R调整为结果R及实际session的preparation状态，同批接线，不把旧强制Q留作隐藏负担。业务确需OperationOutcome时可令R为该类型，Container不替业务猜副作用状态。

插件作者写：

```kotlin
@Contribution(point = "lsprivilege.attack", id = "example.scan.attack")
class ScanAttackDefinition : AttackDefinition<List<Finding>> {
    override val id = "example.scan.attack"
    override fun open(context: PluginContext) = ScanSession(context)
}

class ScanSession(private val context: PluginContext) : AttackSession<List<Finding>> {
    var text: String = ""
    var includeTodo: Boolean = true
    var findings: List<Finding>? = null
        private set

    override suspend fun execute(container: Container): List<Finding> {
        if (text.isBlank()) throw AttackInputException("请输入待检查文本")
        val input = text
        val include = includeTodo
        val workerContext = context
        return container.execute {
            workerContext.operations.resolve<ScanOperations>().scan(input, include)
        }
    }

    override fun onResult(result: List<Finding>) {
        findings = result
    }
}
```

预先取局部值是在示例中明确输入快照，避免隐式捕获整个UI session；不是要求所有lambda作者手拆DTO。捕获this若只是普通数据图可按图映射，若间接包含平台对象则给出具体路径/适配需求，不静默剪掉字段或把有副作用getter提前到Host。

## 7. Host、生成工具与物理证据

Host创建session，用户点击运行后才提供所选Container，调用session.execute并将正常返回交给onResult。此Container仍不进入PluginContext。传回的body异常与RunInfrastructureFailure分开记录；不把worker死亡变成空List，不在失败时调用onResult。Host负责运行占用、取消和finally后的资源收尾。示例不实现Compose页面；实际产品必须绑定作者UI profile或明确模板，不能以缺少UI冒充可运行完整App。

准备固定：owner版本、两项贡献的精确工件/配置、所有调用方及provider自己的binding、lambda来源代码及类型表。通用Container不要求root Operation；平台已有模块依赖/冻结选择提供执行闭包，生成入口只是代码定位。未调用插件服务的普通lambda不需虚构一个Operation或插件扩展点。

以下为IR候选路径，不是作者使用Container的强制构建要求；运行时/打包字节码路线在主设计§10的M2比较，作者接口及验收保持一致。源码lambda → Kotlin IR转换生成入口/捕获布局 → JVM字节码或D8/R8工件 → 执行消息的入口ID+精确工件身份+捕获图 → worker装载同版本代码并重绑定SDK句柄 → 新协程运行body → 编码原R或交付异常。KSP只做必要业务声明、发布选择与构造投影，不能把lambda body转换藏在KSP名下；不直接序列化Android SerializedLambda。

对象图首选资格候选Kryo，开启references，捕获整体成图以保留跨捕获别名/环。无参缺失/final字段的重建路径仍需release真机资格；不是宣称反射万能。类型ID使用精确Class与冻结工件，不能同名类串版本。SDK句柄和资源专用适配不由通用反射猜测；其他普通业务对象不要求作者添加注解。

实际跨进程必须观察Host PID与worker PID不同；APP_UID标签本身不证明这一点。worker不回读实时目录，不传Host continuation/Job；取消是合作stop，不保证强杀时finally执行。mutable捕获在worker修改不会自动写回Host，需返回修改后的值。不存在有副作用任务的自动重试或无声本地fallback。异常按envelope来源区分，body抛同名基础设施异常仍属body失败；取消/正常返回竞态由执行owner只交付一次，等待方取消后仍跟踪worker终结与资源清理。

## 8. 成本与资格边界

不再有ScanRun接口/实现、ScanRequest/Report、OperationRef查表/cast、OperationCalls或Serializable。这些内部运输结构由工具/成熟对象图库承担；不是把同样的作者代码换名藏到另一个文件。

| 部分 | 行数 |
| --- | ---: |
| 共享合同/扩展点/普通数据 | 7 |
| 两个独立贡献 | 6 + 6 |
| 聚合服务 | 8 |
| 普通caller | 2 |
| 直接Container调用演示 | 7 |
| AttackDefinition/Session（已含Container调用） | 23 |
| 主链含Attack与普通caller（不重复计直接Container演示） | 52 |
| 非Operation能力演示，另计 | 5 |
| SDK接口，非插件作者代码 | 11 |

代码计数只统计Kotlin块非空非纯注释行；SDK接口块另计，通用能力演示与插件主链分列；不包含import/package、构建发布、UI、测试和Host实现。选定的执行适配、SDK身份适配与类型表是实际自研成本；若采用IR路线，其编译器插件也计入成本，Kryo/Fory都不能自动消除它们。

未验证项必须如实列出：literal/已存函数值/方法引用/第三方预编译lambda的覆盖，Kotlin编译器升级及插件组合，Android release-minified对象图、无参缺失data class、同FQN双版本、返回异常、取消及外部资源适配。普通body不受Operation白名单限制；尚未解决的函数值来源不得以“拒绝加载成功”计入任意lambda支持。该完整示例的Container/进程/设备链仍NOT_RUN；已执行的业务声明生成、标准发行及主机DS资格只按各自范围记录在gl-luo.1。
