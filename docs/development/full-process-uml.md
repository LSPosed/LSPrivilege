# 当前状态全局 UML（**当前工作树权威视图**）

### Container Callback 当前绑定

原SDK在Operation投影后为标注的suspend成员插入入口分支。入口读取接收实例定义加载器的固定 worker 角色，精确 runtime 在初始图解码后绑定已有反向通道与初始对象身份；class按原对象编号、object按精确graph/source/Class回调。原运行owner终结时解除绑定并保留worker终态，后续调用明确失败；App原对象仍遵循普通引用寿命。旧Transfer基础增量已有真实Diagnose证据，本次实例绑定、第三方线程、终结及并发隔离已在 A301SO 通过三个新增 Diagnose 用例，证据见 gl-luo.10；Attack接线见下节，PluginEnv源码已接通，完整验收见gl-luo.11。

```mermaid
flowchart LR
  Mark[Callback suspend成员] --> Build[原SDK入口改写 / D8]
  Build --> Loader[接收实例定义加载器 / 固定worker角色]
  Loader --> Worker[精确runtime / 已有通道与初始身份绑定]
  Worker --> Rpc[原kRPC运行双向流 / Transfer消息]
  Rpc --> Owner[原捕获owner / 精确App接收对象]
  Owner --> Body[App原方法体 / 挂起恢复]
  Body --> Rpc
  Cancel[原运行或单call取消] --> Rpc
  End[原运行owner终结] --> Closed[解除endpoint与身份图 / 保留worker终态]
  Closed --> Failure[旧worker实例后续调用明确失败]
```


### AttackDefinition 当前接线

Host 已移除 AttackSession／AttackUiScope 和作者 open，选中 definition 在 App 提供无参配置／执行 UI 与 Composable 文本。Host 在 Main 只读取一次 executeParam，原 Container 在 worker 执行捕获的 definition；标注 Container.Callback 的回调在 App 原实例更新状态。Container.Ignore 排除实例字段，worker 副本保留 JVM 默认值；它不控制 object 静态初始化。原 owner 的挂起关闭等待直接执行与请求执行终结后再释放资源。

```mermaid
flowchart LR
  UI[同一App definition] --> Config[ConfigurationContent留执行页]
  UI --> Dialog[Content在现有双主题Dialog<br/>运行中不可关闭／终态保留可关闭]
  UI --> Param[Host Main读取一次executeParam]
  Param --> Container[原Container / worker execute T]
  Container --> Transfer[原kRPC Transfer回调]
  Transfer --> UI
  Plugin[插件显式调用Provider] --> Save[原Resource create / 可选精确provider来源]
```

App 主链、Container.Ignore 和 Provider 精确来源均已真实 Diagnose 通过，证据见 gl-luo.9。 执行 UI 已由内联阶段切换原位迁到应用根部的 component Dialog，Host 原状态控制关闭，停止只取消原 Job，不关闭展示实例、不改 Container 调用链。长内容只获得 Host 状态／错误与动作之外的剩余空间，插件自行滚动与布局；Miuix 内容槽给未显式选色的 Material Text 提供对应主题前景色。gl-luo.12 的真实 Diagnose AVD 验证覆盖双主题手机六场景、大屏 success 布局及 Miuix 补色／系统离开返回；不外推为任意插件布局、键盘或进程死亡恢复验证。PluginEnv 源码已接通，本节旧证据不代表其新身份与冻结验证完成。

<a id="global-current-view"></a>

