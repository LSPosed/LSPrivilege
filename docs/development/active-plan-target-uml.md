<!-- 最新目标：五字段声明身份（作者包/插件组包/本地id/Long版本/合同Merkle根）与同捕获/域/插件共享Context与原release聚合资源；每代码模块PluginEnv经自身loader访问。源码接线与验证见gl-luo.11，目标图不代表验收。 -->
<!-- 后端对象统一目标以 felix-connect-plugin-runtime/design.md 后端实例统一为准；尚未实施。下方旧纵切沿革不恢复AttackSession。 -->
# 活跃计划最终目标全局 UML（目标时间视点权威图）

<a id="global-active-plan-target-view"></a>

### PluginEnv 与既有实例

```mermaid
flowchart LR
  SDK[SDK-core生成本代码模块PluginEnv] --> Loader[原Android / JVM精确模块loader]
  Contract[SDK合同规范叶 / RFC9162 Merkle根] --> Identity[conf五字段声明身份<br/>同五字段仅替换或不安装 / target只适配材料]
  Identity --> Runtime
  Loader --> Runtime[原捕获runtime / 固定插件身份]
  Runtime --> Context[同捕获-域-精确插件共享Context<br/>合同选择 / manifest / ResourceLibrary / Artifact<br/>原release聚合files与localization]
  Runtime --> Module[精确模块视图<br/>identity / Settings / Storage / Logger]
  Context --> Info[原factory懒构造PluginInfo<br/>无参求值 / class或object / 同实例]
  Capture[原Container闭包精确来源] --> Facts[冻结图与环境路径事实]
  Facts --> Restore[worker先绑定loader和服务再恢复业务对象]
  Restore --> Runtime
```

### Container Callback 实例绑定目标

