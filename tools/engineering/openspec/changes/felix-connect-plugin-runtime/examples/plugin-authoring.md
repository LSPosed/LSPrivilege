# 文本检查插件：开发者用法纵切

这是当前候选设计的完整调用链示例，不是已编译或可直接安装的插件。只包含文档内代码，不修改生产代码。没有v1 Flow/BackendSpec，也不使用kotlinx.coroutines Flow。后者是库类型，与已废弃的产品编排模型不同；本例不以流式能力作为前提。

## 0. 证据和语法状态

已有API：Operation、标记式Contribution、PluginContext、Operations.resolve、ExtensionPointName、ExtensionArea.extensions、OperationRef、Container、AttackDefinition/AttackSession、OperationOutcome及RunInfrastructureFailure。

当前设计目标但尚未落地：ExtensionPoint注解；Contribution的point/id参数；固定依赖构造注入；源码声明到标准DS/Feature的构建适配。本例将点ID显式放在ExtensionPoint注解中，是为闭合具名点声明提出的候选语法，不冒称现有API。MULTIPLE来自拟议扩展点基数枚举；不引入新的ALL同义枚举。编译适配应从同一声明产生点元数据，不要求另一份手工注册。

不虚构一个现成的自动ContainerMapper DSL。物理入口目前用已有Q→OperationOutcome形态，手写很小的边界适配，参数/返回映射只发生在这里。通用自动映射语法尚未确定，本例会计入这部分作者代码。

为展示现有成本，OperationRef保留当前生成的byContractId查表及显式cast；typed生成引用是可改进项，不伪装为已经存在的ScanRunRefs.run。

Kotlin包分别为scan-api的example.scan.api、两个贡献的example.scan.trailing/example.scan.todo、owner的example.scan.owner、caller的example.scan.caller，避免API与实现同包引入split-package。片段省略package/import：各实现导入example.scan.api.*及org.lsposed.lsprivilege.plugin.api.*，DTO导入kotlinx.serialization.Serializable，owner另导入org.lsposed.lsprivilege.generated.LSPrivilegeGeneratedOperationRefs。插件按下表分开编译，绝不把两个贡献放在一个插件来冒充独立安装。

| 工件/插件 | 作者维护的源码 | 依赖与职责 |
| --- | --- | --- |
| scan-api | Contracts.kt | 公共接口、点名、跨进程DTO；作为唯一共享API工件 |
| scan-trailing | TrailingSpacesCheck.kt | 依赖scan-api，贡献尾空格检查 |
| scan-todo | TodoCheck.kt | 依赖scan-api，贡献TODO检查 |
| scan-owner | ScanOperationsImpl.kt、ScanRunImpl.kt、ScanAttack.kt | 依赖scan-api与SDK，聚合服务及可执行任务 |
| Host/已有插件caller | LocalCaller.kt | 使用scan-api及已给定PluginContext |

四个逻辑插件身份/版本（api可作为owner Feature依赖工件）由构建工程发布为各自Feature；每个例子版本为1.0.0。Gradle依赖API及SDK，Kotlin序列化插件只处理下面DTO。最终DS XML、Manifest、Repository内容摘要、DEX、调用桥及边界编码由构建工具生成；Host在执行前选择精确内容版本。当前新Gradle打包DSL尚未定稿，本文不编造可复制的插件配置块，也不把构建集成算作零工作。

## 1. 点owner发布合同

Contracts.kt：点合同负责单项检查，聚合Operation有两个普通参数和普通List返回；只有物理输入/输出使用可传输DTO。

```kotlin
const val CHECKS_ID = "example.scan.checks"

@Serializable
data class Finding(val ruleId: String, val message: String)

@ExtensionPoint(id = CHECKS_ID, cardinality = MULTIPLE)
interface TextCheck {
    fun inspect(text: String): List<Finding>
}

val CHECKS = ExtensionPointName(CHECKS_ID, TextCheck::class.java)

@Operation(id = "example.scan.local")
interface ScanOperations {
    fun scan(text: String, includeTodo: Boolean): List<Finding>
}

@Serializable
data class ScanRequest(val text: String, val includeTodo: Boolean)

@Serializable
data class ScanReport(val findings: List<Finding>)

@Operation(id = "example.scan.run", domains = [ExecutionDomain.APP_UID])
interface ScanRun {
    suspend fun run(request: ScanRequest): OperationOutcome<ScanReport>
}
```

Finding标Serializable是因为它也出现在物理结果中；本地List返回本身不要求此注解。两个Operation的角色不同：ScanOperations是普通本地业务，ScanRun是Container入口适配，后者不是所有Operation必须模仿的形状。

