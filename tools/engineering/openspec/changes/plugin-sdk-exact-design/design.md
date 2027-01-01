# SDK exact design：typed proxy、AttackSession、Resource 与 Container

> 本轮重审入口：用户已允许调用者API变化、忽略迁移成本，要求最大采用成熟标准；[标准化重设计草案](../felix-connect-plugin-runtime/design.md)定点重审本文的Operation/贡献生成、分发协议、构造限制、binding实现及framework粒度。相关旧机制不能作为新方案需求；真实业务不变量仍按需求来源判断。草案尚待裁定，生产实施暂停，本文既有实现/验收沿革不被改写。 最新用户纠正进一步以通用Container.execute(lambda)取代Operation-only root；生成入口/捕获/原R映射、不强制Serializable及Attack/session去root/Q的候选合同见该草案§4。本文相反的旧root/固定参数合同仅保留沿革，不得反向约束本轮设计。

<a id="sdk-exact-design"></a>

## 0. Authority 与状态

本设计细化 [P-BACKEND-X-002/决策06](../plugin-architecture/design.md#p-backend-x-002-decision-06)，模式为 **CDA EVOLUTION**。它拥有既有公开 SDK class/interface、生成合同、manifest 和插件开发体验；Host 物理实现只在host-integration-exact-design细化。较新用户裁定由 [complete-plugin-host-non-ui](../complete-plugin-host-non-ui/design.md#complete-plugin-host-non-ui) 拥有以下增量差异：以`PluginLocalization`取代未完成的`PluginMessages`占位，补`ArtifactStore`/`PluginStorage`/`PluginFiles`/scoped DataStore等此前已批准但未落地的Context面，扩Resource/Artifact/Exporter合同，增加exact `PluginProxy`动态Operation、contract/runtime唯一owner与SDK发布合同。2026-12-21 用户恢复两项此前被错误覆盖的约束：Resource按contract identity分类并可显式转换；Operation只允许本地调用，Container在目标容器内实例化冻结的Operation闭包，跨进程转发由Operation声明者显式包装，KRPC是独立工具。codec/migration细化和转发实现所选wire都不是原话自动决定的；其当前处置见[需求账本](../plugin-architecture/design.md#current-requirements-ledger)。除此之外typed proxy、Attack/Container、普通Contribution factory、exact binding、可信插件自由和无public Service locator仍以本文为权威；新change不得借增量恢复已删除表面。

实现状态更新（`f953ab22`）：SDK API 及 Android Host path 已落为不带代际 package 名的合同与实现；旧 v1 API/loader 和 Java API 已删除。typed Operation proxy、Attack/Provider/ResourceLibrary、通用 activation 与 AppUid `PreparedPluginRun` execution path 已实现。Android Provider 真实运行、AVD、Shizuku 与 Desktop 仍 `NOT_RUN`。旧草案的结构命名仅作沿革，不能作为当前 package/API 定义。具体源码与门禁见[Host exact design](../host-integration-exact-design/design.md#0-authority-与状态)和[当前 UML](../../../../../docs/development/full-process-uml.md#global-current-view)。

实现状态更新（2026-12-15）：SDK 公开合同未因本轮改变。Host JVM
测试现证明普通外部插件通过 exact Attack/UI bindings 使用同一
`AttackSession` 与 Container snapshot；Attack UI profile 可跨安装贡献并按
exact refs 选择，Provider 只在被请求准备时打开，关闭会取消并等待 handle
自己的准备任务。Activation 的 domain 精确版本选择、runtime/store 重建恢复及
所选 Provider 卸载后不回退均有 JVM 集成测试。fake launcher 不证明物理
RunHost 执行；Android Provider 的既有 AVD 证据只限 Diagnose vertical slice。
Shizuku、Desktop、外部导入 UI、真实 43499/Extractor 与冷启动后的 resource
selection 仍未由本轮验证。

## 1. 最小公开类型

### 1.1 plugin-devel:api

| 类型 | 唯一职责 |
|---|---|
| @Operation | 标记单函数或整类 Operation 合同/实现。 |
| @ExtensionPoint | 标记普通接口为 SINGLE/MULTIPLE EP。 |
| @Contribution | 标记普通实现或显式实例工厂。 |
| PluginContext | 提供普通插件能力；不含 Container。 |
| Operations | 按 caller/domain binding 返回 typed proxy。 |
| Extensions | 解析 single/all ordinary contributions。 |
| OperationRef<Q,R> | 生成的稳定 Operation 引用。 |
| OperationOutcome<R> | Operation 的业务终态；Host cleanup 不改写。 |
| RunInfrastructureFailure | Container 未能交付业务终态时报告给 session/UI 的基础设施事实，不是 R 或 OperationOutcome。 |
| PluginInstallationRef | 精确引用一个已安装插件版本。 |
| ContributionRef | 精确引用一个 contribution。 |
| PluginProxy | Custom/高级调用者面向精确安装版本的代理组。 |
| AttackDefinition<Q,R> | Host 全局 Attack EP contribution。 |
| AttackSession<Q,R> | core preparation、Q、Container 编排和最终 R callback。 |
| AttackInputException | 可修正的 preparation 输入错误。 |
| Container | Host 绑定的 physical run bootstrap；在目标容器内装载并实例化冻结的 Operation 闭包。 |
| ExecutionDomain | Android 首批精确值为 APP_UID / SHIZUKU_SHELL；Desktop 不预占枚举值。 |
| ResourceRef<T> / ResourceType<T> | typed indexed resource 身份与类型。 |
| ResourceCodec<T> | 非默认格式的可选 codec contribution。 |
| ResourceMatcher<T> | type owner 对查询/导入候选做语义匹配；不决定物理索引。 |
| ResourceCrudHooks<T> | create/update/delete 的 type-owned validation/normalization 与 commit 后观察；不接管 Host transaction。 |
| ResourceLibrary | typed resource query/CRUD/import/copy。 |
| ArtifactRef / ArtifactStore | 大文件 ingest/open/materialize。 |
| PluginStorage | scoped FileSystem 与 install/data/cache。 |
| PluginFiles | 读取 manifest 声明的包内文件。 |
| NativeLoggerBridge | native callback/fd 到插件 Log4j2 Logger。 |

目标 PluginContext：

~~~kotlin
interface PluginContext {
    val operations: Operations
    val extensions: Extensions
    val resourceLibrary: ResourceLibrary
    val artifacts: ArtifactStore
    val storage: PluginStorage
    val files: PluginFiles
    val settings: DataStore<Preferences>
    val logger: Logger
}
~~~

settings 是 Host scoped 的便捷入口，不是唯一持久化方式。插件可以用 storage 自行建立 JSON、Room、DataStore 或其他数据库。

### 1.2 plugin-devel:ui-api

| 类型 | 唯一职责 |
|---|---|
| LocalPluginContext | Host 在插件 Compose 树注入同一 Context。 |
| AttackUiProfile<Q,R> | 一套可切换的 preparation UI 与 runtime overlay。 |
| AttackUiScope<Q,R> | 暴露 core state、运行请求、业务 outcome 与基础设施失败观察，不暴露 worker/native 直跑入口。 |
| ResourceProvider<T> | 按需 UI 完成后输出普通 T。 |
| ResourceProviderScope<T> | publish(T)；不保存、不索引、不选择。 |
| ProviderDefinition<T> | 普通 MULTIPLE contribution；提供稳定来源身份、展示信息与按需 ResourceProvider factory。 |
| ResourceSelector<T> | 组合 existing/import/providers，保存 T 并返回 ResourceRef。 |
| ResourceEditor<T> | type owner 提供的 Compose editor；提交仍走 ResourceLibrary 并处理 revision conflict。 |
| MinimalRunLog | SDK/Host 提供的按 run/plugin 过滤最简日志 Compose 组件。 |

不存在全局 PluginUi、ProviderContribution、Provider registry 或 nested ExtensionArea。Tool 默认无 UI；需要界面时以独立具名 EP contribution 获得入口。

### 1.3 Generated SPI

KSP/Gradle 生成 GeneratedPluginModule、contract/shape descriptor、本地typed proxy/dispatcher、instance/factory binding、Container root bootstrap所需的边界metadata、Resource contract/type descriptor、codec supported-contract facts、converter source/target facts、默认 codec、Compose/Fluent accessor 与 contracts.jar。作者不手写这些类型。普通Operation不得因为形状可编码就生成透明remote proxy或通用transport adapter；只有显式Container root边界和声明者自带的forwarding implementation拥有各自的wire metadata。Host在运行插件构造器前即可从generated descriptor/manifest核验codec/converter contract声明；实际实现只能符合该声明，不能在运行时扩张。Generated SPI 是 Host/loader 消费面，不是普通插件开发 API。

## 2. Operation 声明、实例与代理

### 2.1 支持形态

@Operation 可以作用于顶层函数、普通类实例成员、Kotlin object/companion、JVM @JvmStatic，也可以把整个 class/interface 作为合同。普通与 suspend 函数保持原形；生成层不得统一包装成 Call 或强迫 caller 染色。

普通类实例必须有明确来源：

~~~kotlin
@Contribution
class Backend43499Operations(
    private val context: PluginContext,
)
~~~

或者由 @Contribution factory 绑定插件已有实例。Host 自动构造只使用该 contribution 声明允许的 SDK 参数；仅给某个成员加 @Operation 不得触发隐式无参反射构造。static/object/companion 无实例装配。

### 2.2 调用

~~~kotlin
val extractor = context.operations.resolve<ExtractorOperations>()
val document = extractor.extract(request)
~~~

该proxy只调用当前进程或当前Container runtime中已经实例化的binding；普通caller不知道插件版本，也不知道实现是否在内部主动转发。Host 在准备期先建立 isolation domain，根为用户选定的精确 Attack contribution/installation 与 Host domain ID；然后解析并激活该 caller 的 Operation/Extension bindings，之后才创建 AttackSession 与 Provider UI。没有 binding 或有歧义时，activation 失败并由 Host 报告；不把搜索/选择/错误处理交给每个插件。运行开始时只冻结已激活 binding 集合，不再临时搜索或按加载顺序解析。Host/KSP不得把一次普通proxy调用自动转换为另一个process或physical run。

Custom 可以列出已启用安装版本，以 PluginInstallationRef 获取精确 PluginProxy，再调用其公开 Operation。它不通过反射后门访问未发布实现。

### 2.3 合同与兼容

contract class/interface 是唯一权威；descriptor 与 contracts.jar 从它生成，不手写第二份合同。contract identity 来自声明处显式的稳定 contract ID（未显式声明时由生成器基于声明的 module/package/owner/name 形成稳定默认 ID）；插件版本号不参与兼容推断。

Canonical shape 是方法签名集合的规范化表示：对可见方法按稳定 dispatch key 排序；每项包含 Kotlin 可见名、JVM 名、普通或 suspend、参数和返回类型的 canonical type name、以及 static/object/companion/instance 形态。单函数 contract 只含该函数；whole-class contract 含其公开合同方法集合。dispatch key 由 contract ID、Kotlin 可见名、JVM 名及擦除后的 JVM descriptor 生成，重载因此可区分。形状相同则合并；相同 ID 不同形状冲突。OperationRef 指向生成的 contract ID + dispatch key；代理直接按该身份分派，不按反射顺序或插件加载顺序选择实现。

生成代理保留原方法签名（包括普通/suspend）；代理的入口只查当前 caller/domain 已激活的 binding，再将调用交给对应 dispatcher。方法集合增加或签名变化会改变 whole-class shape；需要增加功能时使用新的单函数 contract。作者可在不改签名时显式更换 contract ID 以表示不兼容语义。

合同工件可来自本地 JAR、任意 Maven repository、源码 included build 或 .glplugin.zip 提取，不要求 Maven Central，也不要求复制依赖插件全部源码。

## 3. Extension Point 与 contribution

EP 是带 @ExtensionPoint(cardinality) 的普通接口，contribution 是带统一 @Contribution 的普通实现/工厂。ExtensionArea 保持平坦；“Attack 拥有 Provider EP”表示 contract/identity 所有权，不产生 child registry。

SINGLE 的多个有效实现是 Host activation conflict；MULTIPLE 返回当前 caller/domain 所有有效 contributions。不同 caller 可在同一 isolation domain 将相同 contract 绑定到不同实现。extension object 使用普通对象/Compose 生命周期；SDK 不添加统一 close/fact/verdict。

## 4. AttackDefinition、AttackSession 与 UI

目标合同：

~~~kotlin
@ExtensionPoint(cardinality = MULTIPLE)
interface AttackDefinition<Q : Any, R : Any> {
    val operation: OperationRef<Q, R>
    fun open(context: PluginContext): AttackSession<Q, R>
}

interface AttackSession<Q : Any, R : Any> {
    fun getQ(): Q
    suspend fun execute(container: Container): OperationOutcome<R>
    fun onResult(outcome: OperationOutcome<R>)
}
~~~

`execute` returns `OperationOutcome<R>` only when business execution returns one; an infrastructure interruption escapes as the one public exception form `RunInfrastructureFailure` and is observed separately by the Host-owned run/UI observation surface. `RunInfrastructureFailure` is a public `Exception` carrying a message and optional cause. Container creates/throws it when it cannot deliver an OperationOutcome; AttackSession.execute propagates it without translation or swallowing; Host catches this exact type at the `AttackSession.execute` call boundary, releases run occupancy and exposes it to the current AttackUiScope. `onResult` accepts only a delivered `OperationOutcome<R>` and is never called for infrastructure failure. This uses normal exception propagation rather than a result union, callback channel or synthetic outcome.

AttackDefinition 提供稳定 attack identity、root Operation 和 session factory。AttackSession 是 core preparation owner；UI profile 只读取/修改 core 声明的状态，不另建 Q authority。Host 只列 Attack contributions、完成 domain activation、创建 session、呈现插件提供或明确选用的 UI profile/最简 Host 模板、提供统一运行按钮并在运行前绑定 Container。

getQ() 返回一个完整 Q；可修正错误抛 AttackInputException，Host 保持 preparation page。Payload/Finish 属于 Q 并传入 Operation。execute(container) 默认模板可调用 root Operation，但 core 可编排多个 Operation、内部重试或用户确认。onResult 只接收最终 outcome；进度/交互由插件 UI/日志或将来按需 transport 能力表达，不把 R 重新解释成过程状态。

UI profile 可多实现并由用户选择；切换 UI 关闭 UI-local state，但不重建 AttackSession/core preparation。没有 profile 时 Host 可以使用插件显式选择的最简模板（例如日志终端），不得隐式创建一套有控制流含义的默认 UI。

## 5. Container 与执行边界

Container 不在 PluginContext。Host 在用户点击统一运行按钮后，按应用全局执行域设置绑定 App UID 或 Shizuku shell Container，再调用 AttackSession.execute(container)。插件不能从普通 UI context 提前取得物理执行入口。

首版 Container 最小合同：

~~~kotlin
suspend fun <Q : Any, R : Any> execute(
    operation: OperationRef<Q, R>,
    request: Q,
): OperationOutcome<R>
~~~

public class RunInfrastructureFailure(message: String, cause: Throwable? = null) : Exception(message, cause)

`Container.execute(root, Q)`是一次显式physical run bootstrap，不是`Operations.resolve`的远程调用形式。Container复用现有 RunHost 的 PFD/private workspace/bind/prepare/start/stop/close/destroy/death physical lifecycle，把冻结的root module、exact binding closure和所需输入送入目标worker；worker在自身进程内构造`PluginRuntimeContext`、实例化这些Operation contributions，并通过本地proxy/dispatcher调用root。root调用provider/tool Operation时继续解析同一worker中的本地实例，不得自动另起`NESTED_OPERATION` physical run。

收到 OperationOutcome<R> 才是业务完成；worker panic/death、Container bootstrap interruption及root dispatch前ref freeze/materialize/decode failure等无法交付结果时，Container 抛出RunInfrastructureFailure，AttackSession.execute向调用者传播，Host只在execute调用边界捕获并释放run占用，再向当前AttackUiScope展示该事实。Host把RunInfrastructureFailure与OperationOutcome分开处理，`onResult`只传入实际收到的OperationOutcome。它不转换成 R 或 OperationOutcome，不新增union、result callback或平行terminal通道。协程取消发送 cooperative stop；Operation 自行清理并退出。Host 不默认强杀，不定义 OperationControl，也不要求每个攻击实现 KRPC 双向控制。

若某个Operation需要让另一进程提供结果，其contract/implementation声明者必须显式贡献一个当前进程可解析的forwarding implementation，并自行定义wire、序列化、失败、取消和远端生命周期；调用者仍只进行本地函数调用。KRPC/stop/logging是可由该实现或Container显式使用的独立控制工具，不是Host为Operation自动生成的transport。现有通用`OperationRequestEncoder`、`transportAdapter`、按“单request参数且返回OperationOutcome”推断可传输性以及Host侧`operationRoute`/`NESTED_OPERATION`不是目标合同，实施时必须删除或收窄为明确的Container root bootstrap内部面。Desktop仍远期。

Container root bootstrap metadata从Q同源生成边界输入及其引用的ResourceRef/ArtifactRef sidecar；它只服务Attack声明的root启动，不附着到所有普通Operation。Host不反射或解释Q字段。Container在root dispatch前冻结sidecar所列exact ref/revision并与request同属一个run snapshot，worker-scoped ResourceLibrary/ArtifactStore只解析该snapshot声明的ref。缺失、revision变化、materialize/decode失败在本地root入口前作为RunInfrastructureFailure结束，不合成R。历史首个Diagnose闭环只使用ResourceRef；当前完整Host非UI批次同时完成ArtifactRef的同规则冻结与读取，Diagnose是否立即携带Artifact不再是Host实现门。

## 6. Provider、Resource 与 Artifact

Attack core 可定义具体 Provider EP：

~~~kotlin
@ExtensionPoint(cardinality = MULTIPLE)
interface Backend43499ProfileProvider : ResourceProvider<ProfileDocument>
~~~

Extractor 只实现该接口并在按需 UI 完成后 publish(document)。ResourceSelector<ProfileDocument> 按需列出 Host built-in existing/import 与当前 caller/domain 已绑定的 Provider contributions；它调用 Provider，收到 T 后执行 ResourceLibrary.create(T)，只有持久化成功才把 ResourceRef<T> 交给 AttackSession。失败、取消、UI 切换后的迟到结果均不更新当前选择。

Provider 不依赖保存插件、不知道目录/数据库/codec/CRUD。`ProviderDefinition<T>` 是平坦 MULTIPLE contribution，Host/Selector 用它列出有效来源并只在用户选择后打开 `ResourceProvider<T>`；它不是 ProviderSlot 或 nested registry。每个 generated Resource contract 的owner artifact/module静态声明唯一canonical/default codec；其他 `ResourceCodec<T>` contribution 显式列出其支持的contract。普通caller以`(contractId, domain, caller)`解析并冻结唯一有效codec：没有覆盖时使用该canonical codec；有一个已绑定覆盖时使用它；多个未消歧支持者是activation conflict，不按`ResourceType`或插件加载顺序择一。canonical identity只给group-wide持久authority migration提供确定validator，并不阻止其他声明支持者解析同contract。

同一 type 可贡献 `ResourceMatcher<T>`、`ResourceCrudHooks<T>` 与 UI 侧 `ResourceEditor<T>`。matcher 只回答候选是否适配，CRUD hooks 只在 Host transaction 内做 bounded validation/normalization 与 commit 后观察，editor 只产生待提交值；Host 仍唯一控制目录、transaction、revision conflict、索引和 delete retry。任何 hook/editor 失败都不更新 selection，也不产生 Attack outcome。

包内 data-only、用户导入与现场提取进入同一 Library 查询视图；包内资源只读，编辑时复制到用户库。用户资源按 plugin group 保留，插件升级/并存不覆盖它们。自动选择由 attack/core 直接调用 Library query 实现，不新增 selector extension。

KO、boot.img 等走 ArtifactStore.ingest/ArtifactRef；不强迫转换为 ByteArray 或 Document。Editor 可经 PluginStorage 编辑普通文件，也可调用 Library 更新 indexed resource；SDK 不造 VFS。Exporter 远期。

## 7. Compose、i18n、logging 与 native

ui-api 提供标准 Compose Multiplatform UI/Foundation/Resources；Host 在 UI 根提供 LocalPluginContext、标准 Lifecycle/ViewModel/SavedState owners、theme/window/locale 与 resource reader。共享 classloader 只固定 Host 实际提供的包，不以整个 androidx.* 禁止插件私有库。

Fluent/fluent-kt 是推荐且可传递提供的 i18n 方案；generated Messages 像 R 一样直接调用，Host 负责 locale 与 FTL 定位。插件可不用 Fluent。worker Operation 默认返回 typed R/exception 并写日志，不需要 UI 文案。

插件直接使用 Log4j2 Logger；worker RPC appender 将事件重投到 App Log4j2，native callback/fd 经 NativeLoggerBridge 进入插件 native logger。flush barrier 是日志基础设施，不进入 Operation result。writer/post-processing 远期。

Host/SDK 可提供统一 JNA runtime 与 jnidispatch 并配置当前 target 的 native search directories；插件仍可自带/relocate JNA、使用 JNI/System.load/其他 FFI。本地Operation合同可传 native 引用；若声明者另行提供跨进程forwarding implementation，其wire只受该实现自己声明的物理序列化限制，不能反向收窄本地Operation。Host 不绑定插件 symbols。

## 8. Manifest、包与安装

.glplugin.zip 是普通可编辑 ZIP：

~~~text
group/
└── plugins/
    ├── core/plugin.conf
    ├── extractor/plugin.conf
    └── data/plugin.conf
~~~

group 只负责一次分发/组合；每个 plugin 有独立 plugin.conf、payload、安装版本和启用状态，可单独安装/升级并多版本并存。HOCON 是作者 manifest 格式；Gradle DSL 生成可推导字段，parsed object 按随 API 发布的 schema 验证。manifest 引用是该 plugin payload 唯一权威，目录约定只提供默认值。

files[] 每项包含 path、usage 和可选 `kind`（file/directory，缺省 file），可带 target 条件与可选 sha256；sha 缺省/空值不检查。target 条件限定该条目在什么 platform/architecture 可被 Host 当作相应用途使用；安装仍保留包内全部 ABI。标准 usage 至少为 `code`、`contract`、`module-registration`、`native-search`、`resource`、`i18n`、`data`；其最低语义由 SDK manifest spec 定义。unknown usage 原样保留并交由插件读取，Host 不因不认识而拒绝。JAR/DEX/multidex 都可；AAR 只在构建期展开；native-search 条目将目录加入插件自己的搜索路径；错误架构执行时按普通库加载异常失败。

dependencies 使用完整 `(groupId, pluginId)` 坐标，依赖版本由 Host 对具体 caller/domain 建立的 binding 选择；manifest 不承载复杂版本范围。声明依赖只表达所需插件坐标，不复制另一插件源码或将插件版本号解释为 contract 兼容版本。

安装目录按 group/plugin/version 隔离，是事实 authority；每个插件目录内使用 `plugin.conf`，组内示例路径为 `plugins/<plugin>/plugin.conf`，安装后示例路径为 `groups/<groupId>/plugins/<pluginId>/<versionCode>/plugin.conf`，而组目录不提供共同 manifest。Registry 是持久化、可重建缓存。全局启用与 domain 启用分开保存，两者都为真才参与解析。builtin 与外部导入只在初始来源不同，均走同一 installer/runtime。PluginStorage 只提供插件 scoped 的安装文件读取及插件自身 data/cache；ResourceLibrary 的用户资源按 group 归属，两者不是同一个存储范围。

## 9. 开发者纵向流程

### 9.1 Bundled Diagnose product vertical

第一条 production vertical 是 [bundled Diagnose](../builtin-diagnose-plugin/design.md)，不是临时 backend 或 fixture。首个可运行增量同时创建真实源码/package及其消费的最小最终合同：AttackDefinition/Session、一个Plan Provider、一个typed Document/ResourceLibrary commit、一个由App UID Container显式bootstrap后在worker内本地dispatch的root、preparation/runtime UI与final R。不得先实现全部SDK/Host foundation再开始插件。

这段首纵切已完成；较新用户裁定取代其“每项先等Diagnose caller”的后续排序。当前由`complete-plugin-host-non-ui`一次完成具名Host非UI能力，包括Operation/EP通用shape、Artifact、Payload/Finish承载、PluginFiles/Storage/settings/logger/plugin localization、Shizuku与多版本控制。Diagnose继续逐项消费适用能力作为产品测试者；无自然Diagnose用法的SDK发布、distribution与tooling由真实external fixture/Android adapter证明。首个root的既有`DiagnoseRequest`不为凑覆盖而膨胀；真实新输入仍使用自己的contract。真实 bundled archive始终走与外部插件相同的installer/runtime。

### 9.2 43499 + Extractor

43499/Extractor 仍是后继真实攻击迁移，不阻断安全 Diagnose vertical。届时开发者依赖 core contract artifact，实现 Profile Provider 与 Compose 输入页；用 typed Extractor proxy 处理 boot.img，最后 publish ProfileDocument。无需实现保存、CRUD、选择器、OperationClient、Service 或 Host SPI。其 native、Payload/Finish、攻击副作用和真机门按自身设计另行关闭，不能借 Diagnose PASS 宣称 supported。

### 9.3 Custom

普通脚本使用 contract 自动解析的 typed/dynamic Operation 入口；需要精确版本时显式选择 PluginInstallationRef/PluginProxy。只可到达已发布 Operation，但可以一步深入调用后端公开的 native/JNA 方法。

## 10. 迁移与删除

下列公开表面替换是当前插件架构的合并目标。首纵切时期曾按Diagnose consumer增量迁移；现由`complete-plugin-host-non-ui`按依赖批次完成全部Host非UI部分，不能再以“尚无Diagnose caller”为由保留旧SDK表面：

- OperationClient/OperationExecutor/OperationCatalog → typed proxy/Operations；
- public ServiceKey/Scope/Container 与 service manifest → ordinary contribution/factory + generated instance binding；
- PluginStateComponent/PersistentStateStore → scoped DataStore + PluginStorage；
- ProviderSlot/configuration session/repository 复杂链 → ResourceProvider/ResourceSelector/ResourceLibrary；
- Consumer/global Source/BackendSpec/Flow → AttackDefinition/Session/root Operation；
- SDK-wide interaction lane → 首版无强制控制协议，真实需求到来再基于 transport 设计；
- RunCleanupFact/cleanup verdict → internal log only；
- semanticContentRoot/aggregate ZIP identity → optional per-file integrity；
- Diagnose special loader/projection → real ordinary bundled Diagnose contribution through the unified installer/runtime；不创建 v1 compatibility。

每批只删除已被当前最终调用链取代的旧实现/测试，并按新合同重写适用测试。旧实现只有在仍被当前工作树真实引用时可暂留为迁移事实，但不得进入target schema/API或兼容层；Host非UI completion audit必须确认本表非UI旧入口已经退出，不能用历史首闭环通过代替清理。

## 11. 作者自检调用链

以下是所有能力与UI最终接通后的产品链推演，不是当前Host非UI批次的实施顺序或UI前置门；历史首闭环调用链见 [Diagnose design §11](../builtin-diagnose-plugin/design.md#11-author-self-check-walkthrough)。当前非UI批次必须先通过其external fixtures、Host tests和适用Android adapter关闭owner/失败语义，之后UI才把这些能力组合成下述交互。具体最终输入：用户打开 bundled Diagnose，选择 Live Plan Provider、导入一个 attachment、选择当前 Payload/Finish、输入 label=sdk，点击 Host Run并在runtime overlay选择Continue。

1. Host 用精确 Diagnose Attack contribution/installation 与 Host domain ID 建立 isolation domain，解析并激活 Operation、SINGLE/MULTIPLE EP、Provider/resource-hook bindings 后才创建唯一 AttackSession。
2. ResourceSelector 打开 Live ProviderDefinition；Provider publish DiagnosePlanDocument 和目标 Diagnose plan contract，Selector 只在声明支持该 contract 的 codec、hooks、Library commit 与 generation check 都成功后写回带同一 contract identity 的 ResourceRef。ArtifactStore 独立返回 ArtifactRef。
3. First-loop preparation uses only the Live Provider and generated/default codec for the declared Diagnose plan contract. If an imported legacy plan declares another contract, the current import command must explicitly select its one legacy→current conversion step before the derived target revision is committed; Host does not infer a path through available converters. No extra local Operation contract is added for label normalization, plan summarization or attachment matching without a named production need.
4. Host Run 调 getQ，得到含 ResourceRef、ArtifactRef、Payload、Finish、label/nonce 的完整 Q。session 在 runtime overlay 发布 plugin-local Continue/Stop；此时 logs 不是 R。
5. Continue 后 Host 按全局设置绑定默认 App UID（或用户明确选择的 Shizuku）Container；session 只把 root OperationRef+Q 送入 Container。UI 没有 Container。
6. worker 解析 frozen ref/artifact、读取 PluginFiles data、观察 Payload/Finish、写 Log4j2 并返回一个 outcome；Diagnose 不要求 JNA/native。Host cleanup 失败只记日志。
7. outcome 分支：Host把Container delivered的OperationOutcome<DiagnoseReport>交给AttackSession.onResult，UI展示report。无outcome分支：Container抛RunInfrastructureFailure，AttackSession.execute向Host传播，Host在该调用边界释放run占用并由AttackUiScope展示；不调用onResult，也不合成R/outcome。已提交plan仍在Host ResourceLibrary。

该推演关闭了 Provider 保存 owner、Q authority 与执行入口三处易错交接；不证明实现、Android carrier 或设备行为。

## 12. Verification contracts

- 首闭环：API/schema只冻结Attack/session、typed Document/ResourceLibrary、one Provider、one Container-bootstrap root及所需forbidden scan；真正bundled archive经统一installer运行，restart继续读取最小exact Attack/domain binding，App UID worker在容器内本地dispatch root/provider并返回final R。
- 当前Operation合同：KSP fixtures与适用Diagnose caller覆盖函数/class、normal/suspend、多参、static/object/companion、显式实例/factory及shape冲突；无自然产品调用的shape由独立external SDK fixture覆盖。
- 当前binding合同：非UI store/activation与fixtures覆盖多版本、global+domain enable、per-caller实现选择、SINGLE/MULTIPLE冲突；管理UI在completion audit后只消费同一状态，不成为业务owner。
- 当前Resource/context合同：Host与Diagnose适用caller消费existing/import、contract-aware codec/显式转换步骤、matcher/editor/CRUD hooks、Artifact、PluginFiles/Storage/settings、plugin localization/MinimalRunLog，fixture覆盖unsupported contract、转换失败、失败/迟到/ownership；UI呈现仍后继。
- 当前Container合同：Shizuku、cooperative stop、panic/no-outcome、日志RPC/barrier纳入完整Host非UI Android门，不等待新增Diagnose页面。
- package fixtures覆盖当前已声明HOCON/Gradle DSL、部分安装、多版本、DEX/AAR/native-search/optional SHA；未声明的未来usage不扩入本批。
- 真实 43499 的 native/攻击副作用/设备门保持后继自身 gate，Diagnose 不能替代。

## 13. Deferred

原列的Custom Host `PluginProxy`、Exporter、在线仓库/签名、发布后数据迁移、D8/package tooling、日志writer/post-processing、公开contract发布和通用Extractor承载已迁入 `complete-plugin-host-non-ui`，不再deferred。具体Lua/JS/WebUI引擎、真实43499/Extractor业务实现、optional portable native/JNA Diagnose probe及Desktop Container/product actual仍deferred/`NOT_RUN`。Host插件管理/exact binding UI的视觉链仍等待非UI闭包完成；新change只实现页面无关业务，不预建UI抽象。
