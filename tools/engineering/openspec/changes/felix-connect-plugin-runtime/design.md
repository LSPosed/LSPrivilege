## Context and scope

<a id="scope"></a>

本版采用 CDA GREENFIELD：依据已确认的产品需求从零重选，不以旧实现、API兼容或迁移成本为约束。用户最新授权是重新设计、调研和独立审查；调用者体验可以变化但必须最简，最大化采用成熟标准、减少自研；本轮禁止继续改生产代码。此前 8ecb3148 的实施批准及 Require-Bundle 资格证据保留在 Beads gl-l4k，但不构成本版实施批准。gl-luo 及受影响上层继续暂停；中断的完整构建 exit 130 不记 PASS。

两份用户材料是重审输入，不是每条建议的自动批准。真实需求从[当前需求账本](../plugin-architecture/design.md#current-requirements-ledger)、[SDK业务场景](../plugin-sdk-exact-design/design.md)、[Host非UI消费者](../complete-plugin-host-non-ui/design.md)及实际 Diagnose/独立Provider恢复。旧文档中的实现限制在下表逐项重判，不沿用“既有合同一律不可改”的前提。

| 仍需交付的结果 | 来源与证据性质 | 不据此保留的旧机制 |
| --- | --- | --- |
| 可信插件，builtin/外部同路径；独立安装启用、多版本共存 | 需求账本 USER-STATED | 专有包协议、固定模块类层级、sandbox |
| 普通同步/suspend本地调用最简；不同业务caller可选择不同provider | 用户原要求、Diagnose/Provider及binding消费者 | 强制Operation注解、每方法dispatcher、全局禁止默认选择 |
| 选定执行的代码、配置、资源不随管理升级/卸载变化 | 用户冻结要求；晚加载native反例 | 第二份模块求解器、每持久domain一framework |
| 显式App UID/Shizuku等物理执行；业务终态与未交付终态区分 | 需求账本用户纠正、Diagnose session | 普通方法透明RPC、固定OperationRef格式 |
| 原始bytes为权威、稳定数据contract、显式转换、统一查询、copy-on-edit、成功保存再选择 | 需求账本 USER-STATED | 通用Service容器、自研组件codec注册机制 |
| Provider只产出值，UI切换保留业务准备；文件/设置/日志/语言能力 | 实际Diagnose及独立Provider | 巨型PluginContext、每界面独立runtime |
| JNI/JNA/System.load/loadLibrary及本地原生引用自由 | 需求账本 USER-STATED | 同进程数据强制编码、Host绑定业务symbols |
| 取消/在途工作/清理失败有owner，不能改写已交付业务结果 | Host runtime实际消费者 | 同一对象由DS和Host各维护一套终结容器 |
| 远程发现/更新、离线分发、全部ABI、data-only、未知文件usage、数据迁移 | Host非UI已具名需求 | catalog.json通用资源模型、旧manifest整包塞扩展 |

没有查到“每个逻辑domain必须隔离静态变量”的用户裁定；该隔离不能冒充需求。Custom具体语言引擎仍未选，不为它预建跨所有语言的动态值协议。不同版本可变数据如何并发迁移是业务事务问题，不是Bundle版本或DS scope自动解决的能力。

## Decisions

<a id="capabilities"></a>

### 1. 支持的插件模型

推荐底座为 Felix Framework + SCR/DS + Configuration Admin；bnd负责标准bundle/DS构建，Feature描述独立业务插件，Repository XML描述工件。Android仅自研公开Connect后端。Host保留选择、运行owner、工件保留与物理执行适配。Feature Runtime、Subsystem、Region、Atomos不作为必需层；不是因为迁移成本，而是没有替代Android安装和执行owner，且增加管理政策。

| 能力/旧限制 | 本版决定 |
| --- | --- |
| 普通服务接口 | 普通Kotlin/Java接口即可，不要求Operation或ExtensionPoint注解 |
| 组件实现与依赖 | 标准Component/Reference/Activate/Deactivate；bnd从字节码生成XML，SCR直接构造真实对象 |
| 构造参数仅无参/PluginContext | 删除限制；标准DS注入允许的参数均可，Host能力分别作为具名服务 |
| object、companion、顶层函数、已有factory | 可由作者普通DS类委托调用，标准programmatic service registration也可；不再为全部语言形态维护自动发现/生成体系。源代码写法可以改变，能力不禁止 |
| 原Operation/Contribution/ExtensionPoint | 删除旧生成/容器机制；扩展点声明、多贡献聚合是核心能力，按§4 Whiteboard承接；必要声明语法糖不等于保留旧容器 |
| 默认选择/ranking | 未显式选择且业务声明允许默认政策时，可在开执行前选择并记录；显式及冻结选择永不被ranking覆盖。需人裁定的业务入口仍呈现歧义，不随机运行 |
| 动态服务 | 非冻结管理/发现或明确可变辅助服务可用DS动态策略；执行图的业务引用固定，不把static reluctant误当快照 |
| 反射/公开Service API/Custom禁令 | 删除泛化禁令。受信任插件可用OSGi和JVM能力；默认SDK只暴露方便使用的入口，不宣称隔离恶意代码 |
| OSGi模块能力 | 采用标准Import/Export/uses和版本范围；不另造低能力发行profile。平台无法承接的特性必须列明真实缺口，不能靠旧全局禁令缩减目标 |

完整OSGi发行平台不是本轮需求；fragment、weaving、运行中refresh等没有具名消费者时不预建，也不声称Android已支持所有可选特性。这里撤销的是无依据的全局禁令，实际支持矩阵仍由平台与消费者资格确定。

无需沿用所有旧作者语法。最小普通组件示意（不是已编译证据）：

~~~kotlin
interface Inspector { suspend fun inspect(input: InspectInput): InspectReport }

@Component(service = [Inspector::class], configurationPolicy = ConfigurationPolicy.REQUIRE)
class InspectorImpl @Activate constructor(
    @Reference private val decoder: Decoder,
    @Reference private val resources: ResourceLibrary,
) : Inspector {
    override suspend fun inspect(input: InspectInput) = decoder.inspect(input)
}
~~~

普通插件间调用就是注入后的 decoder.inspect(input)，无resolve、method key、dispatcher、值转换。同步接口仍同步，suspend仍自然挂起。Kotlin参数注解和bnd产物需要V1验证；suspend Activate/Deactivate不属于DS生命周期签名，不以协程ABI假装支持。

### 2. 唯一选择权威、打包与合同Class身份

**信息唯一权威：**

| 信息 | 唯一拥有者 | 删除的重复描述 |
| --- | --- | --- |
| 类、包、imports/exports/uses、bundle版本、组件描述 | 源码/API工件 + bnd生成Manifest/DS XML | plugin.conf里的模块连接/实现位置，以及手写OSGi镜像 |
| 一个独立安装/启用业务插件所含bundles和默认配置 | 标准Feature | 专有通用插件发行模型；group仍仅分发组合 |
| 工件内容摘要、大小、URL、capabilities/requirements | Repository XML / osgi.content | catalog.json工件列表模型 |
| 业务入口展示、Resource contract/迁移、平台native/data/i18n文件用途 | 小型具名Feature扩展或独立schema工件 | 不把旧plugin.conf原样嵌入扩展 |
| 用户显式选择、默认选择政策、运行实际结果 | Host业务选择记录及冻结执行记录 | 覆盖所有服务的第二注册表/实例容器 |

跨插件接口及DTO由作者直接在独立API源码集/工件中发布；实现依赖该API。bnd baseline与包语义版本支持二进制演进，语义兼容仍由API作者负责。删除“从任意实现JAR自动抽取canonical合同闭包”及普通接口全方法shape相等判据；不再为同包兼容强制维持自动Require-Bundle例外。标准Require-Bundle仍是可用OSGi能力，但不是默认API设计，也不是要自研的新抽取路线。API产物来源可以是源码构建、Maven、离线工件，不限定中心仓库。

同一执行的实际消费者必须获得同一API Class：由Felix解析imports/uses并核对实际wires；Host编译依赖的API从明确的Host共享exports获得，不再安装同名副本。不兼容API major可以采用不同包名或不同执行类空间；不能让同一typed JVM调用同时把两个不同Class当同一接口。两版本实现共用兼容API时可以在同framework内并存，彼此私有依赖仍隔离。平台共享Kotlin/coroutines/Compose/JNA只export实际提供的包，不采用全局bootdelegation。

发现阶段允许标准兼容范围。Host先确定业务选择与允许工件集合，Felix处理通用包解析；解析完成后记录实际revision/content identity和wires供恢复核验，不自行重算模块图。显式选择不能被解析器偷换：限定候选工件，并通过公开ResolverHook及最终BundleWiring检查约束实际身份。多个bundle的BSN/version相同仍须以content identity区分，不把仓库URL视为内容身份。

Feature只含代码bundle项；data-only Feature可没有bundle，数据/native作为扩展工件引用Repository内容，安装保留所有ABI和未知usage。平台选择固定为本次启动的Feature物化结果，不能让Android/JVM互相误用工件。离线ZIP包含Feature、Repository index及工件，布局是产品分发约定，不冒称OSGi标准归档；旧.glplugin专有协议退出。

源JVM字节码经bnd生成描述，再D8得到Android工件，保留DS XML和平台对应内容身份。优先使用现成bnd Gradle插件/Indexer，不继续扩建通用ModuleBundleNormalizer。标准Bundle-ClassPath及MR语义交JVM框架；Android需验证对应有效视图，不能按minSdk猜Java release。是否需要构建期展开、有效视图选择必须由目标工具链规则确定；现有未提交规范化代码仅研究素材。

### 3. runtime owner与冻结

持久domain只是用户选择/权限目标/配置的名称，不等于一个永久framework。推荐以**执行会话**作为冻结与组件寿命单位：从需插件代码参与的preparation开始，到业务工作和子worker终结结束；每个参与进程为该会话创建一个framework。同一会话可包含多个caller配置和多个实现版本，不按caller或service创建framework。未打开会话的管理页从标准描述读取目录，不为了列清单创建framework。

此粒度是降低冻结与类空间管理复杂度的实现选择，不是静态状态隔离需求；先不实现framework池、Region或共享可变执行容器。未来若测量显示成本不可接受，比较同framework多配置与执行级隔离的实际收益，再改粒度；不能用共享DS实例悄悄改变绑定。平台进程、Host导出的类及native全局状态不因framework分离自动隔离。

执行准备：读取已验证Feature/工件 → 应用显式选择/允许默认政策 → 固定平台工件并取得保留 → 创建framework/基础服务 → Felix resolve并核验实际wires → 发布本会话Host服务及DS配置 → 必需服务Ready → 对外开放执行。缺失或歧义在业务入口前具名失败，不发布半Ready。根与provider的业务绑定身份分别持久化；配置生成只翻译业务边，不复制通用依赖求解。

冻结记录包含精确Feature与工件摘要、实际使用的bundle identities、业务选择、配置值、Resource/Artifact revision及物理执行输入。wires为解析结果证据/恢复校验，不是另一个手工求解权威。worker只消费该记录及交付工件；不能回读实时目录再选。管理更新/禁用/卸载改变新会话可选集合；已有会话不update/refresh bundle，也不更新其ConfigAdmin配置。冻结集合的所有可能晚加载资源/native在会话结束前保留，不仅统计已打开文件。执行中必需provider消失或激活失败是本次执行失败，不重新按ranking选择替代；DS的自动重激活不被当作恢复原有有状态业务的证据。SCR可以自行停用组件，失败通知不能阻止已发生的停用；在途资源安全按§4的独立owner规则保持。

### 4. DS桥接与真实调用链

**扩展点是核心产品模型，普通服务注入不能替代其语义。** 用户重申的主线是：插件A声明具名扩展点，B/C声明贡献，A取得全部适用贡献并提供聚合服务，最终调用者只使用A的服务。第三方插件同样可以定义扩展点；不是Host预置类型白名单。现有AttackContracts的providerPoints、codecPoint、matcherPoint、hooksPoint证明同一接口可对应多个具名点，不能只按Java接口混合查询。

采用OSGi Whiteboard：代码贡献是标准DS服务；扩展点owner以多重Reference收集匹配服务并实现业务聚合。点的合同由owner API公开（稳定限定名称、接口、ALL/SINGLE及必要顺序/失败规则）；数据schema与无需激活即可展示的点声明使用具名Feature业务扩展。代码贡献的point/id及简单展示属性唯一写在DS component properties，由bnd产生XML；发现读取该标准描述，不再手写第二份实现类注册表。数据贡献唯一写Feature业务扩展，按point/schema声明，不为纯数据制造DS组件。需要展示的代码属性必须是静态描述，运行配置可补实例身份但不得改写声明身份。

最小代码贡献示意（候选Kotlin语法；bnd/DEX资格仍待V1）：

~~~kotlin
interface DiagnosticProvider { suspend fun inspect(input: InspectInput): InspectReport }
object DiagnosticPoints { const val PROVIDERS = "example.diagnostics.providers" }

@Component(service = [DiagnosticProvider::class], property = [
    "extension.point=" + DiagnosticPoints.PROVIDERS,
    "contribution.id=example.network",
])
class NetworkProvider : DiagnosticProvider { /* ordinary implementation */ }

@Component(service = [Diagnostics::class])
class DiagnosticsImpl @Activate constructor(
    @Reference(cardinality = ReferenceCardinality.MULTIPLE,
        target = "(extension.point=" + DiagnosticPoints.PROVIDERS + ")")
    private val providers: List<DiagnosticProvider>,
) : Diagnostics {
    override suspend fun inspect(input: InspectInput) = providers.map { it.inspect(input) }
}
~~~

示例表达的是ALL：所有适用贡献参与，绝不按ranking偷换成一个。代码片段省略业务结果类型及配置生成，不代表已编译证明。真实consumer的target由本会话点/consumer选择生成，限定所选bundle/configuration身份；示例常量只展示点匹配，不代替冻结。SINGLE需明确一个有效选择或允许的默认政策；多候选不靠偶然service.id选一个。ALL的可选空集合返回空，要求非空的点在准备时失败。业务顺序及单贡献失败后是否继续由点合同指定；需要可复现顺序时冻结稳定贡献身份序列，不依赖注册时序。SDK可提供基于标准ComponentPropertyType的属性注解和typed point token以减少字符串；仅声明/类型/过滤便利，不生成实例工厂或全方法代理。

**声明目录、可用引用、实际对象是三个不同结果：** 管理目录读取Feature及DS描述，可列出所有已声明贡献及管理启用/禁用政策，无须启动framework或构造插件对象；实际缺配置/缺引用等SCR状态在会话启动后从ServiceComponentRuntime DTO关联，离线推测不冒称运行诊断。运行中SCR发布的ServiceReference仅覆盖当前满足的服务，不等于全部已声明贡献。真正消费全部对象可直接注入List<T>，这会请求实例；只列元数据/按用户选择运行时则注入多重ServiceReference<T>（或用标准ServiceTracker追踪引用），借用选中项时才getService并配对ungetService；prototype按标准ServiceObjects处理。不能把getService失败或激活失败静默过滤成成功的更短列表。纯数据点直接读取schema校验后的数据，聚合解释器由点owner提供。

冻结执行先确定该点全部适用贡献的精确身份/配置及顺序，再建立会话，同时核对registry可用集合以及点owner实际持有并用于聚合的绑定集合都与期望集合相等，才开放入口；不能见到第一项就把0..n集合当完整。准备阶段先让贡献满足，再通过标准DS启用/配置使聚合组件可激活；如owner此前已激活，使用标准重激活并核对最终实际绑定，之后才开放入口。默认static reluctant可能保留早到的[B]而漏掉晚到的C，registry已有[B,C]不构成成功；不能只查注册数量。延迟对象激活可保留，但选中贡献激活失败必须具名报告。管理增删不改变旧会话集合；必需贡献运行中丢失按下述失活/owner规则使会话失败，不自动缩短列表或补入新版本。static Reference本身不是冻结证明。完整声明目录与运行适用子集均需可观察，不能把被caller政策排除的贡献误报为不存在。

这里自研的是具名点合同、声明式业务schema、配置选择与轻量作者便利；标准registry/SCR负责注册、引用、构造、scope及停用。无需恢复ExtensionArea实例缓存或独立装配图。IDEA的interface/bean扩展点是最贴近的产品语义参考；VSCode的contributes及activation是声明和激活分离的参考，不宣称VSCode为第三方任意新contributes键提供相同公共机制。


DS/SCR拥有组件实例、引用满足、作用域和停用。无需通用generated holder、Contribution工厂缓存或新的ServiceContainer。普通内部依赖直接Reference；只有需要业务差异化选择的组件边界进入Host配置映射。

同合同不同caller：为需要不同绑定的consumer创建不同的ConfigAdmin factory configuration；以标准组件PID/具名配置身份和Reference的name.target指定所选provider配置。provider自己的依赖targets来自provider的业务身份，不继承外部调用者。最终service引用核对所在bundle/revision。一个component对象的static Reference不会随调用者变化；确需两套绑定就创建两套配置实例，不用thread-local caller切换同一对象。普通不需差异的内部组件可使用默认DS装配；跨多个版本可能有歧义的内部依赖应以标准target/配置明确限定，不按偶然排名猜业务含义。

prototype和prototype_required用于真正需要每使用者实例的服务，不冒充caller身份；ConfigAdmin factory configuration与ComponentFactory不是同一个工厂机制。主路径使用前者，不为所有贡献再套后者。DS异步满足/失败通过标准ServiceComponentRuntime和服务引用观察；Host只判断本次必需业务入口是否Ready。强构造环按DS未满足诊断返回，不另实现构造环运行时或提前发布半实例。

调用方已经在DS组件中时直接使用Reference。Host/脚本/外部调用进入一个有寿命的作用域，候选最简门面：

~~~kotlin
execution.withService<Inspector> { inspector -> inspector.inspect(input) } // suspend block
execution.useService<Formatter> { formatter -> formatter.format(value) }  // ordinary block
~~~

这两个入口只做一次选定服务借用及运行许可；块内是普通对象调用，不包每个方法。API命名在实现时可精简，但两种方法形态不能用runBlocking互相伪装。服务对象只在拥有它的执行/借用寿命内有效；不承诺逃逸对象在close后每个方法都会抛Host异常。放弃旧“任意缓存proxy都可被逐方法拦截”的机制，换取删除全方法代理/dispatcher；可信调用者不得在owner结束后继续使用借用对象。需要跨块保存时保留显式会话句柄，不另生成透明代理。

OPEN → CLOSING → CLOSED是执行owner的接纳状态。Host主动关闭时，先停止新的外部借用，已有块和其嵌套调用继续持有原许可；结构化子任务属于执行CoroutineScope，待其结束/合作取消后才主动释放服务引用、删除本会话组件配置/停用DS，再stop framework，最后释放适用工件保留。禁止新借用不等于拒绝已接纳调用的内部服务调用。逃逸线程/native工作由插件显式登记owner；可信代码自由不等于Host能证明未登记工作的退出。

DS自发失活是另一条路径：例如A挂起调用B时，B必需的C撤销，SCR可以立即停用B并解除引用；借用计数不能阻止此行为。因此不承诺组件本身在所有失败情况下都延迟disposal。可能与在途调用竞争的业务资源（包括native句柄、运行文件及异步工作）必须由执行资源owner持有，直到已接纳工作终结，而非仅由B的DS实例寿命持有。B的Deactivate只通知失活并完成不影响在途资源的幂等同步收尾，不能提前关闭/释放这类资源。通过标准服务事件/组件状态发现必需服务失活后，会话转入失败和CLOSING、停止新借用、合作取消既有工作；已有调用可以报告失败，不保证失活后业务继续成功，但不得把资源提前回收或自动切换另一个provider。资源owner仍待工作实际终结后清理并释放保留。这个要求是直接DS组件的资源责任合同，不是另一个组件容器或全方法代理。

DS只提供同步生命周期。需要可等待的业务关闭/native句柄释放时，组件把清理工作注册到注入的执行资源owner，错误写入同一关闭收集器；Deactivate只做不与在途使用竞争的自身同步释放及失活通知，不重复关闭另一owner已持有的资源。DS自身Deactivate异常还通过标准LogService/LogReader接入诊断；日志或组件消失不等于完整清理成功。未证明完成就不发布完整CLOSED/释放其资源，不用holder捕获所有异常来再造对象容器。已交付Outcome永不被清理失败覆盖。

显式物理链：选定执行入口/准备Q → Container/Runner.execute(entry,Q,resource manifest) → 目标UID/PID交付冻结工件 → worker创建Felix/DS会话 → 取得入口服务并普通调用 → 业务结果或未交付终态的基础设施异常。只对该边界使用成熟序列化和必要生成的schema/ref提取；普通服务不受可编码性约束。root可为普通服务实现一个具名执行接口，不需要把所有服务都变成Operation。Transport沿现有控制/大文件分离能力；未知副作用不触发自动重试或降级资源。

### 5. Android Connect后端与标准管理工具

JVM用Felix原生loader；Android实现公开ModuleConnector/ConnectContent和Android ClassLoader。对安装的不可变location调用installBundle(location)或null stream，使框架进入connector；非空InputStream明确走普通bundle路径。Android委派遵循resolved package/bundle wires、共享exports、私有DEX/资源和标准类空间规则；不得因失败扫描任意邻居。读资源、MR、multidex、并发及native查找都需真实产物验证。DEX只读准备、内容缓存、open/close和revision owner由平台后端承接，不fork Felix/SCR。

直接采用Feature模型和Repository标准，不把Feature Service当安装器。核查的Eclipse Feature Runtime和Aries Subsystem内部以非空流安装bundle，不能直接承接Connect；预安装后认领仍需验证卸载/共享语义，当前额外收益不足。Thin Host只执行标准描述确定的安装和ConfigAdmin配置，不发明第二套依赖算法。

基础选型基线（发布元数据核验，不等于Android通过）：Felix Framework 8.1.0、SCR 2.3.0、ConfigAdmin 1.10.0、Feature Service 1.0.2；构建bnd 7.5.0。Repository解析优先Felix Utils 1.11.10的公开StaxParser/BaseRepository或等价成熟R5实现，Host先验证字节再交解析器，不使用会绕过来源政策的自动URL下载。其javax.xml.stream依赖在Android需显式携带成熟StAX provider并验证；不能宣称Android内置完整JavaSE XML。这个适配若失败，换成熟解析实现，不立即自研Repository XML解析器。

Repository osgi.content负责摘要/URL/大小；Host保留来源信任、过期、防回退、取消、原子发布和安装保留。标准increment不是单调generation；可用独立签名的新鲜度封装保护标准index原字节，不能重建一份工件目录。已有签名库/验证流程用于防御性完整性工程，本设计不更改密码算法。Feature/Repository/ConfigAdmin的Android可用性分别验，不能用旧Core/SCR实验替它们担保。

### 6. native、数据与其他业务边界

native仍按精确内容、目标ABI和加载owner准备不可变搜索目录及DT_NEEDED依赖；JNI/System.load/loadLibrary/JNA自由保留。Host不绑定业务symbols，JVM共享JNA与插件私有JNA对象不可混用。framework/类加载器隔离不保证链接器namespace、JNA缓存或同名依赖隔离；Framework STOPPED不证明native unload。必须测试同版本跨会话、不同内容同SONAME/传递依赖、私有/共享JNA及晚加载。

若现有支持组合不能在同进程正确并存，记录真实平台限制并回设计：不可静默错误复用，也不可用透明RPC或拒绝加载冒充“多版本通过”。只有用户/插件显式选择的Container/forwarding可以提供物理隔离。native资源保留到已证明的句柄释放或进程退出；原Shizuku PID absence门不被替代。

ResourceLibrary/ArtifactStore/安装store/数据迁移保留产品责任：原始bytes、stable data contract、revision、事务、copy-on-edit、引用保留、冲突与失败语义。codec/provider/editor/matcher/converter是普通DS服务，不再有独立EP容器；包版本不能推断数据格式。格式转换需明确步骤，不因已有Resolver就猜数据转换链。用户资源与包代码寿命分开；破坏性schema迁移在仍有旧版本写者时不能就地覆盖，需等待、并存新数据空间或明确兼容迁移，选择属于具名迁移计划，不由DS自动决定。

UI继续Compose共享实际runtime，业务准备state不随UI profile切换重建；Provider成功产值后由Host保存再更新选择。日志继续成熟Log4j2及native桥，语言资源/typed settings/storage作为可注入服务，不强制一个巨大Context。Custom可使用所选引擎的成熟JVM互操作访问已选运行内服务，不恢复一刀切反射禁令，也不承诺任意引擎自动懂suspend；尚无首个引擎消费者时不建通用OperationValue协议。脚本到suspend/生命周期的薄适配由实际引擎资格验证决定，不能暗中跨进程。

### 7. 删除、保留与新增映射

删除以新消费者接通及适用验证为条件；本轮不删除生产文件。下列文件路径以仓库根为基准，类的业务部分不能按文件名机械清空。

| 层/路径 | 目标 | 必须留的项目责任 |
| --- | --- | --- |
| plugin-devel/api中的Operation/Contribution/ExtensionPoint及GeneratedOperation*常规服务SPI | 退役普通调用面，标准接口/DS替代 | 扩展点及贡献声明、显式入口和资源schema；删除机制不删除扩展能力 |
| plugin-devel/operation-ksp中proxy/dispatcher/shape/module/holder/XML生成 | 删除常规服务生成路径；bnd生成DS | 仅必要Container schema/ref提取、资源/语言accessor；逐consumer决定是否还需KSP |
| shared/.../host/ExtensionAreaImpl.kt | 删除反射构造、缓存、通用装配 | 具名扩展点/贡献目录/聚合合同保留；实例职责交SCR，选择转配置政策 |
| 同目录ScopedOperations.kt、OperationRegistryImpl.kt、OperationBindingPlan.kt、OperationRuntimeAdmission.kt | 删除普通方法路由/registry/shape与构造职责 | 选择记录、作用域借用、显式边界准入；不保留原类名作为兼容层 |
| 同目录PluginModuleRuntime.kt；jvmMain/.../JvmModuleClassLoaderFactory.kt | 删除手写模块图及JVM loader | Felix resolver/wiring；工件保留属于store owner |
| androidMain/.../AndroidModuleClassLoaderFactory.kt | 替换为公开Connect后端 | DEX/资源/native平台行为，不能声称此层零自研 |
| core/PluginPackageManifest.kt、PluginMetadataCodec.kt、ManifestSemanticValidator.kt通用模块/包部分 | 标准Feature/Repository/Manifest模型替代 | 资源/迁移/用途等业务schema校验移出，不整文件盲删 |
| host/distribution/PluginRepositoryCatalog.kt、PluginRepositoryModels.kt通用目录 | 标准Repository resource模型替代 | 信任、新鲜度、防回退、更新决策、provenance |
| PluginPackageStorage/Installer/DirectoryReader及PackageGlPluginTask | 删除旧格式专用读取和手写标准描述 | 原子store、保留、崩溃恢复、D8/native/业务扩展薄构建集成 |
| 新增但未提交ModuleBundleNormalizer、已提交ManagedOperation holder生成 | 不作为新方案基础继续扩大；标准工具/直接DS接通后删除冗余 | 保留有价值的资源/MR反例测试，重定向最终标准产物 |
| PluginRuntimeSet/PluginRunRuntime/PluginRuntimeContext | 缩为执行会话owner和标准framework装配入口 | 借用许可、配置、保留、失败事实，不再维护通用实例图 |
| Container/PhysicalRunCarrier/RunHost及Resource/Artifact/数据事务/Compose宿主 | 保留职责，可简化API | UID/PID、输入交付、死亡/取消、数据不变量、真实业务state |

新增/必须自研包括扩展点业务合同/声明目录薄适配，以及具名适配而非“所有旧层缩小”：业务选择→DS配置、执行会话/工件保留、Android Connect/native、显式worker边界、项目数据/UI/脚本适配。每项都有消费者；不另写通用DI、模块求解、普通RPC、标准Feature/Repository codec。

### 8. 取舍、独立方案比对与推翻条件

用户要求的独立agent使用fork_turns=none，只收到需求，不读取仓库/现有方案/附件；初稿推荐平台ClassLoader + ServiceLoader + 显式工厂，复用Resolver/Repository。其原结论保留，不伪造两人一致。随后只询问其方案的责任归属，作者确认最初“三个机制”分组漏显了跨插件实例容器和类空间执行成本。

| 决定 | 独立方案A | 本版方案B | 比较结果 |
| --- | --- | --- | --- |
| 普通调用 | 普通接口、运行块内直接调用 | 普通接口、DS注入/作用域块 | 一致；删除全方法Operation体系 |
| 组件 | ServiceLoader发现显式factory；内部可手写/Dagger | SCR标准组件 | A仍需跨插件就绪/环/缓存/销毁容器；B维护面更小 |
| JVM类空间 | URLClassLoader/合同父层；若接受完整OSGi wires需自研执行 | Felix原生 | B直接退出自研JVM模块loader；A可选择较窄能力但不能算同等覆盖 |
| Android | DexClassLoader平台适配 | Connect + Dex后端 | 两者都需自研；B用标准wires为连接权威 |
| 冻结/物理运行 | 固定图、lease、显式worker | 冻结标准工件/实际wires、lease、显式worker | 一致保留业务责任，B不维护另一份组件图 |
| 分发 | Maven/Repository，未具体选择Feature | Feature + Repository +业务扩展 | B减少发行模型；不能把描述服务算完整安装器 |
| native | 指出类加载器不足，显式worker可隔离 | 保留同样物理限制及原要求 | 不接受把拒绝同进程加载直接算满足已承诺组合 |

推荐B的理由是“少维护一套运行系统”，不是框架功能更多。A适合插件数量少、显式手工装配且不要求完整模块/组件管理退出的产品；当前用户明确最大化成熟标准，额外自研DI/类空间不划算。Koin/Dagger/PF4J也不能同时承接两平台模块连接与DS生命周期，不再维护一条备用产品实现。

若直接DS无法覆盖Kotlin/Android真实消费者，或标准工具必须fork才能完成安装/类空间/metadata，定点回设计；不能默默恢复全量holder或旧manifest。若Feature/Repository依赖在Android成本高，先比较成熟实现替代和仅保留标准描述的薄适配，不把所有OSGi管理层一起撤掉。无可靠行数/人时数据，不给虚构维护节省百分比。

## Verification and authorization

<a id="verification"></a>

### 9. 验证矩阵与真实消费者

本轮只有源码/规范/发布元数据核验与独立设计比较，没有新产品运行测试。原候选holder及Connect实验只证明其原范围，不验证本版直接DS/Feature架构。

| 门 | 真实消费者/输入 | 必须观察的结果 |
| --- | --- | --- |
| V1 标准构建与安装 | 具名扩展点+两个独立贡献+owner聚合服务；声明目录枚举时构造计数为零；真正Kotlin直接DS实现+独立API，bnd→Feature/Repository→JVM/Android最终工件；data-only/ABI/unknown usage | 无旧通用manifest依赖；XML/DEX对应；普通/真挂起suspend可调用；普通类无holder；Feature/Repository/CM Android基础资格分列 |
| V2 类空间与资源 | 两版不同业务内容、共享API+DTO、私有依赖、MR/multiroot/multidex；Host编译API | 两版同时可调用；Class身份与实际wires正确；资源首选/枚举符合标准；API演进不靠旧shape等值；Android31及当前37分别验 |
| V3 选择与直接注入 | A/B consumer不同provider配置，provider再引用自身codec；未选默认、显式、冲突 | DS实际注入正确对象；provider不继承根caller；ranking只用于允许默认阶段；普通调用无生成dispatcher/RPC；同component配置身份可诊断；同接口不同点不串项，ALL不丢项，缺依赖声明可见但不得冒充可用实例，lazy失败不静默跳过；B先就绪且owner已激活、C后就绪时，最终调用实际消费B和C，不能只断言registry数量 |
| V4 冻结与关闭 | 扩展点新增/删除贡献不改变旧快照；新版本安装/禁用/卸载、旧调用挂起、嵌套调用、close、后台工作、Deactivate失败；A挂起调用B时撤销B的必需C并触发SCR自动停用 | 新借用拒绝而旧链收尾；旧配置/资源/native晚加载成功；Host主动停用在业务工作后；SCR自发停用可以先发生，但在途业务资源仍由执行owner保留、会话失败并合作取消，不能提前回收；cleanup不改写结果；逃逸对象不宣称逐方法拦截 |
| V5 真实产品纵切 | bundled Diagnose+独立Provider→资源保存→准备/显示→显式App UID/Shizuku Container→worker直接DS入口 | Feature/Repository定位生产工件，Android实际进入connector；UID/PID/输入/结果与选择一致；不依赖旧Operation生成链；原物理退出门保留 |
| V6 native/数据/高级能力 | JNI/JNA两版本同名依赖、共享/私有JNA、原始bytes与转换、并行旧版数据写者、UI切换、Custom实际引擎 | native不串版本、保留到真正终结；格式/事务/Provider保存顺序不丢；迁移不破坏旧writer；Custom不透明跨进程，未选引擎不冒称完成 |
| V7 回收与维护面 | 重复打开/关闭执行会话及失败注入；标准产物构建 | 无不可归属FD/线程/lease增长；记录启动/RSS趋势；删除映射各有最终consumer和证据；标准模型不另有镜像权威 |

JVM/AVD/真机结论分列；API35旧实验不能外推31/37，DEX descriptor检查不等于Connect加载。没有完整退出证据不能以framework STOPPED或无异常替代。Desktop完整UI/worker支持仍按原范围，不因标准JVM资格通过而扩张声明。

### 10. 实施顺序与删除条件

本版待用户裁定，本轮只交设计。获准后依赖顺序为：标准工件及直接DS真实纵切（V1/V3最小实例）→ Android/类资源与双版本（V2）→ 执行owner/冻结关闭（V4）→ 实际Container/native/数据消费者（V5/V6）→ 删除旧层并验证V7。先用真实产品消费者贯通，不先造完整新SDK再找消费者。

独立可验证的标准工具集成可以先做，但删除旧生产层须对应最终consumer同批接通；不存在长期legacy fallback。当前未提交规范化实现不继续验证或提交为新方向成果，后续按是否服务新设计处理，保全他人工作树差异。

### 11. 授权与证据入口

唯一设计/审查/授权记录为Beads gl-l4k；实施及暂停为gl-luo。作者自检与原非作者critic只审本版实质差异；本轮调研与设计审查不代表实施批准。目标图标记本版待裁定，当前实现图不提前改变。

一手依据：[IDEA扩展点](https://plugins.jetbrains.com/docs/intellij/plugin-extension-points.html)、[VSCode贡献声明](https://code.visualstudio.com/api/references/contribution-points)、[OSGi Whiteboard](https://docs.osgi.org/whitepaper/whiteboard-pattern/Listeners-Considered-Harmful-The-Whiteboard-Pattern-201904.pdf)、[DS](https://docs.osgi.org/specification/osgi.cmpn/8.1.0/service.component.html)、[ConfigAdmin](https://docs.osgi.org/specification/osgi.cmpn/8.1.0/service.cm.html)、[Feature](https://docs.osgi.org/specification/osgi.cmpn/8.0.0/service.feature.html)、[Repository](https://docs.osgi.org/specification/osgi.cmpn/8.0.0/service.repository.html)、[Connect](https://docs.osgi.org/specification/osgi.core/8.0.0/framework.connect.html)、[bnd组件](https://bnd.bndtools.org/chapters/200-components.html)、[bnd基线](https://bnd.bndtools.org/chapters/180-baselining.html)、[Eclipse Feature Runtime实现](https://github.com/eclipse-osgi-technology/feature-launcher)、[Aries Subsystems](https://aries.apache.org/documentation/modules/subsystems.html)。版本来源为Maven Central各工件的maven-metadata.xml，不把主分支SNAPSHOT写成稳定发行。
