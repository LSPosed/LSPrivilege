# P-BACKEND-X-002/决策06：可信插件架构与 SDK 收缩

> 本轮重审入口：用户已允许调用者API变化、忽略迁移成本，要求最大采用成熟标准；[标准化重设计草案](../felix-connect-plugin-runtime/design.md)定点重审本文的Operation/贡献生成、分发协议、构造限制、binding实现及framework粒度。相关旧机制不能作为新方案需求；真实业务不变量仍按需求来源判断。草案尚待裁定，生产实施暂停，本文既有实现/验收沿革不被改写。 最新用户纠正进一步以通用Container.execute(lambda)取代Operation-only root；生成入口/捕获/原R映射、不强制Serializable及Attack/session去root/Q的候选合同见该草案§4。本文相反的旧root/固定参数合同仅保留沿革，不得反向约束本轮设计。

<a id="p-backend-x-002-decision-06"></a>

## 0. Authority、模式与状态

本设计是插件系统的上层唯一当前架构 authority；`plugin-sdk-exact-design` 细化公开合同，`host-integration-exact-design` 细化 Host 消费与 Android carrier，不得另立平行 SDK。模式为 **CDA EVOLUTION**：复用安装、类加载、App/Shizuku RunHost、Compose、Log4j2 与 Gradle producer 资产，替换未发布且已被用户裁定推翻的旧 v2 表面。

2026-12-13 用户通过逐项互动问答确认本次收缩：typed Operation proxy、普通 Extension Point/Contribution、`AttackDefinition`/`AttackSession`、Host 绑定后注入的 `Container`、`ResourceLibrary`/`ArtifactStore`/`PluginStorage`/`PluginFiles`、Provider 只产出 `T`、Compose Multiplatform UI、Fluent 推荐集成、Log4j2 统一日志、HOCON `plugin.conf` 与独立多版本安装。随后用户明确批准创建真正 bundled [Diagnose](../builtin-diagnose-plugin/design.md)作为第一条产品/SDK纵切，再继续实现。它取代 public `OperationClient`/`OperationExecutor`/`OperationCatalog`、public Service、`ProviderSlot`、`PluginStateComponent`/`PersistentStateStore`、SDK-wide interaction lane、`RunCleanupFact`、aggregate `semanticContentRoot` 及 Diagnose 专用路线。2026-12-21 用户进一步纠正两项被后继设计覆盖的决定：Resource 按稳定 contract identity 分类，声明支持该 contract 的实现负责解析，格式不同时可以增加显式 contract converter；Operation 只允许本地调用，跨进程能力由 Operation 声明者在实现背后显式提供转发层，Container 负责在目标容器内实例化冻结的 Operation 闭包并本地调用，KRPC 控制流是独立工具。两项原话都不授权 Host/KSP 猜测 converter 链或为普通 Operation 自动生成透明 RPC。