> **时间视点**：当前工作树；只描述源码中已经存在的结构与行为。活跃计划完成后的目标见[活跃计划最终目标全局 UML](active-plan-target-uml.md#global-active-plan-target-view)。两份图回答不同问题，不互相替代。
>
> **导航**：开发环境、Beads / OpenSpec 日常用法与工程工具职责见[开发环境与规划工具](development-environment.md#planning-tools)和[规划工具职责分工](documentation-standards.md#planning-tool-authority)。历史旧图只在[归档快照](../archive/20261203-1934-old-full-process-uml.md)保留。
>
### Manifest 与联网接口增量

唯一 SDK 的 presentation 输入与 KSP 发现的可选 PluginInfo，现已写入同一 plugin.conf；Host 严格解析后沿原精确工厂和捕获 Context 求值。列表和正常详情页共用管理投影及双主题组件。动态展示仅来自已经存在的准备 handle；查看详情不会创建业务实例。AppContainer 已在页面外持有准备 handle，插件 Action 与执行选择器共用精确选择命令，首页订阅同一 definition 状态。versionCode 为必填 Long，作者和静态描述必填；运行操作栏经 component 固定在导航栏上方，正文滚动单独避让。此处描述源码接线；已配置域的交互证据见 gl-75t.4，首次安装由统一安装助理确认后接入默认 App 域，精确 caller 留给用户选择。

```mermaid
flowchart LR
  SDK[唯一 SDK presentation / KSP PluginInfo] --> Conf[plugin.conf]
  Conf --> Static[原管理快照静态投影]
  Conf --> Factory[原精确 factory]
  Factory --> View[捕获 Context 的 manifest 视图]
  Handle[已有准备 handle] --> View
  Action[插件 Action / 执行选择器] --> Owner[AppContainer 精确选择与运行裁定]
  Domain[原域可见集合与全局启停] --> Action
  Owner --> Handle
  Handle --> Session[同一 AttackDefinition 状态]
  Session --> Home[首页状态卡]
  Handle --> Panel[执行页 PluginRunPanel]
  Conf --> BackendStatic[候选静态 name / description]
  Handle --> BackendText[后端原实例 / Composable 文本 / 精确静态回退]
  BackendStatic --> BackendView[原候选与已选项投影 / exactRef]
  BackendText --> BackendView
  BackendView --> Action
  BackendView --> Panel
  BackendView --> Home
  View --> Projection[同一管理展示投影]
  Static --> Projection
  Projection --> List[插件列表]
  Projection --> Details[正常详情页 / component]
  Update[原 AppUpdatePort] --> Deferred[DisabledAppUpdateAdapter / NO_UPDATE]
  Refresh[插件页手动刷新] --> PluginUpdates[AppContainer 独立插件更新状态]
  PluginUpdates --> PluginDeferred[PluginUpdatePort / DisabledPluginUpdateAdapter / NO_UPDATE]
  PluginUpdates --> Cards[按精确安装 key 投影卡片更新状态]
  Report[设置诊断报告 / 双主题组件] -->|无 IO 可用性查询| Upload
  Report --> Transfer[原报告保存 / 系统分享]
  Upload[DiagnosticReportUploadPort] --> Pending[Deferred adapter / 未配置或未实现]
```

本体更新占位不发请求；设置诊断报告沿 AppContainer / UiCompositionOwner 查询上传端口，在双主题组件中显示不可上传原因，原保存／分享动作保留。打开报告入口不生成报告，上传接口不生成成功回执。真实网络行为仍为 TODO。插件页仓库入口现已进入正常子页，经原 AppContainer 的独立仓库状态读取原来源配置和缓存；配置编辑／删除沿原 revision 校验，发行详情保留精确来源身份。页面复用双主题 component，刷新只读本地，远程下载与安装暂不开放。本截面描述源码接线，不替代 Beads 中各项的验证和关闭证据。

### 统一安装助理增量

文件与内置材料进入原安装器的 prepare；暂存仅由本次对象释放，确认前不发布。原 Host 用同一类加载、provider 元数据与 BindingPlan 检查前后域视图，不创建业务实例。保存选择的精确实现退出域可用集合时明确要求重新选择；缺材料知识仍为未知。状态变化拒绝旧检查结果，部分完成可只检查和提交剩余项。旧运行仍持有原精确材料，包内未选 Feature 可以保留为代码依赖而不进入业务集合。网络下载仍为 TODO。

```mermaid
flowchart LR
  Source[文件 / 内置 / 已下载材料] --> Prepared[原安装器 prepare / 暂存 owner]
  Prepared --> Check[原 Manager 前后域视图]
  Check --> Host[原 Android 准备 / BindingPlan]
  Host --> UI[AppContainer / component 双主题助理]
  UI --> Confirm[确认影响 / 原事实重核]
  Confirm -->|状态变化| Check
  Confirm -->|一致| Publish[原发布 / 启停与默认域更新]
  Publish --> Result[逐项真实结果 / 剩余项重新检查]
```

源码边界与实际验证记录见 `gl-75t.8`，不以本图代替设备证据。

### 按入口 Operation 准备增量

SDK 核心从实际 class 和原生成 factory 提取入口绑定事实，随原 plugin.conf 声明进入安装与捕获目录；不把 API 类型引用或其它方法的绑定升级成全插件必需依赖。当前准备请求已接入共享选择页：总览进入单项候选，返回后统一保存，再准备原入口。插件页现已通过静态目录展示已有选择与实际 Attack／PluginUi 功能；点击后才沿同一 Host 解析逻辑检查完整候选，管理保存仅影响后续准备。

```mermaid
flowchart LR
  Classes[编译 class / factory / 同源来源] --> Conf[plugin.conf 入口事实]
  Conf --> Captured[原安装目录 / 捕获固定图]
  Entry[PreparedCaller 指定方法入口] --> Plan[StandardBindingPlan]
  Open[卡片或详情的静态 PluginUi 入口] --> Temporary[原 prepareCaller 临时入口]
  Temporary --> Plan
  Captured --> Plan
  Plan --> Ready[Ready / 构造前检查]
  Plan --> Choice[NeedsSelection / 精确候选]
  Plan --> Failure[Unavailable / 仅影响所请求入口]
  Choice --> Editor[双主题 component / 请求选择页]
  Editor -->|统一保存| Manager[PluginManager 原事务重验候选与 revision]
  Manager --> Domain[原 StandardDomainRecord]
  Domain --> Captured
  Domain --> Directory[插件页已有选择 / 实际功能目录]
  Directory -->|点击后检查| Inspection[原 Plan 按需完整候选检查]
  Inspection --> Editor
  Manager -->|管理保存只返回 / 原命令锁后重读| Directory
  Ready -->|PluginUi| Factory[原 factory 只构造所选页面]
  Factory --> Page[普通 PluginUi 对象 / 捕获 Context]
  Navigation[原导航条目 ViewModel] -->|持有| Page
```

仅构造对象的入口检查构造闭包；显式方法准备覆盖已确定引用，动态未知如实返回诊断。PluginUi 是原 MULTIPLE contribution，不依赖先选 Attack；临时页面选择提交保留持久 Attack caller。页面退出只释放导航持有的普通引用，主题切换由 Compose movableContentOf 保留原导航内容；旧页面仍使用其捕获对象。当前请求选择不自动执行，候选准备失败或需选择时不阻断原有运行项。普通保存关系也按精确 caller／contract 检查；目录不执行 factory，不清除已有选择制造歧义，MULTIPLE 保持原集合。保存中返回后，目录沿原命令锁排在已接受写入之后读取。此处只描述源码接线，管理选择验证见 gl-75t.9，首次默认域缺口仍以 gl-75t.5／gl-75t.8 为准。

> **当前实现截面（源码基线 `cc5a81b4`）**：Android APK 构建以 paths-only `lsprivilege-plugins/index.json` 收录产品选择的 bundled archives；各插件由普通 `PluginManager` installer/runtime 加载。Android `CODE` 由 package Gradle 插件用 D8 转成含 `classes.dex` 的 code-root JAR，并保留 KSP Operation metadata。SDK API 与 Host path 不带 v1/v2 package generation；正式源码没有 `.java` 源码。Host 统一发现 exact Attack、按 exact activation 绑定 Operation/Extension、持有 AttackDefinition，并通过 `PluginRunController` 给 RunPage 提供统一运行入口。无 activation 且只有一个 eligible Attack 时，bootstrap 自动持久化其 exact default APP_UID activation 并验证后进入 Ready；零个或多个候选时保持 `NoAttackSelected`，由用户明确选择。旧产品 catalog/backend/RunViewModel 与对应 UI 已删除，Payload/Finish 应用选择仍保留。
>
> App UID 执行由 `LSPrivilegeApp` 显式注入 `AppUidPluginRunLauncher`：`FrozenRunSnapshot` 经 `PreparedPluginRun` 转成冻结标准 Feature/domain descriptor、只读输入与独立 callable 对象图，随后通过 `IRunHost.prepareExecution` 交给 `:flowhost`；execution 与日志使用同一个 composite KRPC transport。停止请求沿 KRPC `Cancel` 交给插件协作清理。收到业务 terminal 后，Host 请求关闭、等待日志收尾并关闭 transport、destroy/unbind、观察 worker 退出；收尾故障只记 Host warning 并隔离存活 worker，不改写已收到的插件结果。JVM Host fixtures 显式选择本地 launcher。Marker recovery 按当前恢复路径实现。
>
> Host 通用化已由普通外部插件 JVM fixture、跨插件多 profile、Provider 按需打开与关闭、跨 domain exact Provider 选择、activation runtime/store 重开、卸载后不回退和 bundled 安装失败恢复测试覆盖。最终软件门：shared JVM 105/105、Android Host 65/65、Android App unit 51/51；AndroidTest Kotlin 编译与 Debug APK/AndroidTest APK 装配通过，architecture violations/unclassified 均为 0，Host/SDK OpenSpec strict validation 通过。KSP configuration-cache 下 `DefaultProject` 序列化是既有工具链问题，这组 Gradle 验证使用 `--no-configuration-cache`。
>
> `GhostLock_6_6`（API 35 / Android 15）上的 `DiagnoseHostVerticalTest` 在清除数据后的首次唯一 Attack 自动激活、以及保留 activation 的第二次恢复各运行 1/1，instrumentation exit 均为 0。main/flowhost PID 分别为 4276/4349 与 4447/4501，UID 均为 10209；两个 flowhost 均正常退出。第二轮验证 activation 恢复但仍新建 Resource，因此冷启动后选择已有 Resource 仍为 `NOT_RUN`。该设备证据仅证明 Diagnose/AppUid Host vertical，不证明真实攻击、Shizuku、Desktop 或任意第三方 Android 插件。
>
> **2026-12-27 Container 增量**：原载体已移除强制 OperationRef/OperationValue 和 plugin.conf 重建；共享标准准备函数接入 worker。Mondrian API36 Debug 的真实 Diagnose 已验证保存的挂起函数值、无注解对象图的 alias/cycle、原返回类型和远端具体异常/堆栈；首例 Host/worker PID 为 26127/26155。2026-12-28 原链另已接通捕获 Context/Settings/Storage 的原数据代，以及 Resource 原 Host 存储 authority / worker 业务处理；真实 Diagnose 新增一例验证迁移后旧代写入不影响新代、删除后的已物化快照和捕获 ref、worker codec/reader（Host/worker 31036/31067，1/0）。Artifact/流式导出、第三方函数来源、完整取消及 minified 资格仍未完成，不当作步骤8整体通过。
> **2026-12-28 大图增量**：初始图、Resource存储参数/回复及结果图沿原RunHost命令/事件流分片并逐片确认，启动/Terminal分别等待图完整；原Binder parcel检查保留。真实Diagnose以4倍实际parcel大小及两条并发Resource链取得1/0（Host/worker32117/32147）。接收端仍组装普通对象图；Artifact流式内容、独立结果内容owner及完整取消/断链矩阵仍未完成。
> **2026-12-28 既有冻结内容增量**：捕获的 SDK ArtifactSnapshot/冻结payload加入原PFD输入及精确全集校验，输入与返回各有独立保留；原DataContentRetention/包材料owner继续负责内容寿命。真实Diagnose验证删除原记录、准备前关闭源对象、多次open与旧reader继续，以及worker退出后返回内容首次读取，1/0（Host/worker1186/1246）。这里只接通预先持有内容；动态Artifact authority/observe/ingest和新worker内容接管仍未完成。
> **2026-12-28 运行期Artifact增量**：冻结Context已接Host原ArtifactStore，observe持续订阅、worker payload按块进入Host原ingest；动态snapshot在原workspace密封，返回独立retention跨worker死亡。真实Diagnose的成功链、read/close失败无发布、正常Terminal遗留订阅清理三例各1/0。其他worker冻结source、完整断链/死亡矩阵与完整步骤8仍未验收。
> **2026-12-28 Exporter消费者证据**：Host原ExportCoordinator产生的Resource两视图、Artifact与RunResult source，已通过真实Diagnose Exporter contribution在Container worker消费，并返回可在worker死亡后首次打开的source。原source在捕获后/物理准备前关闭，1/0。本批无生产改动；目标sink为内存，不代表SAF或自动跨进程Exporter。
> **2026-12-28 Host-only入口**：PluginRunCoordinator的无插件入口与原带图入口共用execute；格式6独立执行域，Host-only无caller/Feature输入，worker仅跳过插件准备。同一真实Diagnose链验证Host APK callable及插件绑定suspend方法引用2/0；缺失插件图的KType在启动前准确拒绝1/0，未按名字误绑。
>
> **2026-12-28 同图多版本**：原物理准备的描述符改用带长度/摘要的只读 PFD，worker 核验后仍交原 session；Binder 限制不变。真实 Diagnose 同一次 Container 执行两个同名不同来源的版本 callable 和独立 provider callable，逻辑撤出后晚读各自资源，1/0（Host7876/worker7917）。不外推任意第三方编译形态或 minified 资格。
> **2026-12-28 minified Host**：原 AndroidTest 增加显式 release 入口，TraceReferences 生成测试根并保留业务混淆；补齐 Kryo 构造、KRPC 生成 stub/Companion 和 Log4j selector 的反射保留。真实 Diagnose 的 Host callable、同图双版本/独立 provider、冻结数据代/Resource 三例 3/0（Host10436，worker10493/10464/10522）。这是带 Host fixture 的 minified 受测 APK；插件仍用原 D8 产物，不等于普通生产 APK或所有步骤8资格通过。
> **2026-12-28 失败来源增量**：原 Host THREW 分支在具体 Throwable 解码失败时使用既有 RemoteExecutionException，不再误判基础设施失败。真实 Diagnose 两例2/0验证结果编码失败保留已发生副作用且不重试、worker释放后继续执行，以及业务同名异常/worker编码失败/Host解码失败的远端回退。返回值解码失败仍保持基础设施失败。
> **2026-12-28 普通函数值**：真实 Diagnose 直接传普通 Function0，独立 provider 编译输入为 invokedynamic，经现有 D8 后执行；新增一例1/0验证泛型异构/nullable返回、alias和捕获副本修改不回写Host。未改生产运行链，不外推标准JVM hidden lambda。
> **2026-12-28 传输中取消**：原 Diagnose 在 Host 接受首块 Artifact 后取消，核源只关闭一次、无发布、worker退出，并用同Container完成后续导入/删除，1/0。生产终结链未改；仅覆盖该协作reader，不外推阻塞native或传输中硬死亡。
> **2026-12-28 传输中硬死亡**：原 Diagnose 在首块被Host接收后使worker实际SIGKILL，核基础设施失败、未调用source.close、无Artifact发布及PID退出；同Container下一worker成功导入/删除，1/0。生产代码未改，不外推全部临时内容的物理回收。
> **2026-12-28 旧层清退**：已删除无调用者的OperationValue matcher残留（原OperationRegistryImpl.kt早已没有Registry类）；普通Container继续使用原对象图链。独立runtime捕获组合仍未接通，旧公开类型及旧测试消费者也未全部迁移，不将同图多版本或Android主源码编译等同全部收口。
> **2026-12-28 独立准备图组合**：Container 已原位改为 run 内稳定 graphId + 每图原管理事实、类型来源和材料；实际 loader/SDK服务持有原 runtime，Context UUID代替局部计数，原弱对象服务索引及发布回调已删除。worker逐图复用 prepareAndroidCaller，原 storage wire 携带 graphId/Context身份。真实Diagnose同版本两次prepare、迁移/撤出/关闭后保持原Class及数据代，并返回Host各自原Class；另一个Host lambda仅捕获第二图SDK服务亦通过（Host13943，worker13977/14011）。Host KType来源发现初次失败于createType声明解析，改用Kotlin编译器同源Reflection.typeOf入口后仅重跑该项通过（14364/14392）。不据此宣称所有反射声明、非SDK预编译来源或步骤8整体完成。
> **2026-12-28 SDK旧载荷退役**：GeneratedOperationRoute、OperationRef、OperationValue与对应API快照已删除，Operations.resolve/resolveOrNull及普通类/函数使用保持；OperationOutcome随后退出SDK，KernelSnitch使用自身业务结果DTO。原AppUid launcher单测已迁到通用图和结果，2/0；Host单测classpath通过AGP公开callback补回原app Kotlin/AIDL产物，不改正式APK。其余旧fixture仍待迁移。
> **2026-12-28 Settings 旧支路退役**：生产只保留按隔离域及稳定插件family的standardBinding与captured path恢复；同域新旧版本共享数据，Host升级迁移协议及数据代切换均已删除。Context服务测试改用当前接口，旧activation/runtime fixture退役；不恢复普通对象随管理close失效的规则。
> **2026-12-28 旧 wire 残留清退**：SDK 已删除无生产消费者的 OperationFact/序号/终态枚举及 OperationCallResult，metadata 删除未调用的 OperationRefModel/parser；旧专用 wire 测试随已废弃协议清退。生产 Container 仍使用原普通对象图与通用结果，Android 主源码编译通过；其余旧公开类型和测试迁移尚未完成。
> **2026-12-28 第三方预编译函数**：真实 Diagnose 私有引入未使用本 SDK 编译的 Commons Lang3 3.18.0 原 JAR，原 D8/Container 链执行其组合函数，并在 worker 退出后于 Host 再调用返回函数。既有字段恢复路径使用 Objenesis 避免重放业务构造，集合专用 serializer 不变；唯一新增用例失败修正后1/0，Host15651/worker15684，原对象和返回副本状态独立。不外推所有第三方格式或标准 JVM hidden lambda。
> **2026-12-28 worker晚native证据**：真实Diagnose两版本在Host撤出并关闭runtime后，经原Container在worker首次JNI/JNA加载；各自精确路径的maps前后检查、交错计数隔离及共享/私有JNA归属通过，1/0（14895/14926）。生产加载器/native未改；不外推其他ABI或完整native回收资格。


>
> **2026-12-28 在途终结证据**：原生产链经真实Diagnose新增2/0，合作取消等待worker finally中的Host Artifact请求和清理后退出；真实worker自终止报告基础设施失败、未执行finally，同一launcher随后可再执行。未外推全部传输/提交中死亡时点。
>
> **本页优先级**：§0 是当前全局 authority。后续 A0–A6、旧 D7 及历次局部图继续保留沿革和子系统细节；旧内容不得覆盖本节当前状态。

<a id="run-current-views"></a>

> **代号与旧视图入口**：本页后续内容混合历次结构，A0–A6 与 §11.10 的旧 D7 属各自历史计划；Mermaid 内 D1/R1 等仅为节点变量。旧视图按主计划语义映射（[gl-4tt设计](../../tools/engineering/openspec/changes/runtime-foundations/design.md#record-gl-4tt)，`plan-semantic-identifiers`）定位：[P-RUN-IO-001/批次01：脚本](#run-view-r2)、[P-RUN-X-001/批次01：执行主干](#run-view-r3)、[P-LOG-X-001/批次01：日志中枢](#run-view-r4c)。来源S1旧说明仅作为历史正文，不授权接回 carrier；wire 历史见 [P-RUN-IPC-001](../../tools/engineering/openspec/specs/runhost-wire/spec.md#p-run-ipc-001)。

> 2026-10-23 JNI v4 已获用户“按照计划”批准：§11 取代旧的 route/JNI handle/Flow/Finish 局部图。

> **本文件是当前时间视点的唯一全局权威 UML**；目标时间视点另见[活跃计划最终目标全局 UML](active-plan-target-uml.md#global-active-plan-target-view)。旧实现 UML 已归档为[历史快照](../archive/20261203-1934-old-full-process-uml.md)（**仅历史对照**，结构与本件不同）。
> 依据：`rewrite-plan-v2`（A0–A6）· `lua-surface-design`（暴露面 7 条）· `lua-surface-annex-document/-target/-route-switch` · ADR-0008/0009/0010 · `A6-baseline-approval`。日期 2026-10-08。

## 0. 2026-12-20 当前工作树全局视图

### 0.1 组件与 owner

2026-12-28步骤9A已切换唯一SDK及真实bundled产物：每独立发布JAR内一份`META-INF/lsprivilege/plugin.conf`，含模块表、有序根、声明、用途、native及精确依赖；组合ZIP保留独立发布边界。原Feature/Index默认生成与独立code-space输出已退出。2026-12-29步骤9B已将原安装器、声明目录、Host与worker接到这份描述；项目release/module身份携带variant和内容摘要，捕获后的worker不回读live选择。旧manifest/registry/resolver读取层已删除，共用原子文件操作保留。API37 AVD的真实Diagnose已通过双版本callable、撤出后首次native加载、冻结服务引用，以及Host API准入正反例；2026-12-29步骤9C已接通SDK远程产物和原catalog：直接签名JSON携带精确release、plugin.conf摘要及ZIP摘要/长度/位置，原HTTP下载、安装、更新及缓存政策保留；XML/Feature中转与最后OSGi/Felix/bnd/StAX依赖退出。真实Diagnose远程AVD单方法通过，显式SDK签名产物原bytes验证通过。

2026-12-29内置插件已接通标准KMP JVM产物：同一SDK流水线从jvmJar和native产物Provider生成统一plugin.conf，保留具体类API投影/factory，JVM分支不经AAR/D8。原安装器→固定图→JvmModuleClassLoaderFactory支持JVM材料；Android/JVM共用PluginMaterialRetention。真实Diagnose本机macOS ARM64用例已验证跨插件注入、管理关闭/卸载后的首次JNI与JNA、独立捕获图native状态及KernelSnitch非Linux拒绝（1/0/0/0）。完整Desktop UI/Container、其他OS本机native和Linux内核查找效果仍未验证。

```mermaid
flowchart TB
  subgraph BUILD[构建系统无关 SDK 核心与 Gradle 适配]
    direction LR
    API[":plugin-devel:api\nplugin ABI\n@Operation / @Contribution · typed Operation proxy\nExtension Point / PluginContext / runtime contracts"]
    SCHEMA["approved unified plugin.conf model\nSDK generated facts"]
    COREPKG[":shared jvmSharedMain\nPluginDescriptionCodec + declaration catalog\nexact release / module / archive identity"]
    SDKAPI["plugin/module/extension identity + scoped runtime\nOperation / Attack / Provider contracts and generated proxy ABI\nPluginContext · ResourceLibrary · committed API dump"]
    OPKSP[":plugin-devel:operation-ksp<br/>business declarations + contract shape<br/>generated constructor/object/factory entry<br/>ordinary class/function Operations; no DS or dispatcher generation"]
    PKGPRODUCER["plugin-devel/sdk-gradle-plugin<br/>sole org.lsposed.lsprivilege.plugin-sdk<br/>KMP resolved inputs / task wiring / standard publications"]
    SDKCORE["plugin-devel/sdk-core<br/>shared ASM + kotlin-metadata projection<br/>factory compiler plugin / bundle builder<br/>plain library + reference CLI; no Gradle runtime"]
    OPREFERENCE["pure class API + origins<br/>deterministic compile-only view + dependency metadata<br/>same canonical classes as packaged api.jar"]
    DIAGNOSEPKG[":bundled-plugins:diagnose<br/>direct concrete Operation + extension point/contributions<br/>Attack / AttackUiProfile"]
    PLANPROVIDERPKG["independent plan Provider package<br/>pluginId=diagnose-plan-provider"]
    KSNITCHPKG[":bundled-plugins:kernel-snitch<br/>two ordinary blocking Operations · JNA adapter<br/>ARM64 DSO · one exported exact-size primitive"]
    PACKAGE["KMP Android AAR → D8 / JVM JAR → class projection<br/>one plugin.conf per release JAR → distribution ZIP<br/>module ownership + declarations/content/native facts<br/>Android minAPI/ELF + JVM minimumJava/native resource prefix"]
    APKASSET["androidApp generated assets<br/>lsprivilege-plugins/index.json<br/>numbered standard distribution ZIPs"]
    UIAPI[":plugin-devel:ui-api jvmSharedMain\nAndroid + Desktop Compose ABI\nplugin UI contracts + shared Material/Miuix components, kit and theme"]
    TESTKIT[":tools:tests:testkit jvmSharedMain\nmetadata/archive / lifecycle / fake RUN_SESSION / classloader / Compose fixtures\nSDK contract tests only; no production Host"]
    HOST[":shared jvmSharedMain + Android/JVM loaders\ncaptured release/module graph / classloaders\nGeneratedOperationModule admission + local proxy dispatch\nactivation domain: exact global AND domain-enabled installs\ncaller-specific Operation + Extension Point bindings\nHost UI/persistent enable management NOT_RUN"]
    LOGRT[":shared jvmSharedMain\nLog4jRuntime · App product LoggerContext\nnative Logger · product appenders · finite drain/stop"]
    LOGADAPTER[":shared jvmSharedMain\nHostContextualLogger + isolated LoggerContext\nRunHost transport appender/sender + App redelivery seam"]
    API --- SDKAPI
    SDKAPI --> LOGADAPTER
    HOST --> LOGADAPTER
    SDKAPI -. generated code target ABI .-> OPKSP
    OPKSP --> PKGPRODUCER
    DIRECTFACTORY --> ANDROIDBUNDLE["original SDK build entry<br/>JDK ZIP + ASM + D8 Android JAR<br/>Gradle exact producer graph + unified plugin.conf<br/>real bundled and external SDK distributions"]
    OPKSP --> DIRECTFACTORY["PluginDefinitionProvider / DefinitionLookup<br/>CallerDefinitionGraph exact factory execution<br/>no Koin Scope/qualifier; no business instance cache<br/>original Host prepareCaller + App activation connected"]
    ANDROIDBUNDLE --> PACKAGEDARTIFACT["data.artifacts + content.file<br/>frozen exact bundle declarations<br/>PluginDataRuntime → existing ArtifactStore<br/>material retained for late readers"]
    PACKAGEDARTIFACT --> UNIFIEDINPUT["original installer → captured plugin.conf<br/>Host and worker share preparation<br/>exact module graph + retained material"]
    UNIFIEDINPUT --> HOST

    DIAGNOSEPKG --> PACKAGE
    PLANPROVIDERPKG --> PACKAGE
    KSNITCHPKG --> PACKAGE
    PKGPRODUCER --> SDKCORE --> PACKAGE --> APKASSET
    OPKSP --> SDKCORE
    SDKCORE --> OPREFERENCE --> PLANPROVIDERPKG
    PACKAGE --> RUNTIMETYPES["runtime-types.jar: existing exact shared type material<br/>Android DEX / JVM classes; api.jar remains JVM identity"]
    RUNTIMETYPES --> HOST
    SDKAPI --> UIAPI
    UIAPI --> HOST
    SDKAPI --> TESTKIT
    UIAPI --> TESTKIT
    COREPKG -. test-only manifest proof .-> TESTKIT
    COREPKG --> HOST
    TESTKIT -. package fixtures .-> HOST
    SCHEMA -. generated resource .-> COREPKG
  end

  MAIN --> LOGRT
  LOGADAPTER -. "reusable logging runtime connected through current App UID KRPC carrier" .-> LOGRT

  subgraph H5LOCAL["SDK Host/runtime；JVM fixture 与 Android App 共用"]
    direction LR
    ACTIVATE["StandardPreparationInput\ncaptured Feature/domain membership\nexact requester-plugin / contract selections"]
    RUNCOORD["PluginRunCoordinator\nshared Container.execute(block)\nHost code + independent frozen graphs / exact type sources"]
    RUNSNAP["FrozenRunSnapshot\none-shot split"]
    RUNPARTS["FrozenRunParts\nstandard physical preparation + callable graph"]
    RUNMAT["explicit PluginRunLauncher\nJVM: LocalPluginRunLauncher\nAndroid: AppUidPluginRunLauncher (descriptor + inputs via read-only PFDs)"]
    PREPARED["PreparedPluginRun\nphysical descriptor + keyed inputs including frozen payloads\ncallable graph stays separate"]
    RUNRUNTIME["PluginRunRuntime lifecycle owner\nexplicit execution callback; old registry reconstruction removed"]
    RUNREG["prepareAndroidContainerExecution\nper-graph shared prepareAndroidCaller + fresh coroutine\ngraphId / Context UUID / original data generations"]
    RUNRESOURCE["original FileResourceLibrary storage authority\nRoom/content/revision retention in Host"]
    RUNARTIFACT["original ArtifactStore in Host\nobserve + bounded worker ingest\nindependent snapshot/result retention"]
    RUNREG -->|existing storage requests and bounded chunks| RUNARTIFACT
    RUNARTIFACT -->|facts and verified content in original workspace| RUNREG
    RUNREG -->|storage requests over existing KRPC| RUNRESOURCE
    RUNRESOURCE -->|correlated storage facts| RUNREG
    RUNTERM["PluginRunSession\noriginal result / body exception / runtime terminal\ncleanup facts are not public"]
    RUNKRPC["RunHostKrpc shared connector\none transport/client/server; registers logging + execution"]
    RUNRPC["RunExecutionRpc JVM slice\none execute + Cancel + Started/Terminal"]
    ACTIVATE --> RUNCOORD --> RUNSNAP --> RUNPARTS
    RUNPARTS --> RUNMAT --> PREPARED --> RUNRPC --> RUNRUNTIME --> RUNREG --> RUNTERM
    RUNKRPC --> RUNRPC
    RUNKRPC --> LOGRT : independent logging RPC
    RUNPARTS -. "callable graph + exact type table" .-> RUNRUNTIME
    RUNSNAP -. "exact package versions + domain/caller bindings" .-> RUNPARTS
    RUNPARTS -. "PhysicalRunCarrier / RunExecuteRequest" .-> RUNRPC
    HOST --> ACTIVATE
  end

  UIAPI -. "Attack session + selected ResourceRefs" .-> RUNCOORD

  subgraph APPHOST["Android app-process generic Host path"]
    APKPLUGIN["APK assets\nindex.json + numbered plugin archives"]
    BOOTSTRAP["AndroidPluginHostBootstrap<br/>import standard bundled distributions<br/>capture standard domain → original RuntimeSet / Data / AttackHost"]
    MANAGEMENT["PluginManager.managementSnapshot<br/>static installed directory + enable facts<br/>AppContainer independent management state → Material/Miuix plugin page<br/>install / enable / withdraw → original PluginManager<br/>management commands do not prepare or close RuntimeSet"]
    BINDING["PluginActivationStore per Host domain\ndomain installations + exact Attack / Operation / ordered Extension refs\nglobal enable remains in PluginSelectionStore"]
    RUNTIMESET["PluginRuntimeSet\ncaptured exact graph + Android module loader\ngenerated factories / Attack / UI / Provider contributions"]
    ATTACKHOST["AttackRuntimeHost\nlist/open exact Attack\nresolve profile refs by point + attackId"]
    RESOURCE["ResourceLibrary<br/>typed contract + key → coverage / exact source<br/>ordinary Operations remain independent"]
    RESOURCEDB["Room revision + logical document<br/>SQLite JSON field projection / original content references"]
    RESOURCEREADER["captured MULTIPLE ResourceReader contributions<br/>pure K/T facts → select → original factory → read(key)"]
    RESOURCESNAPSHOT["materialized requested fields<br/>snapshot.read constructs independent caller values"]
    CONTAINER["AttackRuntimeHandle&lt;R&gt;<br/>generic Container API<br/>ordinary function graph → original App UID carrier<br/>frozen service rebinding pending"]
    RUNPAGE["RunPage Material / Miuix\nPluginRunController: Loading / NoAttackSelected / Ready / Unavailable\nonly Ready enables shared Run action"]
    OVERLAY["AttackUiProfile.Runtime\nHost result / failure in Run dialog overlay"]
    APKPLUGIN --> BOOTSTRAP --> RUNTIMESET --> ATTACKHOST
    BOOTSTRAP --> MANAGEMENT
    BOOTSTRAP --> BINDING --> ATTACKHOST
    ATTACKHOST --> RESOURCE --> CONTAINER
    RUNTIMESET --> RESOURCEREADER --> RESOURCE
    RESOURCE --> RESOURCEDB
    RESOURCE --> RESOURCESNAPSHOT
    RUNTIMESET --> CONTAINER
    RUNPAGE --> ATTACKHOST
    RUNPAGE --> OVERLAY
    CONTAINER --> OVERLAY
  end

  subgraph H6ANDROID3A["Existing Android IRunHost carrier; ordinary function graph connected"]
    EXECPARCEL["IRunHost.prepareExecution\nrun identity + physical descriptor + keyed PFDs"]
    EXECPREP["AppUid one-shot prepared owner\nlock registers attempt/publishes owner; physical I/O stays outside"]
    EXECQUIESCE["worker-owned async quiescence\nwaits for attempt + Binder borrow + active/closing owner"]
    EXECFAILED["failed cleanup remains owned\npersistent forced intent/budget claims exact owner at most once\nordinary close cannot steal forced cleanup or reset budget"]
    EXECTOMB["physical close tombstone\nPREPARING close preserves identity until clean quiescence"]
    PFDOWNER["Binder endpoint owns duplicated PFDs\nsession synchronously borrows; endpoint finally closes"]
    ANDCOMPOSITE["one Android kRPC connector\nlogging + stable execution endpoint"]
    LATEBIND["prepared workspace ↔ endpoint late-bind\nexact identity reserved through opening, prepare, bind and cleanup\nclaim under monitor; construct outside; publish once\nconstructor failure after stop settles exact physical owner"]
    RUNTIMEFAIL["sealed runtime cleanup FAILED/UNKNOWN fact\nno domain cleanup retry; worker cutoff continues\nproduct/successor projection NOT_RUN"]
    EXECPARCEL --> PFDOWNER --> EXECPREP --> RUNMAT
    EXECPREP --> EXECQUIESCE
    EXECQUIESCE --> EXECFAILED : close failure
    EXECFAILED --> EXECQUIESCE : one delayed forced retry or same-identity retry
    EXECPREP --> EXECTOMB : close during PREPARING
    EXECPREP --> LATEBIND --> ANDCOMPOSITE
    ANDCOMPOSITE --> RUNRPC : same connector carries execution + logging
    RUNTERM --> RUNTIMEFAIL --> ANDCOMPOSITE : terminal sealed before worker close
  end

  subgraph MAIN["Android main process · 当前产品装配"]
    direction LR
    HOSTCONTAINER["AppContainer\nAndroidPluginHostBootstrap + PluginRunPanel"]
    SELECTOR["RunPage\nexact Attack candidates when activation is absent"]
    STORE["PluginActivationStore\nselect exact Attack → persist → reopen runtime"]
    RUN["PluginRunController\nReady enables shared Run button"]
    HOSTCONTAINER --> SELECTOR --> STORE --> HOSTCONTAINER
    HOSTCONTAINER --> RUN
  end

  subgraph PHYSICAL["Current physical execution carrier"]
    direction LR
    BINDER["IRunHost\nrequestClose=6 / openKrpcEndpoint=7 / prepareExecution=8 / destroy=16777114"]
    ENDPOINT["RunHostBinderEndpoint\nparcel bound + read-only regular PFD validation"]
    SESSION["RunHostSession\nworkspace / logging owner / prepared execution / death barrier"]
    APPUID["AppUidRunHostService\n:flowhost framework entry"]
    SHELLHOST["ShizukuShellRunHostService\nshared session; shell frozen payload verified"]
    KRPC["Composite execution + logging KRPC"]
    CARRIER["PreparedPluginRun → PhysicalRunCarrier"]
    BINDER --> APPUID --> ENDPOINT --> SESSION
    BINDER --> SHELLHOST --> ENDPOINT
    SESSION --> CARRIER
    SESSION <--> KRPC
  end

  API -. runtime ABI .-> HOST
  HOSTCONTAINER --> APPHOST : AppContainer startup / RunPage
  APKASSET --> APKPLUGIN : generated asset source
  CONTAINER --> APPUID : App UID one-shot prepared execution
  CONTAINER --> SHELLHOST : explicit shell domain; Diagnose frozen payload
```

当前不变量：

- APK paths-only index 只列归档路径；各插件 manifest 是身份、版本、target 和 contribution 的唯一 authority。所有归档进入同一 `PluginManager.installBundled`、Registry 和 module runtime。
- 全局 enable 由 `PluginSelectionStore` 持有；`PluginActivationStore` 按 Host domain 持有 domain installations 与 exact Attack/Operation/Extension refs。它不复制全局 enable 状态。
- Attack 候选使用 `ExactExtensionRef` 标识和打开；业务 ID 重复的不同安装不会被当成同一对象。无 activation record 且恰有一个 eligible Attack 时，Host 生成并保存 exact default APP_UID activation，再验证并打开该 Attack；候选为零或多个时进入 `NoAttackSelected`，用户选择 exact ref 后持久化并关闭/重开 runtime。
- App/RunPage 使用通用 `PluginRunController`；`NoAttackSelected`、`Loading`、`Unavailable` 都不发起攻击，只有 `Ready` 调用保存的 exact Attack。当前源码没有 controller 缺失时回落旧 Run action 的接线。
- 旧产品 `BackendUiCatalog`、catalog/backend projection/selection/presentation、`RunSessionCoordinator`、`RunViewModel` 与对应旧 UI 已删除；AppContainer 的攻击权威是 `AndroidPluginHostBootstrap` / `PluginRunPanel` / `PluginRunController`。Payload/Finish 选择仍由应用选择仓库提供。`PluginRunLauncher` 已由 Host 显式注入，Android 产品使用原位更名的 `AndroidPluginRunLauncher` 经物理 RunHost 启动；App和Shizuku复用同一run handle/PFD/kRPC/session，Shizuku冻结载荷已在Mondrian实际shell UID 2000通过Diagnose；Context恢复不再提前打开未使用的Settings/Storage；其原路径仍在实际使用时校验。取消、launcher关闭及terminal已到/log排空暂停时client死亡已在shell通过；物理caller材料归原workspace清理。Settings/Storage已原位使用App externalFilesDir/plugin-state共享根，保留原隔离域/family，MultiProcessDataStore不变；精确状态根及原材料owner拥有的temporary父目录随图交付，Resource和代码仍在原位置。Mondrian新增Diagnose用例验证双进程80次原子更新、文件锁/mmap/native/rename、cache/temporary、另一域隔离、worker新Context及退出后temporary晚读，1/0（4.893s）。随后新增的日志暂停时worker硬死亡路径已在App UID与shell通过：原run handle确认死亡后精确清理本次workspace，shell复用原requestClose短绑同类服务，未新增RPC或后台管理；日志incomplete、晚到stop不替换终态、worker与清理服务实际退出均已核。步骤10关闭，最终产品日志UI门仍独立保留；旧 v1 `RunHostPluginLoader` / API 已从生产树删除。正式源码不含旧 v1/v2 package directories 或 `.java` source，SDK API 与 Host path 均为 generation-neutral。
- Diagnose core 与 plan Provider 是独立插件包；KernelSnitch 也是独立 bundled 工具包，因此 APK bundled archive 列表当前包含三个包。Android `CODE` code root 由官方 package Gradle 插件转换为含 `classes.dex` 的 JAR，并保留 KSP operation metadata；KernelSnitch 包另带 plugin-owned ARM64 `NATIVE` entry。Diagnose Provider 准备与 plan 提交已有 AVD 纵切；KernelSnitch production C primitive 已在 A301SO 上通过 exact-size、全部候选尝试、collision/scan 两阶段 deadline 与 thread/fd/mapping/affinity 终结观测，packaged Kotlin operation 经 generic Host/RunHost/`NATIVE` entry 的真机端到端调用仍为 `NOT_RUN`。JVM Host 的外部插件证据来自独立非 Diagnose fixture；它覆盖 installer、module loader、AttackHost 与冻结 snapshot，不覆盖 physical worker。
- KernelSnitch 的公开合同只有普通（非 suspend）的 `findMmStruct` 与 `probeMmStructSlabSize`；二者同步阻塞且不共享调用状态。probe 对每个不同 size 调用同一个 exact-size native primitive并返回全部 `matchingCandidates` 与逐项证据；A301SO 已证伪“首个 address match 就是 slab size”，所以 native-only probe 保持 `mmStructSlabSize=null`，调用者仍需 sysfs 或其职责内的 preparation validator。正常终态下 candidate context 的 waiter/scan thread 经 stop/wake、join 与 unmap 后才返回或进入下一 size，join 等终结无法证明时则返回 `Unknown/HELD`、保留仍可能被引用的资源到 one-shot RunHost 退出且不继续 probe。native 不公开阶段 handle，不执行 payload preparation、W 阶段或 profile 写入；地址报告绑定当前 RunHost PID/start-time。
- 通用 App UID Container 已在原 launcher 打开 `AndroidLogProducts` 运行 session，捕获现有 operational preferences；原 logging 调用排空后送 End，原 private writer 提供冻结文件前缀，MediaStore 使用同一编码器独立发布。日志缺失／输出失败不改写业务结果。当前产品管线由 Log4j root 直接接各输出的标准有界 AsyncAppender，删除中央异步转发和自研无限队列工厂；各运行 record/barrier 仍由同一 reader 顺序提交。入队与终结等待沿原deadline使用可中断调用；结束请求保存在原输出registry，原Log4j输出线程在队列尾完成幂等关闭，End marker入队中断不再丢失清理意图。Android Binder 接收邮箱只作非阻塞转交，不再设置128条满即断开的上限；发送仍为rendezvous，生产者背压复用kRPC现有每调用32条窗口。Binder回调不等待业务消费，取消和EOS继续走原协议；运行实际取消/失败时，Host先取消原日志调用，再请求worker关闭；原日志scope保持到执行协程cleanup完成才释放，避免launcher关闭先杀掉carrier。worker由日志调用终结关闭原session并释放barrier等待者，不靠两轮日志排空超时；成功结果后的迟到停止请求不截断正常排空；不新增credit/ACK层，也不将每调用窗口宣称为整个连接的内存硬上限。这不宣称第三方协议内部所有控制队列都被替换，也不代表Shizuku／decision整体验收完成。
- Binder endpoint在所有prepare出口逆序关闭decode PFD，并只接收只读regular-file物理输入。Prepared execution owner管理workspace、peer death与cleanup barrier；archive 沿当前 App UID PreparedPluginRun/PhysicalRunCarrier 路径使用，不再经过旧独立 loader。
- 当前 `@Operation` / `@Contribution` 由 KSP 生成合同、代理、`GeneratedOperationModule` 与本地 dispatcher；Host admission 从各 module loader 读取生成模块，因此可登记普通/挂起、多参数与整类 callable。生成的 transport adapter 是独立可选路径，不能运输的 callable 仍可本地代理调用。
- `PluginSetResolver` 以完整 `PluginPackageIdentity`（plugin ID、versionCode、target）构造安装集合和 module graph；module identity、依赖边和 classloader 索引均保留版本。依赖声明匹配多个已启用版本时报告歧义，不按安装或遍历顺序选择。全局启用集合与 activation domain 的精确成员集合分开；一个安装只有在二者均启用时才进入该 domain。
- `OperationBindingPlan` 在 Host activation 时按 `(domain, caller, contract)` 选取精确 Operation contribution，并为 Extension Point 按 caller/domain筛选贡献与执行 cardinality 检查。重复 point ID 的定义按 JVM `Class` identity 处理；同一 Class 的多个 owner 全部保留，shape 不一致或 caller 可见的 Class identity 歧义会明确失败。
- Host 将 activation domain 成员、caller-specific Operation/Extension 选择及精确依赖闭包冻结到 `PhysicalRunCarrier`；`RunExecuteRequest` 携带本次 operation caller。worker 还原相同安装版本、模块闭包和绑定后调用生成 dispatcher。清理失败通过现有 runtime 日志/终态路径处理；`RunCleanupFact` 不属于公开结果合同。
- `PluginContext.operations.resolve<T>()` 是公开的普通对象入口；新生成器输出直接 factory，旧 Host dispatcher 尚待接替；旧 `OperationClient`、`OperationExecutor`、`OperationCatalog` 及公开 Service/State 持久化合同已从 SDK API 移除，`PersistentStateStore` 与 `ServiceContainerImpl` 源文件已删除。Extension 实例仍由 Host runtime 按 activation domain 管理生命周期。
- 统一结构化读取沿原 `ResourceLibrary.read<T>(key, source)` / `snapshot<T>`；Host 发布在原 Room revision 事务中保存完整声明 schema 与正文，查询由 SQLite 投影字段。原 `StandardBindingPlan` 提供完整的冻结 `ResourceReader<K,T>` contribution 元数据，唯一来源确定后才调用原 factory；`Operation` 本身不增加读取用途位。精确 source 固定来源图，snapshot 固定已申请内容；普通对象的可达性不由管理关闭强制失效。实现与 Android 证据见 Beads `gl-c84.6`，不把这段链路等同于整个数据/迁移模块完成。
- `PluginActivationStore` 现有 JVM 集成测试将 exact records 写入后关闭 Store/PluginManager/runtime，再以新实例恢复 Attack/UI/Provider bindings；同一 caller 可在两个 domain 绑定不同 Provider 版本，卸载已选 Provider 后保留 invalid record 并明确失败，不回退。
- 通用 JVM Host 的独立外部插件 fixture 覆盖 `installExternal` → PluginSet/classloader → AttackRuntimeHost → generated Operation reference → `ATTACK_ROOT` frozen snapshot；fake launcher 只验证 Host snapshot/结果处理边界，不声称物理 worker 执行。
- `AttackRuntimeHost` 直接渲染所选 `AttackDefinition.Content(scope)`；独立 UI profile
  贡献、attackId 匹配和第二选择已从源码移除。scope读取原运行阶段流，页面复用
  同一后端/session/outcome及冻结材料；本次页面验证仍待完成。
  Provider contribution 只在对应准备请求到达时解析/open；handle close
  取消并等待准备任务完成，再释放 Container。Android 产品仍通过 generic
  `PluginRunController` 和统一 Run action 进入；Diagnose AVD 纵切证明其独立
  Provider 准备，但不是任意第三方 Android 插件验证。
- `RunPage` Material/Miuix 共用 Run action；当前安装的 Diagnose UI profile 提供准备页和 runtime overlay。`NoAttackSelected` 会列出可选 exact Attack，选择会持久化并重开 runtime；没有候选时显示明确空态。攻击 Operation 在 `:flowhost` 进程执行，日志与 execution 共用 composite KRPC；Host 的停止请求经 cooperative Cancel 发送，并在业务终态后请求关闭、等待日志 drain、关闭 transport、destroy/unbind 与进程退出。收到业务终态后的收尾告警不改写插件 outcome。
- Build、定向 JVM/Robolectric、`compileDebugAndroidTestKotlin` 与 APK assembly
  检查通过；这只证明 AndroidTest 源码编译，不证明设备执行。Diagnose AVD
  纵切已有 Provider 执行证据；任意第三方 Android 插件的 Provider 执行、
  Shizuku、外部插件导入 UI、冷启动 resource selection、i18n、native 与 Desktop
  仍未验证或未实现。旧 Android instrumentation fixtures 与仅供其使用的
  D8/physical asset generator 已删除。

- manifest v2 的静态准入仍校验包文件、module、依赖及可选 transport operation descriptor；生成的本地 Operation 合同由 module 内 `GeneratedOperationModule` 提供给 Host admission，不以 transport descriptor 作为本地调用的唯一来源。§0.1 的 Diagnose 是当前接入 package 的 App caller；这不代表任意第三方包、Android device 执行或后续 domain 路径均已验证。

- `:tools:tests:testkit`现有fake `RUN_SESSION` registry只用于合同验证：它按完整`OperationRef`路由现成dispatcher，为dynamic调用分配run-local单调identity，将合法terminal/effect投影成不含request/result的Host-owned fact，并在并发乱序完成后保留call-order identity；fixture还证明typed/dynamic进入同一service method、取消不重试及owner逆序close。它不解析真实PluginSet、不加载class、不实现`RunResources`物化或APP/Shizuku/Desktop transport，因此不是production Host。

- `LocalPluginRunLauncher` 使用 `LocalRunMaterializer` 复制并复验冻结的物理输入；`PluginRunRuntime` 创建独立 module loader、context、Extension runtime、Operation registry 与 `RUN_SESSION` scope。它是 JVM Host/runtime 实现。Android `AppUidPluginRunLauncher` 使用 `PreparedPluginRun`、`IRunHost.prepareExecution` 与同一 composite KRPC 上的 execution/logging；代码编译、Robolectric 测试和 APK assembly 已验证。真实 Android device/AVD execution 仍为 `NOT_RUN`。

### 0.2 通用 Host 与 App UID 物理运行状态

```mermaid
stateDiagram-v2
  state "one generic Host domain" as PluginHost {
    [*] --> LOADING
    LOADING --> NO_ATTACK_SELECTED: no saved activation
    LOADING --> READY: no record + exactly one eligible Attack; persist exact default activation; reopen/verify
    NO_ATTACK_SELECTED --> LOADING: zero or multiple eligible Attacks; user chooses exact candidate and persists activation
    LOADING --> READY: saved exact activation restored
    LOADING --> UNAVAILABLE: index / install / activation failure
    UNAVAILABLE --> [*]: no execution action; report reason
    READY --> RUNNING: Host Run action
    RUNNING --> OUTCOME: business result R delivered
    RUNNING --> RUN_FAILURE: RunInfrastructureFailure or input failure
    OUTCOME --> [*]: runtime UI presents result
    RUN_FAILURE --> [*]: runtime UI presents failure
  }

  state "App UID physical RunHost process" as RunHost {
    [*] --> NEW
    NEW --> PREPARED: request + PFD verified and materialized
    NEW --> REJECTED: prepare fail closed
    PREPARED --> RUNNING: execute accepted
    RUNNING --> TERMINAL: plugin terminal delivered
    PREPARED --> TERMINAL: close before start
    REJECTED --> DESTROYED: plugin-tainted or authorized close
    TERMINAL --> DESTROYED: requestClose + log drain + destroy/unbind + process exit
    DESTROYED --> [*]
  }

  state "one local PluginRunSession (JVM/local launcher)" as H5Run {
    [*] --> STARTING
    STARTING --> RUNNING: independent runtime opened
    RUNNING --> STOP_REQUESTED: idempotent nonblocking stop
    RUNNING --> CLOSING: primary outcome
    STOP_REQUESTED --> CLOSING: existing invocation settles with its own outcome
    CLOSING --> CLOSED: best-effort cleanup attempted; terminal published
    CLOSED --> [*]
  }
```

### 0.3 Historical Diagnose v1 / RunHost sequence（业务链已删除）

> **历史图，已被 §0 当前图取代（2026-12-14）**。下图只记录已删除的旧业务链，不代表当前源码调用关系。旧 catalog/backend/RunViewModel/RunPage 与 v1 `RunHostPluginLoader` / API 均已从生产树移除；当前 Android App UID execution 使用物理 carrier 与 composite KRPC。

```mermaid
sequenceDiagram
  participant UI as Android UI
  participant Main as RunSessionCoordinator
  participant Catalog as READY BackendCatalogView
  participant Freeze as AndroidRunInputFreezer
  participant Host as App/Shizuku RunHost
  participant Stage as RootArtifactStagingAdapter
  participant Loader as RunHostPluginLoader
  participant Adapter as PluginBackendFlow
  participant Plugin as DiagnoseRun
  participant Native as DiagnoseNativeBinding/DSO

  UI->>Main: start(selected backend key)
  Main->>Catalog: resolve same-generation descriptor + PluginObjectRef
  Catalog-->>Main: DIAGNOSE + plugin coordinate; per-file hashes verified at admission
  Main->>Freeze: freeze object, preferences, Payload/Finish cutoff
  Freeze-->>Main: archive PFD + typed request lease
  Main->>Host: prepare(request, PFD)
  Host->>Host: structure/fingerprint → PFD basics → validated dup holder
  Host->>Stage: transfer ordinary PFDs, stage and close
  Host->>Loader: transfer archive PFD, copy and close
  Note over Host,Loader: endpoint finally closes only Binder decode PFDs
  Loader->>Loader: verify, extract, validate domain/API/ABI
  Loader->>Plugin: construct entry and instantiate one run
  Loader-->>Host: prepared PluginBackendFlow + execution lease
  Main->>Host: execute
  Host->>Adapter: run(Host BackendFlowInput)
  Adapter->>Plugin: execute(narrow DiagnosticRunContext)
  Plugin->>Native: runChain / logs / handoff
  Native-->>Plugin: native and shell facts
  Plugin-->>Adapter: DiagnosticRunResult
  Adapter->>Plugin: close through resource owner
  Adapter-->>Host: BackendRunFacts → RunReport
  Host-->>Main: terminal snapshot + drained logs
  Main->>Host: requestClose
  Host->>Host: close execution lease, then delete workspace
  Main->>Host: destroy, then unbind/remove service
  Host--xMain: business binder death / physical PID exit
  Main-->>UI: accepted terminal, or transport failure on death timeout
```

### 0.4 H5进程内Backend/Preparation child调用

> 历史图：保留当时的 Backend/Preparation child 设计沿革，不属于当前 API/Host 路径；当前实现见 §0.1、§0.2。

```mermaid
sequenceDiagram
  participant UI as BackendUiSession / PreparationContext
  participant Coord as PluginRunCoordinator
  participant Encoder as generated RequestEncoder
  participant Data as PluginDataRuntime
  participant Mat as LocalRunMaterializer
  participant Runtime as independent PluginRunRuntime
  participant Registry as OperationRegistry
  participant Service as RUN_SESSION plugin service/native

  UI->>Coord: Backend draft lease或同步child OperationCall
  Coord->>Encoder: exact DTO encode（Backend）
  Encoder-->>Coord: OperationValue + every nested ref
  Coord->>Data: snapshot exact configuration/artifact refs
  Coord->>Coord: dependency-first module/file closure
  Coord->>Coord: FrozenRunSnapshot.split() exactly once
  Coord-->>Mat: physical-only FrozenPhysicalRunPreparation(owner transfer)
  Mat->>Mat: regular/no-symlink + size/SHA-256；copy read-only workspace
  Mat->>Runtime: materialized HOST workspace + separate frozen invocation
  Runtime->>Runtime: new loaders→contexts→services→extensions→admission→RUN_SESSION
  Runtime->>Registry: primary/child OperationCall exactly once
  Registry->>Service: generated guard then lazy exact service
  UI->>Runtime: requestStop (optional, idempotent)
  Runtime->>Registry: stop accepting new OperationCall
  Runtime->>Service: existing RUN_SESSION stop handler at most once
  Service-->>Registry: typed outcome；no Host retry
  Registry-->>Runtime: OperationFact
  Runtime->>Runtime: dispatcher→scope→extensions→services→loaders→workspace cleanup
  Runtime-->>UI: terminal/child result only after cleanup
```

### 0.5 H5 owner关系

> 历史图：保留当时的 owner 模型沿革，不属于当前 owner 图；当前实现见 §0.1、§0.2。

```mermaid
classDiagram
  PluginRuntimeSet *-- PluginDataRuntime
  PluginRuntimeSet --> PluginRunCoordinator
  PluginRunCoordinator --> FrozenRunSnapshot
  FrozenRunSnapshot --> FrozenRunParts
  FrozenRunParts *-- FrozenPhysicalRunPreparation
  FrozenRunParts *-- FrozenOperationInvocation
  FrozenPhysicalRunPreparation *-- RetainedInstalledDirectories
  FrozenPhysicalRunPreparation *-- ArtifactSnapshot
  LocalRunMaterializer --> FrozenPhysicalRunPreparation
  LocalRunMaterializer --> MaterializedRunWorkspace
  RunExecutionSessionService *-- MaterializedRunWorkspace
  RunExecutionSessionService --> PluginRunSession
  RunHostKrpcClient --> RunHostLoggingRpc
  RunHostKrpcClient --> RunExecutionRpc
  RunHostKrpcServer --> RunHostLoggingRpc
  RunHostKrpcServer --> RunExecutionRpc
  IRunHost --> PhysicalRunDescriptor : prepareExecution; no Q
  IRunHost --> OwnedExecutionInputs : keyed read-only regular PFDs
  AndroidRunHostSession *-- MaterializedRunWorkspace : prepared owner before execute
  PluginRunRuntime *-- MaterializedRunWorkspace
  PluginRunRuntime *-- FrozenOperationInvocation
  PluginRunRuntime *-- PluginModuleRuntime
  PluginRunRuntime *-- PluginServiceRuntime
  PluginRunRuntime *-- PluginExtensionRuntime
  PluginRunRuntime *-- ScopedServiceContainer
  PluginRunRuntime *-- OperationRegistryImpl
  PluginRunSession *-- PluginRunRuntime
```

## 1. IPO（端到端，数据级）

```mermaid
flowchart LR
  K["Kotlin resolve"] --> D1["① 数据面\nHOCON 合并（builtin/imported/overrides）"]
  K --> D2["② 计划\nLua 文本 + 大小 + sha256"]
  K --> D3["③ 收尾 payload\n执行脚本 / LKM（bin + sha256）"]
  D1 --> W["wire（GLKv3 文档 + payload 承载）"]
  D2 --> W
  D3 --> W
  W --> V["native 校验\nschema/字段/sha256/大小"]
  V --> S["stage（**窗口外**·一次）"]
  S --> P["staged 计划（条目序 + 参数）"]
  P --> G["plan_gate 十条 + surface 表校验"]
  G -->|拒绝| R["具名拒绝\nsurface-unknown-name / handle-conflict / param-invalid …"]
  G -->|通过| X["按相位执行"]
  X --> XW["**窗口相位**：writeop / copyop / settle（原子·窗口内零 Lua）"]
  X --> XH["handoff → terminal 相位"]
  XH --> T["terminal 执行 ③ 段 payload\n声明式 on_success / always / on_failure"]
  T --> F["内核兜底（C++：relay/enforce 恢复 + watchdog）"]
```

- **步骤顺序**：**声明顺序与执行顺序由 `static_assert` 绑定**（`contract/step_catalog.hpp` 的 `kStepSetOrders` 三条顺序 + 两个 `static_assert`）。
- **新入口（真机已验证 · A6-R1）**：**文档入 → 计划出 → 如实拒绝** —— `--lsprivilege-app-call`（stdin，4 字节大端长度前缀）⇒ 文档解析 ⇒ **计划**（`plan chain=… steps=… source=queue`）⇒ 本树机制未实现 ⇒ **`executor-unavailable` / EXIT=4**（门禁记录：[a6-r1-document-to-plan-20261008-pass](../analysis/device-gates/a6-r1-document-to-plan-20261008-pass.md)）。
- **不变式**：脚本只在 **stage** 期运行（窗口外）；`writeop`/`copyop`/`settle` 由**实现层**在窗口相位执行；**`run` 不在暴露面**（收尾命令属 ③ 段）。

## 2. 状态机（四组）

### 2.1 计划（脚本）生命周期

```mermaid
stateDiagram-v2
  [*] --> 菜单选择
  菜单选择 --> stage: 选定 available 项（description + 脚本）
  stage --> staged: 窗口外一次·零副作用
  staged --> 校验: plan_gate 十条 + surface 表
  校验 --> 已拒绝: 具名拒绝
  校验 --> 执行: 通过（按相位）
  执行 --> 完成: 逐条对应 staged
  执行 --> 终止: staged 不一致 / 脏状态 / 越界
  完成 --> 收尾: terminal 按 ③ 段 payload
  终止 --> 收尾: always + on_failure（payload 同源）
  收尾 --> [*]: 内核兜底（C++）
  已拒绝 --> [*]
```

### 2.2 句柄生命周期（含换路与冲突）

```mermaid
stateDiagram-v2
  [*] --> 无句柄
  无句柄 --> 活跃: backend(id, {route?})（构造·无副作用）
  活跃 --> 活跃: writeop / copyop / settle（逐调用边界校验）
  活跃 --> 已释放: close(h)（generation 递增）
  已释放 --> 陈旧: 再用旧句柄 ⇒ handle-stale
  已释放 --> 无句柄: 可重新 acquire（换路 = close + acquire）
  活跃 --> 冲突: 同 backend 第二个活跃句柄 ⇒ handle-conflict
  执行结束 --> 自动释放: 计划结束（兜底）
```

### 2.3 窗口状态机（PI 窗口）

```mermaid
stateDiagram-v2
  [*] --> 窗口关
  窗口关 --> 已武装: prepare（实现层·窗口外）
  已武装 --> 写入闸: execute（进入窗口）
  写入闸 --> 窗口关: disarm
  写入闸 --> 回收: 退出路径（成功/失败/取消/提前返回）
  回收 --> 窗口关: RAII 逐路径回收
  窗口关 --> [*]
```

- **规则**：两条 route **不得同时在窗口内**（串行：先 disarm 再 prepare）；**窗口内零 Lua**。

### 2.4 terminal 状态机

```mermaid
stateDiagram-v2
  [*] --> 待接管
  待接管 --> 已接管: root 后（root_child / umh_forward）
  已接管 --> 执行payload: 按 ③ 段 payload
  执行payload --> 成功收尾: on_success
  执行payload --> 失败收尾: on_failure
  成功收尾 --> 恒收尾: always
  失败收尾 --> 恒收尾: always
  恒收尾 --> [*]: 内核兜底（C++）
```

### 2.5 route 生命周期（**五态四步** · `backend/cve_2026_43499/route/lifecycle.hpp`）

```mermaid
stateDiagram-v2
  [*] --> Idle
  Idle --> Prepared: prepare
  Prepared --> Running: execute
  Running --> Disarmed: disarm
  Disarmed --> Destroyed: destroy
  Idle --> Destroyed: destroy（从任何状态合法且幂等）
  Prepared --> Destroyed: destroy（同上）
  Running --> Destroyed: destroy（同上）
  Destroyed --> [*]
```

- **类型**：`enum class RouteStage`（Idle · Prepared · Running · Disarmed · Destroyed）· `enum class RouteStep`（prepare · execute · disarm · destroy）· `enum class LifecycleVerdict`（拒绝经 `status` 汇报）。
- **边注**：① **拒绝不改状态**（非法步序 ⇒ 拒绝并保持当前态）；② **`destroy` 从任何状态合法且幂等**。

## 3. Class（新树 **9 层** + 资源面 + 暴露面映射）

```mermaid
classDiagram
  class Kotlin {
    +resolve() Document 三段
    +available[] description + 脚本
    +payload 脚本/LKM/sha256
  }
  class Wire { GLKv3 文档 + payload 承载 }
  class NativeEntry { 校验 · stage · gate · 派发 }
  class ScriptSandbox { 注册面 == surface 表 · 预算 }
  class SurfaceTable { 唯一权威 · 7 条 + cfg }
  class Contract { kind/词汇/身份 }
  class CompositionRoot { 句柄/宿主所有者 · 组合固定 }
  class Backend { 步骤 + route（prepare→execute→disarm→destroy） }
  class Terminal { 接管 · 声明式收尾 }
  class Memory { waiter/PI 资源 · RAII }
  class Support { 中性工具 }
  class Profile { 数据面取值 }
  class RuntimeTime { 基址/KASLR 换算 }
  class Rust { extractor：boot/OTA → conf/json }
  class AttackWindow {
    窗口相位宿主 · RAII 回收
  }
  class OpRegistry {
    条目 → 实现登记（与 surface 表同源）
  }
  class ScriptSurface {
    暴露面 7 条唯一权威
  }
  class PlanGate {
    校验 staged（十条 + surface 表）
  }
  class Document {
    Kotlin resolve 三段产物（数据面/计划/payload）
  }
  Kotlin --> Wire
  Wire --> NativeEntry
  NativeEntry --> ScriptSandbox
  ScriptSandbox --> SurfaceTable
  SurfaceTable --> Contract
  SurfaceTable --> Backend
  SurfaceTable --> Profile
  NativeEntry --> CompositionRoot
  CompositionRoot --> Backend
  CompositionRoot --> Terminal
  Backend --> AttackWindow : 窗口相位（RAII 回收）
  SurfaceTable --> OpRegistry : 条目 → 实现登记
  SurfaceTable --> ScriptSurface : 暴露面 7 条
  NativeEntry --> PlanGate : 校验 staged
  Backend --> Memory
  Backend --> RuntimeTime
  NativeEntry --> Support
  Rust --> Kotlin
```

- **沿革（不删）**：旧树的 **`Pipeline` 类**（组合/分派层）**已删** —— 职责并入 **`CompositionRoot`**（接线）+ **`layer_scope`**（编译期校验）；本行即沿革记录（类图中已无该框）。

### 3.4 新树模块（A6-4 · A3 前置批次；**按 namespace 分组**）

| namespace | 件 | 主要声明（与代码一致） |
|---|---|---|
| **`profile`** | `glkv3_document.{hpp,cpp}` | `Document` · `DocumentVerdict`（`ok`/`document-invalid`/`payload-missing`）· `PayloadEntry` · `parse()` / `payload()` / `is_open()` / `reset()` |
| **`profile`** | `payload_keys.{hpp,cpp}` | 载荷四键（`.bin`/`.sha256`/`.size`/`.kind`）三 kind + `payload_segment` / `payload_path` / `payload_name_is_valid` / `payload_key_is_declared` |
| **`profile`** | `document_pairs.{hpp,cpp}` | `read_section_pairs` · `PairsVerdict` · `PairsResult` |
| **`memory`** | `write_request.hpp` | `WriteRequest` · `WriteMode` · `check_request` · `RequestVerdict` · `write_mode_of` / `write_mode_token` |
| **`memory`** | `write_encoder.{hpp,cpp}` | `WriteArm` · `WaiterFieldOffsets` · `arm_for` · `encode_waiter_arm` · `EncodeVerdict` |
| **`backend::cve_2026_43499::route`** | `lifecycle.hpp` | `RouteStage`（五态）· `RouteStep`（四步）· `LifecycleVerdict`（图见 §2.5） |
| **`contract`** | `step_catalog.hpp` | `StepId` · `StepEffect` · `kStepCatalog` · **`kStepSetOrders` 三条顺序** + **两个 `static_assert`** |

- **既有件核对（A6-4 三件 + profile 两件）**：`terminal/payload.hpp` · `terminal/payload_store.{hpp,cpp}` · `terminal/execution.{hpp,cpp}` · `memory/target_profile.hpp` · `profile/route_catalog.hpp` —— **均已在图/本表中在位** ✓。

### 3.0 新树模块锚点（A0–A6）

| 新树模块 | 层 | 在本件的位置 |
|---|---|---|
| **`AttackWindow`** | 窗口宿主（窗口相位） | §1 窗口相位 · §2.3 窗口状态机 · §4.1 |
| **`OpRegistry`** | 操作面（暴露面条目的实现登记，与 surface 表同源） | §3 SurfaceTable→实现层 · §3.1 |
| **`script_surface`** | 契约层暴露面（**7 条 + `cfg`**） | §3 SurfaceTable · §3.1 |
| **`plan_gate`** | 校验（校验对象 = staged） | §2.1 · §4.1 · §4.3 |
| **`Document` 三段** | Kotlin resolve 产物 | §1 · §4.4 |

- **职责权威 = 类图**（§3 的 class 框）；本表仅为**定位索引**（模块 → 本件章节），**不构成第二处权威**。

### 3.1 暴露面 7 条 → 实现层

| 条目 | 实现层 | 相位 | 备注 |
|---|---|---|---|
| `backend(id, {route?})` | **`backend`**（构造经组合根/目录校验） | 窗口外 | **构造 = 无副作用的选择** |
| `close(h)` | **`session`**（句柄表；构造经组合根/目录校验） | 窗口外 | generation 递增；旧句柄 ⇒ `handle-stale` |
| `b:writeop{target={kind,value}, value, width}` | **`backend`**（route/step 为其内部） | 窗口相位 | **kind = 机制枚举**，value 来自 `cfg` |
| `b:copyop{src,dst={kind,value}, width}` | **`backend`**（route/step 为其内部） | 窗口相位 | 结构复制（宽度 = profile 声明尺寸） |
| `b:settle{us}` | **`backend`**（**2026-10-08 更正**：`race` 不再成层，PI-futex 机制并入 `backend/cve_2026_43499/race/`；代码权威 `contract/script_surface.hpp` 的 `implements_layer`） | 窗口相位 | 参数化（不得 C++ 兜底） |
| `b:handoff{terminal, payload_ref}` | **`terminal`** | 窗口外→terminal | **引用语义**（命令内容属 ③ 段） |
| `cfg`（只读快照） | **`profile`**（快照注入） | stage 前 | 只读；不属句柄面 |

- **口径（实现层）**：**实现层 = `contract::kLayers` 的层名**（**9 层**：`contract` · `support` · `memory` · `backend` · `pipeline` · `terminal` · `script` · `session` · `profile`）；**机器可校验**（`script_surface.hpp` 的 `implements_layer` 与 `:305` 断言）；**不得用描述性短语** —— 「**表达一致**」的一个实例。

#### 3.1.1 manifest 原文（**派生源**；`make -C core surface-manifest` 生成，19 行逐字节）

```tsv
backend	call	backend	pre_window	true	true	false	-	-	-
writeop	handle_method	backend	window	false	true	true	handle	true	18446744073709551615
writeop	handle_method	backend	window	false	true	true	target_kind	true	64
writeop	handle_method	backend	window	false	true	true	target_value	true	18446744073709551615
writeop	handle_method	backend	window	false	true	true	value	true	18446744073709551615
writeop	handle_method	backend	window	false	true	true	width	true	8
copyop	handle_method	backend	window	false	true	true	handle	true	18446744073709551615
copyop	handle_method	backend	window	false	true	true	src_kind	true	64
copyop	handle_method	backend	window	false	true	true	src_value	true	18446744073709551615
copyop	handle_method	backend	window	false	true	true	dst_kind	true	64
copyop	handle_method	backend	window	false	true	true	dst_value	true	18446744073709551615
copyop	handle_method	backend	window	false	true	true	width	true	8
settle	handle_method	backend	window	false	true	true	handle	true	18446744073709551615
settle	handle_method	backend	window	false	true	true	us	true	1000000
handoff	handle_method	terminal	terminal	true	true	true	handle	true	18446744073709551615
handoff	handle_method	terminal	terminal	true	true	true	terminal	true	256
handoff	handle_method	terminal	terminal	true	true	true	payload_ref	true	256
cfg	value	profile	stage	false	true	false	-	-	-
close	handle_method	session	pre_window	false	true	true	handle	true	18446744073709551615
kernelcall	handle_method	backend	window	false	true	true	handle	true	18446744073709551615
kernelcall	handle_method	backend	window	false	true	true	op	true	64
kernelcall	handle_method	backend	window	false	true	true	target_kind	true	64
kernelcall	handle_method	backend	window	false	true	true	target_value	true	18446744073709551615
kernelcall	handle_method	backend	window	false	true	true	value	true	18446744073709551615
kernelcall	handle_method	backend	window	false	true	true	width	true	8
step	handle_method	backend	window	false	true	true	handle	true	18446744073709551615
step	handle_method	backend	window	false	true	true	name	true	64
log	call	backend	stage	false	true	true	level	true	16
log	call	backend	stage	false	true	true	key	true	256
```

- **断言**：本表与 manifest **逐项一致**（`make -C core surface-doc-check DOC=docs/development/full-process-uml.md` ⇒ **EXIT=0**）；**pin** = `core/src/tests/surface_manifest_test.cpp`（19 行）。
- **口径**：上表（§3.1）为阅读视图；**权威 = manifest**（列 = 条目 · 形态 · 实现层 · **phase** · … · 参数名 · 必填 · 上界）。

### 3.2 拒绝码（**唯一完整表**；其余文档只留指针）

| 码 | 触发 | 来源/备注 |
|---|---|---|
| **`surface-unknown-name`** | **表外名字**（默认拒绝，不做近似匹配） | `script_surface.hpp` 的 `SurfaceLookup::UnknownSymbol` ⇒ ****已对齐**（`script_surface.hpp:322` 返回 `surface-unknown-name`；断言 `lookup_refusal_is_pinned()` `:545-547` 钉住）** |
| `surface-unknown-token` | 目录/terminal token 不在词表 | catalog / surface |
| **`handle-conflict`** | 同 backend **两个活跃句柄** | gate（校验 staged） |
| **`handle-stale`** | 使用**已释放/陈旧**句柄（generation 已递增） | 句柄表 · ADR-0010 |
| `param-invalid` | 参数越界（`us`/`width`/`value`） | 边界校验 |
| `param-missing` | 脚本调用**缺参**（`width` **必填**） | 边界校验 |
| `width-mismatch` | `copyop` 宽度 ≠ profile 声明尺寸 | 边界校验 |
| `geometry-missing` | 数据面缺**几何/偏移** | profile 取值 |
| **`tuning-missing`** | 调参键**缺失**（不兜底，见 [a3-tuning-migration](../analysis/a3-tuning-migration.md) §3） | profile 取值 |
| `cfg-unknown-field` | `cfg` 字段不在 manifest 声明集合 | profile 快照 |
| `budget-exceeded` | 超**指令/内存/规模**预算 | 沙箱 |
| `op-not-available` / `backend-not-available` | 可用性门禁（`available=false`） | gate |
| `executor-unavailable` | terminal 执行器不可用 | gate |
| `payload-missing` | `handoff` 的 `payload_ref` 无交付物/校验失败 | handoff 校验 |
| `plan-missing` | 计划为空（无 staged 产物） | gate |
| **`document-invalid`** | **文档不是本构建读的那种**：`schema != kDocumentSchema(=3)`（`profile/glkv3_document.hpp:24`）· 字节非 MessagePack（解析失败）· **未解析就读取** | `glkv3_document.hpp` 的 `DocumentVerdict::Invalid`（`:35-39`，三值 = `ok`/`document-invalid`/`payload-missing`）；测试 `tests/document_reader_test.cpp` |
| **`unknown-op`**（`plan_gate`） | 未知 op token | plan_gate |
| **`route-not-available`**（`plan_gate`） | 该 route 不可用（未接线/未声明） | plan_gate |
| **`capability-missing`**（`plan_gate`） | 能力缺失（所需能力未授予） | plan_gate |
| **`order-violation`**（`plan_gate`） | 步骤**顺序违规** | plan_gate |
| **`hash-mismatch`**（`plan_gate`） | **冻结哈希不符**（payload/计划冻结值） | plan_gate |
| **`landing-in-pi-window`**（`plan_gate`） | **接缝落在 PI 窗口内**（R1） | plan_gate |
| **`target-kind-invalid`** | `writeop`/`copyop` 的 `kind` 不在机制枚举内 | **脚本/代码侧**（边界校验） |
| **`queue-removed`** | 出现 M5 已退役的 `queue`/token 形态 | **plan_gate** |
| **`plan-syntax`** | 脚本**语法错**（装载/stage 期解析失败） | **装载/stage 期** |
| ~~`run-form-invalid`~~ | **作废**（`run` 已移除；双形态校验不存在） | 沿革保留 |

- **判据（**可失败**）**：『**在用码集合 == 冻结清单**』——① 从**代码**（`script_surface.hpp`/`op_registry.hpp`/gate 实现）提取全部拒绝码字面量；② 与本表逐项比对；③ **多一个或少一个都 FAIL**（多 ⇒ 未登记码；少 ⇒ 表内陈码）。**首次执行前须先完成上表首行的代码改名**（否则必然差一项：`unknown-symbol` vs `surface-unknown-name`）。

- **可执行验收（提取源写死）**：对 **`core/src/contract/script_surface.hpp`** · **`core/src/pipeline/plan_gate.hpp`** · **`core/src/profile/glkv3_document.hpp`**（`DocumentVerdict`：`document-invalid`/`payload-missing`）做「`return` + 引号内字面量」**去重提取**（**兜底串单列**）⇒ 与本表**逐项比对**，**多一少一皆 FAIL**。

- **冻结清单的导出口径（2026-10-08 补）**：冻结集合 = **『代码在用码』∪『设计/plan_gate/装载在用码』** —— **surface 側代码 5 个**（`surface-unknown-name` · **`target-kind-invalid`** · `width-mismatch` · `handle-conflict` · `handle-stale`）；**gate 侧提取源 = `core/src/pipeline/plan_gate.hpp` 的 `gate_reason_name()`（`:47+`，与 `GateReason` `:30-44` 一一对应）** = `ok` · **`unknown-op`** · `op-not-available` · **`route-not-available`** · `geometry-missing` · **`capability-missing`** · **`order-violation`** · **`hash-mismatch`** · `param-invalid` · **`landing-in-pi-window`** · `executor-unavailable` · `queue-removed` · `plan-missing`（**另有兜底串 `unknown`**：正常路径不应出现，**若可触达须单独登记**）；设计/装载侧补 **`queue-removed`**（M5 退役）· **`plan-syntax`**（装载/stage）· `surface-unknown-token` · `param-*` · `geometry-missing` · `tuning-missing` · `cfg-unknown-field` · `budget-exceeded` · `op/backend-not-available` · `executor-unavailable` · `payload-missing` · `plan-missing`；**已作废码单列**（~~`run-form-invalid`~~）。**本表自身即来源登记**，新增码须同时改代码与 `plan_gate` 并登记于此。

- **指针**：条目级拒绝码散见 [lua-surface-design](../archive/20261017-1835-lua-surface-design.md) §1 与附件；**完整集合以本表为准**，其他处不另立清单（「表达一致」）。

### 3.3 Kotlin / Rust 位置（历史能力草图；当前组件见 §0）

| 件 | 位置 | 职责 |
|---|---|---|
| Kotlin | `androidApp/` + `shared/` | `androidApp/` 是当前 APK 入口 owner，`shared/` 是产品逻辑 owner；下述能力草图不表示 current implementation |
| Rust | removed on 2026-12-02 | legacy boot.img / OTA profile extraction; no replacement currently |

**Kotlin 能力契约（2026-10-14，接口已编译；backend 尚未接线）**：

```mermaid
classDiagram
  AccessSessionFactory --> AccessSession : opens
  AccessSession o-- KernelMemoryAccess : borrows
  AccessSession o-- PageCacheAccess : borrows
  AccessCapability <|-- KernelMemoryAccess
  AccessCapability <|-- PageCacheAccess
  AccessCapability --> AccessDescriptor : declares
  AccessDescriptor --> OperationLimits : read/write
```

`AccessSession` 在 Kotlin 管生命周期；native backend 仍拥有 native 资源。`AccessDescriptor` 只发布本会话已建立的操作限制，不能由接口存在性推断读写已可用。

```mermaid
stateDiagram-v2
  [*] --> INITIALIZING
  INITIALIZING --> READY: backend 建立能力
  INITIALIZING --> FAILED: 初始化失败
  READY --> FAILED: native 结果不确定 / cleanup DIRTY
  READY --> CLOSED: close / 停止访问后释放
  FAILED --> CLOSED: close / disarm 后释放
```

这张状态图仅描述新增 Kotlin 契约的允许迁移；实现、JNI 时序与设备结果仍由后续批次验证。

### 3.5 资产视图（**B1 起**）

| 类别 | 落点 | 描述什么 | 派生/权威 |
|---|---|---|---|
| **计划脚本资产** | `androidApp/src/main/assets/plan/plan-<backend>-<route>.lua` | **顺序**（一个 (backend, route) 的执行顺序） | 每个**已接线** (backend, route) 一份；集合由 **`combination-manifest.tsv` 运行时副本 + `available=1` 去重派生**；`<route>` = manifest **route 列原值**，无 route 轴者写 **`none`** |
| **profile 资产** | `androidApp/src/main/assets/profile/**` | **设备**（几何/偏移/调参/可用性） | 按设备档（`<uname-r>.conf` + `execution-*.conf` 等） |

- **两类资产分离**：前者描述**顺序**、后者描述**设备**（B1 方案 Q1 裁定）；两者**不得互相承载**（顺序不得藏进 profile、设备事实不得藏进 plan）。
- **当前实例（2026-10-08 实测 · kotlin-app）**：**`plan-cve_2026_43284-none.lua`**（43284 **无 route 轴** ⇒ manifest route 列写 `none`，共 3 行）+ 43499 的 3 条 route ⇒ **计划脚本资产共 4 份**（集合由运行时副本 + `available=1` 去重派生）。

## 4. Sequence（四张）

### 4.1 端到端（选菜单项 → 执行 → 收尾）

```mermaid
sequenceDiagram
  participant U as 用户 / Kotlin
  participant N as native
  participant S as Lua 沙箱
  participant G as plan_gate
  participant B as backend/route
  participant T as terminal
  U->>N: Document（数据面 + 计划 + payload）
  N->>N: 校验（schema/sha256/大小）
  N->>S: stage（窗口外·一次）
  S-->>N: staged 计划
  N->>G: 校验 staged（十条 + surface 表）
  G-->>N: ok / 具名拒绝
  N->>B: 窗口相位执行（writeop/copyop/settle）
  B-->>N: 结果（WriteOutcome）
  N->>T: handoff → terminal 相位（③ 段 payload）
  T-->>N: 声明式收尾结果
  N-->>U: 诊断（内核兜底留 C++）
```

### 4.2 换路（方案 2：close + 重新 acquire）

```mermaid
sequenceDiagram
  participant S as 脚本
  participant N as native
  participant R1 as route A
  participant R2 as route B
  S->>N: close(hA)（generation 递增）
  N->>R1: disarm → destroy（窗口外）
  S->>N: backend(id, {route="B"})（同 backend·新句柄）
  N->>R2: prepare（窗口外）
  S->>N: writeop（走到窗口相位）
  N->>R2: 原子写
  Note over S,N: 无「切换」动词；runtime 永不自己换路
```

### 4.3 句柄冲突与陈旧

```mermaid
sequenceDiagram
  participant S as 脚本
  participant G as gate
  S->>G: 提交 staged（含 hA 与 hB，同 backend）
  G-->>S: **handle-conflict**（两个活跃句柄）
  S->>G: close(hA) 后提交
  G->>G: 逻辑校验通过
  S->>G: 再次使用 hA
  G-->>S: **handle-stale**（generation 已递增）
```

### 4.4 收尾 payload

```mermaid
sequenceDiagram
  participant K as Kotlin resolve
  participant N as native
  participant T as terminal
  K->>N: payload（脚本 + LKM bin + 大小 + sha256）
  N->>N: 校验 sha256/大小 → 落盘（固定路径 0600）
  N->>T: handoff{terminal, payload_ref}
  T->>T: 按声明执行 on_success / always / on_failure
  T-->>N: 结果 + 审计行
  N-->>N: 内核兜底（relay/enforce 恢复 + watchdog）
```

## 4.5 JNI 边界与 Kotlin 步骤（历史；批准后由 §11 取代）

> Round 13 已取代 J1–J7 的 `invoke(op, frame)`：每个 backend 一个 JNI 库，边界只接收普通 JVM
> 字段。D1 只完成参数定义、生成和读取器形状；真实 landing 装配属于 D2，Kotlin 高阶步骤适配属于 D3。

### 4.5.1 Class（边界两侧）

```mermaid
classDiagram
  direction LR
  class AccessSession {
    <<interface>>
    +phase : SessionPhase
    +cleanup : CleanupDisposition
    +kernelMemory : KernelMemoryAccess?
    +pageCache : PageCacheAccess?
    +close()
  }

  class AccessSessionFactory {
    <<interface>>
    +open(request) AccessResult~AccessSession~
  }
  class Native43499 {
    +create() Long
    +initialize(handle, Init43499) Int
    +prepare(handle, Prepare43499) Int
    +discover(handle, Discover43499) Int
    +writeWord(handle, WordWrite43499) Int
    +shutdown(handle) Int
    +destroy(handle) Int
  }
  class Native43284 {
    +create() Long
    +initialize(handle, Init43284) Int
    +resolveTarget(handle, ResolveTarget43284) Int
    +writeBlock(handle, WriteBlock43284) Int
    +waitTerminal(handle, Wait43284) Int
    +shutdown(handle) Int
    +destroy(handle) Int
  }
  class StepEngine {
    +run(plan, inputs) List~StepResult~
  }
  class StepPlans {
    +forStep(step, inputs) Plan?
  }
  class PlanCatalog {
    +declaredSteps(backend) +fromTokens(tokens)
  }
  class StepInputs
  class ContractTable["attack_contract_fields.hpp（手写维护）"]
  class ContractDtos["手写 Kotlin DTO（core/generated）"]
  class ContractReader["read<Group>()（同一张手写表）"]
  class Session43499["native Session43499"]
  class Session43284["native Session43284"]
  class Seams43499["Ops43499Seams (device landing, J3b)"]
  class Seams43284["Ops43284Seams (device landing, J4b)"]

  AccessSessionFactory ..> Native43499 : selects backend
  AccessSessionFactory ..> Native43284 : selects backend
  StepEngine --> StepPlans : one step to call sequence
  StepEngine --> PlanCatalog : declared order
  StepEngine ..> Native43499 : typed high-level calls
  StepEngine ..> Native43284 : typed high-level calls
  ContractTable --> ContractCodegen
  ContractCodegen --> ContractDtos
  ContractCodegen --> ContractManifest
  ContractTable --> ContractReader : preprocessor projection
  ContractDtos --> Native43499
  ContractDtos --> Native43284
  Native43499 --> ContractReader
  Native43284 --> ContractReader
  Native43499 --> Session43499 : opaque handle
  Native43284 --> Session43284 : opaque handle
  Session43499 ..> Seams43499 : D2
  Session43284 ..> Seams43284 : D2
```

### 4.5.2 状态机（会话相位 + 一步的结局）

```mermaid
stateDiagram-v2
  state "native backend session" as N {
    [*] --> created
    created --> initialized : initialize DTO validated
    created --> failed : typed field/range refusal
    initialized --> prepared : 43499 prepare / 43284 target resolve
    prepared --> frozen : effect indeterminate
    created --> closed : shutdown + destroy
    initialized --> closed : shutdown + destroy
    prepared --> closed : shutdown + destroy
    failed --> closed : shutdown + destroy
    frozen --> closed : shutdown + destroy
  }
  state "Kotlin SessionPhase / CleanupDisposition" as K {
    [*] --> INITIALIZING
    INITIALIZING --> READY : first snapshot ok
    READY --> CLEAN : every reply ok
    CLEAN --> DIRTY : any indeterminate reply (no way back)
    INITIALIZING --> CLOSED : close()
    READY --> CLOSED : close()
  }
  state "StepOutcome (per step)" as S {
    [*] --> Ran : reply ok
    Ran --> Refused : reply not ok, no retry left
    Ran --> Frozen : reply indeterminate
    Refused --> [*] : engine stops here
    Frozen --> [*] : remaining steps listed Frozen, no calls
  }
```

### 4.5.3 Sequence（一笔事务端到端 · 与设备门禁同路径）

```mermaid
sequenceDiagram
  participant U as temp UI / PlanRunner
  participant E as StepEngine
  participant K as Native43499 / Native43284
  participant R as generated read Group
  participant N as backend session
  participant D as device landing
  U->>E: run(declaredSteps(backend), inputs)
  E->>E: precondition: inputs complete?
  Note over E: missing value => Refused with zero calls
  E->>K: named function(handle, generated DTO)
  K->>R: read Group(env, dto)
  R->>R: field id/signature/fixed byte length
  R-->>K: typed values or failed field
  K->>N: validate ranges/generations and transact
  N->>D: landing call
  alt landing not wired
    D-->>N: absent
    N-->>K: unsupported + op-not-wired:name
  else landing wired
    D-->>N: result
    N-->>K: code + typed result
  end
  K-->>E: NativeAnswer (indeterminate => DIRTY)
  E-->>U: StepResult (Ran / Refused / Frozen + calls)
```

**历史门禁说明**：本段原有 D1、真机和聚合命令均已退役；当前互不聚合的 host、App unit 与 Android build gates 见 §11.8，真机判据见工程规范 §8.3。

## 5. Kotlin 侧链驱动器（2026-10-16 · 照 `lsprivilege-app-ref@5f184760` 移植）

```mermaid
classDiagram
  class SequenceContinuation {
    -value: Long
    +current(): Long
    +advance(returned: Long)
  }
  class WaitPolicy43284 {
    <<object>>
    +TIMEOUT_MS = 15000
    +POLL_MS = 40
    +POLL_ATTEMPTS = 5
    +ALT_BUDGET_MS = 200
    +await(primary: String, alt: String): Int
  }
  class TriggerSpec43284 {
    <<object>>
    +DEFAULT_DELAY_MS = 500
    +DEFAULT_IGNITER: String
    +DEFAULT_RETRIES = 1
    +detonate(handle: Long, delayMs: Long): Int
  }
  class Assembled43284 {
    +GUARD_POLICY_SKIP = 0
    +hookPlan(symbol, guardPolicy)
    +writeImage(...)
    +restoreHook(plan, width, init)
  }
  Assembled43284 --> SequenceContinuation : advances on success
  Assembled43284 --> TriggerSpec43284 : fires through
  Assembled43284 --> WaitPolicy43284 : waits through
```

要点：`SequenceContinuation` 是**每次运行一个局部对象**（非全局）；三处写点成功后由 native 返回的序号推进，
日志固定 `seq: <prev> -> <next> (auto)`。`WaitPolicy43284` 先判可读标记（`.lsprivilege_lkm_ok|fail`），
仍在飞再判 `/dev/dfm0|dfm1`，两者任一命中即终态。`TriggerSpec43284` 的 igniter 与延迟是**参数**，默认 500 ms。
`GUARD_POLICY_SKIP` 值仍为 0（`bti c` 下 Reject 挂不上钩），只是把裸 0 变成有名字的常量并在日志里打出 `guard=Skip`。

参照位置：`real_ops.cpp:250-257/307-327/339-344`（seq 交棒）、`cve_2026_43284_state.hpp:29-31` 与 `real_ops.cpp:405-415`（wait）、
`real_ops.cpp:355-379` 与 `execution_binding.cpp:170`（trigger）、`execution_binding.cpp:241`（guard）。

## 6. 维护约定

- **一处权威**：本文件是唯一权威 UML；其他文档**链接**本件，不重画同一结构。结构变化（新增/删除层、暴露面条目、拒绝码、相位）⇒ **同批**更新本件对应图。
- **引用**：`docs/analysis/adr/README.md` · `handoff-payload-batch-plan.md` · `contract-design.md` · `plugin-runtime-integration-design.md` · `root-manager-selection-design.md` · `docs/archive/*` · `engineering-rules.md` · `AGENTS.md`。
- **两条新纪律（同批留痕）**：本件任何**新条目/新相位/新实现层**必须同时满足 —— ① **无名字→值表**（名字只允许 **dispatch 标识符** 与 **数据面键路径**；见 [target 附件](../analysis/lua-surface-annex-target.md) §C1）· ② **表达一致**（同一件事只允许一种表达，不得「首设 A 语法 / 后续 B 语法」；见 [lua-surface-design](../archive/20261017-1835-lua-surface-design.md) 开头）。
- **沿革（2026-10-08 · 层族 10 → 9）**：**`race` 不再是层** —— `core/src/race/**`（5 文件）整体移入 **`backend/cve_2026_43499/race/`**，命名空间 `lsprivilege::race` → `lsprivilege::backend::cve_2026_43499::race`；`contract/layer_scope.hpp` 删 `race` 行（断言 10→**9**、7 保持），`settle` 的 `implements_layer` 由 `race` → **`backend`**。**理由 = 纠错**：PI-futex 是 **43499 专属**机制（43284 为 pagecache/UMH，不含 PI-futex），**旧树本就把 futex 机制放在 `backend/cve_2026_43499/leak/futex_hash.h`**；重写时错误地提为公共层，本次与 AGENTS「backend 按 CVE 分子命名空间」对齐。**守卫实证**：删层行而不改断言 ⇒ **四条 static_assert 同时失败**（`kLayerCount == 10` 与 surface 行指向不存在的层）⇒ 修正后才绿。
- **沿革（2026-10-14 · J1-J7）**：旧形状为四个 extern + GLKJ v1 帧；Round 13 已明确取代，历史实现仍在树中，删除归后续独立批次。
- **沿革（2026-10-14 · typed JNI / D1）**：4.5 改为每 backend 一个 JNI 库与具名函数；`attack_contract_fields.def` 单表投影 C++ 读取器、Kotlin DTO、TSV manifest，宿主逐字段哨兵与字段交换负例锁定顺序。D1 不宣称真实 landing 已接线。
- **历史**：旧实现 UML = [20261203-1934-old-full-process-uml.md](../archive/20261203-1934-old-full-process-uml.md)（仅作历史对照；登记见 [`INDEX-plans.md`](../archive/INDEX-plans.md) §八）。

## 7. Access capability wrapper（历史；批准后由 §11 与 ADR-0022 决策4取代）

```mermaid
sequenceDiagram
  participant UI as LogHub
  participant E as PageCacheEngine
  participant F as JniCapabilitySessionFactory
  participant S as JniCapabilitySession
  participant O as JniPageCacheOps
  participant N as JNI session

  UI->>E: run(context)
  E->>F: open(cve_2026_43284, target)
  F-->>E: AccessSession
  E->>S: initialize()
  S->>N: Initialize
  S->>O: up()
  O->>N: Snapshot / ResolveTarget
  O-->>S: token + width
  S-->>E: capabilities.pageCache
  E-->>UI: capability ready / unavailable
  E->>E: page-cache chain (control plane)
  E->>S: shutdown()
```

要点：描述符只从 native Snapshot 的 flags/width/generation 发布；没有 page-cache 标志时能力为 null；数据面 `PageCacheOps` 走 JNI 的
`ReadBlock`/`WriteBlock`，控制面（hook/trigger/wait/LKM）仍留在 backend 链中。日志经 `EngineLog`：info 无参数，warn/error 一个 reason，
debug/verbose 参数以 `\t` 分隔。
## 8. Kotlin 直写 / DFRoot 路径（2026-10-19）

```mermaid
sequenceDiagram
  participant K as KotlinElfPlanner
  participant W as RawEspWriter
  participant J as NativeRawEsp
  participant L as libc++.so page cache
  participant M as module / UMH
  participant I as init (tid 1)

  K->>K: plan(site=0x6eb54, landing=0x9a160)
  K->>K: DfrootLibcxx 464B + first-inst(0x1C8) + jumpback(0x1CC)
  W->>J: open(spi, encap, sender)
  W->>J: writeImage(landing, 464B)
  J->>L: vmsplice + splice + UDP
  W->>J: writeBlock(site block 0x6eb50)
  J->>L: branch b landing+0x90
  W->>J: trigger orphan
  I-->>L: hit sentry
  L-->>I: DFRoot payload (clone/setcon/insmod)
  I->>M: insmod carrier
  M-->>M: /dev/df + UMH
  W->>J: restore site block
  W->>J: restore 464B stage
  W->>J: close(handle)
```

要点：Kotlin 负责 plan、IV/分块、first-inst/jumpback、恢复顺序；JNI 只做 syscall；页缓存目标由 Kotlin 直接指定，不经过 `PageCacheLanding`。

## 9. 执行层权威图（2026-10-21 · 指针，不复制）

> 本文件 §2.1「计划（脚本）生命周期」、§3 的 `script/` 面、§4.4 handoff 等章节属 **Lua/script 时代**（2026-10-17 已删除，见 MASTER-PLAN §0.1），保留作沿革，**不得作为现行结构依据**。
>
> 执行层历史结构与状态机说明归档于 **`docs/archive/20261104-2030-execution-architecture.md`**。这是历史架构入口，不代表归档内容是当前权威：
> - 组件图：`ExecutionEngine → BackendRun → PipelineEngine → node（Cve43499OpNode / Cve43284StageNode）` + 数据面 `AccessSession → capabilities`；
> - 状态机：`SessionPhase`（INITIALIZING/READY/FAILED/CLOSING/CLOSED）与 close/shutdown 互斥；
> - 决策记录：`docs/analysis/adr/0018-execution-authority.md`。
>
> 本节保留历史指针，不复制归档中的图；当前结构权威按现行设计入口维护。

## 10. 43499 C 核心会话骨架（历史；批准后由 §11 取代）

> 从属 [43499-43284-cpp-parameterization-plan.md](../archive/20261104-2030-43499-43284-cpp-parameterization-plan.md) P1；P1a 只新增类型/句柄，旧全局仍在。证据 [p1a-session-skeleton.md](../analysis/p1a-session-skeleton.md)。非生产接线。

```mermaid
classDiagram
    class GlkSession {
      +GlkBackend backend
      +union u
    }
    class Glk43499Session {
      +Glk43499Target target
      +Glk43499Config config
      +Glk43499Env env
      +Glk43499Runtime rt
      +Glk43499Result result
      +GlkLogSink log
      +atomic_bool stopping
    }
    class Glk43499Target {
      +uintptr_t self
      +kernel_offsets offsets
      +char release[192]
      +Glk43499Layout layout
    }
    class Glk43499Config
    class Glk43499Runtime
    class Glk43499Result
    class GlkWriteRequest {
      +uintptr_t target
      +uintptr_t value
      +uint32_t mode
      +uint32_t preserve_child
      +const char* label
    }
    GlkSession --> Glk43499Session : u.p43499 (borrowed)
    Glk43499Session --> Glk43499Target
    Glk43499Session --> Glk43499Config
    Glk43499Session --> Glk43499Runtime
    Glk43499Session --> Glk43499Result
```

```text
GlkSession* (caller-owned; no process-wide handle)
caller owns Glk43499Session; destroy never frees it
```

## 11. 43499 Placement / Page / Actor 契约（2026-10-26 header-only）

> 头文件批见 [43499-c11-header-contract-plan](../archive/20261104-2030-43499-c11-header-contract-plan.md)，JNI transport 见 [43499-jni-transport-plan](../archive/20261104-2030-43499-jni-transport-plan.md)。当前 JNI 已接入九入口，但 core 仍是显式 `UNSUPPORTED` 的 unavailable 实现；victim/Finish 不在本批。
> 真实实现的线性所有权权威与批次顺序见 [43499-resource-primitives-implementation-plan](../archive/20261104-2030-43499-resource-primitives-implementation-plan.md)。G4L-0已批准；物理实现仍未开始。

### 11.1 IPO / dependency

```mermaid
flowchart LR
  Lua[FlowLuaImpl + RunScope] --> K[Kotlin route/address/payload]
  UI[UI/default Flow] --> K
  K --> C[general JNI discovery]
  C -->|copied DTO| K
  K --> T[具名 Kotlin DTO]
  T --> B4[43499 JNI 显式逐字段翻译]
  B4 --> U[api_unavailable: UNSUPPORTED]
  K --> B2[43284 JNI]
  G[common STATIC] --> C
  G --> B4
  G --> B2
  K --> F[FinishHandoff + root-manager script]
```

禁止边：general↔backend、backend↔backend。route 仅在 Kotlin/Lua。

### 11.2 Placement / Page / Actor state

```mermaid
stateDiagram-v2
  [*] --> Placement: preparePlacement transaction
  Placement --> Page: landPage success; consume Placement token
  Placement --> Placement: precommit NOT_APPLIED
  Placement --> Closed: postcommit CLEAN_FAILURE; consumed and released
  Placement --> Closed: close before commit
  Placement --> Retained: postcommit DIRTY/INDETERMINATE; consumed

  Page --> Actor: prepareActor success; consume Page token
  Page --> Page: prepareActor clean failure
  Page --> Retained: prepareActor dirty; token consumed
  Page --> Closed: closePage before transfer
  Actor --> Running: executeActor without tag/spec
  Running --> Actor: clean execution completed
  Actor --> Closed: closeActor releases Actor Carrier Page
  Running --> Retained: reference state unknown
  Retained --> [*]: process exit only
```

每个token只有一个Kotlin owner。`placementConsumed=1`时Placement置0；`pageConsumed=1`时Page置0；
仅非零Actor token直接拥有Page与Carrier。raw token误用不提供stale/wrong-kind保护。

### 11.3 Class

```mermaid
classDiagram
  class RunResourceScope
  class NativeGeneralJni
  class Native43499Jni
  class Native43499NamedDtos
  class ApiUnavailable
  class Native43284Jni
  class DiscoveryHandle
  class PlacementHandle
  class PageHandle
  class ActorHandle
  class PrimitiveSpec
  class Carrier
  class AccessView
  RunResourceScope *-- DiscoveryHandle
  RunResourceScope *-- PlacementHandle : current owner only
  RunResourceScope *-- PageHandle : current owner only
  RunResourceScope *-- ActorHandle : current owner only
  NativeGeneralJni --> DiscoveryHandle
  Native43499Jni --> PlacementHandle
  Native43499Jni --> PageHandle
  Native43499Jni --> ActorHandle
  Native43499NamedDtos --> Native43499Jni : explicit fields
  Native43499Jni --> ApiUnavailable : current fail-closed target
  PlacementHandle --> PageHandle : ownership move
  PageHandle --> ActorHandle : ownership move
  ActorHandle *-- PageHandle : owns
  ActorHandle *-- Carrier : owns one bound carrier
  PrimitiveSpec --> Carrier : prepare-time deep copy
  AccessView ..> RunResourceScope : independent public primitive
```

### 11.4 Sequence

```mermaid
sequenceDiagram
  participant K as Kotlin/Lua
  participant C as general JNI
  participant B as 43499 JNI
  K->>C: scan(params)
  C-->>K: copied candidates DTO
  K->>B: preparePlacement(physical request)
  alt current unavailable implementation
    B-->>K: UNSUPPORTED + handle 0, stop
  else future real core
    B-->>K: PlacementHandle + candidate facts
    K->>K: calculate addresses and final page bytes
    K->>B: landPage(placement, bytes, geometry)
    B-->>K: Page token + placementConsumed receipt
    alt placementConsumed = 1
      K->>K: zero Placement, own Page only when token is nonzero
    else placementConsumed = 0
      K->>K: retain Placement for close or retry
    end
    K->>B: prepareActor(page, setup, PrimitiveSpec)
    B-->>K: Actor token + pageConsumed receipt
    alt pageConsumed = 1
      K->>K: zero Page, Actor owns Page only when token is nonzero
    else pageConsumed = 0
      K->>K: retain Page for close or retry
    end
    K->>B: executeActor(actor)
    B-->>K: call status + effect + resource state + receipt
    K->>B: closeActor(actor)
    B-->>K: Actor Carrier Page chain released or retained
  end
```

### 11.5 Implementation gates

```mermaid
flowchart LR
  G0[G4L-0 linear contract] --> G1[G4L-1 Placement]
  G1 --> G2[G4L-2 Landing and Page]
  G2 --> G3[G4L-3 Actor owns Page]
  G3 --> G5[G4L-5 Kotlin Lua wrappers]
  G3 --> GM[G4L-4M Multicast]
  G3 --> GP[G4L-4P Pselect]
  G3 --> GT[G4L-4T TCP zerocopy]
  GM --> ANY{Any supported Primitive}
  GP --> ANY
  GT -. independent approval .-> ANY
  G5 --> G6[G4L-6 victim Finish ksud]
  ANY --> G6
```

G4L-5不等待三个Primitive全部完成；G4L-6至少依赖一个已过真机门的Primitive，TCP仍有独立批准点。
Native不含registry，只绑定物理Primitive；route与跨backend顺序由Kotlin/Lua决定。

### 11.6 2026-10-28：CVE-2026-98260 backend（IPO/状态机）

> 执行结构唯一权威：[execution-architecture.md](../archive/20261104-2030-execution-architecture.md) §10；本图只给 IPO 与状态机（AGENTS §9）。
> 拓扑（2026-10-28 R1 修正）：app Flow（唯一编排）→ Shizuku UserService（shell 域，幂等原语）
> → **公用 victim helper `execScript` 启动脚本 → payload（后台 detach）** → payload 内 **rooted victim
> （fake-cred child）直接 exec finish 脚本**；BootSafetyStore 唯一安全闸。
> 直启 JNI `spawnStatic` 已退出生产路径（TD-R1-5）；详见 `98260-r1-progress-20261028.md`。

```mermaid
flowchart LR
  I["app Flow validate<br/>(profile/release/Shizuku/store/boot_id)"] --> P["prepare<br/>(service 预检 + payload/finish 脚本 + journal)"]
  P --> S["start<br/>(公用 victim helper execScript 启动脚本 → payload 后台/pid)"]
  S --> O["poll<br/>(readLog/marker；app 内超时/取消)"]
  O --> V["verify<br/>(/proc/modules + finish 证据)"]
  V --> F["acceptance<br/>(rooted victim finish 验收；成功也 must_reboot=true)"]
```

```mermaid
stateDiagram-v2
  [*] --> Idle
  Idle --> Running: Gate 通过
  Running --> Finished: Ok（KSU 判据+verify；must_reboot=true）
  Running --> Finished: Failed（未 armed：具名；armed 后：must_reboot=true）
  Running --> Refused: 预检/输入拒绝（未 armed）
  Finished --> Idle: 本 boot 拒绝再跑（store 闸）
  Refused --> Idle
```

### 11.7 2026-10-28：exec-glue backend 选择、43499 profile 与双 process launcher（**历史**；执行通道已被 §11.9 取代）

本节是临时 exec-glue app 路径的唯一结构图：enabled 选择列表由 `BackendSpec.selectable` 决定；43499 配置权威来自上游 `kernel_profiles/index.conf` 或用户导入的自包含 `.conf`，执行前转换成当前 GLK1 wire。

```mermaid
flowchart LR
  UI[Backend selector] -->|selectable=true| GLUED[43499-Glued / 43284Glued]
  UI -. grey, no selection .-> OLD[Original 43499 / 43284 / 98260]
  UI -. grey, no selection .-> LUA[Dynamic Lua]
  GLUED --> SPEC[Concrete BackendSpec]
  SPEC --> GATE[BackendRunGate]
  subgraph ProfileInput[43499 card profile input]
    INDEX[kernel_profiles/index.conf] --> ASSET[Selected built-in .conf]
    IMPORT[SAF imported .conf] --> HOCON[HoconSupport]
    ASSET --> HOCON
    HOCON --> LEGACY[LegacyProfileConverter]
    LEGACY --> VALIDATE[ProfileResolver validation]
    VALIDATE --> WIRE[Profile.toBinary / GLK1]
  end
  WIRE --> FLOW[SequentialFlow: one exec step]
  FLOW --> EXEC[ExecutableBackendProcess: app-owned routing]
  EXEC -->|Shizuku binder reachable + permission granted| REMOTE[shared UserService / shell ProcessBuilder]
  EXEC -->|otherwise| LOCAL[app UID ProcessBuilder]
  REMOTE --> HOST[fixed Glued ID + bounded AIDL input]
  LOCAL --> APPARGS[fixed ELF argv + stdin + run files]
  HOST --> HOSTARGS[fixed ELF argv + stdin + run files]
  APPARGS -. 43284 only .-> APPIPSEC[App-domain IpSecRuntime create → exec → close]
  HOSTARGS -. 43284 only .-> HOSTIPSEC[UserService-domain IpSecRuntime create → exec → close]
```

```mermaid
stateDiagram-v2
  [*] --> NoProfile
  NoProfile --> ValidProfile: card selects built-in or imports .conf; parse + validate
  NoProfile --> NoProfile: Run Gate refuses profile-required
  ValidProfile --> NoProfile: card clears selection
  ValidProfile --> InvalidProfile: persisted source no longer resolves
  InvalidProfile --> ValidProfile: choose a valid built-in/import again
  ValidProfile --> ExecStep: Gate allows; 43499 Flow runs one exec step
```

```mermaid
classDiagram
  class BackendSpec {
    +selectable Boolean
    +displayNameRes Int
    +runner BackendFlowRunner
    +readiness() BackendReadiness
  }
  class Backend43499Glued {
    +profileReference String
    +restoreConfig(store)
    +resolveProfile(context)
  }
  class Backend43284Glued
  class Flow43499Glued
  class Flow43284Glued
  class BackendSelection {
    +select(key) Boolean
    +index Int
  }
  class Glued43499ProfileCodec {
    +builtins(context)
    +resolve(context, reference) Resolved43499Profile
  }
  class ExecutableBackendProcess {
    +run(context, backendKey, binaryName, arguments, stdin, files)
  }
  class ExecutableProcessRouting {
    +select(binderReachable, permissionGranted)
    +dispatch(route, appLauncher, shizukuLauncher)
  }
  class ExecutableRunFileStager {
    +stage(runDirectory, fileName, bytes) StagedRunFileEvidence
    +requireUnchanged(runDirectory, evidence) StagedRunFileEvidence
  }
  class StagedRunFileEvidence {
    +sha256Hex String
    +sizeBytes Long
    +device Long
    +inode Long
    +ownerUid Int
    +permissionBits Int
  }
  class AndroidIpSecRuntime {
    +create(selectedDomainContext)
    +arguments List<String>
    +close()
  }
  class IpSecCliArguments {
    +create(encapPort, senderPort, spi, aesKey)
  }
  class ReverseCloseScope {
    +add(resource, closeAction)
    +close()
  }
  class ExecutableShizukuHost {
    +prepare(config, stdin)
    +start()
    +state()
    +readLog(offset, maxBytes)
    +destroy()
  }
  class ShizukuBackendClient
  class LSPrivilegeUserService
  Backend43499Glued ..|> BackendSpec
  Backend43284Glued ..|> BackendSpec
  BackendSelection --> BackendSpec : only selectable
  Backend43499Glued --> Glued43499ProfileCodec
  Backend43499Glued --> BackendConfigStore
  Backend43499Glued --> BackendRunGate
  Glued43499ProfileCodec --> ProfileResolver
  Glued43499ProfileCodec --> LegacyProfileConverter
  Backend43499Glued --> Flow43499Glued
  Backend43284Glued --> Flow43284Glued
  Flow43499Glued --> ExecutableBackendProcess
  Flow43284Glued --> ExecutableBackendProcess
  ExecutableBackendProcess --> ExecutableProcessRouting : one selected launcher owner
  ExecutableBackendProcess --> ExecutableRunFileStager : App-owned per-run inputs
  ExecutableShizukuHost --> ExecutableRunFileStager : shell-owned per-run inputs
  ExecutableRunFileStager --> StagedRunFileEvidence : identity and content facts
  ExecutableBackendProcess --> AndroidIpSecRuntime : 43284 / App route only
  AndroidIpSecRuntime --> IpSecCliArguments : fixed upstream argv
  AndroidIpSecRuntime --> ReverseCloseScope : transform → SPI → encapsulation
  ExecutableBackendProcess --> ShizukuBackendClient : authorized route only
  ShizukuBackendClient --> LSPrivilegeUserService : fixed Glued ID + bounded data
  LSPrivilegeUserService --> ExecutableShizukuHost : fixed backend allowlist
  ExecutableShizukuHost --> AndroidIpSecRuntime : 43284 adapter / UserService context
```

```mermaid
sequenceDiagram
  participant U as User
  participant P as BackendPage
  participant S as BackendSelection/SessionStore
  participant C as 43499 card
  participant H as HOCON + Legacy converter + ProfileResolver
  participant F as SequentialFlow
  participant E as ExecutableBackendProcess
  participant A as App ProcessBuilder
  participant Z as ShizukuBackendClient / UserService
  participant R as Selected-domain IpSecRuntime (43284 only)
  U->>P: choose 43499-Glued
  P->>S: select(key), disabled spec rejected
  U->>C: select indexed built-in or import .conf
  C->>H: parse, convert, validate
  H-->>C: resolved profile + GLK1 bytes
  C->>S: persist profile reference
  U->>F: Run
  F->>H: resolve persisted reference and encode GLK1
  H-->>F: profile.conf text + profile.bin
  F->>E: one exec step, fixed ELF/argv/stdin/run files
  alt Shizuku binder reachable and permission granted
    E->>Z: prepare fixed ID + bounded data
    Z->>Z: exclusively stage allowlisted files in shell-owned runDir
    Z->>Z: optionally seal supplied 43499 root script 0444, retain file identity evidence
    Z-->>E: prepared evidence
    E->>Z: start/poll only after prepare succeeds
    Z->>Z: 43499 child gets three path envs from shell-owned runDir, 43284 gets none
    opt backend is 43284Glued
      Z->>R: acquire transform/SPI/socket, build fixed argv
      R-->>Z: live args + resource owner
    end
    Z-->>E: terminal exit/log facts
    E->>Z: unbind(remove=true), wait for disconnected callback
    Z-->>E: main-thread callback/cache cleanup drained, next bind may start
  else Shizuku unavailable or unauthorized
    opt backend is 43284Glued
      E->>R: acquire transform/SPI/socket, build fixed argv
      R-->>E: live args + resource owner
    end
    E->>E: exclusively stage allowlisted files in App-private runDir
    E->>E: optionally seal supplied 43499 root script 0444, retain file identity evidence
    E->>A: ProcessBuilder fixed ELF/argv
    A->>A: 43499 child gets three path envs from App-private runDir, 43284 gets none
    A-->>E: terminal exit/log facts
  end
  R->>R: release transform → SPI → encapsulation socket after child terminal
  E-->>U: logs + exit status
```

Shizuku 路由被选定后，prepare/start/连接失败不会启动第二个 App child。本图不宣称 Shizuku-host execution 或 a301so 真机验证完成；这些需单独提供运行与设备证据。
`ExecutableRunFileStager` 的固定 `.lsprivilege_root.sh` 文件目前只是 allowlist/staging 能力；当前 43499 Flow 尚未提供该文件，故此图不表示 0444 victim handoff、Finish/Payload 或 detached worker 生命周期已接通。
43499 的两个 ProcessBuilder 只注入 `LSPRIVILEGE_HOME`、`TMPDIR`、`LSPRIVILEGE_KSU_LOG`；HOME/TMPDIR 指向当前 launcher-owned runDir，KSU log 与 stdout/stderr `run.log` 分离。43284 不注入这些 43499 path overrides。
43284Glued 的 `exp.c`/`elf_parser.c` 通过共享 `gl_common` 输出：ProcessBuilder 合并 stdout/stderr，由 launcher collector 写入本次 `run.log`，并同步输出 logcat。DFRoot `bootstrap.c` 是 system-root 独立进程，logger 只写 logcat；它的 stdout 不属于 App/Shizuku `run.log`。既有 `/dev/dfm*` markers 仍是控制信号，日志不替代 marker 状态。
Shizuku `remove=true` 后，客户端等待 binder-disconnected 回调及其所在主线程队列轮次退出，再允许同 tag 的下一次 bind；该等待只串行化 UserService 销毁，不改变 launcher 选择规则。

### 11.8 历史：Diagnose plugin package build and legacy attack disconnection

> 本节是 2026-12-02 删除 v1 Diagnose 之前的历史记录，不属于 §0 当前工作树图或可执行行为。v1 Diagnose module、包产物和入口已删除；以下描述不得用于推断当前源码或 SDK v2 目标。

当前 Android native owner 是 `:bundled-plugins:diagnose`，不是 androidApp。该 module 的 package-owned CMake 从 `plugin-devel/native-source/common` 编译私有 Diagnose DSO；release AAR、release runtime closure 与 JNA AAR 由唯一 `packageGlPlugin` producer 组合为 ARM64 `.glplugin.zip`，androidApp 只通过 generated-assets consumer 把同一 archive 放入 debug/release APK。2026-12-02 用户明确要求删除 App 中 43499-Glued、43284-Glued、98260 native source、旧 profile assets/converter 与 Rust extractor。plugin replacement 尚未实现；删除前基线 commit：`23247e414d3b811ea9668ff366396a235a5f43d4`。

仓库通过根 `buildSrc` 提供 SDK 构建逻辑，随 `LSPrivilege` 工程导入；其中仍保留旧的 `org.lsposed.lsprivilege.plugin-package` convention plugin，唯一 SDK 入口的合并尚未完成。当前 tooling v2 实现提供 `sourceManifest` 与多target DSL；每个 target 声明 Gradle platform/architecture/minPlatform、KSP output `FileCollection`（由作者传入选定生产KSP `TaskProvider`）及 artifact provider bindings。container name仅为Gradle配置键，不进入manifest。operation merge task按每个KSP fragment携带的moduleId校验并分组输出Operation事实；final manifest从稳定source语义、当前target事实与本target provider outputs派生。Kotlin/JAR、KSP、native、resource/data与prebuilt producer通过FileCollection/TaskProvider依赖连入；各 target 有隔离staging、final manifest及 `.glplugin.zip`。staging按 role 派生 `codeRoots`、resource/native physical paths、ELF facts 与 `files[].sha256`；runtime schema只校验派生后的final manifest。完整ZIP写入临时路径并检查后以原子move发布到target artifact；target outgoing configuration通过 `builtBy(packageTask)` 连接，下游依赖失败时不能消费旧artifact。`:shared`继续唯一拥有manifest跨字段semantic与插件坐标校验，并在安装/工作区物化时验证`files[].sha256`；它不计算聚合内容身份。它现已实现Decision06 module/bean及Operation descriptor静态admission，并要求调用者从已验证module code root提供descriptor resource bytes。真实defined-class/protected namespace/implementation-interface/generated serializer及ELF bytes验证仍归后继Host admission/loader目标，不是当前owner。构建逻辑不复制shared权威，也不持有插件native实现，不进入任何runtime namespace。生产仍为 diagnostic-v1；本批没有把tooling v2 convention应用到Diagnose，也没有改变androidApp builtin consumer。

```mermaid
flowchart LR
  MODULE["Kotlin/JAR and operation source"] --> KSP["selected production KSP output<br/>passed as target FileCollection"]
  KSP --> MERGE["per-target operation merge/validation"]
  SOURCE["stable source authoring manifest"] --> PACKAGE["per-target package task<br/>derive manifest + staging + file hashes"]
  TARGET["Gradle target platform/architecture/minPlatform"] --> PACKAGE
  BINDING["artifact module/role/provider/native logicalName"] --> PACKAGE
  MERGE --> PACKAGE
  MODULE --> PACKAGE
  SCHEMA["approved plugin-package schema"] --> PACKAGE
  PKGPRODUCER["buildSrc<br/>target-aware producer"] --> PACKAGE
  PACKAGE --> TEMP["isolated temporary ZIP<br/>schema/hash/entry verification"]
  TEMP -->|"atomic publish"| V2ZIP["target-specific .glplugin.zip"]
  V2ZIP --> ELEMENTS["glPluginElements target configuration<br/>builtBy(package task)"]
  V2ZIP -. "manifest semantic" .-> CORE[":shared current authority"]
  V2ZIP -. "future DEX / ELF byte admission" .-> HOST["future Host verifier<br/>not implemented"]
  PKGPRODUCER -. tooling v2 only; no production edge .-> DIAGNOSE["Diagnose format-1 inline producer"]
```

root `nativeBuildAndroid` 依赖唯一 Diagnose `.glplugin.zip` verifier；它证明静态plugin package及其依赖构建，不证明RunHost DCL、App／Shizuku进程行为、真机加载或攻击成功。

```mermaid
flowchart LR
  API[":plugin-devel:api<br/>SDK API + JNA 5.19.1"] -. ABI + shared JNA .-> PACKAGE[":bundled-plugins:diagnose"]
  COMMON["plugin-devel/native-source/common<br/>OBJECT source"] --> CMAKE["package-owned CMake"]
  PACKAGE --> CMAKE --> DSO["liblsprivilege_diagnose.so"]
  DSO --> AAR["AGP release AAR provider"]
  PACKAGE --> AAR
  AAR --> PRODUCER["packageGlPlugin"]
  PACKAGEJNA["legacy Diagnose package JNA AAR"] --> PRODUCER
  PRODUCER --> ZIP["ARM64 .glplugin.zip"]
  HOSTJNA["SDK-transitive JNA + Android Host AAR"] --> DEBUG
  HOSTJNA --> RELEASE
  ZIP --> ASSETS["androidApp generateBuiltinPluginAssets"]
  ASSETS --> DEBUG["assembleDebug"]
  ASSETS --> RELEASE["assembleRelease"]
```

Host CTest 不复用 Android production CMake。root 只组合具名 module；`nativeTestContractsHost` 直接编译当前 shared/Diagnose production source，`native-test-disposition.tsv` 约束当前 tools 下已扫描 test/probe 的处置。2026-12-02 用户明确要求删除 App legacy native tree 及其 43499 host task；此前 inventory 数量不可当作当前 source presence。

```mermaid
flowchart LR
  SOURCE["current tools native test/probe candidates"] --> INVENTORY["verifyNativeTestInventory"]
  TSV["native-test-disposition.tsv<br/>machine authority"] --> INVENTORY
  TSV --> CCONTRACT["tools/tests/CMakeLists.txt<br/>registration drift guard"]
  INVENTORY --> TCONTRACT["nativeTestContractsHost"]
  CCONTRACT --> TCONTRACT
  PCOMMON["plugin-devel/native-source/common"] --> TCONTRACT
  PDIAG["bundled-plugins/diagnose/src/main/cpp"] --> TCONTRACT
  INVENTORY --> TAVB["avbcheck host task"]
  TCONTRACT --> HOST_GATE
  TAVB --> HOST_GATE
  subgraph GATES["separately invoked gates"]
    HOST_GATE
    ANDROID_GATE["nativeBuildAndroid<br/>verified plugin ZIP"]
    XML_DEBUG["verifyDebugUnitTestXml"]
    XML_RELEASE["verifyReleaseUnitTestXml"]
  end
```

各 gate 的当前结果与实际计数只写对应 Beads 证据，不在结构图预写 PASS。Host CTest 对 production source 的编译不使 App 重新成为 native owner，也不证明任何漏洞 ELF 可运行。

### 11.9 2026-11-02：新进程 Flow 通道（历史；由 §11.12 typed RunHost 取代）

自 2026-11-02 起，攻击一律启动新进程；2026-11-03 的 Kotlin Clean Architecture 纵切又把 UI 与该执行通道隔开。Material/Miuix renderer 只消费 `RunUiState + RunActions`，`RunViewModel` 只调 `RunBackendUseCase`；唯一 outer adapter 才把 pure command/session 映射到既有 gate、dispatcher 与 launcher。物理 run 由 application-scoped `LogHub` 持有，Activity/VM observer 消失只 detach，不 cancel。symbol 仍只能是 `FlowEntryRegistry` 登记的 Flow 入口（`@FlowEntry` 函数，类必须实现 `Flow<*>`）。

```mermaid
flowchart LR
  UI[Material / Miuix Run renderer] --> SA[RunUiState + RunActions]
  SA --> VM[RunViewModel]
  VM --> UC[RunBackendUseCase]
  UC --> PORT[RunSessionPort]
  PORT --> ADAPTER[BackendRunSessionAdapter]
  ADAPTER --> SPEC[Captured BackendSpec + flowParams]
  ADAPTER --> GATE[BackendRunGate]
  ADAPTER --> COORD[LogHub application scope]
  COORD --> DISP[BackendRunDispatcher]
  DISP --> FLP[FlowLaunchParent.launchSymbol]
  FLP -->|APP executor| APL[AppProcessFlowLauncher]
  FLP -->|SHIZUKU executor| SPL[ShizukuProcessFlowLauncher]
  APL --> HOST[FlowHostService :flowhost app uid]
  SPL --> US[LSPrivilegeUserService shell uid 2000]
  HOST --> REG[FlowEntryRegistry + FlowEntryValidator]
  US --> REG
  REG --> ENTRY[FlowEntry.entry FlowHostEnv]
  ENTRY --> FLOW[Flow.run]
  FLOW -->|43499-Glued| EXEC1[staging profile → exec lib43499-Glued.so]
  FLOW -->|43284Glued| IPSEC[AndroidIpSecRuntime.create context]
  IPSEC --> EXEC2[exec lib43284Glued.so + argv]
  EXEC1 --> EV[FlowHostProtocol verify evidence]
  EXEC2 --> EV
  EV --> MAP[FlowHostProtocol.mapTerminal]
  MAP --> ADAPTER
  ADAPTER --> SESSION[RunSessionState StateFlow]
  SESSION --> VM
  VM --> UI2[同一 state/actions → 两套外观 renderer]
```

关键契约：
- host 注入保留参数 `host.uid/pid/domain/run_dir/native_lib_dir/log_path`；调用方伪造 `host.*` 被拒；run_dir 由 host 创建（app filesDir / shell `/data/local/tmp`）并在终态 evidence 后 best-effort 清理。
- 43499 entry 为 context-free：params(profile.conf/bin/release) → staging → exec 上游 ELF（stdin + 三环境变量）；43284 entry 使用 host-local `FlowHostEnv.context`（B4b 例外）创建 IpSec runtime，正常退出 close；超时/取消 **不 close**（`ipsec=runtime-leaked` + `host_keepalive=true`，host 跳过自杀/清理，A11）。
- 每次 run 新进程（app pid / Shizuku 实例与 pid 变化）；one-shot；终态先回传再回收；无 fallback（执行体二选一）。
- 显式 abort 且 `abortable=true` 时，coordinator 只取消其持有的 launcher job，沿既有 App/Shizuku cancel/finally 顺序回收；rotation/VM clear 不触发这条路径；handoff 后的 late callback 不再写 session state。
- registry membership 由 app、`:flowhost`、Shizuku 三个 composition root 各捕获一次 immutable list；`FlowEntryRegistryAssembly` 只接显式 snapshot，不再自行读 `Backends.all`。三端用同一 canonical encoding 生成 64-bit content version + SHA-256；APP/Shizuku launcher 在 `prepare/prepareFlow` 前读取 host AIDL identity，任一 version/hash 不一致即具名拒绝。仅 debug 构建追加诊断 fixture（release 只允许生产入口）；该新 wire 分支已通过 AIDL/Kotlin compile，设备对拍仍未执行。

已交付证据（2026-11-02）：B2 App `:flowhost` 真机 smoke PASS；B4a 43499 / B4b 43284 生产 entry fixture 门禁 PASS（真实 IpSec create/close）；G9 registry 设备回归 PASS；B5c-1/B5c-2 删除旧 runner/双执行体/旧 ELF host 通道，全量单测 470/0/0，debug/androidTest/release 构建 PASS。**未验证**：真实漏洞 ELF 冷机门禁（待用户授权）、Shizuku flavor 真机（设备无 Shizuku）、release APK 运行、98260 legacy host 通道与 Lua 动态 symbol 注册（遗留 B5c-3/B5a/B5b）。

### 11.9.1 2026-11-02：后端注册表统一（BackendId 删除、单一注册表驱动 UI）

- 每个当前后端由一个 object 实现 Android outer contract `BackendSpec`：`key/selectable/flowSymbol/flowParams/readiness/runtimeSpec/rows/configSchema` 与 nullable `configurationSpec` 同在一个声明里；backend 声明不持有 Composable、renderer 或 frontend state。
- `Backends.all` 是唯一注册集合；AppContainer 启动期复制一次 membership，同一份 list 显式注入 catalog、selection、semantic configuration adapter 与 run adapter。`BackendSessionStore.selectedKey` 是 application-scoped 选择权威；原 process-global `BackendSelection` 已删除。`AndroidBackendConfigurationAdapter` 只能在 captured membership 中查找 `BackendSpec`，并委派标准 `configurationSpec.snapshot/mutate`；它不 import concrete backend，也不按 key/class 分支。
- configuration capability 只暴露 `Static/Toggle/ChoiceDocument/Document` 语义 DTO 与标准 mutation。presentation-owned `RegisteredBackendConfigRenderer` 只按语义 subtype 选择 generic renderer；皮肤只从 `LocalUiMode` 派生的 `LocalUiKit` 读取。R1 已删除 original 43499 的 A301SO/Mondrian config 与 request factory，不把其复制到 UI/domain/core/data。`isSelectable(spec)=spec.selectable`，无对象身份白名单。
- `BackendId` 枚举（旧 `Flow<*>` 绑定）与 `BackendSpec.id`/`customConfig` 已删除；`register` 运行时 fail-closed（空/重复 key、selectable 无 flowSymbol 拒绝）。debug probe 仅 DEBUG 注册，release 菜单不含。
- R1 current membership：`cve43499glued`、`cve43284glued`、`lua`，以及 debug 构建中的 `debugprobe`；original `cve43499`/`cve43284` 已连同手写 JNI 与专用测试从 current graph 删除。Lua 是唯一仍带 `@UnfinishedBackend(reason)` 的 builtin；debug probe 不标注。R1 的 software gate 结果记录在本计划对应批次，不复用旧设备结果冒充。

```mermaid
flowchart LR
  BUILTINS["43499-Glued / 43284-Glued / Lua<br/>+ DEBUG-only probe"] --> REG
  REG[Backends.all 唯一注册集合] --> ROOT[AppContainer 捕获 immutable membership]
  ROOT -->|domain projection| MENU[后端菜单 enabled=selectable]
  MENU -->|stable key| SELECT[BackendSelectionPort]
  SELECT --> SESSION[BackendSessionStore.selectedKey]
  ROOT --> CONFIG[AndroidBackendConfigurationAdapter]
  SPEC[BackendSpec.configurationSpec] --> CONFIG
  CONFIG --> STATE[BackendConfiguration semantic state]
  STATE --> CARD[RegisteredBackendConfigRenderer generic subtype dispatch]
  MODE[LocalUiMode] --> KIT[LocalUiKit]
  KIT --> CARD
  CARD --> UI[PathPage 配置卡]
  ROOT -->|spec.flowSymbol| FL[Run adapter → 新进程入口]
  ROOT -->|spec.readiness/flowParams| GATE[BackendRunGate/Dispatcher]
```

> 注：§11.7 的 exec-glue 类图（含 BackendId/旧 runner）为历史图；本图取代其“UI 选择/卡来源”部分。

### 11.10 2026-11-03：Kotlin Clean Architecture 与统一语义 renderer（D7 source 收口；设备终门待补）

```mermaid
classDiagram
  direction LR
  class Domain {
    UiPreferences / OperationalPreferences / AppSelection
    DeviceStatus / PrivilegeState / BackendDescriptor
    PayloadDefinition / FinishDefinition
    RunCommand / RunSessionState
    Ports + UseCases
  }
  class DataAdapters {
    five typed DataStore repositories
    Android device facts and picker effects
    Backend session-selection-run adapters
    Android privilege adapter
  }
  class TypedStores {
    ui-preferences.json
    operational-preferences.json
    app-selection.json
    payload.json
    finish.json
  }
  class AppContainer {
    main-process-only owner
    one lazy initialization barrier
    captured registry membership
    adapter/use-case ownership
    AppViewModelFactory
  }
  class ViewModels {
    immutable StateFlow
    semantic actions
  }
  class SemanticUI {
    Home / Backend / Settings / Payload / Finish / Run state+actions
  }
  class MaterialRenderer
  class MiuixRenderer
  class OuterExecution {
    BackendSpec / configurationSpec / registry identity
    gate / dispatcher / launcher / host
  }

  AppContainer --> DataAdapters : constructs once
  DataAdapters --> TypedStores : complete data class / actor-current transform
  DataAdapters ..|> Domain : implements ports
  AppContainer --> ViewModels : injects use cases
  ViewModels --> Domain : invokes
  ViewModels --> SemanticUI : publishes state/actions
  SemanticUI --> MaterialRenderer
  SemanticUI --> MiuixRenderer
  DataAdapters --> OuterExecution : maps only at outer boundary
```

#### 11.10.1 P-UI-ICON-001：项目图标单一入口

`org.lsposed.lsprivilege.ui.icon.Icons` 是 production source 唯一可直接 import Material Icons 与 Miuix Icons 的文件。每个当前语义/变体由一个不可变 `IconPair` 同时保存两侧 `ImageVector` 与独立 fallback 标志；共享 presentation 可用 `resolve(UiMode)` 选择皮肤，既有 caller 在本批显式取原先使用的一侧以保持页面行为不变。某一上游没有对应项时只把该侧映射到 Help，不能让另一侧一起退化。`kotlin_architecture_d0.py` 对目录外 upstream import 和 fully-qualified reference 都 fail-closed；P-UI-ICON-002 以后只扩充同一目录的生成条目，不新增第二个 resolver。

```mermaid
classDiagram
  direction LR
  class ProjectIcons["ui.icon.Icons"] {
    +Filled
    +Outlined
    +Rounded
    +AutoMirrored
    +Basic
    -pair(material, miuix) IconPair
  }
  class IconPair {
    +ImageVector material
    +ImageVector miuix
    +Boolean materialFallback
    +Boolean miuixFallback
    +resolve(UiMode) ImageVector
  }
  class UiMode {
    Material
    Miuix
  }
  class MaterialIcons["androidx Material Icons"]
  class MiuixIcons["Miuix Icons"]
  class PresentationCallers["Material / Miuix presentation callers"]
  class HelpFallback["per-side Help fallback"]

  MaterialIcons --> ProjectIcons : only direct import
  MiuixIcons --> ProjectIcons : only direct import
  ProjectIcons *-- IconPair : owns semantic pairs
  HelpFallback --> IconPair : fills only missing side
  IconPair --> UiMode : resolve
  PresentationCallers --> ProjectIcons : catalog entry
  PresentationCallers --> IconPair : explicit side or resolve
```

```mermaid
stateDiagram-v2
  [*] --> Idle
  Idle --> Running: explicit Start / gate allowed
  Running --> Aborting: explicit Abort and abortable
  Aborting --> Aborted: existing launcher cancellation cleanup returned
  Running --> Done: success / failure / refusal
  Running --> HandoffRequested: handoff terminal
  Done --> RerunReady: first primary action
  Aborted --> RerunReady: first primary action
  HandoffRequested --> RerunReady: first primary action
  RerunReady --> Running: confirm or warn disabled
```

边界与所有权：
- `domain/**` 不依赖 Android、Compose、backend/core/data/ui；Android resource、registry object、`FlowResult` 与 package manager 只在 adapter 外层映射。
- `AppSelection` typed DataStore 是 executor 与 backend stable key 的唯一持久 authority；`BackendSessionStore` 只保存经过当前 registry 校验的 process-local key。catalog、selection 与 run adapter 读取同一实例，不再经 process-global selection。只有需要系统内核偏移的 backend 使用 GLK profile，其它 backend 设置归自己的具名 typed authority；UI 不 import backend/data/core，data adapter 不 import concrete backend。
- A301SO/Mondrian debug config 与 43499 finish request factory 是 cve43499 attack-private owner；旧 `data/cve43499/A301SoDebugConfig.kt`、`core/finish/FinishHandoffAdapter.kt` 与零 caller 的 `core/finish/FinishExecution.kt` 已分别 move/move/delete，不再形成 backend→data 或 core→concrete-backend 倒置。
- Shizuku binder 与 permission listener 只归 `AndroidPrivilegeAdapter`；executor 选择写入 `AppSelection`，在线、permission、uid 与 SELinux domain 始终实时读取。Home dialog 与 Run gate/launcher 读取同一个 `PrivilegeState` snapshot，presentation 不直接调用 Shizuku 或平台存储。
- Settings 的外观控件只消费 `UiPreferences`，日志、运行提示与开机控件只消费 `OperationalPreferences + SettingsScreenActions`；两个完整 data class 分别由独立 typed DataStore 持有。字体字节保存在 app-private 文件，store 只保存固定相对引用；run adapter 使用同一 actor cutoff 返回的 operational 对象。
- `RunSessionCoordinator` 拥有 application-scoped execution job、cancel 与 accepted lease finalizer；VM 只订阅 `StateFlow`。renderer 只读 state 并调用 actions，不能持有/close/cancel host、fd、payload 或 attack child。
- Payload 与 Finish 分别由 `DataStorePayloadRepository`、`DataStoreFinishRepository` 直接持有完整 data class；没有内部 version wrapper、JCS、legacy codec 或 profile 镜像。新安装 Finish 默认包含 `finish-restore-selinux`，显式空 Finish 仍用于 Payload-only preview 与 Diagnose。
- page-level `LocalUiMode` 分支继续决定 Material/Miuix 外观；Home/Backend/Run/Settings/About/ColorPalette/Payload/Finish 均先绑定同一语义 state/actions，再进入独立 renderer。Payload 使用 `PayloadPageMaterial` / `PayloadPageMiuix`，Finish 设置保持独立页面；共享语义层不抹平两套组件的几何、色彩或 typography。
- `kotlin_architecture_d0.py verify --section architecture` 对 domain 外向依赖、data/backend 反向 UI 依赖、非 UI Compose、UI 直连 data/backend/core、旧 persistence authority、secondary-process DataStore、UI 直连 Shizuku，以及 UI/data/core 的 concrete-backend edge fail-closed。
- R1 最终树软件门（2026-11-04）：`verifyDebugUnitTestXml` = 30 suites / 152 tests / 0 failures / 0 errors / 0 skipped；`nativeTestHost` = 29/29；`nativeBuildAndroid` = 3 件 AArch64 artifact / JNI 0；`compileDebugAndroidTestKotlin` 为 exit 0。三个保留 native tree 的 diff exit 0。R1 没有修改攻击算法，因而没有执行 AVD/真机攻击门；这些普通软件证据不宣称任何 backend 已在设备上取得产品定义的 root 成功。

<a id="run-view-r2"></a>

### 11.11 2026-11-08：typed DataStore、Payload / Finish 与 root-script 单一 authority（P-SETTINGS-IO-001/批次01）

```mermaid
flowchart LR
  PUI[Payload UI state/actions] --> PUC[Payload use cases]
  PUC --> PR[DataStorePayloadRepository]
  PR --> PD["payload.json\nPayloadDefinition"]

  FUI[Finish UI state/actions] --> FUC[Finish use cases]
  FUC --> FR[DataStoreFinishRepository]
  FR --> FD["finish.json\nFinishDefinition"]

  PUI -->|full-save transaction result| PREVIEW[Payload-only preview]
  PREVIEW -->|explicit empty Finish| PP[PreviewRootScriptPublisher]
  PD -->|actor cutoff handle| CUT[RunSessionCoordinator]
  FD -->|actor cutoff handle| CUT
  OP["operational-preferences.json\nOperationalPreferences"] -->|actor cutoff handle| CUT
  CUT --> FREEZE[AndroidRunInputFreezer]
  FREEZE --> WIRE[typed RunHost request and host staging]
  WIRE --> MAP[ProductRootScriptPlanMapper]
  MAP --> RENDER[RootScriptRenderer]
  PP --> RENDER
  RENDER --> PUBLISH[RootScriptArtifactPublisher]
  PUBLISH --> TEMP[exclusive temp writer]
  TEMP --> CLOSE[flush + fsync + close + chmod]
  CLOSE --> MOVE["same-directory atomic move\nAndroid app-data rename; no hard-link"]
  MOVE --> PUB["RootScriptArtifact\nscript object+bytes identity\npre-created result object identity"]
  PUB --> CARRIER[backend-private rooted carrier]
  CARRIER --> SCRIPT["one script: Payload fail-fast → Finish best-effort"]
  SCRIPT --> GLR1["GLR1 fixed-order result\ncomplete / durable handoff"]
  GLR1 --> READER[AndroidRootScriptResultReader<br/>single-open bounded read]
  READER --> CODEC[RootScriptResultCodec]
```

```mermaid
sequenceDiagram
  participant UI as Payload/Finish UI
  participant PRepo as Payload typed repository
  participant FRepo as Finish typed repository
  participant Store as DataStore actors
  participant Preview as PreviewRootScriptUseCase
  participant PreviewPublisher as PreviewRootScriptPublisher
  participant Run as RunSessionCoordinator
  participant Freezer as AndroidRunInputFreezer
  participant Renderer as RootScriptRenderer
  participant Publisher as RootScriptArtifactPublisher
  participant Workspace as isolated preview workspace

  UI->>PRepo: submit actor-current Payload transform
  PRepo->>Store: updateData
  Store-->>UI: exact committed PayloadDefinition
  UI->>Preview: exact full-save result
  Preview->>PreviewPublisher: Payload + explicit empty Finish
  PreviewPublisher->>Publisher: mapped plan for isolated workspace
  Publisher->>Renderer: render deterministic script text
  Publisher->>Workspace: create result, write/fsync/chmod/atomic publish
  Workspace-->>UI: preview script path
  UI->>PRepo: queue Payload cutoff
  UI->>FRepo: queue Finish cutoff
  PRepo->>Store: identity updateData at actor position
  FRepo->>Store: identity updateData at actor position
  Store-->>Run: exact immutable cutoff objects
  Run->>Freezer: descriptor + captured Payload/Finish cutoff handles
  Note over Preview,Run: later edits remain behind each cutoff and apply to the next preview or run
```

P-RUN-IO-001/批次01 owner 与行为边界：

- `domain/payload` 只拥有主目标、顺序、`required` 与 acceptance；`domain/finish` 只拥有附加动作、`severity` 与 `alwaysRun`。二者都不包含 backend root 原语或 carrier。
- `RootScriptRenderer`是唯一整脚本文本writer；`PayloadScriptRenderer`与`PayloadVerifier`只产生Payload action/acceptance片段。physical write/publish全部由`RootScriptArtifactPublisher`负责，没有`PayloadExecutor`、`FinishExecutor`或JVM root session。
- script temp完成write/flush/fsync/close/chmod后才在0700 fresh workspace内以同目录atomic move发布，move保留同一inode；不使用Android`untrusted_app` SELinux禁止的hard-link。`PublishedArtifactAccess`从同一`O_NOFOLLOW` opened fd取得device/inode/mode/size/SHA-256。result object先以exclusive ordinary file创建；`AndroidRootScriptResultReader`随后只open一次，在同一fd上重验object identity、有界读取并调用pure codec。Payload预览动作以`Result<String>`跨ViewModel/UI边界，Material/Miuix只投影成功路径或可见失败Toast，发布异常不得终止主线程。
- `RootScriptResultCodec` 只接受 GLR1 的 ASCII、LF-only、固定顺序、完整 item 四元组与 `complete=1`；unknown/duplicate/missing/out-of-order/partial、非法 state-reason-exit conjunction、Payload fail-fast 违规、Finish alwaysRun 违规或 reboot handoff 违规均整体拒绝，不从日志补猜。
- preview 通过 `PreviewRootScriptPublisher` 调同一个 renderer，但每次使用新的 `root-script-preview/<runId>` workspace；P-RUN-IO-001/批次01 只生成 artifact，不选择 backend、不执行脚本、不把 raw uid 0 投影为产品成功。
- 原R2实施批按用户裁定未做扩展验证；2026-11-05的R2-H1纠错只补了Android 15/内核6.6 AVD上的真实Payload Save发布路径：同目录atomic move成功、Toast显示published path、App进程与`MainActivity`保持存活、crash buffer为空、workspace mode/result/script/无temp均符合合同。完整fault-injection、GLR1语义与替换攻击矩阵仍未执行；后续只补缺失矩阵，不重复R1的SHA/基线检查。

<a id="run-view-r3"></a>

### 11.12 2026-11-05：P-RUN-X-001 neutral backend 与 typed RunHost（历史设计）

> **本节的 RunHost controller/callback/snapshot 与旧业务 AIDL 图已被 2026-12-14 实现取代，只保留决策沿革。当前合同见本页 §0 与 Host integration design。**

本节当时取代 §11.7、§11.9 与 §11.9.1 的 execution/membership 图。旧节只保留历史沿革；current tree 不再含动态注册、Flow 反射、registry digest、Bundle host 参数、旧 AIDL 或 Glued Kotlin connector。P-RUN-X-001/批次01建立execution spine；批次02把纯合同归`core/runhost`、Android client/wire/host adapter归`data/runhost`、通用FD connector归`data/log`；批次03再以一个platform-neutral `RunHostController`、一个Android preparation adapter和一个Binder endpoint取代两份重复host orchestration，两个framework entry只保留各自构造、runtime投影与destroy差异。AIDL、既有state machine、Flow/LogHub、Payload/Finish与成功语义不变。selectable PRODUCT_ROOT backend数量仍为0；debug/release都包含`DIAGNOSTIC_ONLY`的`DIAGNOSE`，CUSTOM仍disabled。

#### 11.12.1 Class 与 owner

~~~mermaid
classDiagram
  direction LR

  class BackendDescriptor {
    +String key
    +BackendSelectionPolicy selectionPolicy
    +AbortPolicy abortPolicy
    +ExecutionDomain executionDomain
    +RunCapability runCapability
  }

  class BackendRuntime {
    <<interface>>
    +availability()
    +createFlow() Flow
  }

  class BackendRuntimeEntry {
    +BackendDescriptor descriptor
    -BackendRuntime runtime
    +availability()
    +createFlow() Flow
  }

  class BackendUi {
    <<interface>>
    +categoryLabelRes Int
    +displayNameRes Int
    +IconPair icon
    +Content(availability)
  }

  class BackendUiEntry {
    +BackendDescriptor descriptor
    +BackendUi ui
  }

  class BackendUiCatalog {
    +List~BackendUiEntry~ entries
    +selectedEntry()
    +availabilityFor(key)
    +displayName(entry)
  }

  class BackendDefinition {
    -BackendDescriptor descriptor
    -BackendRuntime runtime
    -BackendUi ui
    +runtimeEntry()
    +uiEntry()
  }

  class BackendRegistry {
    -List~BackendDefinition~ definitions
    +List~BackendDescriptor~ descriptors
    +List~BackendUiEntry~ uiEntries
    +descriptor(key)
    +runtime(key) BackendRuntimeEntry
    +availability(key)
  }

  class Flow {
    <<interface>>
    +run(BackendFlowInput) RunReport
    +stop()
  }

  class RunSessionCoordinator {
    +refresh()
    +start(RunCommand)
    +abort()
    +clearTerminal()
  }

  class RunDispatchPort {
    <<interface>>
    +prepare(descriptor, target, cutoff) RunDispatchPreparation
  }

  class AndroidRunHostDispatchAdapter {
    +prepare(descriptor, target, cutoff) RunDispatchPreparation
  }

  class AndroidRunInputFreezer {
    +freeze(BackendDescriptor, RunInputCutoff) AndroidFrozenRunInputLease
  }

  class RunPresentationPort {
    <<interface>>
    +shareTerminal(title)
    +abortDisabledMessage()
    +resolveTerminalFont(reference)
  }

  class LogHub {
    +StateFlow~RunSessionState~ state
    +start(context, execute)
    +requestAbort()
  }

  class IRunHost {
    <<AIDL>>
    +setCallback(runId, generation, callback)
    +prepare(RunHostRequest)
    +prepareExecution(RunExecutionPreparation)
    +start(runId, generation)
    +getSnapshot(runId, generation)
    +cancel(runId, generation)
    +requestClose(runId, generation)
    +destroy()
  }

  class AppRunHostClient
  class ShizukuRunHostClient
  class AppUidRunHostService
  class ShizukuShellRunHostService
  class RunHostController {
    +setCallback(identity, sink)
    +prepare(model, materialize)
    +start(identity)
    +snapshot(identity)
    +cancel(identity)
    +requestClose(identity)
    +frameworkDestroyAuthorized()
  }
  class RunHostStateMachine
  class RunHostBinderEndpoint {
    +setCallback(...)
    +prepare(RunHostRequest)
    +prepareExecution(RunExecutionPreparation)
    +start(...)
    +getSnapshot(...)
    +cancel(...)
    +requestClose(...)
  }
  class AndroidRunHostPreparationAdapter {
    +materialize(model, identity, duplicateDescriptors)
  }
  class AndroidRunWorkspace
  class RootArtifactStagingAdapter
  class RunHostRequestWireCodec
  class RunHostSnapshotWireCodec
  class ProductRunPreparer
  class RunReport {
    +RunCapability runCapability
    +DiagnosticOutcome diagnosticOutcome
    +StageResult backendPrimitive
    +StageResult rootScriptDispatch
    +PayloadItemResult[] payloadItems
    +StageResult payloadOverall
    +FinishItemResult[] finishItems
    +StageResult finishOverall
    +StageResult backendCleanup
    +RunTerminal terminal
    +Boolean isProductSuccess
  }

  BackendRegistry o-- BackendDefinition : sole immutable membership
  BackendDefinition *-- BackendDescriptor
  BackendDefinition *-- BackendRuntime
  BackendDefinition *-- BackendUi
  BackendRegistry --> BackendRuntimeEntry : backend-only projection
  BackendRegistry --> BackendUiEntry : UI-only projection
  BackendRuntimeEntry *-- BackendDescriptor
  BackendRuntimeEntry --> BackendRuntime
  BackendUiEntry *-- BackendDescriptor
  BackendUiEntry --> BackendUi
  BackendUiCatalog o-- BackendUiEntry : process-local presentation projection
  BackendRuntime --> Flow : fresh one-shot instance
  RunSessionCoordinator --> BackendDescriptor : captured exact stable key
  RunSessionCoordinator --> RunDispatchPort : immutable executor plus actor cutoffs
  RunSessionCoordinator --> LogHub : token-scoped log session and read-only execution projection
  RunSessionCoordinator --> RunPresentationPort : abort text and terminal font
  RunDispatchPort <|.. AndroidRunHostDispatchAdapter
  AndroidRunHostDispatchAdapter --> AndroidRunInputFreezer : freeze once
  AndroidRunHostDispatchAdapter --> RunHostRequestWireCodec : duplicate PFDs
  AndroidRunHostDispatchAdapter --> AppRunHostClient : fixed APP target
  AndroidRunHostDispatchAdapter --> ShizukuRunHostClient : fixed SHIZUKU target
  AppRunHostClient --> IRunHost
  ShizukuRunHostClient --> IRunHost
  AppUidRunHostService ..|> IRunHost : app flowhost process
  ShizukuShellRunHostService ..|> IRunHost : Shizuku shell process
  AppUidRunHostService --> RunHostBinderEndpoint : legacy delegates + physical-only prepareExecution
  AppUidRunHostService --> IRunHost : committed exit rejects business and closes decoded prepared-execution PFDs
  ShizukuShellRunHostService --> RunHostBinderEndpoint : six business delegates
  RunHostBinderEndpoint --> RunHostController : transport-neutral actions
  RunHostBinderEndpoint --> AndroidRunHostPreparationAdapter : deferred materialization
  RunHostBinderEndpoint --> RunHostRequestWireCodec
  RunHostBinderEndpoint --> RunHostSnapshotWireCodec
  RunHostBinderEndpoint --> LocalRunMaterializer : ExecutionV2 physical carrier only
  RunHostController *-- RunHostStateMachine : sole lifecycle owner
  RunHostController --> Flow : run and safe stop
  AndroidRunHostPreparationAdapter --> AndroidRunWorkspace
  AndroidRunHostPreparationAdapter --> RootArtifactStagingAdapter
  AndroidRunHostPreparationAdapter --> ProductRunPreparer
  AppUidRunHostService --> BackendRegistry : runtime(key) only
  ShizukuShellRunHostService --> BackendRegistry : runtime(key) only
  IRunHost --> RunReport : typed immutable snapshot
~~~

Owner边界固定如下：`composition/backend`的BackendRegistry私有拥有唯一immutable definition list；每个BackendDefinition只在outer composition同时引用纯descriptor、backend runtime与Android UI。AppContainer取得descriptor/UI projection并构造唯一BackendUiCatalog；普通inner caller不得import outer definition/registry。`core/runhost/RunHostController`独占host mutex、state machine、candidate、callback/snapshot、cancellation、Flow worker、log sequence/drop与唯一quiescence count/barrier；它不引用Android、AIDL、data或composition。`data/runhost/wire/RunHostBinderEndpoint`独占Parcel/AIDL/callback wire，`data/runhost/host/AndroidRunHostPreparationAdapter`独占role/live context、domain/readiness、PFD/workspace/staging/publication/fresh Flow。`runhost/appuid/AppUidRunHostService`与`runhost/shizukushell/ShizukuShellRunHostService`仅各做一次`BackendRegistry.runtime(key)`投影、六个endpoint delegate和entry-local destroy。RunSessionCoordinator用同一privilege snapshot做admission与dispatch，data dispatch lease拥有request PFD；App workspace位于app-private no-backup root，Shizuku workspace位于shell-owned `/data/local/tmp/<package>-runhost`，两者都核验non-symlink与actual owner；UI/ViewModel只订阅neutral state。

#### 11.12.2 prepare、run 与 result Sequence

~~~mermaid
sequenceDiagram
  autonumber
  participant UI as Run UI
  participant VM as RunViewModel
  participant SC as RunSessionCoordinator
  participant RG as BackendRegistry
  participant DD as AndroidRunHostDispatchAdapter
  participant FR as AndroidRunInputFreezer
  participant LH as LogHub
  participant CL as App or Shizuku RunHostClient
  participant FE as thin framework entry
  participant EP as Binder endpoint
  participant HC as RunHostController
  participant PA as Android preparation adapter
  participant ST as RootArtifactStagingAdapter
  participant FL as fresh Flow
  participant RS as common root script

  UI->>VM: start selected stable key
  VM->>SC: RunCommand(key)
  SC->>RG: captured descriptor key and dynamic availability callback
  RG-->>SC: neutral BackendDescriptor and availability
  SC->>SC: capture one executor and Operational/Payload/Finish cutoffs
  SC->>SC: linearize single execution slot before preparation
  SC->>DD: prepare(descriptor, fixed executor, cutoffs)
  DD->>FR: freeze profile and opened inputs
  FR-->>DD: AndroidFrozenRunInputLease with master PFDs
  DD->>DD: duplicate into typed request, close masters
  DD-->>SC: RunDispatchLease owning request PFDs
  SC->>LH: open log session with context, request and unopened storage sinks
  LH-->>SC: token-scoped log handle
  SC->>SC: accepted job owns cancel and lease finalizer
  SC->>DD: dispatch fixed App or Shizuku target with LogDraft ingress
  DD->>CL: typed RunHostRequest plus read-only PFDs
  CL->>FE: setCallback(runId, generation)
  FE->>EP: delegate
  EP->>HC: reserve identity and callback sink
  CL->>FE: prepare(request)
  FE->>EP: delegate generated request
  EP->>EP: actual Parcel budget and model decode
  EP->>HC: prepare(model, deferred duplicate closure)
  HC->>HC: structure, identity, fingerprint preflight, register materializer
  HC->>PA: materialize outside controller mutex
  PA->>RG: entry closure calls runtime(key) exact projection
  RG-->>PA: narrow descriptor, availability and fresh-Flow factory
  PA->>PA: capability, live role/UID/SELinux and readiness gates
  PA->>EP: invoke descriptor duplicate closure
  EP-->>PA: owned PFD copies
  PA->>ST: create workspace, transfer and stage every PFD
  ST-->>PA: verified host-owned artifact identities
  PA->>FL: create one fresh Flow, native-backed constructor may load DSO
  PA-->>HC: complete prepared candidate
  HC->>HC: atomic lifecycle PREPARED + candidate + snapshot commit
  HC-->>EP: stable code after owner transfer/loser cleanup
  EP-->>FE: wire code
  FE-->>CL: prepare OK
  CL->>FE: start(runId, generation)
  FE->>EP: delegate
  EP->>HC: start(identity)
  HC->>FL: run(BackendFlowInput)
  FL-->>HC: BackendRunFacts primitive, dispatch, cleanup, diagnostic
  opt PRODUCT_ROOT future carrier
    FL->>RS: dispatch exact published artifact
    RS-->>HC: typed GLR1 Payload and Finish item facts
  end
  HC->>HC: claim terminal, drain connector, commit immutable snapshot, finish worker owner
  par low-latency callback
    HC->>EP: captured event sink outside mutex
    EP-->>CL: onTerminal(snapshot)
  and durable authority polling
    CL->>FE: getSnapshot(runId, generation)
    FE->>EP: delegate
    EP->>HC: snapshot(identity)
    HC-->>CL: bounded current or terminal snapshot
  end
  CL-->>DD: typed terminal client outcome after source drain and close
  DD-->>SC: RunExecutionResult, source closed
  SC->>LH: finish token with execution phase/report projection and ordinary summaries
  LH-->>VM: RunSessionState read-only projection
  VM-->>UI: six layers plus independent diagnostic and product projector
  SC->>SC: close accepted lease once and release slot without waiting for sinks
  CL->>FE: requestClose(runId, generation)
  FE->>EP: delegate
  EP->>HC: wait allowed-state quiescence, revalidate and close
  HC->>HC: retention decision and external workspace cleanup owner
  HC-->>CL: DESTROYED accepted only after quiescence
  CL->>FE: App unbind or Shizuku remove
~~~

request 不包含 RunCapability。successful prepare 后的 capability 只能由命中的BackendRuntimeEntry所携带的BackendDescriptor投影。callback event 只作 bounded progress；terminal snapshot 才是 result authority。client 不依赖 terminal callback 必达，而是以 getSnapshot 读取持久 authority。late callback 必须匹配 current runId、generation、strictly-increasing sequence 且尚未 terminal，否则 client 丢弃且不得改变 report。

#### 11.12.3 RunHost state

~~~mermaid
stateDiagram-v2
  [*] --> NEW
  NEW --> NEW: setCallback reserves identity
  NEW --> NEW: Flow constructor/load failure; delete workspace and return IO_FAILURE
  NEW --> PREPARED: complete candidate plus snapshot atomically published under host lock
  PREPARED --> PREPARED: same identity and fingerprint retry / ALREADY_APPLIED
  PREPARED --> RUNNING: start
  RUNNING --> RUNNING: duplicate start / ALREADY_APPLIED
  RUNNING --> TERMINAL: Flow terminal snapshot published
  NEW --> TERMINAL: safe cancel after identity reservation
  PREPARED --> TERMINAL: cancel before physical start
  RUNNING --> RUNNING: safe cancel reserves cancellation; resources stay live
  RUNNING --> TERMINAL: worker stops access, completes cleanup, publishes cancelled terminal
  RUNNING --> RUNNING: unsafe cancel or requestClose rejected
  NEW --> DESTROYED: requestClose after identity reservation
  PREPARED --> DESTROYED: requestClose
  TERMINAL --> DESTROYED: requestClose after retention decision
  DESTROYED --> DESTROYED: repeated requestClose / ALREADY_APPLIED
  DESTROYED --> [*]: framework destroy or service unbind
~~~

generation小于current identity返回stale，generation大于current返回busy，同generation不同runId返回mismatch。状态转移仍只由既有`RunHostStateMachine`决定；controller另以一个in-flight count和一个current-epoch completion barrier回答“最后物理访问者是否静止”，不建立第二状态机。framework destroy只有在requestClose已推进DESTROYED且materializer、worker finalizer、safe stop及workspace cleanup全部quiescent后生效；RUNNING的直接destroy不清理worker或攻击资源。

#### 11.12.4 产品结果投影

~~~mermaid
flowchart TD
  S[typed terminal snapshot] --> C{RunCapability}
  C -->|DIAGNOSTIC_ONLY| D[DiagnosticOutcome and DIAGNOSTIC_COMPLETE or UNKNOWN]
  D --> N[isProductSuccess = false]
  C -->|PRODUCT_ROOT| P{RunTerminal = SUCCESS}
  P -->|yes| Y[isProductSuccess = true]
  P -->|no| F[isProductSuccess = false]
  L[stdout, logcat, callback event, raw uid 0, process exit 0] -. diagnostic only .-> N
  L -. cannot upgrade .-> F
~~~

UI 同时显示 capability、diagnostic、backend primitive、root-script dispatch、Payload、Finish、backend cleanup 与 terminal。`DIAGNOSE`的PASS加DIAGNOSTIC_COMPLETE只证明typed transport/JNA/shared-library/log/shell fixture完成；它不代表root产品成功。首个真实backend进入registry前，必须由自己的carrier子计划提供root-script identity、六层facts与目标设备门。

### 11.13 2026-11-05：R4/R4A 历史纠正记录（runtime topology 已由 §11.14 取代）

本节只保留沿革，不是current topology、current fixture或运行门权威。R4 不改变 §11.12 的 RunHost state 或六层结果语义；caller-zero SessionPhase 已删除，而旧 LogExport 与automatic-export preference、tree picker、ViewModel action、双皮肤controls、strings曾被误删。2026-11-05用户纠正后，R4A曾恢复产品能力但没有恢复旧object；随后R4B推翻R4A runtime topology。当前唯一结构权威见§11.14，运行门仍为`NOT_RUN`。

~~~mermaid
flowchart LR
  S[Settings UI] --> L[log level]
  S --> F[terminal font]
  S --> T[timestamp]
  U[explicit diagnostic action] --> B[AndroidDiagnosticReportBuilder]
  B --> R[LogHub private-file GLLOG2 prefix]
  X[automatic export preference and picker] --> P[OperationalPreferences]
  P --> C[application LogHub]
  C --> D[data/run MediaStore worker]
  G[architecture source guard] --> A[old AIDL absent]
  G --> J[manual JNI absent outside named frozen candidates]
  G --> C[UI domain core concrete-backend edges absent]
  G --> P[backend product-script generator absent]
~~~

上图只说明R4误删与R4A纠正的历史范围，不描述当前sink实现。旧`log/LogExport.kt=DELETE/ABSENT/R4`事实继续保留；R4B的current source、fixture与`NOT_RUN`边界全部收敛到§11.14，避免两节同时声称current authority。

<a id="run-view-r4c"></a>

### 11.14 2026-12-03：P-LOG-X-001/批次C Host Log4j2 产品链（历史设计）

> 本节记录 Batch C 的设计与当时证据。Batch C 的 `RunSessionCoordinator` caller 已退役；当前 AppUid launcher、session 与日志 owner 见 §0 和 [Host exact design](../../tools/engineering/openspec/changes/host-integration-exact-design/design.md#0-authority-与状态)。

`RunSessionCoordinator`只拥有执行slot、accepted job/cancellation、typed result/report和lease终结。接受执行后，它通过core层`RunLoggingSessionFactory`创建run handle；handle仅设置/恢复Log4j `ThreadContext`中的run identity与来源元数据，并按序投递Start、UI clear、private-prefix barrier和End标记。Coordinator不收集日志、不编码、不分发、不等待sink I/O。执行摘要以Host execution Logger写入；RunHost日志由每次session的`RunHostLoggingRpc`双向Flow承载，worker appender只输出不可变record与barrier，App reader将record写入自身Log4j Context并把同序barrier送入各产品sink。sink成功/失败由barrier reply记录，run-private sink在reply前flush并fsync；日志传输失败不改变typed result。

AppContainer在取得任一Host或SDK Logger之前配置唯一Log4j2 Context。Host各组件按自身命名空间取得原生Logger；PluginModule返回同一Context的Log4j API Logger，隔离加载器共享Host平台API类身份。一个产品事件经过Log4j2统一过滤与central async后，UI projection、application-private file、run-private file、可选MediaStore与Android Logcat各有独立异步输出；run-private与MediaStore消费同一run-filtered事件并用同一编码器，MediaStore不读取private file。输出失败只记录sink自身事实，不拒绝执行、不改变`RunReport`、不占用execution slot。旧`LogHub`、自研raw/processed队列、`LogSink`/factory、`GLLOG2`与`commitId`行合同已从生产代码移除。

Share与诊断只请求run-private appender完成稳定前缀，再复制该文件的固定byte length；请求等待属于调用方，不阻塞RunHost、Log4j central chain或执行slot。UI clear只清projection；不会改写private file或MediaStore。运行时、库和目标平台的完整验证状态以本批门禁记录为准；current topology不代表真机或root验证通过。

~~~mermaid
flowchart LR
  subgraph HOST[App process: one configured Log4j2 Context]
    C[Host components: native named Loggers]
    SDK[PluginModule.logger: Log4j API]
    RUN[RunSessionCoordinator: execution and typed result only]
    HANDLE[RunLoggingSessionHandle: run identity and lifecycle markers]
    SRC[RunHostLoggingClientOwner: one ordered RPC reader]
    RH[RunHost Logger]
    CENTRAL[Log4j2 central async chain]
    UI[Run UI projection appender]
    APP[Application private file appender]
    PRIVATE[Run private file appender]
    MEDIA[MediaStore appender]
    LOGCAT[Android Logcat appender]
  end
  subgraph WORKER[App UID or Shizuku RunHost process]
    WLOG[per-run Log4j LoggerContext + RPC appender / bounded record queue]
    WFLOW[RunHostLoggingRpc.connect identity-bound Flow]
  end
  subgraph CARRIER[Android symmetric Binder carrier]
    BINDER[one-way tagged String / ByteArray endpoint]
    TRANSPORT[AndroidKrpcTransport: ordered sender + unbounded channels]
  end
  C --> CENTRAL
  SDK --> CENTRAL
  RUN -->|create / close / typed projection| HANDLE
  WLOG --> WFLOW
  WFLOW -->|LogRecord / BarrierRequest| BINDER
  BINDER --> TRANSPORT
  TRANSPORT --> SRC
  SRC -->|record once| RH
  RUN -->|execution summaries| CENTRAL
  HANDLE -->|ThreadContext run identity| CENTRAL
  RH --> CENTRAL
  CENTRAL --> UI
  CENTRAL --> APP
  CENTRAL --> PRIVATE
  CENTRAL --> MEDIA
  CENTRAL --> LOGCAT
  SRC -->|ordered App sink barrier| CENTRAL
  PRIVATE -->|flush + fsync before reply| SRC
  PRIVATE -->|stable completed byte prefix| SHARE[Share and diagnostics]
  PRIVATE -->|same filtered events and encoder| MEDIA
  UI --> STATE[UI row snapshot]
  STATE --> VIEW[ViewModel and terminal renderer]
  RUN -->|RunReport remains authority| STATE
~~~

Share/prefix and sink lifecycle:

~~~mermaid
sequenceDiagram
  participant R as RunSessionCoordinator
  participant H as RunLoggingSessionHandle
  participant L as Log4j2 Context
  participant CL as RunHostLoggingClientOwner
  participant EP as Android Binder endpoint
  participant W as Worker RunHostLoggingSession
  participant P as Run-private worker
  participant M as MediaStore worker
  participant S as Share/diagnostic caller
  R->>H: open accepted run with frozen output policy
  H->>L: Start marker with run identity
  R->>L: execution summaries under ThreadContext
  CL->>EP: openKrpcEndpoint(runId, generation, App endpoint)
  EP-->>CL: worker endpoint; logging call established before prepare
  W->>W: worker Log4j event enters RPC appender
  W-->>CL: ordered LogRecord
  CL->>L: replay record once into App Context
  W-->>CL: BarrierRequest in the same Flow
  CL->>L: enqueue output barrier with run identity
  L-->>P: flush and fsync private run file
  L-->>CL: each configured sink acknowledged or failed
  CL->>W: BarrierResult
  R->>EP: requestClose after terminal
  EP->>W: await final barrier then close logging owner
  L-->>P: same run-filtered events
  L-->>M: same run-filtered events
  R->>H: close after typed terminal / lease finalizer
  H->>L: ordered End marker
  P->>P: flush, close, publish stable length
  M->>M: independently close and finalize URI
  S->>H: request private prefix barrier
  H->>L: ordered prefix barrier
  L-->>P: barrier after preceding events
  P-->>S: file and fixed completed byte length
  S->>S: copy exactly that prefix outside execution ownership
~~~

The logging RPC has one ordered event stream; no sequence, cursor, retry, or replay layer is added:

~~~mermaid
stateDiagram-v2
  [*] --> Open: endpoint bootstrap before prepare
  Open --> Receiving: LogRecord or BarrierRequest on Flow
  Receiving --> Receiving: App replies after sink barrier
  Receiving --> Closing: requestClose or peer death
  Closing --> Closed: Flow ends and transport closes
  Closed --> [*]
~~~

### 11.15 2026-11-05：R5-S1 common product host closure（common spine retained；generic carrier declaration retired）

本节描述仍保留的common host结构。2026-11-08的P-BACKEND-CORE-001/批次01删除了无真实PRODUCT_ROOT consumer的`BackendCarrierArtifact`与`PackagedBackendArtifactResolver`，`AndroidRunInputFreezer`不自动注入声明式carrier；这不是删除未来carrier能力。P-RUN-CORE-001/批次02进一步把pure plan/text/codec留在core，把publish、identity和single-open result read归入`data/rootscript`。43499、43284或98260若重新获批，必须在自己的纵向设计中把实际carrier作为标准frozen input artifact交给同一staging/publish链，并冻结其source owner与lifecycle。当前没有concrete product runtime进入registry，canonical profile-v3 encoder/decoder仍是独立enable blocker，因此本节不把PRODUCT_ROOT通路标为可达、Ready、selectable或supported。

#### 11.15.1 IPO与单一权威

~~~mermaid
flowchart LR
  PF[canonical profile fixture or future v3 source] --> O[OpenedRunInputSource<br/>one O_NOFOLLOW object]
  M[PayloadRootManagers + PackageManager + uname.release] --> MR[RootManagerArtifactResolver<br/>mandatory executable + actual argv]
  MR --> O
  FC[future concrete backend carrier<br/>standard frozen artifact only] -. not connected .-> O
  O --> L[AndroidFrozenRunInputLease<br/>opaque token to master PFD]
  L -->|duplicate only| W[typed RunHost request PFDs]
  W --> S[RootArtifactStagingAdapter<br/>EXECUTABLE 0500 / other 0400]
  S --> A[Map logicalId to PublishedFlowArtifact]
  R[validated RunHostRequestModel] --> N[RootScriptExecutionPlan<br/>kind policy staged path exact argv acceptance]
  A --> N
  N --> E[RootScriptRenderer]
  E --> PUB[RootScriptArtifactPublisher<br/>0700 workspace 0500 script 0600 result]
  PUB --> F[exact RootScriptArtifact + pre-created GLR1 object]
  F --> Q[AndroidRootScriptResultReader<br/>bound artifact plus plan]
  Q --> D[RootScriptResultCodec]
  N --> X[RunReportComposer]
  Q --> B[BackendFlowInput<br/>neutral result reader + terminal claim + log emitter]
  B --> G[Flow computes BackendRunFacts]
  G --> X
  Q --> X
  X --> T[Flow returns six-layer RunReport]
  T --> U[RunHost snapshots and transports report]
  Z[stdout log callback raw uid0] -. diagnostic only; cannot upgrade .-> T
~~~

#### 11.15.2 Class/owner关系

~~~mermaid
classDiagram
  class AndroidFrozenRunInputLease {
    +FrozenRunInput input
    +duplicate(token) ParcelFileDescriptor
    +close()
  }
  class PublishedFlowArtifact {
    +String logicalId
    +RunInputArtifactKind kind
    +String path
    +PublishedArtifactIdentity identity
  }
  class RootScriptExecutionPlan {
    +String runId
    +Long generation
    +List payload
    +List finish
    +validate()
  }
  class ProductRunPreparer {
    +prepare(workspace, identity, request, staged)
  }
  class ProductRootScriptPlanMapper
  class RootScriptRenderer
  class RootScriptArtifactPublisher
  class RootScriptResultReader {
    <<interface>>
    +read() RootScriptDecodeOutcome
  }
  class AndroidRootScriptResultReader
  class RootScriptResultCodec
  class RunReportComposer
  class BackendFlowInput {
    +Map artifacts
    +String? persistentStateDirectory
    +FlowReportContext reportContext
    +FlowTerminalClaim terminalClaim
    +LogEmitter logs
    +complete(BackendRunFacts) RunReport
  }
  AndroidFrozenRunInputLease *-- FrozenRunInput
  ProductRunPreparer --> PublishedFlowArtifact
  ProductRunPreparer --> ProductRootScriptPlanMapper
  ProductRootScriptPlanMapper --> RootScriptExecutionPlan
  ProductRunPreparer --> RootScriptArtifactPublisher
  RootScriptArtifactPublisher --> RootScriptRenderer
  ProductRunPreparer --> AndroidRootScriptResultReader
  RootScriptResultReader <|.. AndroidRootScriptResultReader
  AndroidRootScriptResultReader --> RootScriptResultCodec
  ProductRunPreparer --> BackendFlowInput
  BackendFlowInput --> RootScriptResultReader
  BackendFlowInput --> RunReportComposer
~~~

`AndroidFrozenRunInputLease`独占masters；request assembly只取得duplicates。全部duplicate成功或失败后masters立即close，随后只删除app-private profile source；root-manager ELF及未来具体backend提供的carrier source由各自source owner持有，不由lease删除。RunHost独占staged paths/workspace；Flow只借用catalog、stable backend-state path与neutral bound reader，不接触File、PFD或physical codec入口。

#### 11.15.3 App/Shizuku共享sequence

~~~mermaid
sequenceDiagram
  participant A as RunSessionCoordinator
  participant D as AndroidRunHostDispatchAdapter
  participant L as AndroidFrozenRunInputLease
  participant H as App or Shizuku RunHost
  participant S as RootArtifactStagingAdapter
  participant P as ProductRunPreparer
  participant U as RootScriptArtifactPublisher
  participant F as fresh Flow
  participant Q as AndroidRootScriptResultReader
  participant C as RootScriptResultCodec
  participant R as RunReportComposer

  A->>D: prepare with fixed executor and actor cutoffs
  D->>L: freeze profile + carrier + manager opened objects
  D->>L: duplicate each opaque token into request
  D->>L: close masters and owned private source
  D->>H: prepare typed request after execution session accepts the run slot
  H->>H: structure/capability/registry/domain/readiness gates
  H->>S: stage owned PFDs and close them
  S-->>H: staged identity list + published catalog
  H->>P: prepare(validated model, staged list)
  P->>P: pure mapper builds and validates one RootScriptExecutionPlan
  P->>U: publish exact script + pre-created result object
  U-->>P: artifact identity
  P->>Q: bind artifact + same plan
  P-->>H: PreparedProductRun
  H->>F: run(BackendFlowInput + catalog + stable state dir)
  F->>F: compute BackendRunFacts and emit LogDraft
  F->>H: FlowTerminalClaim.claim() through neutral port
  H-->>F: cancelledBeforeClaim or ownership lost
  alt scriptDispatch is SUCCESS
    F->>Q: read once through neutral port
    Q->>Q: O_NOFOLLOW open + same-fd fstat + bounded read
    Q->>C: decode bytes with same plan
    C-->>Q: complete GLR1 or malformed
    Q-->>F: typed decode outcome
  else dispatch not SUCCESS
    F->>F: choose NotAttempted without reading result object
  end
  F->>R: same plan + backend facts + decode outcome + cancellation
  R-->>F: six-layer RunReport
  F-->>H: RunReport
  H-->>D: immutable terminal snapshot
  D-->>A: normalized execution result, close request PFDs
~~~

App 与 Shizuku 各自保留现有 lifecycle、domain gate 和 callback owner；两者都先用同一个`ProductRunPreparer`发布plan/script并绑定result reader，再由fresh Flow取得中立terminal claim、按需调用reader并组合`RunReport`。控制方向始终是RunHost service调Flow；Flow不调用`AppUidRunHostService`或`ShizukuShellRunHostService`。APP-only backend在Shizuku domain gate先被拒绝；host不按backend key硬编码分支。

#### 11.15.4 Lease、workspace与retention状态

~~~mermaid
stateDiagram-v2
  [*] --> OPENED: O_NOFOLLOW open + fstat + same-fd digest + rewind
  OPENED --> DUPLICATING: request assembly
  DUPLICATING --> CLOSED: all duplicates created; close masters
  DUPLICATING --> CLOSED: any failure; close partial duplicates and masters
  CLOSED --> OWNED_SOURCE_REMOVED: app-private source only
  CLOSED --> PACKAGED_PRESERVED: packaged carrier or manager
  OWNED_SOURCE_REMOVED --> [*]
  PACKAGED_PRESERVED --> [*]

  state RunWorkspace {
    [*] --> PREPARED
    PREPARED --> TERMINAL_SAFE: known terminal without held state
    PREPARED --> TERMINAL_RETAINED: UNKNOWN or NEEDS_ATTENTION or REBOOT_REQUIRED or REBOOT_REQUESTED
    TERMINAL_SAFE --> DELETED: requestClose
    TERMINAL_RETAINED --> PRESERVED: requestClose releases host owner without deleting evidence
  }
~~~

R5-S1 test source已覆盖same-opened inode、owned-source终结、packaged/root-manager解析、lease-to-wire mandatory executable/actual argv、mixed normalized kinds、同plan render/decode、dispatch未开始合成与six-layer compose。遵用户指令，这些测试及Gradle、instrumentation、AVD、Shizuku和设备门均未运行，状态只记`source complete / NOT_RUN`。

<a id="run-view-r6-diagnose"></a>

### 11.16 2026-11-06：P-DIAG-NATIVE-001/批次01 Diagnose JNA/shared-library纵向（历史设计与证据）

> 本节保留当时 Diagnose/JNA 纵向的实现与证据，不是当前 API/Host authority；当前状态见 §0 与 [Host exact design](../../tools/engineering/openspec/changes/host-integration-exact-design/design.md#0-authority-与状态)。

本节只取代§11.12中Diagnose membership、native-backed Flow构造和prepare提交细节；§11.12继续拥有通用RunHost/结果模型，§11.14继续拥有唯一`LogHub`与双流sink拓扑，§11.15继续拥有PRODUCT_ROOT公共资产链。`DIAGNOSE`在debug/release均可见，但固定为`DIAGNOSTIC_ONLY`：不取得root、不读取Payload/Finish结果、不恢复任何真实攻击backend，`isProductSuccess`恒为false。

#### 11.16.1 IPO与唯一日志路径

~~~mermaid
flowchart LR
  I[Input<br/>DIAGNOSE key + profile artifact + App/Shizuku domain] --> P[Prepare<br/>stage artifact + construct Flow/binding + Native.load]
  P --> C[Atomic commit<br/>complete candidate + PREPARED snapshot]
  C --> HB[Accepted start<br/>bind workspace root as LSPRIVILEGE_HOME]
  HB --> F[DiagnoseFlow : SequentialFlow<br/>one diagnose-native-chain step]
  F --> N[JNA direct mapping<br/>one ordinary C call]
  N --> J[libjnidispatch.so]
  J --> D[liblsprivilege_diagnose.so<br/>gl_diagnose_run]
  D --> NP[Native pipe<br/>one exact Native record]
  D --> RH[common run_handoff<br/>fixed location + exact marker + same-opened fd]
  RH --> S[posix_spawn<br/>/system/bin/sh /proc/self/fd/198]
  S --> SP[Shell pipe<br/>one exact Shell record]
  RH --> D
  F --> K[Kotlin milestone record]
  NP --> E[LogEmitter]
  SP --> E
  K --> E
  E --> HC[RunHost sequence/callback]
  HC --> L[LogHub<br/>raw/processed dual stream and fan-out]
  F --> O[Output<br/>primitive + dispatch facts<br/>DIAGNOSTIC_ONLY RunReport]
  O --> HC
  L --> U[UI / manual share / automatic export / diagnostics]
~~~

输入authority只有immutable `BackendDescriptor`、typed RunHost request、host-owned workspace和host-published diagnostic script；JNA binding不接收Context、library path、环境变量或profile loader设置。Kotlin mapping与project DSO随同一App发布，request/result只含实际业务字段，不设version、struct size、reserved或旧兼容分支，也不做运行时layout/header探测。输出authority只有C函数的signed 32-bit call status、一次提交的result、primitive/dispatch两项`StageResult`、唯一cleanup fact及Flow组合的`RunReport`。Native/Shell文本只作为日志source进入`LogHub`，不得升级任何typed fact。

#### 11.16.2 Class与生命周期owner

~~~mermaid
classDiagram
  class DiagnoseBackendDefinition {
    +BackendDescriptor descriptor
    +DiagnoseBackendRuntime runtime
    +DiagnoseBackendUi ui
  }
  class DiagnoseBackendRuntime {
    +availability()
    +createFlow() Flow
  }
  class Flow {
    <<interface>>
    +run(BackendFlowInput) RunReport
    +stop()
  }
  class SequentialFlow {
    +steps(input)
    +cleanup(input)
    +diagnosticOutcome(runs, cleanupFact)
  }
  class DiagnoseFlow {
    -DiagnoseNativeBinding binding
    +steps(input)
    +cleanup(input)
  }
  class DiagnoseNativeBinding {
    -DiagnoseJnaLibrary library
    -AtomicReference activeCall
    +runChain(logs, nonce) ChainResult
    +close()
  }
  class DiagnoseJnaLibrary {
    <<JNA Library>>
    +gl_diagnose_run(request, result) Int
  }
  class LSPrivilegeDiagnoseDSO {
    <<shared library>>
    +gl_diagnose_run(request, result) int32_t
  }
  class CommonHandoff {
    <<common native>>
    +run_handoff() int32_t
  }
  class LogHub {
    +start(context, execute)
    +raw and processed channels
    +sink fan-out
  }

  DiagnoseBackendDefinition --> DiagnoseBackendRuntime : backend-only projection
  DiagnoseBackendRuntime --> DiagnoseFlow : fresh factory
  DiagnoseFlow --|> SequentialFlow
  SequentialFlow ..|> Flow
  DiagnoseFlow *-- DiagnoseNativeBinding : one-shot owner
  DiagnoseNativeBinding --> DiagnoseJnaLibrary : immutable mapping
  DiagnoseJnaLibrary --> LSPrivilegeDiagnoseDSO : ordinary C symbol via JNA dispatch
  LSPrivilegeDiagnoseDSO --> CommonHandoff : same synchronous native operation
  DiagnoseFlow --> LogHub : only through RunHost LogEmitter/callback
~~~

`DiagnoseFlow`只拥有binding并把一个physical step的结果映射为两项typed fact；它不拥有shell process、stream或script path。`DiagnoseNativeBinding`拥有immutable mapping与每次call的两组pipe；DSO在Native与Shell两个不重叠的窗口分别借用write fd并立即复制，返回前detach自己的duplicate。common helper只借用当前Shell窗口的export fd，把同一fd复制为child stdout/stderr，并同步wait/reap自己创建的child。binding `close()`不伪装DSO unload；`LogHub`只拥有应用侧日志双流与sink，不拥有Flow、native handle或shell process。

#### 11.16.3 prepare、native、shell与report Sequence

~~~mermaid
sequenceDiagram
  autonumber
  participant CL as App/Shizuku client
  participant RH as AppUidRunHostService/ShizukuShellRunHostService
  participant RG as BackendRegistry
  participant FL as DiagnoseFlow
  participant BD as DiagnoseNativeBinding
  participant JNA as JNA/libjnidispatch
  participant DSO as liblsprivilege_diagnose.so
  participant CH as common run_handoff
  participant SH as /system/bin/sh
  participant LH as LogHub

  CL->>RH: prepare(DIAGNOSE request)
  RH->>RH: validate, create workspace, stage profile, publish diagnostic script
  RH->>RG: runtime(DIAGNOSE)
  RG-->>RH: BackendRuntimeEntry
  RH->>FL: runtimeEntry.createFlow() constructs DiagnoseFlow
  FL->>BD: DiagnoseNativeBinding constructor
  BD->>JNA: Native.load("lsprivilege_diagnose", mapping class)
  JNA-->>BD: immutable mapping or throw
  alt load/factory throws
    RH->>RH: delete workspace, lifecycle remains NEW
    RH-->>CL: IO_FAILURE, no RunReport/log
  else complete candidate
    RH->>RH: build PreparedRun + PREPARED snapshot candidate
    critical host lock
      RH->>RH: lifecycle.prepare(identity, fingerprint)
      RH->>RH: publish prepared + snapshot together
    end
    RH-->>CL: OK
  end
  CL->>RH: start(identity)
  RH->>RH: Os.setenv(LSPRIVILEGE_HOME, workspace.root)
  RH->>FL: run(BackendFlowInput)
  FL->>RH: Kotlin diagnose:start via BackendFlowInput.logs
  RH->>LH: callback record accepted
  FL->>BD: runChain(logs, nonce)
  BD->>BD: create Native/Shell pipes, initialize direct request/result fields
  BD->>JNA: gl_diagnose_run(request, result)
  JNA->>DSO: ordinary C call
  DSO->>DSO: validate pointers + HANDOFF_NOT_RUN, capture uid/pid/nonce
  DSO->>DSO: attach Native fd, write one exact record, detach
  DSO->>DSO: attach Shell fd
  DSO->>CH: run_handoff()
  CH->>CH: read LSPRIVILEGE_HOME, openat fixed path O_NOFOLLOW
  CH->>CH: validate regular file + exact marker on same fd
  CH->>SH: posix_spawn fixed shell with script fd + Shell log fd
  SH-->>CH: exact Shell record, exit status
  CH->>CH: synchronous wait/reap
  CH-->>DSO: handoff status
  DSO->>DSO: detach Shell fd, commit result once
  DSO-->>BD: call status + uid/pid/nonce/handoff status
  BD->>BD: close both write ends, bounded independent drains, strict decode
  BD->>RH: Native record via BackendFlowInput.logs
  RH->>LH: callback record accepted
  BD->>RH: Shell record via BackendFlowInput.logs
  RH->>LH: callback record accepted
  BD-->>FL: one ChainResult
  FL->>FL: map primitive + dispatch facts independently
  FL->>BD: close pipe resources only
  FL-->>RH: DIAGNOSTIC_ONLY RunReport
  RH-->>LH: typed terminal report via client
~~~

两个execution domain必须分别证明constant-name load和round-trip；App `:flowhost`成功不能替代Shizuku UserService。任何域失败都保持该域NOT PASS，不新增PFD staging、自由path、JNI fallback或第二loader。

#### 11.16.4 prepare与调用状态

~~~mermaid
stateDiagram-v2
  [*] --> NEW
  NEW --> LOAD_MAPPING: validated staging complete; construct Flow
  LOAD_MAPPING --> NEW: factory/load throwable; delete workspace; IO_FAILURE
  LOAD_MAPPING --> CANDIDATE_READY: mapping loaded; complete PreparedRun and snapshot candidate
  CANDIDATE_READY --> PREPARED: host-lock atomic lifecycle plus publication
  CANDIDATE_READY --> PREPARED: concurrent identical winner already published / loser deletes own workspace
  PREPARED --> RUNNING: accepted start obtains non-null prepared
  RUNNING --> HOME_BOUND: set current workspace LSPRIVILEGE_HOME
  HOME_BOUND --> NATIVE_CHAIN: one SequentialFlow physical step
  HOME_BOUND --> CLEANUP: setenv failure claims terminal
  NATIVE_CHAIN --> HANDOFF_ACTIVE: Native record emitted; common helper entered
  NATIVE_CHAIN --> DRAIN: call-status failure before helper
  HANDOFF_ACTIVE --> RESULT_COMMITTED: shell child reaped; result committed once
  RESULT_COMMITTED --> DRAIN: JNA returned; close both write endpoints
  DRAIN --> CLEANUP: independent records decoded; two facts mapped
  CLEANUP --> TERMINAL: same cleanup fact feeds diagnostic outcome and RunReport
  TERMINAL --> [*]
~~~

`LOAD_MAPPING`、`CANDIDATE_READY`、`HOME_BOUND`与`NATIVE_CHAIN`等是prepare/Flow内部阶段，不扩展公开`RunHostState`枚举。公开状态仍只有NEW/PREPARED/RUNNING/TERMINAL/DESTROYED；constructor failure必须留在NEW，成功PREPARED提交必须同时使`prepared`与snapshot可见。DIAGNOSE使用`BEFORE_START_ONLY`，进入同步native chain后不引入跨线程native取消状态；common helper必须先wait/reap自己的shell child，再允许result提交和JNA返回。

### 11.17 2026-11-08：当前 data 层边界与旧 43499 搬入代码清理

本节描述 current production tree 的 `data/` 边界。§11.7 中的 HOCON、generic profile resolver、wire/route 与 Lua repository 只保留为 exec-glue 历史图，不再代表当前实现。2026-12-02 用户明确要求删除 App 旧 profile converter/assets、native backend source 与 Rust extractor；替代尚未实现，备份基线 commit：`23247e414d3b811ea9668ff366396a235a5f43d4`。

~~~mermaid
flowchart TB
  APP[AppContainer / Android composition root]

  subgraph DATA[current data adapters and repositories]
    SETTINGS[data/settings<br/>five typed DataStores]
    BACKEND[data/backend<br/>selection + session + run adapters]
    RUN[data/run<br/>workspace + staging + sink]
    DEVICE[data/device + privilege + diagnostics + update]
  end

  REMOVED[removed dead copied cluster<br/>HOCON loader + generic profile/resolver/exporter<br/>wire/route models + component placeholder<br/>Lua document repository + legacy profile converter/model]

  APP --> SETTINGS
  APP --> BACKEND
  APP --> RUN
  APP --> DEVICE
  REMOVED -. no current production edge .- DATA
~~~

2026-12-02 用户明确要求移除 `LegacyProfileConverter`、`ValueModel`、App profile fixtures/assets、旧 native source 与 Rust extractor。当前没有替代 profile authoring/import/extraction 实现；后续须从备份基线或上游重建。

旧 converter 与 ValueModel 已按用户于 2026-12-02 的明确要求删除。后续恢复 profile 能力时，应由活跃 plugin/profile 设计确定新的唯一 owner 与实际 consumer，而不是恢复无 owner 的 generic pipeline。


## Android 固定图与直接 factory 当前接线

统一发行物继续复用既有 PluginManager、直接签名 catalog 和事务边界。唯一 SDK 生成 Android DEX 与固定来源清单；原 AndroidPluginHostBootstrap.prepareCaller 已串起捕获、材料复制、原 PluginModuleRuntime 加载及 PluginRuntimeSet 的生成 factory 构造。主应用 open() 已接入原 RuntimeSet → Data → AttackRuntimeHost；缺少标准 domain 选择仍明确返回不可用，尚不代表首次安装 UI 的选择流程已完成。

```mermaid
flowchart LR
  DECLARATIONS[源码Operation / EP / Contribution] --> DECL_FACTS[KSP同一符号事实与shape<br/>生成factory及声明事实]
  DATA_DECL[唯一SDK data包级声明] --> DECL_FACTS
  KMP_ARTIFACTS[标准KMP配置 / Android AAR与minSdk / JVM JAR与minimumJava] --> FEATURE_DECL
  AUTHOR_NATIVE[作者编译任务 / 标准jniLibs或native产物Provider] --> FEATURE_DECL
  DECL_FACTS --> FEATURE_DECL[最终release JAR内统一plugin.conf<br/>模块 / 有序根 / 精确依赖 / 声明 / 用途 / native]
  FEATURE_DECL --> SCAN_ZIP
  SCAN_ZIP --> REMOTE_INDEX[androidPluginRemoteRepository<br/>最终ZIP及每release plugin.conf原bytes摘要<br/>直接repository-catalog.json；generation显式提供]
  REMOTE_INDEX --> SIGN_RELEASE[原signAndroidPluginRepository<br/>独立signed-repository完整快照<br/>JCA签原catalog bytes；私钥仅执行读取]
  SIGN_RELEASE --> REPO_REFRESH[原RepositoryCoordinator / transport<br/>固定key验签及直接JSON解码<br/>完成时重核config revision / 时效 / 防回退<br/>原子cache保存原catalog bytes与signature]
  REPO_REFRESH --> REPO_TICKET[精确release + plugin.conf SHA + ZIP SHA候选<br/>保留locations；ticket固定显式成员<br/>取消 / 并发 / 审计 / 来源；Maven ComparableVersion]
  REPO_TICKET --> REPO_PREP[原内容prepare核下载长度及摘要<br/>精确描述身份核验后才提交管理状态<br/>仅恢复候选P1；replace仅from/to；不恢复同ZIP P2]
  SCAN_ZIP[真实Diagnose / KernelSnitch发行ZIP<br/>androidPluginDistributionElements] --> INSTALL_DIST[既有PluginManager.installDistribution<br/>复用archive source / stager / store lock]
  INSTALL_DIST --> VERIFY_DIST[统一PluginDescription读取<br/>模块 / 根 / 精确引用 / 内容摘要核验]
  VERIFY_DIST --> DIST_STORE[distributions/archiveSha256<br/>原ZIP + content + origin原子发布<br/>幂等保留首次来源 / 不改业务选择]
  REPO_PREP --> DIST_STORE
  DIST_STORE --> SOURCE_DIAG[实际archive与目录摘要独立核内容<br/>origin Valid / Missing / Corrupt<br/>未知来源不伪造LOCAL_USER或安装时间<br/>自动更新拒未知；显式安装仍核候选与降级]
  DIST_STORE --> DIST_CATALOG[原distributionInventory / managementSnapshot / refreshManagement<br/>统一描述生成声明目录<br/>不启动业务Class；不做选择冻结]
  DIST_STORE --> FEATURE_ENABLE[PluginManager启停 / replace / requestFeatureUninstall<br/>plugin.conf五字段声明身份：authorPackage / groupPackage / id / Long版本 / 合同Merkle根<br/>同一PluginSelectionStore / 原锁与atomicWrite<br/>FeatureManagementState enabled / withdrawn / 当前材料locator<br/>selections/feature-state.json；Missing / Valid / Corrupt<br/>替换先纯内容准备再一次状态提交<br/>卸载PendingReclamation；显式重装恢复精确身份但不启用<br/>不删bytes、不迁移caller绑定、不触碰已交付对象]
  FEATURE_ENABLE --> DIST_CATALOG
  DIST_CATALOG --> STD_DOMAIN[既有PluginActivationStore<br/>plugin-activations/standard/ 精确Feature可见集合<br/>入口caller publication / 原生revision<br/>schema 4精确请求插件-contract-implementation选择<br/>旧发布项冲突要求重选；无发布项配置]
  STD_DOMAIN --> PREP_FACTS[PluginManager.captureStandardPreparation<br/>原事务同读domain / E-W / 已验证安装与目录<br/>请求集合 / 有效交集 / 排除原因<br/>域选择与目录副本 / 原Feature bytes受控副本<br/>只捕获管理事实：无pin、无provider路由、无Ready实例]
  FEATURE_ENABLE --> PREP_FACTS
  HOST_BUILD[PluginManager.buildRuntime] --> DATA_RECOVER[原recoverDataMigrations<br/>Room库按catalog/resources.db发现<br/>恢复持久事实后才做caller准入]
  DATA_RECOVER --> PREP_FACTS
  DATA_RECOVER --> RESOURCE_SOURCE
  PREP_FACTS --> COPY[copyStandardPreparation<br/>原事务内复制已捕获归档与Feature bytes<br/>核digest-size / 只读source；不回读live选择]
  COPY --> MATERIAL[AndroidBundleMaterializer<br/>有序代码根、资源与选定ABI native文件]
  SDK[唯一plugin-sdk入口 / 当前Android后端] --> DEFAULT_COMPILE[KSP默认参数事实 / 原compiler plugin<br/>ClassGeneratorExtension在class输出前转发默认mask]
  DEFAULT_COMPILE --> PROJECTION[OperationClassProjection / D8<br/>原FQN API与版本私有class/object Implementation<br/>具体类默认入口经实例虚桥转发本版本stub<br/>最终DEX清单 / 精确源JAR摘要 / API内容摘要]
  PROJECTION --> SCAN_ZIP
  MATERIAL --> MODULES[原PluginModuleRuntime.openCaptured<br/>完整固定依赖图先核验<br/>纯数据节点保留内容与依赖但不开loader<br/>共享API节点 / 独立实现节点]
  MODULES --> LOADER[原AndroidModuleClassLoaderFactory<br/>固定Class来源 / 缺失不回退<br/>固定资源与native file URL]
  LOADER --> METADATA[原PluginRuntimeSet.prepareCaller<br/>认领生成定义入口 / 产品与合同Class核验<br/>metadata不创建业务对象或Context]
  METADATA --> BINDING[StandardBindingPlan<br/>请求插件统一精确选择 / 按入口与实际Class核验<br/>构造依赖 / 完整MULTIPLE / shape与默认参数合同]
  BINDING --> FACTORY[CallerDefinitionGraph<br/>生成factory递归构造 / 无业务实例缓存<br/>无Host Context作者注入；循环与失败沿调用栈传播]
  FACTORY --> CALLER[调用者持有普通Operation / Contribution<br/>实例方法直接调用；无method-key dispatcher]
  FACTORY --> FUNCBIND[生成bindName / bindNameOrNull<br/>持有receiver的函数值或typed callable]
  FUNCBIND --> CALLER
  FUNCBIND -->|省略参数| DEFAULT_CALL[冻结target内部桥<br/>所选provider原生default stub计算并执行]
  SDK --> CONTRACT_ROOT[原公开合同规范叶 / RFC9162 Merkle<br/>实现、资源、展示与运输元数据不入根]
  CONTRACT_ROOT --> FEATURE_ENABLE
  SDK --> ENV_SRC[SDK-core生成每代码模块唯一PluginEnv<br/>原源码输入 / 所属模块代码根 / 不进合同JAR]
  ENV_SRC --> LOADER
  LOADER --> ENV[PluginEnv固定自身loader<br/>原runtime与精确插件来源 / 无全局查找表]
  ENV --> CONTEXT[原runtime按捕获-域-精确插件共用Context<br/>Operations / Extensions / Manifest / Resource / Artifact<br/>Files与Locale保原release聚合实例]
  ENV --> MODULE_ENV[精确PluginModule视图<br/>identity / Settings / Storage / Logger<br/>原模块稳定路径与日志来源]
  MODULE_ENV --> CONTEXT
  CONTEXT --> FROZEN_ENV[原Container codec捕获环境事实<br/>先恢复精确图与服务路径再恢复业务对象<br/>纯静态Env调用同样保留；普通对象不因管理close失效]
  CALLER --> QUERIES[ScopedOperations / ExtensionArea<br/>resolveOrNull核验冻结缺失Class / 完整集合]
  QUERIES --> FACTORY
  FACTORY --> EXPORTER[Exporter普通MULTIPLE贡献 / 精确ref选择]
  EXPORTER --> EXPORT[原ExportCoordinator冻结Artifact或Resource快照<br/>AndroidPluginDocumentIo / ContentResolver输出<br/>记录实际长度、exporter身份及失败]
  CONTEXT --> TYPED_READ[原ResourceLibrary.read / snapshot<br/>调用者声明字段子集与key / 可选精确source]
  TYPED_READ --> RESOURCE_SOURCE
  TYPED_READ --> READERS[普通ResourceReader贡献<br/>静态K-T筛选 / 选中后沿原factory调用]
  READERS --> FACTORY
  CONTEXT --> CODEC_BINDING[原codecPoint入口 / 静态contract筛选后唯一选择<br/>canonical无普通优先级 / 未知支持不伪造唯一]
  FEATURE_DECL --> CODEC_BINDING
  CODEC_BINDING --> FACTORY
  IMPORT_RESOURCE[PluginDataRuntime.importResource<br/>显式converter引用 / 实际source-target核验<br/>无调用者手填facts / 核验后才打开平台流] --> FACTORY
  IMPORT_RESOURCE --> RESOURCE_SOURCE
  CONTEXT --> RESOURCE_SOURCE[原FileResourceLibrary + Room / BundledSQLiteDriver<br/>条目-current、不可变revision与引用<br/>短写事务 / TRUNCATE-FULL持久删除决定]
  SDK --> PACKAGE_DATA[原data.resource声明 / 同bundle文件 / 精确Feature canonical codec]
  PACKAGE_DATA --> PACKAGE_VIEW[Context精确包视图 / 首次使用才decode与取得retention]
  PACKAGE_VIEW --> RESOURCE_SOURCE
  RESOURCE_SOURCE --> DATA_STATE[原位扩展DataDatabase / Room状态与引用<br/>Resource / Artifact / 导入固定输入<br/>同一schema协议，各authority保持独立物理库]
  CONTEXT --> DATA_STATE
  DATA_STATE --> RESOURCE_CONTENT[原HostObjectStore / Writer流式文件准备与读取<br/>先提交内容身份再创建文件<br/>旧Catalog、文件ledger与deletion intent已删除]
  RESOURCE_SOURCE --> EXPORT_VIEW[CURRENT_CONTENT / ORIGINAL_SOURCE<br/>同事务固定revision与DB retention<br/>snapshot和reader各自持有 / GC释放Host句柄]
  EXPORT_VIEW --> RESOURCE_CONTENT
  EXPORT_VIEW --> EXPORT
  CONTEXT --> PROVIDER[原AttackRuntimeHost.prepareProvider<br/>独立Provider生成 / ResourceLibrary保存 / 精确ref选择]
  PROVIDER --> PLAN[DiagnoseSession.refreshPlan / buildRequest<br/>通过同一ref及revision读回真实文档]
  LOADER --> RETENTION[AndroidMaterialRetention<br/>loader持有token / phantom动作只持路径<br/>普通对象不因禁用、更新或会话结束被关闭]
  RETENTION --> FILES[准备目录中的完整原材料与派生文件<br/>旧对象可晚加载类、资源及native路径]
```

Android 31 AVD 的 DiagnoseCallerRuntimeDeviceTest 已通过一个实际安装与调用场景：同一 bundle 内 A/B caller 的构造依赖分别选择同名具体 Operation 的 1.0.0/2.0.0 实现，两者使用同一 canonical Class。普通对象创建后，管理端禁用/逻辑撤出，并删除原安装归档及bundle；首次晚加载 helper、资源和 suspend 挂起恢复仍返回 one/two。第二个根对象的独立计数验证没有框架业务实例缓存，旧对象的连续计数验证对象自身状态保留。没有强制GC或宣称确定的回收时间。

当前 canonical 投影仅取得本次普通实例形态的证据：Object父类、私有字段、构造注入、编译器辅助静态引用与 suspend helper；共享粒度仍是整份 api.jar 内容摘要。不同API字节但合同shape相同的升级、直接构造、公开static/inline、自类型私有布局互访、精确Kotlin反射等不能据此标为支持。KernelSnitch发行物已用同一producer构建，native提取路径接到原loader的file资源映射；实际native执行未由此测试覆盖。

原 PluginRuntimeSet 已原位改为固定图与直接 factory；旧 open、OperationRuntimeAdmission、OperationRegistry 和 ExtensionRuntime 构造中转已退出默认调用。Context 的文件、语言资源、设置、存储、日志和 Data 服务沿原 Host 接入；管理关闭不使调用者仍持有的普通对象失效。Data 不反向强持有整个 RuntimeSet。2026-12-26 的同一 Diagnose API 31 AVD 用例已验证管理关闭后的配置、晚类加载、资源、设置及 ArtifactStore 写入/读回，并在真实 ResourceLibrary 索引发布失败时核对未返回假成功、未污染查询，清除故障后沿同一对象完成资源读写（1 test / 0 failures）。这不是物理真机或 native 执行证据。

原 PluginRunRuntime 保留物理 workspace、停止与终态清理职责，执行由显式 backend 注入；旧 Operation 专用重建/dispatch 已删除。通用 lambda backend、完整标准 worker 材料迁移尚未完成，缺少 backend 时明确失败，不将普通本地 Operation 的成功算作 Container 成功。


独立贡献聚合当前证据：2026-12-26，原 DiagnoseCallerRuntimeDeviceTest 的独立 contribution 用例使用正常 diagnose-plan-provider 发行物（包含核心与独立贡献两个 bundle），经原 Bootstrap 创建普通 DiagnoseOperation；禁用 Feature 并关闭管理 Runtime 后首次调用 checks()，完整返回 app-uid/runtime 两项且均通过。API 31 AVD 1 test / 0 failures；不计为通用 Container 或 native 证据。用户明确删除 buildSrc 后，SDK 改由根 settings 的 pluginManagement.includeBuild 加载，公开仍只有 android-plugin ID；IDEA 已重新导入 SDK main/test 模块且旧 buildSrc 模块消失，GUI 树分组层级未据模块列表断言。

2026-12-26，独立贡献同一用例进一步经过原 AttackRuntimeHost.prepareProvider、ResourceLibrary 保存、session 选择与读回；核对独立 Provider 产生的名称和 checkIds 后继续禁用/关闭与普通 Operation 聚合（API 31 AVD，1 test / 0 failures）。KSP 同时投影贡献所引用的外部扩展点声明，Host 不再因 ui-api 点缺少 cardinality 声明而失败。公开构建入口已统一为 `org.lsposed.lsprivilege.plugin-sdk`；本次没有执行通用 Container backend 或物理真机。

Exporter 当前接线：公共 `Exporter` 已声明 `lsprivilege.exporter` MULTIPLE 点，DiagnoseTextExporter 使用普通 `@Contribution`，不新增专用注册或分发器。2026-12-26 原独立贡献用例从真实 ArtifactStore ingest，经精确 exporter 引用和原 ExportCoordinator，写入 Android ContentResolver 的既有测试 ContentProvider pipe；接收端核标题、正文、实际长度及 exporter 身份（API 31 AVD，1 test / 0 failures）。这是 Artifact 导出证据，不代证 Resource 原始来源视图、迁移、Container 或物理真机。

Resource 原始来源当前证据：2026-12-26 原 Diagnose 独立贡献用例通过真实 Android 文档入口导入带额外空白的直接内容与显式转换内容；分别导出 current/original，核对原文未被会原地修改数组的 codec/converter 污染。copy/update 后删除原记录仍可导出原件；最后一个记录删除后，已冻结 source 的 lease 仍可晚开 reader。无原件的 Provider 资源要求 ORIGINAL_SOURCE 会失败，非法 source 不增加 revision。最终 API 31 AVD 1 test / 0 failures，SDK API dump检查通过；未另跑完整迁移、新进程恢复或规范化钩子测试矩阵，不代证这些场景。静态 codec contribution 准入仍未接到 StandardBindingPlan，本次使用真实 inline codec 与显式 converter facts。

普通 codec 注入证据：DiagnosePlanCodec 现为 SINGLE 点的普通 Contribution，DiagnoseOperation 构造参数由原 StandardBindingPlan 按实际 Class 与精确选择注入，再交给 ResourceType.codec。标量依赖解析已补入 ExtensionPoint，仍要求唯一合同与唯一结果，集合路径不变。2026-12-26 原 Android API 31 Diagnose 用例 1/0，覆盖注入 codec 后原 Provider/import/current-source export 业务链。本结果不是 codecPoint 静态支持筛选、同点多 codec 按数据 contract 自动选择或 canonical migration 的完成证据。

Resource 持久化当前实现：原 FileResourceLibrary 已切至 Room3 3.0.3 + BundledSQLiteDriver 2.7.1 的条目、不可变修订、内容状态、保留及迁移事实表，旧 resources.json 全量索引与 indexStates 已删除；新目录直接使用 catalog/resources.db，非空旧 JSON 显式拒绝，未增加导入迁移器。当时 Resource 复用原 HostObjectWriter 的外部状态管理路径，Artifact 等消费者尚保留原协议；该阶段边界已由下述五类内容存储收缩实现取代。Room 显式 TRUNCATE，由库对各连接设置 FULL；短写事务完成 revision/保留/删除决定后才进行物理回收，快照与打开 reader 分别保留，清理只重试未完成阶段。2026-12-26 最终 API31 AVD DiagnoseCallerRuntimeDeviceTest 2 tests / 0 failures / 0 errors / 0 skipped（XML 07:15:16），验证实际导入/复制/更新/删除/原始来源晚读取、snapshot.close 后 reader 继续读、写连接 FULL 与数据库发布失败不产生可见记录，以及同 caller bundle 的具体类双版本撤出后普通调用。未执行物理设备、断电恢复或强制 GC 资格。动态正文 schema、SQLite 字段投影、Jackson 构造与普通 ResourceReader contribution 现已接入原 read/snapshot 调用链；上述 07:15:16 记录仅为持久化替换当时的证据，不代表后续能力或整个 Resource 目标已经验收。

2026-12-27 五类内容存储收缩已实现：原 ResourceDatabase 扩为 DataDatabase schema 4，Resource、Artifact、导入固定输入及 Settings/Storage 迁移材料共用状态协议、保持各自 authority 根。旧 PluginDataCatalog、HostObjectStore 文件账本与 deletion intent 已删除，文件准备/读取/回收仍在原类；Settings/Storage 业务 authority 没有移入数据库。原 Room v3 升级保留数据，旧开发格式明确诊断并保留。真实 Diagnose 在物理 Mondrian API36 验证包 Artifact 冻结 reader、取消导入、域/数据代、实际杀进程后的 Resource 升级及已提交 Storage 材料恢复；最后受影响两项 09:11:05 为 2/0。完整命令口径、一次测试夹具修正及证据边界见 [原设计存储收缩](../../tools/engineering/openspec/changes/complete-plugin-host-non-ui/design.md#data-storage-consolidation)，不代表全部 Data/Container 目标完成。

2026-12-27 包内结构化 Resource 已接入原 Host（`db28c353`）：SDK data.resource 复用原文件与 canonical codec，Context 捕获精确包视图；各读写入口拒绝视图外包 ref，user/derived 共享规则保持。package 历史记录不再充当永久文件根，现有 retention 持有活跃视图/快照；正文与摘要持久保存，文件回收后可从精确材料恢复而不重解码。业务迁移排除只读包记录。物理 Mondrian API36/R8 原 Diagnose 新增方法最终 09:40:25 为1/0，覆盖拒绝零发布、自动选源/歧义、双版本、撤出后读取、copy/migration、实际文件回收和禁用decoder重建；不承诺GC即时性或data-only完成。详见[原接线设计与证据](../../tools/engineering/openspec/changes/complete-plugin-host-non-ui/design.md#packaged-typed-resource)。

2026-12-28 上述包资源 codec 路径已被用户批准的框架 JSON 路径原位替换：包数据不构造 codec、不要求源 Kotlin 类；原 Jackson 解析对象正文，原 SQL 投影后逐候选验证请求字段，再执行来源选择。纯数据 Feature 的显式 Resource 加入捕获域视图，普通代码 Feature 的私有包视图保留；不增加解释指纹、配置管理或迁移协议。API36 原 Diagnose 两项受影响用例2/0/0/0，细节见同一设计入口。

2026-12-28 Extractor／Custom 本地消费接线：DiagnoseExtractor 是普通具体类 Operation，独立 bundled DiagnoseCustomCaller 通过原 generated factory 构造注入后直接调用；Host继续使用原StandardBindingPlan／ScopedOperations，不增加proxy或transport。双域所选版本、Host同PID、撤出与runtime close后持有对象及原异常已在API36新单项1/0验证。旧无消费者OperationType有限分类树已删除；不表示Lua/JS引擎或实际提取算法完成。

2026-12-28：Host 插件升级迁移协议已按用户决定删除，包括 SDK 声明、Manager/Bootstrap 命令、协调器、状态表与恢复入口。Room 自身 schema 升级和 Resource／Artifact 原子发布、引用与冻结职责保留；插件兼容处理由作者在自身服务中完成。

Resource 启动恢复现由原 PluginManager.buildRuntime 在 caller 准入前调用；扫描依据当前 Room 数据库，已删除对旧 JSON 索引存在性的依赖。Diagnose 复用实际发布事务失败形成的遗留对象，核对普通运行准备清除 Room 准备行及物理内容，并保留尚有 FrozenExport lease 的已删除资源供晚读取。该场景没有杀死进程，不作为进程死亡或断电恢复的替代证据。

2026-12-27 显式可选 Operation（`9cee2294`）：原 ScopedOperations 对精确冻结合同缺失返回 null，未知或同名异 Class、歧义与构造失败继续报错；不扩展 nullable/default 自动 DI。当前工作树的真实 Diagnose 聚合和双版本调用用例在 API31 AVD 通过（2 tests / 0 failures/errors/skips），其中异 Class 来自第二次真实 Host capture。该可选绑定批未覆盖单函数绑定，本记录不外推物理真机或完整公开类型闭包。

2026-12-27 已绑定函数 Operation（`cc3f2a7b`）：生成 bindName/bindNameOrNull 替换逐调用 resolve；简单签名交付函数值，泛型/重载等交付工具生成的 typed callable。原 API 投影纳入 Operation 接口及公开 DTO/callback 闭包。Diagnose 同 bundle A/B 的 v1/v2 在撤出、删原归档及 runtime.close 后验证绑定状态复用、独立根、suspend、T/T?、重载、DTO callback；随后定点验证 context 和 Int/String vararg。API31 AVD 分别为 2/0 和新增形态 1/0；KernelSnitch object 函数编译通过。默认参数省略、inline/reified、完整外部类型闭包和物理真机未据此关闭。

Settings／Storage 当前接线：普通 Context 与 Container 捕获隔离域＋稳定插件 family 路径，同域同插件的新旧版本读写同一份数据，域间隔离；不再读取 authority 或切换数据代。捕获固定服务归属与路径，不冻结可变文件内容。Resource 的 revision/CAS 与快照规则不变。

历史已取消合同的证据（不再作为当前门禁）：2026-12-27 API31 AVD 的真实 Diagnose settingsAndStorageMigrationsKeepDomainAndCapturedGenerations 通过（1 test / 0 failures/errors/skips，03:26:46）：覆盖双域、未启用且域外目标、捕获后旧写入、幂等、失败不切代、新 Host 读取新代及旧对象保持旧代。原 Resource 进程恢复用例因域路径变化调整等待点定位，定点复验通过（1/0，03:27:34）。这些证据不代表 Settings/Storage 提交窗口进程死亡、断电或物理真机通过；捕获异常准备对象清理由代码审查核对，未故障注入。

2026-12-27 函数默认参数（`c004f170`；类型来源修复 `163bad40`）：原 FunctionOperationRenderer 与唯一 SDK compiler plugin 已接通 typed callable 的 Kotlin 默认 mask 转发。生成 invoke$default → 已绑定 contract 内部桥 → 所选 provider 原生 $default；ClassGeneratorExtension 在 class 输出前完成转换，普通完整实参 invoke 路径保持直调。原 shape 携带并冻结 defaultArguments，原绑定器识别可省略集合冲突；suspend 来自声明事实。API31 AVD 原两条 Diagnose 用例通过（03:55:54，2/0），覆盖默认参数主要形态及撤出后晚调用；兼容负例为真实捕获目录副本的事实故障注入。继承/外部声明/value-class mangling/inline-reified、具体类直接默认调用及物理真机未据此关闭。已公开的 Feature ID 同批加入 Host 精确类型来源。

2026-12-27 具体类默认调用（`2c820ce8`）：原 OperationClassProjection 保留 canonical 静态默认入口，经接收实例虚桥进入所选版本私有原生 stub。调用者仍直接调用注入对象，无新包装 API。默认参数目录统一从实际 functions 生成，删除 publication 重复事实，并补齐 suspend/返回类型/JVM 名兼容信息。Diagnose 同 bundle 双 caller 在撤出和关闭后验证版本默认值、独立实例计数、显式 null、泛型及宽参数 suspend；整 object、继承/self-type 和物理真机仍未据此验证。

本批证据：API31 AVD 2026-12-27T04:16:45，原 Diagnose 双版本用例 1/0，`class-default-diagnose-review-verified.log`；独立代码复审已关闭默认签名兼容缺口。

2026-12-27 整 object Operation（`916dacd8`） 复用原 API/Implementation 投影及版本私有 INSTANCE；factory 不变，无框架单例缓存。Diagnose 原双版本用例验证同版本跨根对象相同、两版本不同，并在撤出及关闭后执行 suspend 默认调用、晚读资源，计数各自从 1 到 2。

整 object 本批证据：API31 AVD 04:20:20，原 Diagnose 双版本用例 1/0，object-operation-diagnose-final.log，独立代码审查无确认阻断；物理真机未验证。

2026-12-27 公开字段泛型闭包（`d6a3556e`）：原 OperationClassProjection 对公开/protected 字段同时读取 descriptor 与 Signature，避免只出现在 List 等字段泛型中的 DTO 类型被留在版本私有空间。Diagnose 绑定函数传递同一 envelope，provider 读取输入项并回写自己的项，caller 读取返回项且核对对象身份未变。

字段泛型本批证据：修复前真实调用出现同名 DTO ClassCastException，修复后 API31 AVD 04:24:43 原双版本用例 1/0（field-dto-fixed.log），独立代码复审无剩余阻断；没有字段映射或序列化替代对象传递。

2026-12-27 返回自身类型（`2392c707`）：原 OperationClassProjection 对返回声明 owner、参数 descriptor 不变的实例方法生成协变返回式 bridge，保留 canonical descriptor，直接返回所选私有实现对象。Diagnose 核对 class/object 的原实例身份、默认及完整宽参数调用和返回对象的版本身份；其他 self-type 形态未据此完成。

非作者代码审查无确认阻断。返回自身类型本批证据：self-return-diagnose.log，API31 AVD 04:28:39 原 Diagnose 双版本用例 1/0；未据此关闭物理真机或其他 self-type 形态。

2026-12-27 旧 Operation 分发公开面退出（`63e03762`）：OperationRegistry/OperationDispatcher 两接口与只消费它们的 FakeRunSessionRegistry 及自测已删除，当前调用仍沿 ScopedOperations→caller factory→普通对象。历史 H5 图保持历史标记；OperationValue/Call、编码入口等仍有旧数据/Container消费者，不据此标为全部退出。testkit 主源码编译与 API dump 生成通过（retired-operation-registry-removal.log，2s）。

2026-12-27 旧生成Operation SPI及专用编码入口退出（`a81648fb`）：GeneratedOperationContract/Contribution/LocalDispatcher/Module、EncodedOperationRequest、OperationRequestEncoder、RootRequestBinder已删，KSP/Host仍沿definition与绑定函数直传。旧ResourceRef wire测试断言移入真实Diagnose，两版绑定均保持非默认contract及原对象身份（API31 AVD04:36:23，1/0）；不据此宣称Container跨进程搬运已实现。

2026-12-27 Diagnose（`10b3f1f1`）已使用唯一SDK的AGP Library/AAR+CMake产物链，原Android materializer/版本loader/retention执行真实同名JNI库晚加载。撤出/删归档/close之后首次native调用，两版各自计数1→2；API31 ARM64 AVD04:43:04原双版本用例1/0，独立contribution聚合04:43:47为1/0。物理真机、JNA、依赖库链及最终卸载未据此验证。

2026-12-27 Diagnose（`65b343b1`）JNI通过DT_NEEDED加载同bundle的libdiagnose_state.so，计数状态位于依赖库；两版最终包各含counter/state，撤出及关闭后两版依赖状态各1→2。ARM64 API31 AVD04:50:16原用例1/0，Host原加载路径未改；跨bundle/JNA/物理真机和最终卸载仍未验证。

2026-12-27 Diagnose（`5e4c8df8`）共享JNA沿原classloader native资源取得冻结绝对路径，NativeLibrary lazy持有并调用state导出函数，Host无新适配。撤出close后两版路径核验与独立递增通过（ARM64 API31 AVD04:56:10，1/0）；不假定JNI/JNA namespace计数同一初值，不外推privateJNA/最终卸载/物理真机。

2026-12-27 native接线（`50db3f8c`）已扩展原Android loader：共用SDK DEX producer输出LLVM读取的native事实，NativeLibraryScope在各owner固定图内求闭包，以同retention内符号链接目录交给DexClassLoader；来源错误在相关native加载时报错。未建立平行模块运行时或ELF解析器。真实独立contribution的跨bundle JNI/DT_NEEDED晚加载与原双版本JNI/JNA冻结用例通过（ARM64 API31 AVD05:35:56，2/0）；不外推物理真机、完整V6或未测试native能力。

2026-12-27 JNA路由（`ff811235`）沿原精确类来源图：明确打包的JNA由对应owner加载，无来源时保留Host共享路径。独立Diagnose contribution经标准Bundle-ClassPath携带私有JNA及jniLibs，撤出close后核定义loader并执行真实native调用；同次原共享JNA双版本用例仍通过（API31 ARM64 AVD05:45:25，2/0）。未据此关闭最终GC/unload或物理真机。

2026-12-27 多代码根转换沿原 AndroidDexBundleTask 汇集逻辑 class 并按原 root 回写具体类 Operation 实现，API 单一投影不变。真实 Diagnose v1 共享 JNA、v2 嵌套私有 JNA 的同 caller 双版本在撤出 close 后继续调用；两产物 API 摘要相同（API31 ARM64 AVD05:55:44，2/0）。不代表嵌套根声明 Operation、完整公开类型闭包或物理真机已验证。

2026-12-27 Self 值类型与物理 owner 已在原 OperationClassProjection 分开：公开参数/返回/virtual 交互走共同 canonical，私有布局访问及构造/static 实现保持版本 owner；旧协变 self return 补桥删除，无新增分发器。真实 Diagnose 双版本撤出后双向传 Self（包含默认值、私有 helper/nested 参数、字段及数组），API31 ARM64 AVD06:12:41为1/0。跨版本私有布局协议与完整 Kotlin 支持仍未证明。

2026-12-27 公开 nested DTO 已沿原 shared API 闭包保留共同身份，OperationClassProjection 不再按外层Operation前缀把它私有改名；canonical保留对应InnerClasses元数据。真实Diagnose PublicValue<T>双版本互传、default参数及declaredClasses通过，private Peer仍留私有实现（API31 ARM64 AVD06:20:23，1/0）。不外推捕获outer的inner类或任意DTO行为。

2026-12-27 无消费者的 OperationDescriptor/OperationSurfaceDescriptor/OperationCall 及 OperationRuntime.kt 退出；当时的 OperationCallResult alias 曾归入 OperationOutcomes.kt，现已随旧协议退出SDK。生产类调用仍走 ScopedOperations/factory；旧 GeneratedOperationRoute 测试迁移及物理边界消费者未由本批关闭。API实际dump与baseline一致、shared Android主源码编译通过，无设备重测。

2026-12-27 反射缓存兼容修复：SDK现有构建逻辑为Android运行工件定点替换kotlin-reflect2.5的强缓存fallback，使用弱Class key与弱value，计算在缓存锁外；不改作者接口或用close强制失效。API31 ARM64 AVD的普通Operation（06:49:44）与真实Resource/Jackson泛型私有DTO（06:52:47）各1/0：撤出close后持有仍可调用，释放后loader入队、材料删除。正式应用与设备测试APK的实际DEX均已核查补丁；API34+、物理真机及完整运行链回收不能据此宣称完成。详细初始失败与泛型可空替换修复见活跃设计。后续已原位补齐标准List/Set→Collection/Iterable、Collection→Iterable的覆盖，保留元素检查；API31 AVD06:59:20真实List→Iterable读取成功、List→Set在构造前拒绝，释放后回收仍通过（1/0），不代表任意自定义集合已覆盖。

2026-12-27 Android标准准备已原位提取：AndroidPluginHostBootstrap先经Manager复制冻结输入，再调用唯一prepareAndroidCaller完成固定图loader/native/content及PluginRuntimeSet.prepareCaller；helper不访问管理状态。Host原加载body删除，unsupported ABI在打开模块前拒绝，复制目录仍按原owner清理。worker物理协议尚未切换，Container接线仍受数据批次前置约束，不因本次提取改变任务准入。