## 2. 两个独立插件各贡献一个实现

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

新增第三个插件只需要再实现TextCheck并声明贡献。无需修改owner的实现列表或Host源码；新执行按管理选择得到新的适用集合，旧执行保持冻结集合。点名是业务合同、贡献id是稳定声明身份，不能由实现类重命名悄悄改变；精确版本及配置身份由Host补充，不要求作者拼进id。

## 3. owner聚合全部贡献

ScanOperationsImpl.kt先用现有、无歧义的具名点查询，不用尚未定稿的具名集合注入语法：

```kotlin
@Contribution
class ScanOperationsImpl(private val context: PluginContext) : ScanOperations {
    override fun scan(text: String, includeTodo: Boolean): List<Finding> =
        context.extensions.extensions(CHECKS)
            .flatMap { it.inspect(text) }
            .filter { includeTodo || it.ruleId != "todo" }
            .sortedBy { it.ruleId }
}
```

extensions的使用关系由context所属执行owner保持；每次查询都得到同一次冻结选择的完整集合，不构造第二套实例。业务排序由owner明确写在这里。任何一项抛异常时本次调用失败，本例不静默忽略；没有贡献时返回空列表，这是MULTIPLE允许空的合同，不表示必需的已选贡献丢失也可成功。

若未来已验证唯一具名点的集合注入，可把context替换为List<TextCheck>并去掉查询这一行；并不能因此省去排序/聚合业务。当前例子不为此强加另一种引用注解。

## 4. 普通调用者：两行

LocalCaller.kt中的业务方法体，context由Host或所属插件已有寿命提供：

```kotlin
val scanner = context.operations.resolve<ScanOperations>()
val findings = scanner.scan("TODO  ", includeTodo = true)
```

结果应为todo和trailing两项，按ruleId排序；includeTodo=false只返回trailing。没有Request包装、OperationOutcome、序列化、Container或物理进程创建。这是本地调用者的全部业务调用代码，不包含应用启动/上下文构造。

## 5. Container入口：显式参数与结果映射

ScanRunImpl.kt使用当前设计候选的固定依赖注入，减少保存context和resolve。若该能力尚未实现，同等行为可由现有PluginContext构造加一行resolve完成。

```kotlin
@Contribution
class ScanRunImpl(private val scanner: ScanOperations) : ScanRun {
    override suspend fun run(request: ScanRequest): OperationOutcome<ScanReport> {
        val findings = scanner.scan(request.text, request.includeTodo)
        return OperationOutcome.Completed(
            ScanReport(findings),
            ExternalEffectState.NONE,
        )
    }
}
```

该代码在目标进程运行；request展开和结果包装是这个Container入口的适配，不污染ScanOperations。构建工具只为明确的物理入口生成Q/R编码，Container负责发送Q、在worker解析OperationRef与冻结binding、调用ScanRun并解码结果。例子没有文件/native输入，不需要ResourceRef交付。

这是一个可推演的保守闭环，但仍要手写10行入口类和两个DTO。若要省掉入口类，须另行给出明确的声明式映射合同/生成方式；本例不把尚无语法的自动映射当作已经完成。

## 6. 接入现有AttackDefinition/AttackSession

ScanAttack.kt：保留原产品模型。文本输入代替ResourceProvider UI，让示例集中于请求的调用链；不新增旧Flow或流程编排DSL。任务发布到已存在的Attack扩展点。

```kotlin
@Contribution(point = "lsprivilege.attack", id = "example.scan.attack")
class ScanAttackDefinition : AttackDefinition<ScanRequest, ScanReport> {
    override val id = "example.scan.attack"
    @Suppress("UNCHECKED_CAST")
    override val operation: OperationRef<ScanRequest, ScanReport> =
        LSPrivilegeGeneratedOperationRefs.byContractId
            .getValue("example.scan.run").single() as OperationRef<ScanRequest, ScanReport>

    override fun open(context: PluginContext): AttackSession<ScanRequest, ScanReport> =
        ScanSession(operation)
}

class ScanSession(
    private val operation: OperationRef<ScanRequest, ScanReport>,
) : AttackSession<ScanRequest, ScanReport> {
    var text: String = ""
    var includeTodo: Boolean = true
    var outcome: OperationOutcome<ScanReport>? = null
        private set

    override fun getQ(): ScanRequest {
        if (text.isBlank()) throw AttackInputException("请输入待检查文本")
        return ScanRequest(text, includeTodo)
    }

    override suspend fun execute(container: Container): OperationOutcome<ScanReport> =
        container.execute(operation, getQ())

    override fun onResult(outcome: OperationOutcome<ScanReport>) {
        this.outcome = outcome
    }
}
```