[Callback 唯一设计](../../tools/engineering/openspec/changes/felix-connect-plugin-runtime/design.md#container-transfer)按用户批准取代协程标记路由；实现及验证见 gl-luo.10。

```mermaid
flowchart LR
  Entry[改写后的 Callback / 接收实例] --> Loader[实例定义加载器 / 精确运行环境]
  Loader -->|App 原实例| Body[原方法体]
  Loader -->|worker 已绑定| Channel[现有运行通道 / 初始接收者映射]
  Channel --> Original[发起侧原实例]
  Loader -->|worker 未就绪或已结束| Failure[明确失败 / 不执行本地方法体]
  Owner[原运行 owner 终结] --> Release[解除通道及图引用 / 保留 worker 结束判定]
```

### Android Host页面统一目标（已批准，分批实施）

[唯一页面设计](../../tools/engineering/openspec/changes/ui-followups/host-pages.md)承接步骤12；本图表示合并目标，各项实现与验证状态仍见 Beads。按最新裁定，联网仅实施接口与控制器，真实 HTTP、上传下载与 GitHub 检查留后续 TODO，更新暂时返回无更新。

后端展示合同已收缩为[普通 name／description 属性](../../tools/engineering/openspec/changes/felix-connect-plugin-runtime/design.md#extension-info)：不生成 info 包装，候选仅读静态字段，已构造项读取自身本地化文本。

```mermaid
flowchart LR
  Package[唯一 plugin.conf / SDK生成] --> Manifest[统一 manifest 投影]
  Package --> StaticInfo[未构造候选静态 name / description]
  StaticInfo --> Selector
  Manifest --> Cards[插件卡片 / 正常详情]
  Cards -->|Action 精确定义| Select[现有AppContainer选择命令]
  Selector[执行页常驻选择器] --> Select
  Select --> Owner[AppContainer 当前准备handle]
  Owner --> Run[实际执行页 / 原PluginRunPanel]
  Owner --> InstanceInfo[已构造后端及配置本地化 name / description]
  InstanceInfo --> Selector
  InstanceInfo --> Home
  Owner --> Status[同一AttackDefinition实例状态]
  Status --> Home[首页大状态卡 / SoC]
  Cards -->|打开 精确UI入口| Prepare[原capture/factory 本次入口]
  Prepare --> Page[导航owner / 任意PluginUi Compose]
  Repo[仓库页 / 发行详情] --> Existing[原Manager catalog / ticket / installer]
  Existing --> Cards
  Sources[文件 / 内置 / 已下载材料] --> Draft[原暂存与严格描述读取]
  Draft --> Impact[原Host前后视图检查<br/>依赖 / 合同变更 / 实际入口影响]
  Existing --> Impact
  Impact --> Assistant[共享component安装助理<br/>详情 / 替换或并存 / 确认影响]
  Assistant --> Recheck[原Manager事实重核]
  Recheck -->|变化则重新检查| Impact
  Recheck -->|一致才提交| Existing
  Upload[报告上传接口 / 独立状态] --> Pending[未配置或未实现]
  Update[本体与插件更新入口] --> NoUpdate[暂时无更新 / 不请求网络]
  Http[后续 TODO：共用 HTTP / 上传下载 / GitHub] -.后续接原链.-> Existing
  Page -.不修改Attack caller.-> Select
```

### 可访问插件对象与 Host 选择（SDK 引用及 Host 非 UI 入口阶段已实施）

[Operation 访问与 Host 准备选择](../../tools/engineering/openspec/changes/felix-connect-plugin-runtime/design.md#operation-access-and-host-choice) 是此差异的唯一合同；SDK 首批已接通同源合同 API、确定编译视图、原精确材料引用和构建无关核心，Gradle 仍为唯一专用适配；按入口引用事实已写入同一 plugin.conf，原准备链已接通具名结果及原域记录选择命令。下面的插件对象、第三方兼容实现覆盖及选择 UI 仍待实施；未指定方法的原对象获取不宣称已准备其任意后续调用。仅未知动态形态的准备输入边界仍待关闭，不将普通 typed resolve 一概视为不可预知。

```mermaid
flowchart LR
  Source[原 Operation 声明] --> API[SDK 生成合同 class / 来源]
  Source --> Dev[仅编译期类型与实现材料视图]
  Dev --> Compile
  Runtime[原提供方精确 DTO / 依赖材料] --> Host
  API --> Compile[调用者与第三方兼容实现编译引用]
  API --> Package[包内同源 class API / Android D8 派生根]
  Compile --> Refs[按入口引用事实 / 精确类型材料来源]
  Refs --> Host[原 Host 可见性与精确准备]
  Manifest[唯一 plugin.conf / 原声明目录] --> Host
  Host --> Objects[PluginContext 可访问插件对象列表]
  Objects --> Info[统一只读 manifest / Operation 描述]
  Manifest --> View[Context manifest 静态缺省]
  Presentation[可选 PluginInfo / 插件自有 i18n] --> View
  View --> Info
  View --> User
  Host --> Provenance[describe / describeAll 原引用与实际实现来源]
  All[resolveAll 完整类型化集合] --> Host
  Objects --> Scoped[指定插件的类型化 Operation 获取]
  Direct[原直接 resolve] --> Host
  Scoped --> Host
  Host --> Choice[受影响入口需要选择]
  Management[插件管理页 依赖与实现] --> Choice
  RunEntry[运行页就地需选择提示] --> Choice
  Choice --> Overview[每合同一行 / 当前插件或待选择]
  Overview --> User[共享 component 双主题单项选择]
  User -->|完成回填或返回取消| Overview
  Overview -->|统一保存| Recheck[原选择记录 / revision 重验]
  Recheck --> Host
  Host --> Return[返回来源 / 用户另行开始运行]
  Host --> Ready[已准备实例 / callable]
```

选择 UI 具体页面与取消/失效流程见 [独立子设计](../../tools/engineering/openspec/changes/ui-followups/operation-choice-ui.md)，本轮待批准实施。插件不取得依赖图或修改 Host 绑定；不增加独立隔离域 Tab，未受影响入口继续使用。下面历史图中的单实现绑定由此准备选择细化，不改变原实例/冻结所有权。

### 内建执行环境与产物类型扩展提案视点（待实施批准）

[container-owned-execution-extensions](../../tools/engineering/openspec/changes/container-owned-execution-extensions/design.md)（Beads `gl-f3x`）按用户讨论修订：环境保持内建，Payload/Finish 类型插件在运行前生成完整产物，交后端执行。本图不代表已实现或获准实施。此视点使用现行 `Container.execute(lambda)`，不沿用本页历史 rootRef/Q 表达；Operation 底层继续由原任务负责。

```mermaid
flowchart LR
  Choice[Attack 用户选择 / 工具独立选择] --> Container[Container 内建环境管理]
  Env[内建 App / Shizuku adapter] --> Container
  Container --> Backend[后端实际执行]
  Registry[现有插件声明与精确绑定] --> Types[Payload / Finish 类型 EP]
  Targets[后端支持的合同与目标规格] --> Match[公共匹配与准备]
  Config[独立配置与冻结资源] --> Match
  Types --> Match
  Match --> Source[同一份执行内容 + 编译期目标适配]
  LLVM[LLVM 工具链插件] --> Compile[运行前编译 / 完整生成]
  Source --> Compile
  Compile --> Prepared[公共组合 / 完整产物包]
  Prepared --> Backend
  Backend --> Facts[统一业务结果 / 类型完成事实]
```

Container 管理环境，后端消费产物。共享内容按后端声明选择用户态 syscall 或内核态执行约定，不在运行中编译；脚本只是一种产物合同。Payload/Finish 保留配置与类型生成，公共层统一组合规则。退役及验收只在上述设计维护，当前事实图不变。

> 时间视点：当前有效活跃计划按依赖顺序完成后的合并目标；当前事实见[当前状态全局 UML](full-process-uml.md#global-current-view)。
>
> 状态边界（`f953ab22` 历史构建基线）：bundled Diagnose core 与独立 plan Provider package/APK 装配、generic per-domain activation store、exact-ref Attack panel、旧业务 catalog/run UI 清理、AppUid `PreparedPluginRun`/`IRunHost.prepareExecution`/composite KRPC execution and logging 均已实现。Android `CODE` 由 package Gradle 插件转为含 `classes.dex` 的 code-root JAR并保留 KSP Operation metadata。当前 API/Host 路径不带代际 package 名；旧 v1 RunHost/plugin/catalog/loader/Java API 已删除，正式源码无 v1/v2 package directories 或 `.java` source。验证：App targeted 27/27、recovery 20/20、shared JVM 110/110、AndroidHost 63/63、API 14/UI 1/package 15、architecture 15 项且 violations=0；`compileDebugAndroidTestKotlin`、`assembleDebug` 与四项 OpenSpec strict validation 通过。该基线无 AVD/device；完整管理 UI、真实 43499/Extractor、optional native Diagnose probe、writer/post-processing、contract 工件对外发布与 advanced KRPC/custom scripting 均为后继项目。
>
> 当前 AVD 证据（2026-12-15）：Diagnose core + independent Provider → committed `ResourceRef` → AppUid flowhost 纵切 1/1 通过。Shizuku、Desktop、real backend、external import、cold-restart existing-resource selection 仍 `NOT_RUN`。本状态注释不改变下方目标拓扑。
>
> **通用 Host 实现更新（2026-12-15）**：普通外部插件的 JVM Attack
> fixture、跨安装/多实现 UI profile、Provider 按需打开与可取消收尾、跨 domain
> exact Provider 选择和完整 runtime/store reopen/no-fallback 测试已实现。目标图中
> 的 multi-profile 与 exact activation 已有 JVM 证据；fake launcher 不覆盖
> physical RunHost，Android 设备证据仍仅限上一条 Diagnose AVD 纵切。Shizuku、
> Desktop、真实后端、导入 UI 和冷启动 resource selection 仍 `NOT_RUN`。

## 1. 包、安装、Registry 与 isolation domain

```mermaid
flowchart LR
  SRC[plugin sources<br/>Kotlin / native C and C++] --> BUILD[Gradle package plugin + KSP]
  BUILD --> CORE[diagnose core glplugin.zip]
  BUILD --> PROVIDER[independent plan-provider glplugin.zip]
  BUILD --> KSNITCH[kernel-snitch tool glplugin.zip<br/>typed Operation + ARM64 native]
  CORE --> BINDEX[generated APK bundled archive index<br/>paths only]
  PROVIDER --> BINDEX
  KSNITCH --> BINDEX
  BINDEX --> INSTALL[unified installer]
  IMPORT[external imported package] --> INSTALL
  INSTALL --> DIR[versioned install directories<br/>authority]
  DIR --> REG[rebuildable persistent Registry cache]
  REG --> GLOBAL[global exact installation enable]
  GLOBAL --> DOMAIN[generic per-domain activation record<br/>domain enabled + selected exact Attack]
  DOMAIN --> RUNSTATE[sole product run state<br/>NoAttackSelected / Loading / Ready / Unavailable]
  RUNSTATE --> RUN[Host Run executes only the Ready exact Attack]
  DOMAIN --> OPB[caller + contract binding to one Operation implementation]
  DOMAIN --> EP1[caller + SINGLE EP to one contribution]
  DOMAIN --> EPN[MULTIPLE EP to effective contribution list]
```

每个插件manifest仍是内容/身份唯一权威；generated asset index只列archive路径，不重复coordinate/version/target/hash/contribution。产品build显式决定bundled输入，runtime不认识Diagnose文件名或ID。插件多版本可并存，global enable只在PluginSelectionStore，domain enable与Attack/Operation/Extension exact refs只在generic activation record；builtin与外置插件进入同一installer/runtime。

## 2. SDK surfaces 与 Attack 所有权

```mermaid
flowchart TB
  CT[Operation declarations] --> PROXY[caller-bound Operation object or function]
  BIND[generated factory and exact binding] --> PROXY
  PROXY --> DISPATCH[ordinary Kotlin call]
  DISPATCH --> IMPL[bound plugin implementation]

  EP[ExtensionPoint = ordinary interface] --> CONTRIB[uniform Contribution implementation]
  CONTRIB --> ATTACK[AttackDefinition]
  ATTACK --> STATE[实例自身配置与状态]
  ATTACK --> PREPUI[AttackDefinition.ConfigurationContent()]
  ATTACK --> RUNUI[AttackDefinition.Content()<br/>same backend instance]
  HOST[Host frame] --> SELECT[Attack selector]
  HOST --> BUTTON[one Host run button]
  HOST --> OVERLAY[现有component Dialog<br/>运行中不可收起／终态可关闭]
  SELECT --> ATTACK
  PREPUI --> HOST
  RUNUI --> OVERLAY
  BUTTON -->|Host reads executeParam once then calls execute T| ATTACK
  ATTACK -->|core orchestrates| CORE[Attack core]
  CORE -->|Container.execute lambda<br/>explicit run bootstrap| CONTAINER[Host-bound Container<br/>App UID or Shizuku]
  CONTAINER --> WORKEROPS[worker restores frozen callable and captures]
  WORKEROPS -->|ordinary local call| DISPATCH
```

Host运行按钮沿原owner校验当前精确后端并防重入，在UI状态线程读取同一实例executeParam一次，再调用execute(T)；无固定Container参数，也不自动传输整个后端。ConfigurationContent留在执行页编辑配置，Content()在现有Dialog中读取后端自己持有的可观察业务状态；弹窗行为以[执行弹窗合同](../../tools/engineering/openspec/changes/felix-connect-plugin-runtime/design.md#attack-dialog)为准（已接通，验证范围见 gl-luo.12）；Host单独展示通用运行状态及错误；两者使用同一个准备实例。名称与描述在Host Composition内读取Composable getter，未构造候选只读静态信息。旧session、onResult、providerPoints与AttackUiScope整体退出；返回R和错误沿原Host链显示。普通Operation仍是绑定后的本地调用；业务显式使用Container时继续沿既有冻结lambda与传输链，不因本次接口变化新增执行管理层。

## 3. Bundled Diagnose 产品纵向调用链（历史纵切，session／AttackUiScope／codec／固定Container参数已被上方最新目标取代）

```mermaid
sequenceDiagram
  actor User
  participant Host as Host run page
  participant Core as Diagnose AttackSession
  participant Selector as ResourceSelector<DiagnosePlan>
  participant Provider as independent plan-provider plugin
  participant Library as ResourceLibrary
  participant Container as App UID Container (first loop)
  participant Worker as Diagnose worker
  participant Operation as Diagnose root Operation

  Host->>Host: restore generic domain record with exact Attack/root/UI/Provider refs
  Host->>Host: verify global AND domain enable and all exact bindings
  Host->>Core: create AttackSession and show selected UI
  User->>Selector: choose Live Provider plan
  Selector->>Provider: embed provider-specific options
  Provider-->>Selector: publish DiagnosePlanDocument T
  Selector->>Library: generated/default codec + commit T
  Library-->>Selector: committed ResourceRef<T>
  Selector->>Core: accept ref after commit
  User->>Host: click unified Run
  Host->>Core: getQ()
  alt invalid preparation
    Core-->>Host: AttackInputException
    Host-->>User: remain on preparation page
  else complete Q
    Core-->>Host: first-loop Q with ResourceRef
    Host->>Host: bind App UID Container
    Host->>Core: execute(bound Container)
    Core->>Container: execute lambda capturing operation and Q
    Container->>Worker: materialize frozen closure and bootstrap run
    alt business result delivered
      Worker->>Worker: restore captured callable and bound objects
      Worker->>Operation: ordinary local method call(Q)
      Operation-->>Worker: DiagnoseReport
      Worker-->>Container: one final outcome
      Container-->>Core: original lambda result R (business outcome here)
      Host->>Core: onResult(actual R)
      Host-->>User: AttackUiScope renders final R
    else worker panic/death or transport interruption
      Container-->>Core: throw RunInfrastructureFailure
      Core-->>Host: propagate exception from execute
      Host->>Host: catch at execute boundary + release occupancy
      Host-->>User: AttackUiScope renders infrastructure failure
      Note over Core,Host: No business result is synthesized
    end
  end
```

Host通用化目标保留真正 bundled Diagnose core，并把Live Provider移入独立安装插件。App只提供archive输入集合；generic bootstrap、activation store、composition owner、run panel/controller不含Diagnose identity。Host按persisted `ExactExtensionRef` 打开Attack/UI/Provider；同一Provider两个版本在无SINGLE binding时activation失败，不按loading order选择，两个domain可分别持有不同exact version。Existing/import、Artifact、hooks、Payload/Finish、Fluent/settings/files/logs、Shizuku及完整管理UI仍为后续增量。RunInfrastructureFailure作为异常经AttackSession.execute传播，Host在该调用边界释放occupancy并由AttackUiScope单独显示；onResult只接收真实OperationOutcome。

## 4. Container、日志与UI环境

```mermaid
flowchart LR
  UI[Compose Multiplatform plugin UI] --> ENV[Host standard Compose environment<br/>owners/theme/window/locale/resources]
  ENV --> FLUENT[recommended Fluent integration<br/>not mandatory]

  HOST[Host global execution domain] --> CONT[Container]
  CONT --> APP[App UID RunHost]
  CONT --> SHI[Shizuku RunHost]
  CONT --> STATE[Shared Settings/Storage directory<br/>captured domain/family paths; MultiProcessDataStore<br/>temporary owned by original material retention]
  CONT -. future .-> DESK[Desktop TODO]

  JVM[plugin JVM logger] --> L4J[Log4j2]
  NATIVE[native callback or fd] --> L4J
  L4J --> RPC[worker RPC appender]
  RPC --> APPLOG[App Log4j2 context]
  APPLOG --> VIEW[filtered runtime UI/log terminal]
  APPLOG --> SINK[product sinks]
```

Host运行按钮是唯一普通攻击入口，但core插件拥有攻击编排并经Container显式bootstrap一次物理run；该run内root和provider/tool Operation只本地调用。跨进程Operation能力由声明者自行包装forwarding implementation。KRPC是可独立选择的控制工具，不是Operation的另一种调用模式。取消先请求插件合作式清理；cleanup或日志收尾失败只记录，不重写已经产生的攻击结果。插件为主动安装的可信代码；Host不额外禁止其JNA/JNI/System.load或内部优化。

## 5. 完整 Host 非 UI 先行的活跃计划增量

```mermaid
flowchart LR
  START[implemented Diagnose first vertical] --> GENERAL[implemented Host generalization]
  GENERAL --> MGMT[management, activation,<br/>Registry repair]
  MGMT --> DIST[external import, repository,<br/>download, update, signing]
  DIST --> CTX[localization, settings,<br/>files, storage, logging]
  CTX --> VALUES[Resource, Artifact,<br/>Exporter]
  VALUES --> KINDS[data-only, Extractor, Custom, toolchain,<br/>local-only Operation cleanup]
  KINDS --> SDK[Container root bootstrap + worker-local closure,<br/>SDK publishing, explicit KRPC tools, D8, log writer]
  SDK --> HOSTDEVICE[Host non-UI Android proof:<br/>APP_UID, Shizuku, PFD/workspace,<br/>stop/death/log drain]
  HOSTDEVICE --> AUDIT[Host non-UI completion audit]
  AUDIT --> UI[Host UI integration unlocked]
  AUDIT -. later .-> FUTURE[43499/43284/98260 attack device gates,<br/>Desktop actuals, online service SLA]

  DIAG[Diagnose product tester] -. applicable capabilities .-> MGMT
  DIAG -. applicable capabilities .-> CTX
  DIAG -. applicable capabilities .-> VALUES
  FIXTURE[external fixture / Android adapter] -. distribution and tooling proof .-> DIST
  FIXTURE -. distribution and tooling proof .-> SDK
```

已实现的 Host 通用化将 Diagnose 专用接线改为 generic Host，并删除旧业务 catalog/run selector、RunPage fallback 与 diagnostic-v1 产品 loader/API/assets/gates及其专属测试；第二个真实 package 已用于跨插件 contribution。现有通用 RunHost physical carrier、Container bootstrap/result、显式KRPC控制与日志路径继续复用，但普通Operation的通用encoder/transportAdapter、Host `operationRoute`与`NESTED_OPERATION`自动physical run不属于目标。较新用户裁定要求先完成完整插件系统 Host 侧非 UI，再继续 Host UI，因此这些具名基础能力不再等待每项先出现Diagnose caller；Diagnose仍逐步消费适用能力作为产品测试者，distribution、SDK发布与tooling等无适用Diagnose用法的能力必须由真实external fixture或Android adapter验证。APP_UID/Shizuku等本批Host非UI Android物理门先进入completion audit，audit逐项关闭后才解锁UI；真实攻击效果、Desktop actual和线上服务SLA仍是后继证据。本图不把设计批准或JVM/APK证据冒充Android device运行。

## 6. P-TOOL-NATIVE-001 KernelSnitch 阻塞查找与 stride 候选目标

```mermaid
sequenceDiagram
  participant Caller as worker-local root/caller
  participant Worker as App UID plugin worker
  participant Adapter as KernelSnitch contribution + JNA
  participant Native as exact-size native primitive
  participant Context as fresh candidate context

  Caller->>Worker: local proxy call in the same worker
  Worker->>Adapter: generated synchronous dispatch
  alt exact-size find
    Adapter->>Native: ks_find_mm_struct_exact(size)
    Native->>Context: fresh context in current RunHost
    Context->>Context: create/find/scan + wake/join/destroy
    Context-->>Native: bounded address result
    Native-->>Adapter: exact-size report after terminal cleanup
  else stepped slab-size probe
    loop sysfs / explicit / stepped distinct sizes
      Adapter->>Native: ks_find_mm_struct_exact(candidate)
      Native->>Context: fresh context in current RunHost
      Context->>Context: create/find/scan + wake/join/destroy
      Context-->>Native: bounded address evidence
      Native-->>Adapter: exact-size report after terminal cleanup
    end
  end
  Adapter-->>Adapter: probe selects first successful size
  Adapter-->>Worker: one terminal business result
  Worker-->>Caller: blocking call returns; no handle or profile write
```

KernelSnitch archive仍由generic bundled index、installer、activation、Operation与native-search合同承载，Host不认识其ID。公开合同有两个互相独立、无状态、同步、阻塞的方法：`findMmStruct`必须显式接收确定size，`probeMmStructSlabSize`按sysfs、显式或seed/BTF起点与`stepBytes`尝试不同size；probe不把结果写成find默认值。native只导出共享的exact-size primitive，历史阶段与session handle均为context内部细节。正常终态每轮waiter/scan thread与mapping终结后才返回或进入下一size；终结无法证明时返回`Unknown/HELD`并保留资源到one-shot RunHost退出，绝不进入下一size。成功报告带当前RunHost owner PID/start-time；同进程root caller可在该physical run内使用地址。所谓standalone只能由显式Container root bootstrap或KernelSnitch声明者自带forwarder发起，不能依赖Host透明Operation route；其地址仅作证据。目标在取得并验证地址后终止：不进入payload preparation、PI route、W1/W2/W3、内核写入或handoff，也不把seed、sysfs值或单次成功直接写成supported profile。本次按用户知情强制越权直接实施，host/NDK/package 状态见当前图；真机行为、后补独立设计审查与合并批准仍须由后续门禁记录证明。


## 统一插件模型目标（KMP/native补正已批准实施）

2026-12-28目标按[统一模型](../../tools/engineering/openspec/changes/felix-connect-plugin-runtime/design.md#unified-plugin-model)及9A–9C更新。每独立发布单元一个plugin.conf，原签名catalog直接关联下载包；默认Feature／Repository／code-space及副本校验原位退出。9A–9C已完成；此图包含当前获准的KMP/native补正目标，实现状态以当前图及原任务证据为准。

固定图、Android加载器及直接生成factory的已批准行为保持；本轮只将描述层收敛为每发布单元统一plugin.conf与直接签名catalog。唯一org.lsposed.lsprivilege.plugin-sdk实现在plugin-devel；9A–9C已有实现证据，KMP作者入口及native产物补正已完成Android必要验证，2026-12-29用户批准提前接通bundled JVM产物、本机native与必要Host加载；完整Desktop UI/Container actual仍属后续目标。原普通调用、精确类型与材料寿命不因格式改变；历史资格不能算新输入链通过。

~~~mermaid
flowchart TD
  POINT[ExtensionPoint接口与具名点] --> AUTHOR[独立Contribution实现]
  OP[Operation直接标记具体实现] --> DECL
  AUTHOR --> DECL[同源业务声明 / 构造与类型事实]
  DECL --> SDK[唯一SDK构建入口 / Android D8或JVM class投影]
  KMP[标准KMP配置 / Android minSdk与JVM字节码目标] --> SDK
  NATIVE[作者构建任务 / CMake或Cargo或预编译库] --> AAR[标准Android jniLibs / native产物Provider]
  AAR --> SDK
  SDK --> DIST[统一plugin.conf / 精确模块及API归属 / 实际工件]
  DIST --> FEED[原签名catalog / 精确发布与ZIP摘要]
  FEED --> STORE
  DIST --> CATALOG[只读声明目录 / 不执行业务factory]
  CATALOG --> SELECT[caller-domain精确选择 / shape-SINGLE-完整集合]
  DIST --> STORE[Host信任 / 原子store / 精确材料]
  SELECT --> GRAPH[同次capture生成核验依赖与类型闭包图]
  STORE --> GRAPH
  GRAPH --> ANDROID[Android平台/API准入与实际ELF架构 / 固定图loader]
  GRAPH --> TYPE[现有实际Class来源与API投影 / 保留具体类多版本]
  ANDROID --> META[精确节点加载definitionProvider / 完整目录核验]
  TYPE --> META
  META --> DI[caller侧exactKey生成factory / provider自身Context]
  DI --> AGG[调用者持有贡献实例 / 点owner聚合]
  DI --> OPBIND[class-object-function先绑定 / 可选只处理缺失]
  OPBIND --> CALL[持有实例或typed callable / 使用时不重选]
  AGG --> CALL
  TYPE --> APIIO[公开签名类型依赖 / 共同Class身份与版本边界]
  APIIO --> OPBIND
  ANDROID --> TOKEN[材料token / transfer互斥 / 引用队列与实际资源owner]
  CALL --> TOKEN
  CALL --> LAMBDA[后续通用Container.execute lambda / 原R映射]
  LAMBDA --> ORIGINS[按实际loader与服务origin捕获独立准备图 / run内稳定graphId]
  ORIGINS --> WORKER[原worker逐图prepare / 原Class与Context数据代 / 实际物理终结]
  WORKER --> RETURN_ORIGINS[按graphId返回Host原Class / 原storage通道定位authority]
  WORKER --> TOKEN
  AGG --> DATA[Resource-Artifact事务 / 数据与native owner]
  CALL --> REQUEST[调用者申请typed数据contract子集]
  REQUEST --> COVERAGE[输出与key覆盖 / 精确source与歧义]
  COVERAGE --> SOURCE[Host托管或插件自有存储的访问入口]
  SOURCE --> ROOM[Host正文与视图 / Room和BundledSQLiteDriver]
  DI --> LIVE[ResourceReader贡献 / 实际K-T类型与原factory]
  SOURCE --> LIVE
  ROOM --> CONTENT[原位收缩的流式文件层 / 准备-打开-删除]
  ROOM -. 已批准范围扩展 .-> STORES[五类内容消费者共用schema与状态协议 / authority物理边界不合并]
  STORES -.-> CONTENT
  ROOM --> RETAIN[短事务固定revision与保留 / 发布和回收状态]
  RETAIN --> CONTENT
  LIVE --> PROJECT
  ROOM --> PROJECT[选中字段与Jackson构造 / 需冻结时固定实际revision或值快照]
  DATA --> SOURCE
  DATAFACTS -. 已批准细化 .-> PACKAGE_VIEW[包内JSON Resource / 框架直接解析 / 精确捕获视图]
  DATAFACTS -. 步骤9用户批准 .-> DATA_ONLY_VIEW[纯数据Feature域公开 / 原JSON投影<br/>精确包记录 / 旧快照保留]
  DATA_ONLY_VIEW -. 复用 .-> PACKAGE_VIEW
  PACKAGE_VIEW -.-> ROOM
  DATAFACTS[唯一SDK包级data声明 / 最终bundle目录] --> MIGRATION[Manager精确目标命令 / 原Freeze-Prepare-Commit]
  DATAFACTS --> CODEC_BINDING[普通codec支持声明 / caller-domain-contract精确选择]
  CODEC_BINDING --> DI
  MIGRATION --> DI
  MIGRATION --> ROOM
  MIGRATION --> DOMAINSTATE[真实隔离域 / Feature与bundle作用域]
  DOMAINSTATE --> GENERATION[Settings与Storage authority / 新代原子发布]
  GENERATION --> NEWCONTEXT[新Context捕获当前数据代]
  OLDCONTEXT[已有Context与普通句柄] --> OLDGENERATION[继续读写旧代 / 不合并入新代]
  PROJECT --> RESULT[调用者取得申请类型的结果]
~~~

固定图负责精确路由，生成factory执行既定构造，有限索引负责精确查找与调用区间循环诊断，普通对象由调用者引用持有；元数据、Class/闭包不得进入应用级永久强缓存。Framework/Connect、DS中转及SCR/CM不进入目标必需链，平台/API、内容身份、完整贡献和冻结责任由新owner承接。图来源与共享签名/DTO闭包不能省略；旧first-match loader不能替代。canonical具体API/实现投影未证实，不能以接口demo或拆caller bundle绕过同bundle两caller选v1/v2；三种加载方案共同承担该未知。管理更新/禁用/逻辑撤出与准备结束只影响新准备，持有对象仍可晚加载class/resource/native；GC、loader可回收与物理材料终结分别判定。

Container新合同不要求Operation root、OperationCalls、Request/Report或Serializable；Attack/session随之去掉仅为传输存在的root/Q。上文旧root Operation图只代表被本节重审的历史目标；新候选在此范围优先，不能合并成双重必需合同。Kryo为首选资格候选，不代表Android release已通过。

本目标的实施依赖见[H6后继路线图](../../tools/engineering/openspec/changes/felix-connect-plugin-runtime/design.md#roadmap)：SDK/Android产物→Android固定图加载（真实接线验证具体类未知）与组件/扩展调用→管理分发→冻结→Context服务→数据/Provider→通用Container→其他插件能力→双域worker→native/非UI审计→Android UI/产品完成→Desktop actual。Desktop只表达最终平台能力，Desktop实际实现不作为Android前置；主机JVM单元测试仍可使用。执行适配节点是候选职责，不锁IR/字节码/反射工具。