实现状态更新（`f953ab22`）：旧 v1 RunHost/plugin/catalog/loader/Java API 已从生产树删除；正式源码无 v1/v2 package directories 或 `.java` source，SDK API 与 Host path 不带代际 package 名。bundled Diagnose core 与独立 plan Provider、通用 bootstrap/activation/exact Attack panel、AppUid `PreparedPluginRun` 与 composite KRPC execution/logging 已实现。Android Provider 真实运行、AVD、Shizuku、Desktop、真实攻击 backend 仍 `NOT_RUN` 或后续工作。当前实现与证据见[Host exact design](../host-integration-exact-design/design.md#0-authority-与状态)及[当前 UML](../../../../../docs/development/full-process-uml.md#global-current-view)。

较新用户裁定要求“先完成完整插件系统 Host 侧非 UI 工作，做完后才能继续 UI”。该裁定由 [complete-plugin-host-non-ui](../complete-plugin-host-non-ui/design.md#complete-plugin-host-non-ui) 细化，并**取代本设计 §9 对这些已具名 Host 非 UI 能力的逐 consumer 实施排序**：完整 management/activation/repair、external import、repository/download/update/signing、plugin localization/settings/files/storage/logging、Resource/Artifact/Exporter、Custom Host port、Extractor/data-only/toolchain承载、SDK/contract发布、D8/package tooling及log writer已迁入新change。Diagnose继续是每项适用能力的产品测试者和回归consumer，但不再是开始实现通用Host foundation的授权门；无适用Diagnose用法的distribution/tooling仍需真实external fixture/Android adapter验证。未被取代的typed Operation、Extension、Attack/Container、exact binding、可信插件自由、无全局Service locator、无sandbox及业务outcome不被cleanup改写继续由本文拥有。

<a id="current-requirements-ledger"></a>

### 0.1 当前需求账本与跨批取代

本表恢复 `gl-0sr` 获认可时的稳定入口，但不恢复其已被 2026-12-13 互动设计明确取代的公开表面。`USER-STATED` 只表示用户直接决定；`SUPERSEDED` 必须写出当前承接者；`DERIVED-DESIGN` 是后继设计选择，不能冒充旧批准。

| 状态 | 原决定或纠正 | 当前唯一处置 |
|---|---|---|
| USER-STATED | 插件是用户主动安装的可信代码；builtin 与外部包走同一 installer/runtime | 保留；Host 保护自身 store/transport，不新增插件 sandbox 或 JNA/JNI/反射全局禁令。 |
| USER-STATED | `.glplugin.zip` 是可编辑普通 ZIP；manifest 文件引用是每插件 payload 权威；多版本可并存 | 保留；HOCON `plugin.conf`、versioned install directory 与 rebuildable Registry 承接。 |
| SUPERSEDED | Tool/Middleware/Consumer 曾作为三类顶层插件业务角色 | 2026-12-13 收缩为统一 Plugin/Module、普通 Operation、Extension Point/Contribution、Attack 与 Provider；这些名称只可描述业务用途，不再生成 public kind、专用 registry 或生命周期。 |
| SUPERSEDED | configuration type owner 曾通过 public repository/persistence contribution 接管 CRUD、序列化和导入导出 | `ResourceLibrary` 现在是 Host transaction/index/path owner；contract-aware codec/converter、matcher、hooks、editor仍是普通 contribution。不得恢复 public repository、Service locator 或 Provider-owned persistence。 |
| USER-STATED | 文件 bytes 是内容权威，内存 `T`/Document 是解析快照；原生外部导入保留调用方提交的原始 bytes | 保留并由 contract 模型细化：成功导入的Resource revision必须原子引用不可变的source-contract原始对象；如需转换，target-contract bytes是带source provenance的derived内容对象。同contract时直接使用原始对象，不复制第二份。历史决定没有要求失败导入也发布一个source ResourceRef；转换/validation失败不得改变Attack preparation。 |
| USER-STATED | package data、用户导入、Provider/Extractor 结果进入同一查询面；package bytes只读，编辑时 copy-on-edit | 保留；统一 query/ref/revision 语义不要求相同物理目录。 |
| SUPERSEDED | Host 曾提供通用 `AUTO`/`PINNED` configuration mode、verified/preferred 状态机 | 2026-12-13 互动设计把自动选择交给 Attack/core 直接调用 Library query；exact ref 是否固定由该 Attack 的 preparation/state 表达。Host 不新增自动 selector extension，也不恢复全局 AUTO/PINNED API。 |
| SUPERSEDED + RETAINED INVARIANT | 旧 `RunAttempt STARTED`/`ABRUPT_END_UNKNOWN` 曾与配置 preferred/rejected 状态联动 | 不恢复该旧 public resource-validity API或旧 Session restart 合同；但无 terminal、panic、transport failure、取消和未知外部效果不得自动删除、降级、判坏或替换 ResourceRef。只有执行前确定的 contract/decode/validation/target 证据可拒绝当前输入。 |
| USER-STATED | Provider 不负责保存，只发布 `T`；Host 在持久化成功后才更新 Attack preparation | 保留；Provider、ResourceLibrary 和 AttackSession 的 owner 顺序不得倒置。 |
| USER-STATED | 日志使用成熟库；Transport只承载运行控制/终态，不成为配置或Resource大对象通道 | Log4j2 与现有 KRPC/Container 承接；日志或 cleanup 失败不改写业务 outcome。 |
| USER-STATED | Operation 只能本地调用；需要不同进程调用时由 Operation 声明者在实现背后套显式转发层 | `Operations.resolve<T>()` 只解析当前进程/当前容器实例。Host/KSP 不按签名生成透明远程 proxy，不把普通 Operation 自动变成新的 physical run。 |
| USER-STATED | Container 自动在目标容器内实例化 Operation 供本地调用；KRPC 控制流是另一套独立工具 | `Container.execute(rootRef, Q)` 是 physical run bootstrap：冻结并装载插件闭包后在 worker 内实例化和本地 dispatch root；它不是普通 Operation 的跨进程调用形式。KRPC 可被具名转发/控制实现显式使用，但不隐式附着到 Operation contract。 |
| USER-STATED | Resource 按 contract 分类；声明支持 contract 的实现可以解析；不同格式可用 contract converter | 保留。`ResourceType` 只是 typed/business view。Host 不按 media type、plugin version 或加载顺序猜 bytes 格式。 |
| DERIVED-DESIGN | 当前 Host 批次只存在 Legacy→current 这一具名一步转换 consumer | 本批可以实现显式选择的单个 source→target converter，但不得把“永远禁止显式多步计划”写成架构禁令；Host 也不得自行搜索或猜测转换图。出现真实多步 caller 时再细化其有序计划、失败与中间对象 owner。 |
| DERIVED-DESIGN | Resource migration 的validator解析与converter关系 | 不是 2026-12-21 用户纠正的一部分。当前差异设计不在migration descriptor公开target codec ref、不隐式复用import converter；target contract artifact/module必须静态拥有唯一canonical codec，Freeze从显式目标版本的exact dependency closure解析并冻结该canonical ref。caller/domain自定义codec仍可解析同contract，但不决定group-wide authority migration。该选择仍须独立审查与本轮用户批准，未批准前不得实施或宣称为历史约束。 |

## 1. 能力与不变量

### 1.1 用户闭环

1. **攻击**：用户选择一个 Attack，准备参数与资源，点击 Host 统一运行按钮；Host 按全局执行域绑定 App 或 Shizuku `Container`，Container 启动物理 run、在其中实例化冻结的 Operation 闭包并本地调用 root，最终 `OperationOutcome<R>` 回到插件 UI。
2. **资源准备**：Provider 用按需 Compose UI 收集输入并输出普通 `T` 或 `ArtifactRef`；`ResourceSelector` 自动保存 `T` 到 `ResourceLibrary`，再把 `ResourceRef<T>` 写入 Attack preparation。
3. **复用与 Custom**：普通调用者按 contract 取得 typed proxy；Custom 可显式选择某个已安装版本的 `PluginProxy`，调用该插件公开的 Operation，包括低层 native/JNA Operation。

### 1.2 硬不变量

- Host 管安装、启用/binding、物理存储、标准 UI 容器和物理执行域；插件管业务语义、Q、R、Provider 输出、native binding 与攻击控制流。
- `PluginContext` 不含 `Container`。只有 Host 接受一次运行后，才把已绑定执行域的 Container 交给对应 `AttackSession`。
- Host 不解释、拆分、重写完整 Q；Operation 产生的业务 outcome 不被 Host cleanup 改写。
- Operation proxy/dispatcher 永远是当前进程内调用面；Container bootstrap 是独立的物理启动边界。跨进程转发若存在，必须是声明者显式贡献的本地 Operation 实现，不得由 Host/KSP 从普通签名自动推断。
- Resource bytes 的格式与语义由其稳定 contract identity 决定；`ResourceType` 只组织 typed 查询和业务用途。caller/domain binding 只能选择声明支持该 contract 的实现，不能改变已存 Resource 的 contract。
- Provider 不知道持久化位置、数据库、CRUD 或当前选择；成功 `publish(T)` 后由 `ResourceSelector` 完成持久化再更新 preparation。
- 插件是用户主动安装的可信代码；不因假设恶意插件而新增 sandbox、反射/JNA/JNI 禁令或 capability grant。跨进程不能传对象引用是物理限制，不扩大为同进程合同禁令。
- 当前只承诺 Android App UID 与 Shizuku shell Container；Desktop Container 是远期，不阻断 Android。
- 纯 Kotlin Host、共享插件模型与共享 UI/领域逻辑以 `jvmSharedMain` 为跨 Android/JVM 的实现 owner；Android carrier 与不可共享能力才进入 `androidMain` 或 Android App 壳。Desktop 是 KMP 架构目标，但其产品入口、Container 与专属 actual 可以延期并保持 `NOT_RUN`；延期不允许 Android import 回流共享 Host，也不允许用空壳 actual 或虚假 capability 冒充 Desktop 支持。某项 `expect` 一旦进入两个已编译 target 的共享合同，两端仍须提供可编译的真实 `actual`；尚未实现的 Desktop 产品能力不提前建假合同。

## 2. 最简拓扑与 owner

```mermaid
flowchart TB
  PKG[.glplugin.zip group] --> INSTALL[Host installer]
  INSTALL --> DIR[versioned install directories\nsource of truth]
  DIR --> REG[rebuildable Registry cache]
  REG --> DOMAIN[enabled isolation domain\ncaller-specific bindings]
  DOMAIN --> EXT[flat ExtensionArea]
  DOMAIN --> OPS[typed Operation resolver]

  EXT --> ATTACK[AttackDefinition contribution]
  ATTACK --> SESSION[AttackSession\npreparation + control flow]
  SESSION --> SELECTOR[ResourceSelector]
  SELECTOR --> PROVIDER[Provider contribution]
  PROVIDER --> RESOURCE[ResourceLibrary / ArtifactStore]

  HOST[Host run button + execution setting] --> CONTAINER[bound App/Shizuku Container]
  CONTAINER --> RUNHOST[existing RunHost physical carrier]
  SESSION --> CONTAINER
  RUNHOST --> OPS
  OPS --> NATIVE[plugin JVM/JNA/JNI/native]
```

只有真实 owner 边界产生公开概念；不为命名整齐创建 Service container、Provider registry、nested ExtensionArea、万能 Consumer 或第二个结果系统。

## 3. SDK 五个公开面

### 3.1 声明与调用

- `@Operation`：标注单函数或整个类；顶层函数、普通实例成员、Kotlin object/companion、JVM `@JvmStatic` 均可。
- `@ExtensionPoint(cardinality)`：普通接口就是 EP；SINGLE/MULTIPLE 只决定解析基数。
- `@Contribution`：普通实现或显式工厂。实例成员不得因注解而隐式 `new`；自动构造只使用声明允许的 SDK 参数，已有实例由工厂显式绑定。
- `Operations.resolve<T>()`：返回当前进程/当前容器的生成 typed proxy。普通函数保持普通，`suspend` 保持 `suspend`；proxy 只走本地 binding/dispatcher，不包装 `Call`，不暴露 `OperationClient`/`Executor`/`Catalog`，也不因参数“可传输”而自动跨进程。
- `Extensions.single<T>()` / `all<T>()`：按 caller + isolation domain 的有效 binding 解析普通对象。

### 3.2 PluginContext

`PluginContext` 只提供 `operations`、`extensions`、`resourceLibrary`、`artifacts`、`storage`、`files`、scoped `DataStore<Preferences>` 和 Log4j2 `Logger`。DataStore 是推荐的最省事 settings 入口，不禁止插件用 `PluginStorage` 自建 JSON、Room、DataStore 或其他数据库。

### 3.3 Attack 产品面

`AttackDefinition<Q,R>` 是 Host 全局 MULTIPLE EP 的普通 contribution，关联 root `OperationRef<Q,R>` 与 `AttackSession` factory。`AttackSession` 持有 core preparation，生成完整 Q，经 Host 传入的 Container 执行，并消费最终 outcome。Payload 与 Finish 是 Q 的组成，由 Operation 执行；Host outer retry 与 Operation 内部重试/确认是两个独立层次。

### 3.4 UI

UI 只存在于具名 EP/入口：`AttackUiProfile` 提供准备页与运行时浮层；`ResourceProvider<T>` 提供按需来源 UI；`ResourceSelector<T>` 嵌入已有、导入和 Provider 路线。Host 提供标准 Compose Multiplatform、Lifecycle/ViewModel/SavedState、theme、locale 与资源环境，不创造平行 UI DSL。

### 3.5 Generated SPI 与打包

KSP/Gradle 生成 contract descriptor、typed proxy、dispatcher、instance/factory binding、module registration、resource type/codec descriptor 与 `contracts.jar`。插件开发者不手写 Generated SPI，也不复制依赖插件源码；合同可由本地 JAR、任意 Maven 仓库或插件包提供，不要求 Maven Central。

## 4. Operation 合同与多版本 binding

权威是编译生成的 contract class/interface 与同源 descriptor，不再维护第二份 HOCON contract 定义。兼容性只看 contract shape，不看开发者可能任意书写的 plugin `versionCode`：同 shape 可合并；同名不同 shape 冲突；class contract 增加方法也改变 shape。新增兼容能力优先新增单函数 Operation；破坏性语义变化使用新 contract 类型/ID。

同一插件多个版本可以同时安装和加载。Host 分开保存全局启用与 isolation-domain 启用，两者同时为真才参与该 domain。caller/domain/contract 最终只能有一个 binding；冲突在激活时由 Host 报告并要求绑定选择，不让插件作者自行搜索版本。Custom 可绕过普通 binding，按 `PluginInstallationRef` 获取精确 `PluginProxy`。

## 5. AttackDefinition、Container 与失败语义

Host 选择 Attack 后创建一个 core-owned `AttackSession`，并选择一个完整 `AttackUiProfile`。UI 可以切换，但 core preparation 不随 UI 重建。用户点击 Host 运行按钮后：

1. Host 调 `getQ()`；可修正输入用 `AttackInputException` 返回准备页。
2. Host 按全局设置绑定 App UID 或 Shizuku Container。
3. Host 仅调用一次 `AttackSession.execute(container)`；session以root ref和完整Q显式启动Container。该调用是run bootstrap，不是`Operations.resolve`的远程变体。
4. Container冻结该run的插件/binding/resource闭包并交给现有RunHost physical carrier；worker在自身进程内实例化闭包中的Operation contribution，以本地dispatcher调用root。root再解析的其它Operation也必须位于同一worker并本地调用。worker返回`OperationOutcome<R>`；若Container不能交付业务终态，它抛公开`RunInfrastructureFailure : Exception`，AttackSession.execute透传，Host在execute调用边界捕获、释放occupancy并交给当前AttackUiScope显示。
5. `AttackSession.onResult(outcome)`只接收实际交付的OperationOutcome并更新所选runtime UI；基础设施异常不调用onResult。Host runtime close失败只记日志，不改写outcome。

协程取消映射为 cooperative stop request；Operation 自己响应、清理并退出。首版不定义 `OperationControl`、不默认强杀进程。KRPC/stop/logging属于显式的Container控制与观测工具，不是Operation transport。若App侧确需把某个Operation能力转给另一个进程，contract声明者必须贡献一个本地forwarding implementation并明确选择其wire、失败与生命周期；普通Operation contract和Host resolver保持不变。

## 6. Resource、Artifact 与文件

`ResourceLibrary` 是 Host 托管的 typed resource CRUD/query port；实现可用成熟数据库/文件系统，但插件只见 `ResourceRef<T>`、`ResourceType<T>`、稳定 `ResourceContractId` 与普通 codec/converter contribution。每个持久 Resource revision 和 package resource 都记录 exact contract identity；不兼容格式/语义使用新的 contract ID，不借 plugin 版本或当前 binding 推断。默认 codec 可以由 SDK/KSP 生成，其他实现显式声明自己支持的 contract 集合；声明支持即必须能按该 contract 解析、验证并在写入时产生该 contract 的 bytes。Host 不理解字段语义。

`ResourceType<T>` 只定义 typed 查询/业务视图及其接受的 contract，不是 bytes 格式权威。Host 按 `(caller, domain, contractId)` 从声明支持该 contract 的 codec 中解析 exact implementation；多个实现仍按普通 exact binding 处理，但 binding 变化不改写已有 revision 的 contract。格式转换由普通 `ResourceContractConverter` contribution 显式声明一个 source contract 和一个 target contract；Host 只执行当前命令显式给出的转换步骤，不按媒体类型、加载顺序、插件版本或可达图猜测转换。当前导入命令只需要一个 source→target 步骤；这不禁止未来具名 caller 提供显式有序转换计划。旧 profile → 当前 profile 的 Legacy Profile Converter 属于这种转换，不是 Host 特例。

`ResourceSelector<T>` 的正常路线是：`ProviderDefinition<T>` ordinary contribution → on-demand Provider `publish(T)` → 以明确目标 contract 经支持该 contract 的 codec 持久化成功 → 返回带 contract identity 的 `ResourceRef<T>` → 更新 Attack preparation。失败、取消或迟到结果不得改变当前选择。包内 data-only、用户导入与现场提取进入同一查询视图；包内受保护资源编辑时复制到用户库。用户资源按 plugin group 保存并跨插件更新保留。codec/converter/matcher/editor/CRUD hooks仍是普通 contribution；Host保持transaction/index/path owner，禁止借hooks恢复Provider repository或public service。

KO、boot.img 等大型/原始文件走 `ArtifactStore` 与 `ArtifactRef`，不强迫转换为 ByteArray/Document。`PluginStorage` 提供 scoped FileSystem/install/data/cache 路径；`PluginFiles` 按 manifest path/usage 读取包内文件。Editor 可编辑普通文件或调用 ResourceLibrary 更新 indexed resource；Host 不造 VFS。Exporter 暂不进入首批。

## 7. Compose、i18n、logging 与 native

- `ui-api` 正式依赖 Compose Multiplatform UI/Foundation/Resources；Host 只对自己确实提供的共享库保持 parent identity，不用整个 `androidx.*` 前缀禁止插件私有依赖。
- Host App 自己的文案与资源使用 Compose Multiplatform Resources，不进入 plugin i18n authority。对 plugin UI，Fluent/fluent-kt 是 Host/UI SDK 支持的推荐方案，KSP 可生成接近 `R` 的 Messages accessor；插件也可使用自己的 Compose resources 或其他库。Host 只提供当前 locale/resource 环境，不要求 Host 与 plugin 共用 registry、formatter 或 bundle。纯 worker Operation 默认返回 typed R/exception 并写日志，不需要本地化。
- 插件直接取得原生 Log4j2 `Logger`。UI/App logger 进入 App Log4j2；worker logger 经 RPC appender重投到 App；native callback/fd 经 SDK bridge进入插件自己的 native logger。flush barrier 属日志/Container 基础设施，不进入业务 outcome。writer/post-processing 后续设计。
- SDK/Host 可以共享 JNA runtime 与 `jnidispatch`，Host 为当前目标配置 manifest native search directories；插件照普通 JNA/JNI 代码加载，也可自带/relocate JNA、使用 `System.load` 或传同进程 native reference。Host 不加载或调用插件 binding。

## 8. 包、manifest、安装与 Registry

分发格式是可编辑普通 ZIP，扩展名 `.glplugin.zip`。group 是一次分发/组合边界，包含彼此隔离的 `plugins/<plugin>/plugin.conf` 与 payload；每个 plugin 是独立安装、升级、启停、多版本并存单位，用户可选择安装 group 中哪些部分。

`plugin.conf` 使用 HOCON，schema 跟随 LSPrivilege API；Gradle DSL 负责生成可推导字段，作者可手写必要部分。目录约定只是默认值，manifest 文件引用才是该 plugin payload 的权威。`files[]` 统一声明 path、开放的 usage、可选 platform/architecture 条件和可选 SHA-256；SHA 为空/缺省时不检查，unknown usage 不因 Host 不认识而被禁止。JAR/DEX/multidex均可；AAR 在构建时展开；native 以搜索目录/usage 进入标准加载路径并保留包内全部 ABI。

安装后只解压到统一版本化 plugin 目录，不像系统包散落文件。安装目录是事实 authority，Registry 是可持久化、可按需重建的缓存。Builtin 与外置插件只在来源不同：APK 首次启动把 builtin group 交给同一 installer，之后使用同一 Registry、启用、binding、更新和卸载路线。

## 9. 首纵切沿革与当前完整 Host 非 UI 增量

以下是首纵切阶段的原排序，保留作沿革；其中已被上方较新裁定迁入 `complete-plugin-host-non-ui` 的Host非UI能力不再作为现行实施门。当前要求是先完成该change的完整非UI闭包再恢复UI。Diagnose仍逐项真实消费适用的Context/Resource/worker能力并提供产品证据；fixture不能替代产品证据，但repository、SDK publication、D8等没有Diagnose自然调用者的能力以其真实external consumer和platform adapter作为验收者，不为凑consumer把它们塞进Diagnose。

1. 已实现首个可运行增量，直接创建 `bundled-plugins/diagnose`，并同批只冻结/实现 AttackDefinition/Session、一个typed Document/ResourceLibrary、一个Provider UI、一个由App UID Container bootstrap并在worker内本地dispatch的root、Host Run/overlay/final R与统一installer所需shape。
2. Host 通用化已把 APK bundled 输入收敛为 generated archive index，把 Attack/domain/Operation/Extension 选择收敛到一份 generic per-domain activation record，并让 Host 按 exact contribution ref 枚举/打开 Attack；`NoAttackSelected/Loading/Ready/Unavailable` 是唯一产品运行状态。`AndroidDiagnoseV2Bootstrap`、`DiagnoseAttackBindingStore`、Diagnose-named panel/controller，以及旧业务 catalog/run selector 与 RunViewModel fallback 均已退出生产路径。
3. 已将 Diagnose plan Provider 移到独立安装插件；core拥有typed Document/EP合同，Provider通过required manifest dependency与caller/domain binding贡献实现。真实产品链证明跨ClassLoader contribution，两个provider版本的fixture证明不同domain可选不同exact contribution且不按加载顺序回退。
4. 原排序要求Diagnose先消费每项能力；该排序现已被“完整Host非UI先完成”取代。当前先实现local Operation其它形态、SINGLE/MULTIPLE、existing/import/Artifact、resource hooks、Payload/Finish、plugin localization/settings/files/storage/logging、Shizuku及多版本binding的非UI owner；Diagnose逐项消费适用能力，distribution/tooling由真实external fixture或Android adapter验收，UI另待completion audit后接线。
5. 已删除旧产品层 `BackendCatalogProjection`、`BackendSelectionAdapter`、`BackendSessionStore`、`BackendPresentationRegistry`、`DiagnoseBackendUi`、`BuiltinPluginSeeder`、`AndroidPluginCatalogStore` 和旧 builtin index authority，以及 diagnostic-v1 loader/API/assets/gates与仅服务这些路径的测试。保留直接由 Host Container 调用的通用 RunHost/IRunHost physical carrier、Binder/PFD/workspace、RPC transport 与日志基础设施；按真实 Host caller 移除 diagnostic-v1 假设并按需改名。旧 public Service/ProviderSlot/interaction/state/identity/cleanup及 v1 Flow/BackendSpec 同样退出，不建兼容层，也不为将来能力留假接口。
6. 安全Diagnose纵切成立后，真实43499 core + Extractor仍按自身攻击/native/设备判据迁移，不能反向成为SDK首闭环前置。

不设置兼容期：旧 v1 API 未发布，diagnostic-v1 bundled source 与 loader 已删除。`f953ab22` 生产树不含旧产品 catalog/run UI 或代际 API package；generic physical RunHost 仅保留当前 AppUid Container 直接调用的部分。

## 10. Fitness functions 与验证

- Host通用化产品门：generated bundled index包含真实core/provider archives；通用bootstrap/store/panel/controller零Diagnose identity；exact Attack/root/UI/Provider/default domain record可重启恢复；Provider只能从独立installation/classloader贡献并经ResourceLibrary→App UID Container→唯一final R，fixture不替代这条产品链。
- Host通用化边界门：0/1/2 Attack seed、index/install failure、record corruption/missing ref、同provider双版本冲突/跨domain选择/卸载后不回退以及fresh Android compile均有focused fixture；forbidden scan证明旧业务 catalog/run、RunPage fallback 与 diagnostic-v1 产品注册/加载/API/assets/gates已移除；`NoAttackSelected`、`Loading`、`Unavailable`状态下legacy action调用数为零，`Ready`只执行已选exact Attack。另验证 generic physical RunHost/RPC/logging仍由Host Container直接调用。
- forbidden scan随首个触及增量开始，并在每次public surface扩展时继续保证无OperationClient/Executor/Catalog、Service、ProviderSlot、PluginStateComponent、RunCleanupFact及Container-in-PluginContext。
- 当前contract/binding增量：普通/suspend、函数/class、多参、static/object/companion/实例工厂、SINGLE/MULTIPLE与多版本binding按`complete-plugin-host-non-ui`完成；Diagnose覆盖适用产品调用，external fixture补足SDK发布和无自然Diagnose caller的shape。
- 当前Resource/context非UI增量：existing/import、codec/matcher/editor/CRUD hooks、Artifact、plugin localization/settings/files/storage/logs在Host非UI completion audit前逐项关闭；Host UI呈现继续暂停。
- 当前Android非UI增量：Shizuku、cooperative stop、panic/no-outcome、日志RPC/barrier与物理workspace纳入完整Host门；历史App UID首闭环证据不被改写，但不能代替这些新增物理门。
- 43499 真机门保持后继独立：只有真实 core、Payload/Finish、stop/cleanup、panic风险窗口和产品结果通过原真机判据，才能声明攻击支持；Diagnose/设计/host/AVD测试均不能替代。

## 11. 明确远期

本段原列的Custom Host port、Exporter、在线仓库/签名、发布后Resource迁移、D8 tooling、日志writer/post-processing和通用Extractor承载已由较新用户裁定迁入 `complete-plugin-host-non-ui`，不再是远期；具体Lua/JS/WebUI引擎、真实Extractor算法、真实43499与optional native/JNA Diagnose probe仍是后继插件/攻击内容。Desktop Container和产品actual仍可延期并保持`NOT_RUN`。完整Host插件管理/绑定UI与视觉接线仍在非UI闭包验收后恢复。

## 12. 未关闭验证项

- 既有exact Kotlin包名、函数名和Gradle DSL语法继续由SDK exact design拥有；`complete-plugin-host-non-ui`仅拥有其正文明确列出的新增/修改公开面与Generated SPI差异，批准前不得实施。
- Android Container 对现有 RunHost 的精确 mapping、真实调用与设备行为仍需实现和验证。
- Compose/Fluent/JNA/Log4j2 shared runtime 的实际 dependency/classloader 组合需用插件 fixture 验证；失败时调整提供集合，不恢复全局 package ban。