本例没有Compose页面实现；实际产品接入仍需显式绑定对应AttackUiProfile或作者选择的允许模板，不能因为示例省去UI就让Host凭空生成默认流程。下节给的是Host已有生命周期中的调用草图，不宣称一个无UI profile的插件已能在当前完整产品启动。

## 7. Host的物理执行草图与冻结选择

Host在准备阶段绑定以下明确集合，不让业务作者手写DS target：ScanAttack→ScanRunImpl，ScanRunImpl→ScanOperationsImpl，ScanOperationsImpl的CHECKS→TrailingSpacesCheck与TodoCheck。各边按精确安装内容与配置身份固定；provider若有自己的依赖，以provider自己的caller配置解析。代码没有传递自定义collector来代替Host选择。

打开Attack时Host调用definition.open(context)，UI操作的是该session。用户点击运行后，Host才按显式选择创建APP_UID的物理Container，并调用session.execute。APP_UID不等于同进程：该验收需选择/启动实际worker进程，记录不同PID；若只是进程内实现则只能证明本地Container路径。

```kotlin
// 以下变量由Host生命周期提供，非插件作者重新实现：session、container。
// 真实Host还负责取消、运行占用与关闭；此处仅展开结果交接。
try {
    val outcome = session.execute(container)
    session.onResult(outcome)
} catch (failure: RunInfrastructureFailure) {
    // Host记录基础设施失败，不调用onResult，也不伪造Completed/Failed业务结果。
}
```

没有可交付业务终态的worker异常由Container转为RunInfrastructureFailure；本例不吞掉插件异常后返回空报告。Host无论成功、失败、取消都按执行owner协议清理worker/引用/保留；准入代理不能阻止SCR自发停用，在途资源仍遵循主设计的所有权规则。

实际物理链：session.getQ → Container编码ScanRequest → worker建立同一冻结插件集合 → 取得ScanRun → 注入本worker的ScanOperations → 本worker解析CHECKS两项 → 聚合得到ScanReport → Container交付OperationOutcome → session.onResult。Host预览得到的scanner对象不会被送进worker，worker不回读实时管理目录重新选择。

## 8. 生成与作者成本、暴露的设计缺口

| 角色/部分 | 非空、非纯注释行 |
| --- | ---: |
| 共享合同、点声明及DTO | 20 |
| 两个独立贡献 | 6 + 6 |
| 聚合服务 | 8 |
| 普通本地caller | 2 |
| Container边界适配 | 10 |
| AttackDefinition与Session | 27 |
| 作者/调用者小计 | 79 |
| Host结果交接草图（另计） | 5 |

代码统计按本文Kotlin代码块非空、非纯注释行计算；不计import/package/Gradle/Feature发布配置、Host基础设施、Compose页面和单元测试，因此不是完整可发行插件的总行数。共享合同只写一次，两个贡献插件分别统计，单次调用者与平台编排分开。

构建负责：点/贡献元数据、标准DS XML、普通class构造引用、typed准入桥、OperationRef索引、明确物理入口编码、Bundle Manifest/Repository摘要、Android DEX。Felix/SCR负责模块与组件；Host负责选择、完整集合Ready、执行寿命、物理进程和结果交接。作者不写这些实现，但这些不是零维护成本。

本例暴露的必要后续细化：

1. ExtensionPoint的具名ID和Contribution的point/id参数需要最终API与生成实现；不能只在演示里假设它们存在。
2. 现有生成OperationRef索引需要single+cast，不优雅。适合生成具名、带Q/R类型的引用，保留底层OperationRef类型；不能把dispatchKey硬写成方法名代替生成身份。
3. Container通用自动参数/返回映射尚无最终作者语法。当前最小可解释方案是显式边界类；本例显示其真实成本，为是否进一步生成提供依据。
4. 具名集合注入不能仅凭List<T>解决同接口多点；本例使用既有extensions(CHECKS)，不靠未定推断。
5. 发布配置和UI绑定尚未在新标准产物链贯通。此设计示例能核查作者调用链，不能当作已编译/安装/真机成功。

资格用例：两个独立包被发现但不构造；启动后两项都参与；B先C后Ready不漏项；同接口不同点不串项；local scan不编码；Container实际跨PID且只运行冻结版本；旧运行在新版本安装后结果不变；worker中断只产生基础设施事实；普通缓存Operation代理关闭后拒绝新调用。所有运行资格本轮NOT_RUN。
