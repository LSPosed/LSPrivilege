# 完整插件系统 Host 非 UI 设计

> 2026-12-28当前描述层权威：[统一模型](../felix-connect-plugin-runtime/design.md#unified-plugin-model)、删除映射§7及路线图9A–9C。用户已同意方向和设计更新，明确本轮不改生产代码。以旧统一模型职责为基线而不恢复旧限制；本文件先前Feature／Repository／code-space实施记录保留历史证据，不构成目标或新链PASS。

> 本轮重审入口：用户已允许调用者API变化、忽略迁移成本，要求最大采用成熟标准；[标准化重设计草案](../felix-connect-plugin-runtime/design.md)定点重审本文的Operation/贡献生成、分发协议、构造限制、binding实现及framework粒度。相关旧机制不能作为新方案需求；真实业务不变量仍按需求来源判断。草案尚待裁定，生产实施暂停，本文既有实现/验收沿革不被改写。 最新用户纠正进一步以通用Container.execute(lambda)取代Operation-only root；生成入口/捕获/原R映射、不强制Serializable及Attack/session去root/Q的候选合同见该草案§4。本文相反的旧root/固定参数合同仅保留沿革，不得反向约束本轮设计。

<a id="complete-plugin-host-non-ui"></a>

## Context and scope

### Authority、模式与本批结果

本 change 细化 [P-BACKEND-X-002](../plugin-architecture/design.md#p-backend-x-002-decision-06)，采用 **CDA EVOLUTION**。上层 `plugin-architecture` 继续拥有插件系统总体能力和禁止恢复的旧表面，`plugin-sdk-exact-design` 继续拥有 typed Operation、Attack、Extension、Container 与公开值类型，`host-integration-exact-design` 继续拥有已落地的 installer、Registry、PluginSet、activation、ResourceLibrary 首纵切和 Android RunHost。本文只拥有此前 deferred、现在被用户明确拉入的“完整 Android Host 非 UI”闭包及其顺序；不复制或改写已冻结合同。

用户已明确要求：Host 非 UI 业务和基础设施完成并验收前，不继续 Host 页面、视觉、导航或 Compose 接线。因此本 change 的完成结果不是“为 UI 准备几个 DTO”，而是无需 UI 也能由测试/命令调用的完整业务面：扫描和管理安装、导入和更新、建立 exact activation、打开 context 服务、管理 Resource/Artifact、承载不同插件种类、运行 worker decision/logging，并产出可审计结果。后继 UI 只能映射这些业务事实和提交命令，不能重新实现 Registry、版本选择、下载、签名、binding 或 repair。

既有实现基线保留：

- HOCON `plugin.conf`、普通 ZIP package、统一 installer 与版本化安装目录；
- 安装目录为事实 authority，Registry 是可重建缓存；
- `PluginManager`、`PluginStoreTransactionLock`、selection/global-enable、generic per-domain activation；
- 固定 `PluginSet`、exact contribution、typed Operation、caller/domain binding 和 active-directory retention；
- App UID Container/KRPC、RunHost 单一终结 owner、ResourceRef 首纵切和 bundled Diagnose + 独立 Provider 纵切；
- 可信 in-process 插件可使用普通 Kotlin/JVM/JNA/JNI/native 能力。本文新增的路径、摘要、签名、预算与生命周期检查只保护 Host-owned store、分发来源和物理 transport，不构成插件 sandbox。

### 真实消费者

本设计按以下真实调用者检查，不以测试 fixture 代替产品 owner：

1. Android composition root 在无 Runtime、Runtime 失败或 activation 损坏时仍读取完整管理快照，并调用 `PluginManager` 命令。
2. 本地 document/content URI 导入和 repository updater 将固定后的 archive 交给同一 installer。
3. bundled Diagnose 及后续真实插件从 `PluginContext` 获取 locale、package files、persistent data/cache、DataStore、Resource/Artifact 与 contextual logger。
4. Operation-only Provider 安装后保持被动，直到另一 exact caller 在 domain activation 中解析并调用它。
5. data-only/profile package 不含代码，仍能成为 Resource/Artifact 输入。
6. Custom 在捕获域内使用普通 Operation 的精确绑定和本地对象调用；不恢复已退役的 PluginProxy／OperationValue 分发。
7. 本次 selected exact Operation contribution 声明 decision capability 时，该 physical run 的 worker 可请求 Host 决策；Attack/AttackSession 只负责调用、不声明此能力。同一 Attack 调用未声明的 contribution 时，对应 physical run 不创建该 lane。
8. 外部独立 Gradle fixture 只通过发布坐标消费 API、KSP、package plugin 和共享 contract artifact，并生成 Host 可装载 package。

### 已定约束、暂定假设与明确延期

已定约束：

- Host App 文案和资源使用 Compose Multiplatform Resources；插件可选择 Fluent、自己的 Compose Resources 或其他方案，Host 不建立统一 formatter/catalog。
- 共享纯 Kotlin/JVM Host core 位于 `jvmSharedMain`；Android 专属能力留在 adapter。不得把 Android API 回流共享 core。
- Desktop 是架构目标，但产品入口、Container、进程和专属 actual 可延期。本文只保证共享 core 与 target/package 语义可复用；Desktop 实际执行继续 `NOT_RUN`，不以空实现冒充。
- UI 与业务逻辑分流。与页面结构强相关的 navigation、Compose owner、overlay、picker 呈现和 shortcut 呈现留给 UI；稳定 action descriptor 和 shortcut 持久引用属于本批业务事实。
- Diagnose 与 SDK/Host 并行演进，是新能力的产品测试者；fixture 负责失败/竞态覆盖，但不能单独证明产品纵切。

暂定实现假设仅限可在实施中等价替换且不改变合同的细节：runtime-state 文件可继续使用当前 JSON codec；repository transport 可使用标准 JVM/Android HTTP 实现或现有依赖库；Resource/Artifact metadata 可用原子文件+journal 或等价持久实现。若替换会改变 owner、原子性、来源信任、失败终态或公开 API，则属于设计差异，不能以实现便利自行更换。

明确不在本 change：Host UI 页面/视觉/navigation、Compose 插件页面宿主与运行 overlay、系统文件 picker 的视觉流程、在线仓库服务端、具体 43499/43284/98260 算法、真实 Extractor 算法/profile 内容、Lua/JS 引擎选型与 WebUI、Desktop 产品 actual、v1 compatibility、sandbox、全局 signer allowlist、以 product ID 分支的 Host 路径。

## Decisions

<a id="host-management-boundary"></a>

### 1. `PluginManager` 是唯一管理应用边界

`PluginManager` 保持一个业务 façade，不新增平行 `CatalogManager`、`ActivationManager` 或 UI repository。其公开给 composition root 的非 UI 命令分为：

- `refreshManagement()`：在 transaction lock 内刷新派生 Registry，读取 selection/global-enable、activation、provenance、repository/update 和 pending deletion，返回一个一致快照；
- `installFixedArchive(...)`：只接受已经固定、长度/摘要已知且由 Host 私有路径持有的 archive，并提交 installation + provenance；
- `setGloballyEnabled`、`select`/`unselect`、`putActivation`/`deleteActivation`：修改各自唯一 authority；
- `requestUninstall`：只登记删除请求并通过 retention 在无 holder 后物理删除；
- `repair(command)`：只执行具名目标，返回 before/after/unchanged facts；
- repository refresh/download/update 命令通过同一 façade 调用专责 coordinator，但所有 installation/selection/activation mutation 最终仍在同一个 transaction boundary 线性化。

`PluginManagementSnapshot` 扩展但仍是业务模型，不含 `StringResource`、Compose callback、navigation route、图标对象或页面分组。安装记录包含 exact identity、manifest summary、compatibility、global-enable、selection/LKG、provenance 和 pending-deletion；activation 记录保留完整可编辑 exact record 与 health，而不只返回一个状态枚举。repository/update、repair 和 action descriptor 作为关联事实进入快照。UI 后继批只能把快照映射为显示模型。

外部安装不再隐式 `select`。`installFixedArchive` 的默认语义是“安装并列入管理清单，保持现有 selection/activation 不变”；首次 bundled reconciliation 仍可按现有已批准规则 seed。需要安装后选择时，调用方必须在同一管理 command 中明确给出 selection policy，Manager 在一把锁内验证并提交；失败时 installation 可以作为已成功安装但未选择的事实存在，不能谎称整个安装未发生。repository update 同样先安装，再单独选择。

`PluginStoreTransactionLock` 是跨 Manager 实例/进程的线性化边界；现有 `plugin-state.lock` 只能作为其内部文件写序列化，不形成第二 authority。管理读取不调用 `buildPluginSet()`、不打开 ClassLoader，也不关闭或替换当前 Runtime。Runtime 继续读取同一持久 authority 构造下一份固定 PluginSet；已打开对象只由 retention lease 决定寿命。

#### Activation mutation

`putActivation` 接受完整 `PluginActivationRecord` 和可选 expected revision。Manager在锁内用Registry只定位候选目录，随后由当前`PluginInventoryScanner`/package admission对每个被引用安装重新读取并验证HOCON manifest、file table/path、适用digest、code root、generated operation descriptor和manifest语义，得到与本次exact bytes绑定的`AdmittedPluginPackage`；不信Registry缓存中的manifest summary，也不打开`PluginRuntimeSet`/ClassLoader。Manager只从这组full-admitted package建立`CatalogBindingIndex`，验证：domain ID、execution domain、每个 exact installation兼容并global-enabled、Attack/Operation/Extension ref存在、caller dependency可见、contract shape、point cardinality及无重复selection。通过后原子替换该domain record并递增revision；任一admission/validation失败返回具名facts，旧bytes/revision与当前Runtime不变。

若后续为性能缓存full admission，cache key必须包含exact安装目录身份、`plugin.conf`及所有admission输入的不可变摘要/文件身份，且mutation必须能证明未变化；Registry generation本身不满足这一条件。首实现直接full scan/admit，避免新建第二trust root。测试必须覆盖manifest未变而operation descriptor、code root、payload layout或适用digest被替换/损坏的四类拒绝。

`deleteActivation` 只删除具名 domain record且支持 expected revision；它不 unselect、不 disable、不卸载。管理 refresh 只诊断 dangling/corrupt records，不猜测修复。repair command 至少覆盖：重建 Registry cache、清除一个 corrupt selection record、清除一个 dangling selected/LKG ref、清除一个 corrupt/dangling activation、重建/清除一条 provenance；每条命令只作用指定 key，并保存修改前后摘要和原因。没有目标的“repair all”不进入首版。

#### Action descriptor 与 shortcut business owner

Manager 从已 admission manifest/descriptor 生成 `PluginActionDescriptor`：stable action ID、exact owner、kind（至少可表达Attack/run、公开Operation/script action与管理action）、可选 Attack/Operation ref、所需 domain/capability 和 unavailable reason。它不创建 Runtime，也不含页面 route。`PluginShortcutStore` 只保存 descriptor 的 Host-owned stable/exact reference；执行前通过最新管理/activation 解析，目标缺失即 unavailable，不按同 coordinate 其他版本回退。Android shortcut publisher 属后继 UI/platform 呈现；稳定引用与解析器在本批完成。

<a id="host-distribution"></a>

### 2. 分发、仓库、更新和信任是 installer 前后的业务层

#### 固定输入

新增 `PluginArchiveSource`（content URI/stream/network 只存在于 platform adapter）和共享 `FixedPluginArchive`（Host 私有 regular file、length、sha256、source fact、close/recovery token）。`PluginArchiveStager` 单次流式复制，执行长度预算、SHA-256、fsync/close 和 no-follow regular-file 检查；只有成功关闭后才把固定路径交给 installer。installer 不认识 URI、HTTP 或 UI picker，也不二次读取可变来源。

staging 目录不在 `plugins/` 扫描根内。每个活动对象有 transaction record；取消/失败立即删除，进程死亡由 startup recovery 按 ledger 回收。它是正常产品事务中间物，不复制为 rollback 备份，也不得长期作为第二 archive authority。

#### Provenance

`PluginProvenanceStore` 以 exact installation identity 为 key，记录 `BUNDLED`、`LOCAL_USER` 或 `REPOSITORY(repositoryId)`、固定 archive digest/length、catalog generation、验证 key ID 和安装时间。provenance 与 installation 在 Manager transaction 中共同提交；若 provenance 最终写失败，新的 installation 不进入 selection/activation，installer transaction recovery 删除未提交目录。对启动时发现的历史/损坏 provenance，安装仍可被 Registry 列出，但来源为 UNKNOWN，自动更新资格关闭；Runtime admission 不把 provenance 当代码权限。

#### Repository

repository config 的唯一身份是稳定 `repositoryId`，包含 base URL、enabled、refresh/expiry policy 和该 repository 独有的**至少一个**pinned Ed25519 public key。没有key的配置是invalid，不下载或发布catalog，也没有自动更新资格；不支持“unsigned但仍verified”的repository模式。没有全局signer表。repository transport只负责有界GET、响应元数据、取消和streaming body；catalog coordinator负责固定`catalog.json`与detached signature，按signature携带的key ID从当前repository pinned set取key，在解析前验证raw bytes，再检查schema/version/repositoryId/expiry并原子发布verified generation。missing/unknown key、missing/invalid signature或expired catalog均保留上一verified generation并记录本次failure/stale fact。

key rotation是显式repository config mutation：用户/Host policy先把new key加入pinned set并与old key重叠，catalog可由任一当前key验证且provenance记录实际key ID；确认切换后再显式移除old key。catalog内容不能自行扩大trust set，移除后old-key新catalog按unknown key拒绝。对应测试固定no-key、unknown-key、overlap、removed-old-key、expired和valid-signature-but-package-digest-mismatch向量。

catalog entry 给出 exact package coordinate/version/target、URL、length、sha256 和可选 changelog metadata。catalog signature 已认证 entry；package download 只在 length 和 sha256 与该 verified entry 完全一致后成为 `FixedPluginArchive`。本地导入不经过 repository signature；用户信任本地插件的能力不受 repository policy 影响。

#### Download/update policy

`PluginDownloadCoordinator` 每个下载只有一个 owner job和一个 staging token，提供 immutable progress snapshot与取消；并发上限、连接/读取 deadline和 catalog length 是明确配置。完成后先交 installer，绝不把下载目录暴露给 Registry。

版本比较、downgrade permission、automatic download 和 automatic selection 是四个分开的 policy/fact。默认只报告更高 `versionCode` candidate，不自动下载、不自动选择、不迁移 domain binding。显式 update 可以安装；显式 select 才改变 selection。downgrade 必须携带 exact candidate 和用户/策略事实。每次 decision 保存输入 catalog generation、当前 exact identity、结论与原因；不以“没有 update”吞掉 downgrade/invalid candidate。

active installation 不原地覆盖。相同 exact identity 若 bytes/digest 不同，installer 返回 identity-content conflict；若 digest 相同则 idempotent。卸载或更新后的旧目录由 retention 等待 Runtime、run snapshot、管理 transaction 和 installer holder 全部释放。

<a id="host-context-services"></a>

### 3. `PluginContext` 只组合具名 Host ports，不成为万能 service locator

当前 `PluginContext.messages` 及 Android `frozenAndroidPluginMessages("en-US")` 是未完成占位，不保留为目标。公开 Context 收敛为上层已批准能力：

- `operations`、`extensions`；
- `localization`：规范化 locale `StateFlow` 与本插件 i18n bundle locator；
- `resourceLibrary`、`artifacts`；
- `storage`、`files`；
- plugin/module scoped `DataStore<Preferences>`；
- `logger(name)`。

Context 不提供 decision client、Container 或任意 Host service lookup。高级 decision 是显式 contribution factory 注入，见 §6；未声明它的普通插件连该能力实例都不会收到。

#### Locale/i18n

`PluginLocalization` 不格式化 message。它公开当前规范 BCP-47 tag 和 `openBundle(namespace, requestedLocale)`，按 manifest 中当前 exact module 的 i18n entries 做 exact tag → language/script → language → declared default 的确定性查找，返回 `Found(actualLocale, fallback, source)`、`MissingNamespace`、`MissingLocale` 或 `LoadFailure`。source 是只读 stream/reader，不暴露安装目录可写 handle。可选 Fluent SDK adapter 和 generated accessor 只消费该 port；插件也可不用它。Host App 的 CMP resource catalog完全独立。

Android composition root 持有唯一 locale flow；创建 run snapshot 时冻结该 run 的 locale tag并随 physical carrier传到 worker。App 内活跃 Context看到后续 locale flow变化；已经 dispatch 的 run不在中途改变 locale，避免同一结果混用两套文案。

#### Files/storage/settings

`PluginFiles` 只打开 manifest 声明、属于当前 exact module 的 package resource；对声明为directory的resource可再传受约束的relative child，Host逐段no-follow检查。它返回只读reader与metadata，不返回可拼接任意sibling的根路径。`PluginStorage` 提供 coordinate-scoped persistent data、exact/version-scoped cache和scope临时目录的 JVM `Path`/`FileSystem` 入口。Host保证每次port调用选中正确root并对自己解析的child拒绝逃逸/symlink；普通OS `Path`一旦交给可信插件就不可撤销，插件也可用普通JVM/native API继续访问进程本来可见的资源。本文不把Path包装成sandbox FileSystem，也不把Context close误报为撤销已交付Path。

`DataStore<Preferences>` 使用 coordinate+module scope，schema version存于Host sidecar；插件声明的 migration只作用本 scope。migration先生成并验证新bytes，再原子切换；失败保留旧bytes并返回具名诊断。DataStore是便捷入口，不禁止插件在`PluginStorage`中使用JSON、Room或自有数据库，Host不解释业务 key。

#### Context 生命周期

`PluginRuntimeContextFactory` 不再返回没有终结的纯 data class。每个 contribution/Operation/AttackSession/Provider context 绑定 `PluginContextScope` token；新的Context port调用及Host-owned reader、DataStore wrapper、Artifact/Resource session和logger handle每次操作检查scope。已经交付的普通OS Path不在可撤销handle集合。贡献对象 close 的顺序是：停止接受新Host port调用 → 执行贡献对象close → flush/close该scope的Host handles → 释放module/runtime lease。close失败进入 `PluginFailurePhase.CLOSE`/日志，不重开scope，不改写已交付 outcome。

Context仍不含Container。Container只由Host在接受一次Attack run后交给`AttackSession.execute`。

#### Logging

`HostContextualLogger`强制附加Host-owned plugin coordinate/version/module、可选 run/domain字段；插件logger名称只能作为子字段，不能覆盖identity。App process事件进入统一Log4j2；worker事件经现有KRPC logging service到Host writer；native bridge写入同一plugin/run context。敏感字段和级别遵守通用日志规则，不额外记录签名私钥、配置内容或任意payload。

<a id="host-values"></a>

### 4. Resource 持久化：Room 管理事实，流式文件层承接内容

#### 已批准的存储分工与原位替换边界

用户已批准本节设计方向：Room + AndroidX BundledSQLiteDriver 管理结构化正文、索引、修订、引用与发布／回收状态；流式文件层缩到内容准备、打开和删除，保留必要的跨存储协调。**最初仅批准更新设计；用户随后明确“恢复”，授权按本节实施 Resource 原位替换。其他调用方迁移与未定公开接口仍不因这次恢复自动获准。** Document／Artifact 是业务含义，不固定为两套物理仓库，也不另建平行 object store。本节取代此前以新增完整 HostObjectStore 为目标的方案；当前实现及历史资格不因设计变化自动消失。

Room 管理 Host 固定持久模型、DAO、事务与 schema migration；插件动态字段放结构化 JSON 正文，不要求每个插件 DTO 成为 Room Entity、单独生成数据库表或接入 Room 编译器。BundledSQLiteDriver 统一引擎，Android 优先，后续 JVM 平台接入不在本批实施。Host 数据库 schema 迁移与插件 contract 的业务兼容分开。依赖版本在实施时选稳定工件，不直接照搬文档里的预发布示例。

| 责任 | 目标承接与删除条件 |
| --- | --- |
| 来源目录、结构化正文、逻辑条目、不可变修订及保留关系 | Room 固定表与事务；原位替换 FileResourceLibrary 的 resources.json、readIndex/writeIndex、sharedState/indexStates 及已由数据库承接的手工筛选。 |
| 动态字段选择与返回值构造 | 数据库执行字段投影、可支持的筛选与索引；薄层保留 contract 覆盖、caller/domain 精确选择及调用者实际类型构造。Room 不自动理解后来加载的任意插件类型。 |
| 原始内容与流式二进制 | 复用并收缩原文件层的内容准备、打开、删除能力；数据库保存具体内容身份及其状态。不能用整块 ByteArray 强迫替代已有流式能力，不新增分块库、JNI 桥或第二套 object store。 |
| 发布、保留、回收与恢复决策 | 状态集中入数据库；文件可用性与数据库可见性之间仍由薄协调承接，数据库事务不冒充文件系统事务。 |
| 共享旧 ledger、deletion intent、恢复与 lease 逻辑 | 相应状态、owner 与所有相关调用方完成切换后，删除重复实现。Resource 单独迁入 Room 不足以删除仍服务 Artifact、固定输入及迁移的共享层；这些调用方不在本次迁移授权内。 |

已有 HostObjectStore 的其他消费者是后续替换必须覆盖的责任，不是永久保留旧实现的理由。未实现的 getter 投影器只计为避免新增，不能宣称已经删除；不得在旧层旁再建一套同职责发布／回收系统。实施顺序是在原调用链迁入持久事实与状态，切走对应路径即删重复分支，最后由消费者闭包决定共享层退役。

<a id="data-storage-consolidation"></a>

#### 已批准修订：五类内容消费者共用 Room 状态协议，删除重复账本

**状态与范围。** 此修订回应用户“这堆 CRUD 要写多少代码”，采用 CDA EVOLUTION；是对上文仅授权 Resource 的范围扩展。用户于本轮明确“批准修订并实施”（审查版提交 `646cf65e`），授权以下五类路径原位替换及本节旧磁盘格式取舍；此前仅 Resource 的范围限制由本修订取代。拟覆盖现有 Resource、Artifact、Resource 导入固定输入、Settings 迁移材料、Storage 迁移材料五条内容存储路径。插件 API、普通 Operation／contribution、contract 子集匹配、Resource 原 owner 规则以及 Settings／Storage 的隔离域与数据代规则均不变。这里只替换后两者的迁移材料存储，不把插件自己的 DataStore、文件或数据库迁入 Room。

**已核实问题与取舍。** `ResourceDatabase` 已持有对象状态、修订和保留关系；`PluginDataCatalog` 仍自行序列化提交、计算提交摘要、重放和维护目录内存状态；`HostObjectStore` 又维护文件 ledger、deletion intent 和恢复。五类消费者使旧协议无法随 Resource 单独切换而退出。选择把这一重复事实管理原位移入现有 Room 实现，保留一种文件准备／发布／回收协议。继续每条路径各写账本不能实现本次删层目标；引入第二数据库或泛化 Repository/backend 接口没有必要；不重开已批准的 AndroidX 与流式文件选型。

**物理边界。** 统一 schema、DAO 与协议，不要求把所有插件数据搬进一个全局数据库。原 Resource 的数据库位置、owner 和可见范围保持；Artifact 在其原数据根目录使用同一数据库实现，固定输入与迁移材料在各自 authority 根目录使用该实现。原 `ResourceDatabase` 原位扩展并按实际职责重命名，不新增平行数据库实现。一个内容身份必须包含其存储 authority，引用、发布状态与回收判断必须落在拥有该内容的同一个物理数据库中；不得将同名对象 key 跨库视为同一对象。跨 authority 的既有导入／复制通过源保留、目标准备和目标事务完成，目标提交前不能释放源，不声称两个 Room 实例之间存在原子事务。没有已定的跨库共享内容需求，不新增全局去重或跨库引用协调器。

**最小模型和真实链路。** 复用现有对象行与保留行，将其职责从 Resource 内容扩为该 authority 的内容；新增 Artifact 记录及必要业务引用，不重新实现 Room 已承担的提交日志。对象保存具体 key、长度、摘要、准备 owner 与状态；持有关系保存真实 owner／进程身份和引用用途。对于 `context.artifacts` 导入一次文件，原 `PluginDataRuntime` 先登记准备身份，经原文件 writer 完成内容，再用该库的一次事务插入 Artifact 记录、关联内容并完成发布；只有事务提交后的记录能被查询和观察。冻结读取在同一库短事务中固定记录和保留，随后才允许晚开流。包内 Artifact 的来源仍是精确 bundle 材料及其实际持有者，不把数据库里的路径当成 bundle 保活。Resource 导入固定输入和两种迁移材料复用相同内容协议，迁移业务状态仍由原协调器决定。

| 原代码／职责 | 替换与删除条件 | 仍需保留或新增的代码 |
| --- | --- | --- |
| `PluginDataCatalog` 的提交文件、提交摘要、事件重放、目录缓存及手动 generation 通知 | Artifact 全部读写与观察改走 Room 后删除；不再双写旧目录 | Artifact Entity／DAO、原记录字段与精确来源校验；观察使用已提交数据库变化，保留原 API 语义 |
| `HostObjectStore` 的 ledger、deletion intent、重复 recover 和 externallyManaged 分支 | 五类消费者均使用数据库状态后删除，不在同类旁保留第二套协议 | 原 writer、长度／摘要检查、必要 force、打开／删除文件；一套数据库与文件之间的薄协调及进程排他 |
| `PluginDataRuntime` 的旧目录握手与旧存储升级路径 | 原 Artifact API 在同一调用链切换后删除 | owner、包材料持有、取消、业务记录和失败返回；不能整类计为删除 |
| `ResourceImportCoordinator`、Settings／Storage 迁移的输入与输出准备／保留握手 | 分别切换到同一实现后删除重复路径 | codec／迁移方法调用、隔离域、代际切换、CAS、幂等和终态判定；不能整类计为删除 |
| `FileResourceLibrary` 与 `ResourceDatabase` 的对象状态代码 | 原位提取为上述五类调用方共用的具体实现，删掉 Resource 专属重复分支 | Resource 修订、正文、来源、结构匹配、迁移 marker；不添加仅转发的 Repository 层 |

**失败与寿命不可缩水。** 复用本节已定的准备先持久化、短事务发布、提交结果不明时保留并恢复判断，以及 deleting 与新增引用互斥规则。打开的 reader 必须独立持有内容和数据库可用期，不能随 snapshot.close 或管理 runtime.close 失效。进程死亡后只回收已确认死亡 owner 的无引用材料；同根目录继续遵守现有单 authority 进程访问，不能启动时无条件清空其他进程保留。Settings／Storage 迁移提交与其业务 authority 文件仍是原协议，不把临时材料入 Room 误称为这些业务文件已原子入库。取消仍在原同步 I/O 边界检查，不新增可抢占阻塞读写的承诺。

**迁移输出的保留与恢复顺序。** 两种迁移材料同时包括冻结输入与 prepared output，不能只迁输入后宣称文件账本已退役。业务 authority 仍在数据库外时，准备输出先在所属内容库取得与迁移幂等身份关联的持久保留，再允许发布新的业务 authority。进程死亡不直接释放该保留：原协调器先完成既有 authority 恢复，再核对 committed outputs 与未决迁移输出，将已提交的引用保留，只有确认未发布且无其他使用者的材料才可转入回收。此核对完成前该 authority 不执行对象 GC；提交结果不明时继续保留并报告恢复失败，不猜测失败后立即删。由原协调器承接核对，不增加第二套迁移日志；内容数据库记录保留事实，业务 authority 仍是迁移成功与当前数据代的唯一权威。

**已有磁盘数据边界（已随本修订批准）。** 已有 Room Resource 数据通过原数据库 schema migration 保留。旧 Artifact 提交目录和独立文件账本不增加长期兼容读取、双写或通用迁移框架；开发期旧格式需显式处理／重新导入后使用新格式。实现不得自动删除或默默忽略检测到的旧数据：应给出明确的旧格式诊断，保留原文件；清理或重导入由数据所有者另行执行。仅有旧空目录不算旧数据。新格式的正常重启和进程失败恢复仍是必须支持的产品行为。插件自己的 Settings／Storage 文件不受这一开发期格式决定影响。

**实施与退役顺序。** ① 在原数据库和原文件类内抽出共用状态操作，Resource 原位接入，已有磁盘 Room 数据保持可读；② 原 Artifact 路径与观察切到 Room，同批删除旧 Catalog 实现及只绑定其格式的测试；③ 导入固定输入、Settings 迁移材料、Storage 迁移材料依次切换；④ 最后删除文件 ledger／intent／旧 recover 和过渡分支。各阶段只有一条写入路径，不双写，不复制整层，不把仍有消费者的旧分支提前删除。共用 DTO 和仍有真实调用方的文件工具移到职责所属处，不随旧 Catalog 文件误删。所有五条路径切走且重复状态权威退出才算收口，不以某条新路径通过代替完成。

**必要验证与收益边界。** 在原 Diagnose 实际调用链按受影响行为验证：Resource 子集查询与修订保留；Artifact 导入／观察／删除后晚读取及 snapshot 关闭后已开 reader；导入取消无新记录；Settings／Storage 迁移成功、幂等、失败保留旧代与已有进程死亡恢复。共享协议只补一处能区分正确实现的提交结果不明／回收交错覆盖，不给五类消费者各复制全套故障矩阵，不建资格工程。迁移恢复选择一个外部业务 authority 已发布、内容保留尚未恢复收敛的失败点，重启后必须先识别 committed output，再允许 GC；普通数据库提交失败不能代替此场景。磁盘格式边界各核对一次：已有 Room 数据升级后仍可读，非空旧格式明确诊断且原文件不变；不另建测试工程。当前旧路径证据不算新链通过。存储替换不要求重跑未受影响的 Operation、native 或 Container 全套测试。已核对九个相关生产文件共 5,956 行（含注释和空行），其中含大量业务代码；这是基线而非可删量。可删的是上表具名机制，新增 Entity／DAO／协调必须计入净成本，不承诺未经实施核实的行数或百分比，也不把 Room 能接管 CRUD 当作冻结、迁移和类型映射已经消失。


**本批实现与证据（2026-12-27，代码 `2336ed7e`）。** 原 `ResourceDatabase` 已扩展为唯一 `DataDatabase`（schema 4），新增 Artifact 与材料 owner 引用表，保留 Resource 3→4 升级。原 `PluginDataRuntime` 已使用 Room 记录、事务和 Flow；`PluginDataCatalog` 已删除。五类消费者原有 `HostObjectStore` 均进入同一内容协议，旧文件 ledger、deletion intent、事件重放及 externallyManaged 分支已删除；文件 writer、摘要与长度核验、force、进程排他及流保留继续承担实际文件职责。准备先提交 Room 身份再创建文件；外部迁移 authority 的 committed/pending 引用先恢复后回收。Artifact 发布结果回查失败通过既有结果 code 明确返回 `ARTIFACT_COMMIT_STATUS_UNKNOWN` 并保留材料；原导入协调器按原样传递该 code，不冒充确定的未提交。该最终小修经 `:shared:compileAndroidMain` 通过（`shared/build/data-room-final-status-code.log`，12s）及非作者定点复核关闭；不将此前真机正常/取消路径当作数据库回查故障注入证据。本批独立代码审查无未关闭阻断，生产代码净减少 729 行（计入新增 Room 代码及搬移后的 DTO/文件辅助函数）。Artifact 可用性短读与删除决定使用同一事务边界，避免最后短 reader 退出后遗漏回收。旧 commits/quarantine、文件账本以及没有 Room 身份的旧内容文件明确报错并保留原文件。

本批只扩展真实 Diagnose：物理 Mondrian `b4541958`（23013RK75C，API 36），R8/minify 开启。`shared/build/diagnose-mondrian-room-consolidation.log` 与同名 `.xml` 的 09:03:41 记录中，包 Artifact 撤出与 snapshot.close 后 reader、取消导入、Settings/Storage 域与数据代、杀死实际独立迁移进程后原 Host 恢复四项通过；独立贡献项仅因新增旧格式夹具误放到 plugin-state 失败。修正为 Android 实际 plugin-runtime 路径后该项通过。最终 `shared/build/diagnose-mondrian-room-final.log`（48s）及 connected/androidMain XML 09:11:05 为受最后修复影响的独立贡献实际链、取消导入两项，2 tests / 0 failures / 0 errors / 0 skipped。杀进程用例覆盖真实 Resource 内容保留的 v3 schema 升级，以及 Storage authority 已提交但材料尚 PREPARING 的恢复；不是模拟进程重启，也不外推断电、强制 GC 或任意故障矩阵。A301SO 的此前运行只完成两项，随后 instrumentation 进程被结束，不计整批通过。独立单元测试未重复运行；没有新增资格工程。原 Container 等后续任务仍未完成。

#### ResourceLibrary

调用者仍只提交 contract 子集与必要定位参数，ref 仅可选精确定位。Host 托管数据在匹配后直接查询数据库；插件发布的结构化视图同样查询其正文并保存来源关系；仍在插件私有数据库或文件内的数据，只有插件主动公开的访问能力参与读取。不强制迁库，不把任意返回 DTO 的方法自动当来源，也不要求 Host 文档查询先实例化业务对象或遍历 getter。

**最小持久模型。** 保留可见来源/schema、逻辑条目及当前指向、不可变内容修订、实际保留关系四类事实，并在相应记录保存内容准备／发布／回收状态。修订记录关联结构化正文、应保留的原始内容和转换事实；原始输入 bytes 不等于结构化正文，不能用重新序列化结果冒充原件。更新增加修订并切换当前指向，不覆盖仍被持有的内容。不为每个业务概念建一套物理仓库。

**发布与故障。** 文件内容先完成可恢复的准备及必要持久化，再由短数据库事务发布 revision、引用和可见指向；普通查询看不到准备中的修订。准备任务的内容身份和 owner 必须受状态协调，不能让回收抢删尚待提交的材料。事务提交结果不明时保留内容，依据持久状态恢复判定；抛异常不等于未提交，不能立即删除可能已被发布引用的文件。没有有效引用的准备遗留可按其 owner 状态回收，不能误删仍在工作的准备任务。保留既定持久性要求，不把事务返回成功与文件已持久化混为一谈。

**冻结与晚读取。** 在同一短写事务中选定具体不可变 revision 并建立实际保留关系，再释放事务；不得先无保护地读 revision 再补 pin，也不让整个运行占用长读事务。晚打开的流只读捕获的内容身份，不回查当前条目。后续更新、逻辑删除和回收不能改变其内容；实际使用 owner 与相关打开流结束后才释放相应保留。普通对象仍按调用者引用与 JVM 生命周期存活，不因管理 session close 或插件禁用而失效；对象回收与磁盘立即回收不是同一承诺。进程遗留保留关系按真实 owner 合同清理，不新增必须跨重启恢复所有运行快照的要求，也不能清理其他活跃 owner。

**回收与所有引用入口互斥。** 在同一数据库事务中，GC 仅能将无任何有效 owner／条目引用的具体内容身份转为 deleting；该状态禁止新增发布、copy、original-source、Artifact 或冻结引用继续指向它，也禁止准备路径复用正在删除的同一物理对象。删除及重试始终针对同一具体内容身份；删除完成后重新创建的对象不能被旧清理任务删除。这里只规定参与该状态模型后的统一规则，不授权迁移其他调用方；未切换消费者仍由旧 owner 协议保护，不能直接纳入新 GC。

数据库负责持久实现，contract 覆盖、来源参与意图、caller/domain 选择、请求类型构造与 owner 释放仍为项目业务职责。读取选定字段后释放数据库连接，再执行任意业务对象构造，不能让插件业务代码长期占住连接。字段缺失、null、泛型及实际 Class 身份按已有类型合同处理，不借 JSON 转换默默填默认值制造匹配。插件私有存储的冻结需其实际稳定版本、快照或受控副本；固定插件代码不能冒充固定数据。

**AndroidX 选型依据与替代边界。** Room 适合 Host 固定模型和事务；RawQuery 的声明返回类型仍由编译器映射，动态插件申请类型须在 SQL 结果后做薄映射。AndroidX SQLiteStatement 的 bindBlob/getBlob 使用完整 ByteArray，公开连接未提供等效增量 BLOB 句柄，因此本方案保留流式文件层。DataStore 不承接部分更新与引用完整性；DocumentFile/AtomicFile 也不是跨数据库文件事务。AppSearch 的动态 schema、投影与 Blob 是实际候选能力，但不能把批量结果当成多操作全有全无事务；与 Room 混用还会引入 Blob 引用锚点协调。BlobStoreManager 的平台 lease 和 Media3 cache 也未直接消除本项目的修订、owner 与发布协调，故不作为本次默认依赖。它们不是被永久禁止。

Couchbase Lite 同时管理文档与流式 Blob 仍是比较项，但本次已选择 AndroidX 优先的 Room 路线，不混入第二数据库。SQLite 元数据与 BLOB 全入一个事务同样可消除对应跨文件协议，但当前公开接口的整块读写不能被当作流式等价替换。成熟库维护收益与仍需自研的协调分别计算，不宣称自研存储责任全部退出。

依据：[Room 多平台](https://developer.android.com/kotlin/multiplatform/room)、[Room RawQuery](https://developer.android.com/reference/kotlin/androidx/room3/RawQuery)、[AndroidX SQLiteStatement](https://developer.android.com/reference/kotlin/androidx/sqlite/SQLiteStatement)、[SQLiteConnection](https://developer.android.com/reference/kotlin/androidx/sqlite/SQLiteConnection)、[AppSearchSession](https://developer.android.com/reference/androidx/appsearch/app/AppSearchSession)、[Couchbase Lite Blob](https://docs.couchbase.com/couchbase-lite/current/android/blob.html)。当前是已批准设计方向，不是 Android 工件或产品行为 PASS。

**实施时的必要验证。** 只接真实 Diagnose 链：申请子集与参数能取得正确来源及请求类型；捕获后更新／逻辑删除／回收，再首次打开仍读原内容；发布或复制与 deleting 交错不产生悬空引用；提交结果不明及删除重试不误删已发布或重新创建的内容。按实际变动选择必要场景，不建独立资格工程，不跑无关产品测试。实施结果按 Beads 记录；上述设计判据不能自行视为已全部验证。

**调用者申请与来源覆盖。** 调用者知道并申请自己需要的 typed 数据 contract 子集，系统自动检测来源合同是否覆盖该申请，再在既有 caller/domain 可见集合内确定唯一来源；Host 托管文档直接查询数据库，需要实时调用插件的来源才经普通 contribution/factory 读取，再构造申请类型。Host 托管数据与插件主动对外提供的自有存储都沿此链访问；不要求调用者逐个挑 codec，不要求插件迁库或为已有普通能力再手写一套 repository 层。底层格式身份和实际 codec 的精确支持检查保留在相应读取/写入路径，不能用格式 ID 相等或手填 acceptedContracts 集合代替上层结构覆盖检测。该要求由用户于2026-12-26再次明确，不再列为是否需要统一访问的选择题。

申请 shape、来源 shape 与精确访问入口是这一机制须提供的事实；以下草案细化其生成、字段身份、覆盖、跨 Class 构造和读取链，尚待用户批准后实施。普通 Operation 的方法签名 shape 不自动等同 Resource 数据字段 shape，同名字段也不证明类型或已声明语义兼容。覆盖满足时按申请类型返回；不匹配、歧义或读取/投影失败不得返回伪造的成功子集。字段投影与筛选/排序/分页语义分开，不因字段存在就推断任意查询能力，也不预设通用 SQL/ORM/查询 DSL。内容冻结仍按实际 revision/快照/副本承接，固定来源代码不等于固定其私有数据库内容。当前 ResourceLibrary 的按 type/contract 目录筛选和完整 bytes 读回只是已实现部分，不作为该目标完成证据。

**申请类型与投影的技术细化（按用户纠正修订，尚非实施批准）。** 采用“生成来源目录与精确读取关联，申请端携带运行时完整类型”的基线，不要求每个申请子集加注解、注册转换或重新发布来源插件。默认申请入口为 `read<Requested>()`，需要定位记录时传入相应 key；先声明申请与参数，再由框架检测来源覆盖并选择来源。`read<Requested>(source = sourceRef)` 仅供已有精确引用或指定来源/修订的场景使用，不是默认前置条件。以下均为接口草图，具体参数容器仍可随成熟方案接入简化，不能把示例名当作已存在 API；inline/reified 外观传入 `typeOf<Requested>()`，非 reified 调用路径传同等完整类型令牌。只传 `KClass` 或 JVM 类名不足以保留嵌套泛型与可空性。请求类型由调用者自己的实际类空间解析，不扫描调用者方法体寻找请求、不要求作者实现 Serializable。

统一可见来源目录同时承接 Host 文档、已发布结构化视图及插件主动公开的读取入口；前两者使用真实文档/schema 与访问事实。对于需要执行插件代码的来源，不把任意返回 DTO 的方法自动认定为数据来源。需要执行插件代码的来源关联一次读取扩展点的 contribution publication、服务执行入口、返回数据类型及定位参数；factory、注入与 caller/domain 可见性复用现有链，不新建实例容器。来源作者写一次读取业务及返回类型，生成工具承接关联与类型描述，不为每一种子集写 adapter。来源声明与引用使用下文的 ResourceReader contribution 和 ResourceSourceRef；原生成链、固定图与 Host 读取入口已接入，实施证据记录在 gl-c84.6。ResourceRef 的 Host revision 不能冒充插件私有数据库 revision；ResourceReadResult.Value 返回 value 与 source，不要求私有来源虚构 ResourceRecord 的 length/digest/mediaType。引用与返回值支持来源实际提供的身份事实，并与 Host 物理记录分清。默认路径从当前 caller/domain 的可见来源目录按结果 contract 覆盖与 key 可绑定性筛选候选；可选精确 source 限定候选，仍不唯一就报告歧义；调用者不先 resolve 某个来源 Operation，不手工建立引用。仅在显式传入来源引用时，覆盖检测只检查该来源，不因另一个来源恰好兼容而偷偷换源。两种路径均不暗中拼接多个来源的字段凑成结果。

**来源公开与调用者入口。** Host 托管数据继续走原 `ResourceProviderScope<T>.publish(value)`、`ResourceLibrary.create(type, request)`，不增加来源注解或第二次注册。将类型创建入口收敛为 `ResourceType.of<T>(id, codec, ...)`：普通 inline/reified companion 工厂保存 `typeOf<T>()`，其余 contract、codec、matcher、hooks 配置照旧；T 可由 codec 或期望类型推断。不改变数据类、不要求 Serializable，也不需要额外编译器插件。非 reified 框架入口显式传完整 KType；`copy(codec=...)` 保留类型事实。现有 erased 构造入口随 bundled 调用者一起替换，不保留一个静默缺失 schema 的平行入口；原始 bytes 导入仍可沿其已声明 contract 使用，不因缺少结构化 schema 被自动宣称可字段查询。

```kotlin
// 原：ResourceType("org.lsposed.lsprivilege.firstparty.diagnose.plan", DiagnosePlanCodec)
val planType = ResourceType.of<DiagnosePlanDocument>(
    "org.lsposed.lsprivilege.firstparty.diagnose.plan", DiagnosePlanCodec,
)
// 已有 ResourceProviderScope<DiagnosePlanDocument> 内，发布代码不变。
scope.publish(document)

// 调用者自己的普通类型，各 public 类型分文件。
data class PlanHeading(val displayName: String)
val heading = context.resourceLibrary.read<PlanHeading>()
```

无参 read 仅在选源后能唯一确定一条内容时成功；零条返回 Missing，多条返回 Ambiguous，不取第一条。Host 的 String key 对应 ResourceRef.id，在本次短事务中选定当前 revision；指定历史 revision 走保留的精确 ResourceRef 路径，不另设 id/revision 参数接口。选择和建立保留引用在同一事务边界完成。不同来源存在同名 id 不代表同一条内容，先按 caller/domain 规则选源，仍不唯一就报告歧义。上述规则没有引入全库 join、分页或通用查询 DSL。

**用户纠正后的职责边界：统一服务通过 contribution，Operation 保持通用。** 撤回上一版在 Operation 上增加 Resource 专用用途位的方案及其批准请求。插件的普通 Operation 不因为 Host 的资源服务需求而改变注解、签名、返回类型或发布方式；Host 不扫描 Operation 作为隐式资源来源，也不要求插件先发布一个 Operation 才能参与统一读取。这里的通用性不撤销原有精确绑定、类空间和材料所有权合同。

Resource 服务声明自己的读取扩展点，插件通过现有 contribution 机制提供该服务合同的实现。统一 ResourceLibrary 获取当前 caller/domain 下可见的完整贡献集合，依据各贡献公开的数据 contract 与请求能力做覆盖检测和精确选择，再调用选中的贡献；同一个来源不必知道每种调用者子集。扩展点的多贡献集合不意味着随机取第一个或合并不同来源。Host 自有正文仍沿原数据库分支读取，不为使用统一外观而另包一层 Operation。

贡献实现可以直接访问插件私有数据库，也可以复用插件自己的普通业务对象或 Operation；是否委托、怎样存储由插件决定。需要同时提供普通 Operation 与统一读取服务时，两者分别承担自由业务调用与服务合同适配，不要求继承、重复发布业务对象或额外一套实例容器。贡献的构造与依赖仍走现有 factory。服务级的参数/返回值约定只约束自愿参与该扩展点的 contribution，不推广成所有 Operation 的限制。

调用者目标不变：

```kotlin
data class PlanHeading(val displayName: String)
val result = context.resourceLibrary.read<PlanHeading>(
    key = "daily",
)
```

**读取扩展点的最小合同。** SDK 提供一个普通 MULTIPLE 扩展点，作者只实现一次服务，不为每个申请子集提供实现；SDK 合同如下：

```kotlin
@ExtensionPoint(id = "lsprivilege.resource-reader", cardinality = ExtensionCardinality.MULTIPLE)
interface ResourceReader<K, T : Any> {
    suspend fun read(key: K): T?
}
```

K 是本次定位输入，T 是实际公开数据类型。单值定位直接用 String 等普通类型；复合条件用插件自己的普通 key 类，不要求继承 SDK Request、Serializable 或每子集注册。无定位信息用 Unit；明确传 null 只可满足 nullable K，不能把 null 和未传 key 混为一谈。T? 的根 null 表示没有该条内容，嵌套字段的可空性仍由 T 的完整声明决定。固定一个 read(key) 是此服务扩展点的合同，不是普通 Operation 的签名限制。接口不额外要求 type/schema/id 属性：贡献身份沿现有声明取得，K/T 从具体贡献类型取得。

下面的 Diagnose 私有文件示例复用已有 PluginContext.storage、DiagnosePlanCodec 和 DiagnosePlanDocument；ResourceReader 沿普通扩展点机制接线。各 public 类型分文件：

```kotlin
@Contribution
class DiagnosePrivateReader(private val context: PluginContext) :
    ResourceReader<String, DiagnosePlanDocument> {
    override suspend fun read(key: String): DiagnosePlanDocument? {
        if (key != "daily") return null
        val path = context.storage.resolveData("daily-plan.json")
        if (!Files.exists(path)) return null
        return DiagnosePlanCodec.decode(Files.readAllBytes(path))
    }
}

// 调用者只提供输出子集与实际 key，不依赖上面的实现类。
data class PlanHeading(val displayName: String)
val result = context.resourceLibrary.read<PlanHeading>(key = "daily")
val frozen = context.resourceLibrary.snapshot<PlanHeading>(key = "daily")
// frozen 成功后，私有文件再更新/删除，快照 read() 仍构造原字段值。
```

文件路径固定在示例内，key 不被直接拼成路径。插件可把实现换成自己的数据库查询而不改变调用者。已有普通业务读取逻辑可在 read 内直接委托；不要求再给贡献加 Operation，也不要求为了示例引入新的 store 接口。Host 托管数据沿原 publish/create，随后 `read<PlanHeading>(key = ref.id)` 使用同一申请外观；需要固定某条 Host revision 时保留显式 ResourceRef 路径。未传 key 的 `read<PlanHeading>()` 使用 Unit，只能匹配声明无定位信息的贡献；Host 文档分支仍只在可见内容唯一时成功。

公开 typed 外观收敛为 `read<Requested>(key = Unit, source = null)` 与同参 snapshot；参数名 key 取代旧草案 arguments，不维护两套并列入口。普通单值无需包装成 map；复合定位允许调用者传自己的普通数据对象或字段 map，框架依据选中贡献的完整 K 验证并构造实际私有类空间的 key。字段 map 的键对应 K 的逻辑属性；未知字段、缺少必填字段、null 不兼容和数值/字符串强制转换均不能被吞掉。K 构造器已声明的默认值可用于未提供的输入字段，因为这是输入默认语义；它不能用于弥补输出 contract 缺字段。输入值只按已声明 K 绑定，不从运行值反推输出 schema。对无法承接的 K 表示在调用贡献前返回具名 InvalidKey；取消仍传播。候选 key 的可绑定性依据类型与默认参数事实判断，不试构造各候选 K；选中来源后才在事务外构造实际 key，构造失败不换源。构造依赖 context 与 read 的 key 分开，不按类型注入缺失 key，不用 key 重建 receiver。

**原生成链的类型事实。** 原 contribution publication 通过 ResourceReaderFactsBuilder 和 DefinitionProviderRenderer 保存 ResourceReader 的实际 K/T 与 key/schema，目录投影和运行时实际类型相互核验，不只保留擦除后的 service/product 类型；沿完整继承链代入参数，包括 `Concrete : Base<String, Document>`、`Base<K,T> : ResourceReader<K,T>`。factory 按实际声明返回 KSType 分析，不只看返回类名。多路径冲突或未绑定实参具名诊断，不能降成 Any；公开类型以扩展点的 K/T 为准，不用覆写方法更窄的返回值偷偷扩大来源覆盖。原 provider 的生成访问事实把这些描述绑定到本 publication 的实际类空间；不靠全局 Class.forName，不另发布一个 descriptor contribution。数据 schema 与方法 ABI shape 分开；方法 ABI 的 generic shape gaps 不充当数据 schema 的覆盖判据，也不是禁止泛型服务合同的需求。共享 SDK 中的 ResourceReader 保持同一 service Class 身份，插件自己的 K/T 仍可多版本私有。

Host 发布时从实际声明类型形成可持久化 schema，并在同一 Resource revision 事务保存结构化正文、原内容引用及来源事实。schema 使用数据字段和类型结构，不持久化 KType、Class 或 mapper；运行请求才解析调用者的实际 Class。正常查询由 SQLite JSON 选择所需字段，不重新运行 Provider、codec 或完整来源 DTO。导入/规范化使用最终接受的值建立正文；原始 bytes 及原 codec 的格式职责不变。结构化正文生成失败不能发布一个声称可子集读取的成功 revision；没有 schema 的 bytes-only 条目保持原 bytes 能力，不伪造覆盖。

**默认自动解析链与可选定位。** 默认调用先从已捕获 caller/domain 的完整可见读取贡献目录与 Host 文档目录中检查输出覆盖，再按本次 key 的可绑定性筛选。这里读取原 contribution 静态声明，不调用 ExtensionArea.extensions 去提前构造所有来源；只在选定后通过原 factory 创建需要的贡献，调用统一 read(key)。现有 MULTIPLE 保留完整集合，不能用 SINGLE selection 接口来删成一个来源；本批不新增永久来源偏好注册表。输出不覆盖返回 NotCovered；输出候选存在而 key 全不适用返回 InvalidKey；匹配项仍多于一个返回 Ambiguous，并带可供显式重试的精确来源候选。Host 候选是数据库中实际可见的记录，String key 按记录 id 查询索引，Unit 按覆盖 schema 查询可见记录；不能把只有 schema 而没有匹配记录的空集合算成一条内容候选。读取贡献则以静态能力为候选，不能通过执行它来探测是否为空。输出 schema 和 key 均适用但 Host 没有匹配记录、也没有可调用贡献时返回 Missing，不误报 InvalidKey。不得试调各来源再选第一个非 null，也不得忽略多余 key 来匹配 Unit 来源。选定来源返回 null 时返回 Missing，不回退到另一来源。

可选 `source` 只限定当前申请在一个精确来源内匹配，不替代默认自动匹配。Ambiguous 的候选与成功结果均可提供来源标识；调用者需要消歧时才传 `source = candidate`，key 仍正常传入，不必先构造来源业务对象。Host ResourceRef 继续表达具体记录/revision，独立于插件来源身份；Host 无 key 选中多条记录时保留记录歧义，调用者可用其中精确 ref 重试，不改成第一条。静态候选识别来源不需要提前枚举私有数据库的所有记录。 key 的归一化与 mapper 构造计划在进入数据库事务前完成，事务中不执行插件 getter/factory。Host 在短事务中依据已归一化 key 读取索引候选，结合已捕获贡献目录判断唯一性；若选中 Host 记录，在同一事务固定其 revision/保留，再退出事务读取或构造结果。歧义候选不是内容保活承诺，稍后按精确 Host ref 重试时若记录已回收则 Missing，不换成新 revision；选中贡献后才在事务外构造并调用。

**引用与结果。** 撤回未批准的 `reference(this::read,key)` 方法引用注册草案及其额外绑定错误链。普通读取服务已有固定执行方法，不需要再猜 boundReceiver、关联任意 Method 或让作者公开 reference 方法。进程内 ResourceSourceRef 保存精确来源身份、捕获图和必要材料；插件分支关联精确 contribution，Host 分支关联其文档集合/schema。它可由原目录的候选或已选来源产生，持有它不意味着已构造业务对象、执行读取或冻结内容。它不包含下一次查询 key，也不冒充可持久化 ResourceRef。实例构造次数和复用沿原 factory 语义，不因来源引用另设 singleton/cache；创建来源标识本身不能构造业务对象。后续同一 source 引用使用已捕获版本，不回读 live 目录重选。元数据及引用不进入全局强缓存。

自动选择、source 限定和显式 Host ResourceRef 都进入原 ResourceLibrary，不新建 data facade/实例容器。插件 read 方法接收实际 K；Host 分支查询实际 revision 并建立必要保留。仅有 bytes 而未建立 schema 的条目不伪称可字段读取；读者不用提供 codec，不通过 decode 猜静态覆盖。ResourceReadResult 的成功分支是 `Value(value, source)`：Host 分支携带真实 ResourceRecord，插件分支只携带实际来源身份，不伪造 revision/digest/length。错误分别表达 Missing、NotCovered、InvalidKey、Ambiguous、ReadFailed、ProjectionFailed，不把取消变成普通失败。source 的字段与结果类型不兼容时直接失败，不偷偷换源。

source 固定的是代码/来源身份，并非某条私有记录或该记录内容；定位仍由 key 表达。普通 read 不承诺把传入的可变 key 自动深冻结。内容冻结必须调用 snapshot 并物化实际申请值，不能只保存 source 或 key。Container 跨进程如何交接定位/内容继续由原 Container/Run 合同承担，不序列化 loader/receiver 冒充持久引用，也不为本批另建 RPC。

字段覆盖按结构而不是 DTO 类名比较。默认字段身份是数据结构中的属性路径，不强制每个字段额外标记命名空间或单位；来源选择限定其业务范围，自动结构检测不宣称能够猜出未声明的业务含义。若 contract 已声明单位、编码等语义，比较时必须保留并核对，不能仅因底层类型相同而忽略。JVM 的 typeOf 不保留 type-use annotations；这些语义须从可保留的属性声明或生成 schema 承接，不能把类型令牌未携带解释成没有语义约束。来源须拥有申请的每个字段；可空来源不能满足非空申请，非空来源可以满足可空申请；嵌套对象与集合递归代入实际泛型，不以类型擦除后的 List 相同判定覆盖。缺字段与字段值为 null 分开，构造器默认值不用于伪造来源覆盖；数值收窄、字符串转数值等转换不暗中成为结构匹配。递归类型分析须记录正在比较的类型对，避免无限展开；不能把未解析泛型或未知 shape 当作兼容。

类型元数据分析阶段不构造业务对象或执行 getter。完成覆盖与精确选择后才读取来源，并只遍历申请字段进行投影；来源自己的读取实现可以解析完整文件或执行自己的数据库访问，框架不据此施加全局存储策略限制。不要为投影先反射序列化整个返回对象而执行申请之外的 getter。目标对象用申请侧实际 Class 及完整泛型构造；同名不同 loader 的对象不能强转，契约 ID/shape 也不能代替 Class 身份。失败区分不覆盖、来源歧义、来源读取失败与目标构造失败；不返回填充默认值的伪成功，不重选 live 来源掩盖失败。取消沿原调用传播，来源拥有其读取句柄并负责终结；框架拥有本次建立的 snapshot/lease 和投影临时状态，失败或取消即释放。成功结果若已完全物化且脱离来源，返回前释放这些临时 owner；若支持晚读或延迟依赖，则结果须保持其所需 snapshot/material 可达并承接释放责任，不能提前关闭，也不能由全局缓存永久保留。当前无法承接的形态在交付结果前具名失败并释放，不改变普通 Operation 的返回能力。

技术取舍：全生成 reader/projector 能避免运行时反射，但 KSP 官方明确不检查表达式/语句，无法仅凭现有处理器发现方法体里的 `read<Requested>()`；完整生成还须另行解决目标类型发现，不能把它描述成现有 KSP 已自然具备的能力，也不能据此断言只有编译器接线或逐子集注册两种办法。当前优先运行时完整类型入口，来源目录仍走已有生成通路。

**成熟方案调查与选型状态。** 用户进一步指出数据库、JDBC 与 npm 生态已有同类能力，上一版“先以项目反射投影器实现”的默认选型退回候选；不能仅证明标准反射能调用构造器，就判定整体自研最省维护。已核验的成熟机制如下，后续按同一调用体验与 Android 优先约束比较可复用执行器/适配层，而不是要求作者接受另一个复杂入口：

| 机制 | 已有能力 | 接入本项目还需核对的边界 |
| --- | --- | --- |
| Spring Data projections | 独立接口/DTO 投影、调用时指定结果 Class 的动态投影；部分存储模块可减少读取字段 | 原模型基于已知 repository/aggregate；普通 Kotlin 请求、多版本 Class、Android 依赖与可拆出的投影能力不能直接假定已适配 |
| GraphQL 执行模型 | 申请字段与参数、schema 校验、resolver 执行；读取逻辑可访问不同存储 | 逻辑 schema/根字段与插件来源目录如何生成和关联；caller/domain 多版本选择不由通用 GraphQL schema 自动提供；不要求作者手写另一份 SDL |
| Apache Calcite adapters | 将 JDBC、文件及其他数据源暴露为 schema/table，并承接关系查询、投影和优化 | 普通来源方法如何适配、是否引入本任务不需要的关系模型/SQL规划；Android 实际兼容与运行成本尚未验证 |
| JDBC / TypeORM | JDBC 提供连接、参数化执行及结果集；TypeORM 的 select/where 提供字段选择与条件查询 | 它们从已知连接/表/实体出发；能复用具体存储侧能力，但不据此声称已解决插件目录的自动来源选择或 Kotlin 类空间映射 |
| 现有 kotlin-reflect | 完整类型描述、属性访问和构造调用，无新增 Host 依赖 | 仍需自研覆盖、泛型替换与构造计划；保留为最小基线，不能拿通用反射当现成投影执行器 |

**执行路径核对（2026-12-26，只读证据）。** 本轮核对 GraphQL Java 26.2、Spring Data Commons 4.2.1、Calcite 1.42.0 的具体源码，不以 README 中的“Java/Kotlin 支持”直接证明 Android 接入。当前 Host 的 minSdk 为31；项目 JVM 字节码目标也不能代替 Android API/DEX 兼容验证。

- Spring Data 的 `ProxyProjectionFactory.createProjection` 明确要求 projectionType 是 interface，不能直接当作普通 Kotlin class 的结果构造器。其属性访问路径使用 `java.beans.PropertyDescriptor`，Android 公共 java.beans API 不提供该类；DTO 的 EntityInstantiators 默认又走 KotlinClassGeneratingEntityInstantiator，反射回退存在但不等于整条 Spring Data 路径已可直接装入 Android。故不推荐把整套 Spring Data 作为本项目默认运行时；这不否认其 repository 动态投影功能，也不证明任何独立模块都不可复用。[投影工厂源码](https://github.com/spring-projects/spring-data-commons/blob/4.2.1/src/main/java/org/springframework/data/projection/ProxyProjectionFactory.java)、[属性访问源码](https://github.com/spring-projects/spring-data-commons/blob/4.2.1/src/main/java/org/springframework/data/projection/PropertyAccessingMethodInterceptor.java)、[Android java.beans](https://developer.android.com/reference/java/beans/package-summary)。
- Calcite 的默认 Interpreter.CompilerImpl 直接建立 JaninoRexCompiler；因此“改用 interpreter”不能直接消除 JVM 运行时字节码编译。Android 的公开动态加载入口接收 DEX；若走这条默认执行路径还需计算表达式执行替换或编译/加载适配成本。只把 Calcite 当 planner、把执行完全下推给某个数据库是不同接入方式，不能拿它证明普通插件方法来源已经接通。当前需求尚未要求跨来源 join/聚合，不推荐为本批字段子集读取引入这套关系执行适配。[Interpreter 源码](https://github.com/apache/calcite/blob/calcite-1.42.0/core/src/main/java/org/apache/calcite/interpreter/Interpreter.java)、[JaninoRexCompiler](https://calcite.apache.org/javadocAggregate/org/apache/calcite/interpreter/JaninoRexCompiler.html)、[Android DEX 加载](https://developer.android.com/reference/dalvik/system/InMemoryDexClassLoader)。
- GraphQL Java 的核心可直接在进程内执行，不要求 HTTP 或 Spring；可以复用字段执行、参数/查询校验等能力。但默认 PropertyDataFetcherHelper 持有静态共享 PropertyFetchingImpl，其缓存 key 包含强引用 ClassLoader，value 保存 Method/Field 等。它按 loader 区分类型，不是同名类误混的问题；问题是使用默认静态 helper 路径可能将插件 loader 留在共享缓存中；每个捕获图另建 GraphQL 对象也不会自然隔离这份静态缓存。公开 clearReflectionCache 是全局清理，不能当作按 caller 捕获图自动释放；可选择自定义 DataFetcher、避开默认 POJO 缓存或隔离所有者，但必须计入适配成本。输出还需映射成调用者的实际 Kotlin class，strict 子集/nullability 与精确来源选择也不能省掉。故保留为查询执行器候选，尚不认定它比小型映射组件更省维护。[缓存持有者](https://github.com/graphql-java/graphql-java/blob/v26.2/src/main/java/graphql/schema/PropertyDataFetcherHelper.java)、[属性缓存](https://github.com/graphql-java/graphql-java/blob/v26.2/src/main/java/graphql/schema/PropertyFetchingImpl.java)、[执行模型](https://graphql-java.com/documentation/execution/)。

**组件级映射选型（用户已同意 Jackson 与现有 kotlinx 的分工，Android 实施与验证范围见 gl-c84.6）。** 选择 Jackson 2.21 稳定系列的 Kotlin module 作为结果构造与 JSON 树/流读写组件；实施时锁定同一发布系列的具体工件，不使用动态版本。来源选择、字段覆盖、精确类型身份和保留引用仍由 Host 承担。AndroidX 已承接 Room/SQLite；没有证据表明其数据库层能自动完成无注解普通 Kotlin 子集对象构造，不为“全部 AndroidX”而重新自研成熟 mapper 已有的构造能力。

与现有 kotlinx.serialization 的分工：它继续承担已有生成 serializer 的协议/模型和 JSON 能力，不全库替换。普通未标注的 `data class PlanHeading(val displayName: String)` 不会因调用 `serializer(typeOf<PlanHeading>())` 自动获得 serializer；官方入口查找生成/已注册 serializer，缺失会失败。若要求每个申请类型加 Serializable 或提供 KSerializer，会改变当前无注解、无逐子集注册的体验；由 SDK 生成则还需解决请求类型发现和第三方预编译模型，运行时通用 serializer 又把构造/反射责任交回自研。因此本次优先 Jackson 只承接该缺口，不因为 Kotlinx 能处理 JSON 就误算其已接过任意普通对象构造。若未来用户愿意要求模型具备 serializer，kotlinx 的编译期生成、多平台与既有依赖复用会成为更直接的选择；本次不擅自改变这一前提。[官方支持类型](https://kotlinlang.org/docs/serialization.html)、[serializer(KType)与contextual查找](https://kotlinlang.org/api/kotlinx.serialization/kotlinx-serialization-core/kotlinx.serialization/serializer.html)。

Moshi 1.15.2 的 Kotlin 反射适配和实例缓存较直接，但值类能力在本轮核对中来自2.0预发布；Jackson 稳定系列已有普通 Kotlin 构造、泛型与常见 value class 支持，因此优先后者。代价是更多依赖和配置接入，并非零自研；值类包裹 nullable、抽象多态类型等仍有具体边界，不能宣称任意 JVM 对象都可结构化保存。普通 Operation 的任意对象能力不受此 mapper 限制。Jackson 默认转换、默认值和 nullable 行为不充当覆盖判据；字段覆盖先成功，读取后的实际值也须符合已确认类型，再交给 mapper 构造。禁止把字符串转数字、null 转默认值或窄化数值当成匹配成功。

具体分工为：KType/生成来源 schema 给出逻辑属性路径、泛型和可空性；SQLite 只返回已选字段，私有实时来源只提取已选属性。适配计划关联逻辑属性与 mapper 的实际构造属性名，不能让 JsonProperty 等存储映射静默改写 contract 的字段身份；不可无歧义关联时具名 ProjectionFailed。选中字段以树/流交给 Jackson，在申请侧真实 Class 中构造结果；不对完整私有来源调用 convertValue/toJson 再裁剪。Host 写入正文可遍历本次声明数据字段，原始 codec bytes 不作为 schema 推断输入。不要从 JSON 值推断 null/空集合缺失的泛型信息。完整正文与子集查询使用同一结构映射事实，不能各用一份命名规则。

逻辑字段树与 mapper 输入表示明确分开：正文以 schema 的逻辑属性树为权威，适配计划除名字关联外还记录结构表示转换。普通对象为属性对象、集合为元素序列；Kotlin 单字段 value class 在逻辑 schema 中保留包装类型及其实际声明属性，在构造 Jackson 输入时按该目标类型的值类表示解包为包装值。这不是通用地删除名为 value 的属性，更不把 String 与任意值类判为同一合同。源/目标类型实际是否为 value class、包装属性及其完整类型来自类型事实；Host 正文写入、SQL 字段路径和构造计划共同使用这些事实，不能从序列化 JSON 反推 schema。

例如 `Name(val value: String)` 为 value class、`Heading(val name: Name)` 为普通数据类时，Host 正文和选中字段的逻辑树是 `{"name":{"value":"Alice"}}`；申请 Heading 的覆盖检查仍检查 name 的完整逻辑类型，SQL 读取 name.value 后，已确定的构造计划把这个节点变成 Jackson 所需的 `{"name":"Alice"}`，最后用申请侧 Name/Heading 的实际 Class 构造。私有来源分支只读取选中的 name 及包装 value，进入同一个计划，不先序列化整个返回对象。冻结保存逻辑值树，每次读取重复该确定映射，不能把 mapper 的临时输入树作为可被调用者修改的冻结权威。

构造计划须在执行业务或查询正文之前确认请求类型的表示可承接。若某值类包裹 nullable 使“null 包装对象”与“包装 null 的对象”不能由所选 mapper 区分，或自定义 JsonValue/creator 表示无法与逻辑字段无歧义关联，本批不猜测表示，也不临时扫描全对象重试；返回带具体类型/字段与表示原因的 ProjectionFailed（构造计划阶段），并不调用来源。仅 JSON 名称不同不需要作者补注册；任意自定义表示不在本次无配置映射收益之内。该边界只属于 Resource 结构化读取，不缩减普通 Operation 的类型能力。后续出现真实此类 Resource 消费者时再基于其语义接成熟适配，不能为了宣称“完整支持值类”预写另一套 mapper。


mapper 随本次捕获图/请求 owner 持有，无全局 plugin Class/adapter 缓存。Jackson 的 TypeFactory 默认实例共享类型缓存，单独 new ObjectMapper 不足以保证释放；接入必须显式配置独立 LookupCache 的 TypeFactory，并使用实际 Class/Type，不能只改 withClassLoader 后仍共享原缓存。KotlinModule 的反射缓存由其 setupModule 创建，随 mapper 保持同一可达性。并发使用的 mapper 在配置完毕后只读，不在读取中改变配置。冻结只保存已选不可变值/精确 revision 与必要类型材料，不能把活的 mapper 或源对象写进数据库。

实际收益是避免另写通用 Kotlin 构造、JSON parser/writer 与对象容器转换；仍需薄层 schema/覆盖、逻辑字段到数据库及构造属性的关联、参数绑定、精确选源和生命周期。不会删除 codec 的外部格式职责，也不会替代插件私有存储。依赖体积、当前 Kotlin/Android 工件组合及必要 keep rules 在原 Diagnose 构建里验证，不新建资格工程，不把 README 支持当作产品 PASS。SDK/Host 构建负责保留反射所需 Kotlin metadata 与模型成员，不把每个请求子集的手工注解/注册变成默认作者义务；不能以仅 debug 未混淆成功宣称压缩构建已验证。

来源：[Jackson Kotlin2.21说明](https://github.com/FasterXML/jackson-module-kotlin/blob/2.21/README.md)、[值类边界](https://github.com/FasterXML/jackson-module-kotlin/blob/2.21/docs/value-class-support.md)、[TypeFactory缓存与公开withCache](https://github.com/FasterXML/jackson-databind/blob/2.21/src/main/java/com/fasterxml/jackson/databind/type/TypeFactory.java)、[KotlinModule缓存](https://github.com/FasterXML/jackson-module-kotlin/blob/2.21/src/main/kotlin/com/fasterxml/jackson/module/kotlin/KotlinModule.kt)、[Moshi说明与版本](https://github.com/square/moshi)。Jackson databind 的 Android 文档版本表不完整，不能由 Java8目标推导所选新版本已在本项目验证。

**原位切换与必要验证。** 先在原 ResourceType、ResourceLibrary、ScopedResourceLibrary 与 FileResourceLibrary 接入类型事实、正文和 typed read，迁移 DiagnosePlanProvider/DiagnoseOperation 的真实类型创建；随后通过 Resource 读取扩展点及原 contribution/Host 选择链接入私有来源，Diagnose 原插件贡献真实读取实现；不修改 Operation 注解以增加 Resource 用途。删除旧 erased typed 创建入口及本链为完整 DTO 读回再取字段的接线，不建立新 data facade、SourceRegistry 容器或第二 object store；旧 codec read(type,ref) 仍承担原格式读写，不能因新 typed read 而取消其能力。已有共享物理账本仍只在其余消费者全部切走后删除。

必要验证只增补原 Diagnose 调用链：发布完整计划后只申请 PlanHeading；错误字段/nullable 不覆盖时不执行业务；String key 不得命中 Unit 入口；两个不同贡献均匹配时先歧义、显式 source 后只调用一个；继承泛型贡献保留实际 K/T；同名不同版本来源按已固定选择返回，并在禁用/撤出后保持该次捕获；typed snapshot 完成后改变/删除来源，晚读仍为原值，且修改一次返回对象不改变下一次结果。以未申请 getter 的计数/抛错区分真正子集读取和整对象序列化。Host 数据库分支关闭来源 codec/Provider 后仍能选取字段；选源歧义不能靠 first 消失。沿用已有测试并加入能区分行为的断言，不重复本批已通过的原始 bytes 生命周期测试。此处为验收设计，当前 typed 链均未运行。

**冻结与真实调用链推演。** 调用者通过 `snapshot<Requested>(key = ...)` 获取自动匹配来源后的 typed 内容快照；显式 ref 仅为可选定位形式，两者共用同一选源与读取规则。该快照与现有原始 bytes freeze/export 区分；快照的 `read()` 返回同一申请类型的新值，不要求作者提供序列化器。typed 内容冻结沿同一查询/读取计划保留实际不可变 revision 或物化本次申请字段，并保存确切来源与申请类型事实；需要应用层值树时复用已有不可变 PluginValue，不强制数据库结果再经过一套自研存储表示。若只捕获申请字段，之后要求未捕获字段时明确不覆盖，不回读 live 来源。每次由冻结值构造请求对象，不能让调用者修改一次返回对象就改写后续冻结结果。Host 可证明其原 revision 身份；私有来源的复制只证明本次读取值被固定，不伪造数据库事务 revision 或声称不同查询发生在同一事务。需要数据库一致快照的来源由其读取业务实际提供一致结果/快照；若其读返回对象还依赖 cursor、lazy getter 等晚资源，须在资源有效期间完成读取物化并由所属 owner 终结，普通方法返回后已失效的 cursor 不能被框架修复。无法得到所承诺冻结内容时明确失败，不以固定代码代替内容。普通实时 read 不强制经过 PluginValue，也不强制冻结。

具体输入采用 DiagnosePlanDocument(1, "Default checks", ["app-uid", "runtime"], "")，调用者申请自己的 PlanHeading(displayName: String)。默认请求 read<PlanHeading>(key = "daily") 从当前 caller/domain 的完整目录筛出输出覆盖且 K 接受 String 的贡献；示例只有 DiagnosePrivateReader 符合时捕获精确贡献/材料，通过既有 factory 构造并调用 read("daily")。两个贡献均符合则先返回 Ambiguous，调用者可用候选 source 显式重试；调用者不取得来源实例，也不以 ref 为默认前置。Host 分支同样由目录中的可读来源接收定位参数，目标直接在数据库选择本次 contract/revision 的 displayName 字段，不通过完整 DTO/getter 或 codec 读回所有内容，不把 Host 的存储实现暴露给调用者；已有精确 ResourceRef 的场景可以直接进入该分支。二者先分别证明 displayName: String 覆盖，读取后只投影该属性，在调用者真实类空间构造 PlanHeading("Default checks")；不读取 notes/checkIds 的 getter 作为投影步骤，不要求来源认识 PlanHeading。来源同名不同 Class 不能 cast，必须沿上述字段/构造计划。若请求多加 missingField，则在调用读取业务之前返回 NotCovered；如果来源的 displayName 是 String?，不能以这次恰好非空绕过覆盖判断。

请求执行计划捕获来源 A-v1 后，升级/禁用/逻辑撤出不改变该次选中的贡献及实际调用实例；来源引用固定 A-v1 的材料与代码身份，但不自行增加实例缓存。其晚加载材料沿原普通对象持有规则保留。若私有库随后变更，普通 live read 可以看到新内容；已完成 typed 内容冻结则继续返回原捕获字段，不再调用来源。验证在现有 Diagnose 真实路径对比这两者，不能用一次成功读回代证。原 DiagnoseSession 读取完整计划仍能申请 DiagnosePlanDocument；追加独立 PlanHeading 用法证明子集，原 Host Provider 保存/选择/导出链不由测试私造入口替代。

事实依据：[Spring Data projections](https://docs.spring.io/spring-data/commons/reference/repositories/projections.html)、[GraphQL execution](https://graphql.org/learn/execution/)、[Calcite adapters](https://calcite.apache.org/docs/adapter.html)、[JDBC 执行流程](https://docs.oracle.com/javase/tutorial/jdbc/basics/processingsqlstatements.html)、[TypeORM find options](https://typeorm.io/docs/working-with-entity-manager/find-options/)、[KSP 官方能力边界](https://kotlinlang.org/docs/ksp-overview.html)、[Kotlin 反射](https://kotlinlang.org/docs/reflection.html)、[Kotlin 构造调用](https://kotlinlang.org/api/core/kotlin-stdlib/kotlin.reflect/-k-callable/call-by.html)、[Jackson Kotlin 构造与配置](https://github.com/FasterXML/jackson-module-kotlin)。本轮按用户纠正将默认链改为 contract/参数驱动，撤回 b5aba7f9 的 ref 优先实施批准请求；用户已同意 Jackson 选型；最新纠正撤回 Operation 读取用途位，统一读取改由服务扩展点与 contribution 承接。ResourceType.of 与本节 ResourceReader<K,T>/key/source 的具体合同已获用户批准，按原 Host 与 Diagnose 链实施；批准、代码审查和实际 Android 证据见 gl-c84.6 的对应记录，不以本节设计正文代替验收。

公开 `ResourceLibrary` 从当前仅 `commit/read/freeze` 扩充为 type-scoped query/create/update(expected revision)/delete(expected revision)/freeze，并返回 typed success/conflict/missing/unsupported-contract/decode/validation结果。metadata含ResourceRef、type、exact contract identity、owner group、origin（package/import/provider/derived）、revision、object digest/length/media type、display metadata和provenance。用户资源按plugin group保存，不位于安装目录；package资源由manifest中声明的contract投影为只读revision并进入同一query视图。

codec、converter、matcher、CRUD hooks继续是普通exact contribution。codec声明支持的exact contract集合，Host只按`(caller, domain, contractId)`在支持者中选择实现；`ResourceType`只声明typed view接受的contract，不参与决定持久bytes语义。converter声明一个source contract和一个target contract，只在当前导入或显式转换命令点名时执行；Host不按media type、ResourceType、plugin version、加载顺序或converter可达图猜测转换。当前external import命令只接受一个source→target步骤；未来具名caller可以另行设计显式有序计划，而不是让Host自动寻路。Host负责transaction/index/path/revision；codec负责所声明contract的bytes↔T与validation，matcher只判断业务适配，hooks只做有界pre-commit normalization/observe。hook失败不能提交index。编辑package resource先复制出user-owned revision，再应用hook；安装bytes永不修改。

external resource importer与package importer复用`FixedInput`物理固定原语，但进入各自业务coordinator。importer冻结stream并读取调用方/manifest声明的source contract，先用声明支持该source contract的exact codec验证。目标type直接接受source contract且未经过插件选定处理时，提交的Resource revision直接引用该不可变原始对象，不由Host自动decode→encode改写；不同contract的当前命令必须显式选择一个source→target converter，输出由支持target contract的exact codec解析/验证，并把derived target object与不可变source provenance object作为同一Resource transaction发布。成功后metadata同时记录source/target contract、两个digest与原始名称；不得只保存处理结果。Host将payload按实际bytes保存在不可变对象文件中，序列化索引仅保存引用和描述事实，不序列化业务对象替代原始内容。插件如何解析、规范化或转换由插件决定，既有hook的Accept(value)仍生效；Host不根据contract相同或是否存在hook限制对象数量，只有实际固定bytes相同时才可复用物理对象。source admission、conversion或target validation失败均不发布revision，固定输入按同一recovery ledger回收或登记，AttackSession已有选择保持不变。

**显式 converter 的原位导入接线。** `PluginDataRuntime.importResource` 只接受原命令中的 converter 精确引用，不再要求调用方额外拼 `converterFacts`；后者没有现行静态事实输入，原来仅由测试手填。Host 从已捕获图核验选中 publication 的身份与实际 ResourceContractConverter 类型，取得实例并比较 source/target contract 后才打开平台导入源。缺失或错类型返回 RESOURCE_CONVERTER_NOT_ADMITTED，contract 不符返回 RESOURCE_CONVERTER_CONTRACT_MISMATCH；不搜索转换图、不回退其他实现。后续 source validation、转换、target validation、原始 bytes 保留和 Room 发布继续走原协调器，未增加作者声明、公开参数或并行导入器。旧 AdmittedResourceContractFacts 的最后一个 Converter 中转已删除。 实现提交 cd9afe15；作者自检与非作者 optional_operation_code_review 定点审查无阻断。真实 Diagnose 的 resourceImportUsesSelectedConverterWithoutCallerFacts 经原 AndroidPluginDocumentIo/Content URI 验证错误选择在打开入口前失败、成功转换与原始 bytes 保留，Mondrian API36 R8 最终1/0/0/0（2026-12-27 10:12:36）；首次构建因数字后缀文件污染失败，清理后同目标42秒通过，源码未改，未重跑此前通过场景。原始日志为 shared/build/diagnose-selected-converter.log 与 shared/build/diagnose-selected-converter-clean-generated.log。

每个committed Resource revision的metadata是其content object与可选original-source object的durable owner。未改写内容的直接导入可共用同一object ref；插件处理后的content指向实际输出object，original-source指向原始source object并记录source contract/digest，即使两者contract相同也不强制共用。update从前一revision继承original-source provenance；copy-on-edit或跨记录复制共享同一immutable source ref并新增自己的content ref，不复制或丢弃source。delete只先删除metadata可见性；object GC/recovery从所有committed revisions、共享copies、package projections、prepared/commit ledgers及active frozen/export snapshots计算传递闭包，最后一个metadata owner和lease都消失后才可回收source或target。显式删除全部引用后的回收不违反保留承诺；只要任一derived revision/copy仍存在，原始bytes必须仍可打开。

<a id="ordinary-codec-static-binding"></a>

#### 普通 codec 的静态支持与原绑定接线（已批准并接通）

**接线前缺口与批准边界。** 路线图步骤7的普通 Resource 读写此前由 `ScopedResourceLibrary.resolve(codecPoint)` 请求 `ContractAwareExtensionArea`，但当时 `StandardBindingPlan.contextFor` 只提供普通扩展与 ResourceReader；旧 `admittedResourceContractFacts(properties)` 已无现行事实输入。包 Resource 和迁移的 canonical 接线通过，不代表该普通入口已通过。现有 `ResourceCodec.supportedContracts` 是可执行任意 Kotlin 的运行期 getter，不能在不构造业务实例时获得完整支持集合。补通原选择链属于已批准实施；以下要求普通 codec 作者补静态支持事实，是本次唯一新增的作者合同差异。用户已明确批准并实施审查版 1984e4d2，现已在原 StandardBindingPlan 的 select 中补 contract 筛选，并让原 Context 实现 ContractAwareExtensionArea；旧 properties 解析及失去消费者的 Codec 事实已删除，该批保留的 Converter 事实已在后续显式导入收口中删除。

作者仍写原 contribution 与 supportedContracts；仅通过 codecPoint 参与 Host 自动选择的普通 codec，在唯一 SDK 的现有 data 块声明支持：

```kotlin
androidPlugin {
    data {
        canonicalCodec("plan.v1", "plan.canonical-codec")
        codec("plan.v1", "plan.alternative-codec")
    }
}
```

`codec(contract, contribution)` 指向同 bundle 已生成的 typed ResourceCodec contribution，允许多个 publication 支持同一 contract，禁止同一 publication/contract 对重复或字段损坏；一个实现支持多个 contract 时分别声明。`canonicalCodec` 已同时提供该对的支持事实，不要求作者重复填写 codec。canonical 静态声明仍按现有普通 codec 支持事实处理，不为框架 JSON 包资源选择解释器，也不恢复已删除的迁移协议；上述两个实现都符合普通调用条件且未精确选择时，结果仍为冲突。直接使用 `ResourceType(codec = instance)` 的原路径不增加声明要求。

数据事实仍合入最终 bundle 的同一 declarations 目录，由原打包校验、Host catalog 和 StandardPreparationInput 捕获；不增加注解、注册器、容器或另一套发现目录。普通 codec 的支持声明与 canonical 指定分别表达“能处理”和“迁移/包解释选谁”，Host 规范化为同一 publication 的支持集合。运行期 getter 保留：只有唯一选中后才构造原 factory，并核验请求 contract 的实际支持；不要求 getter 的全部集合与静态集合逐字相等，也不把运行期额外能力自动加入静态发现集合。缺少相应静态事实的旧普通 codec publication 需要补声明才能走自动选择路径，不能把未知支持集合默认为不支持并伪造唯一候选。

**原位替换。** 原 StandardBindingPlan 保留 caller/domain 的未裁剪精确候选，对 codecPoint 请求先按静态 contract 支持过滤，再应用既有精确选择与唯一性判据；不能在已被扩展点基数裁剪后的 routes.extensions 上后滤。显式选择不支持请求 contract 时失败，不回退其他实现；候选不唯一或本次选择所需元数据不完整时，不构造任何业务 factory；已有精确选择时核对选中者的身份、支持事实与类型，不把无关候选的未知支持升级为全局阻断，损坏目录和类型图仍按原规则失败。普通 extensions/构造注入仍执行原扩展点基数规则，不通过此路径改成按发现顺序取第一。捕获后不读 live 目录、不重选新版本，实际 Class 身份校验与原材料保留继续使用现有图。接通后删除无消费者的旧 properties 事实解析，保留必要的原 contract-aware 消费入口，不另建并行 binding runtime。

**必要验证范围。** 只在真实 Diagnose 中补一个对应场景：实际 codecPoint 普通创建/读取成功；同 contract 多候选无选择时冲突且零业务调用；精确选择不支持时无 fallback；未知支持不伪造唯一；选中实例 getter 否认已声明支持时失败且不重选；捕获后管理选择改变仍使用原实现。使用现有 bundled 打包、Host 与设备测试链，按实现差异补充静态声明校验；不重跑已通过的包 Resource、存储恢复或 native 场景，不建独立资格工程。上述场景已沿真实 Diagnose 与独立 plan-provider 产物验证：2026-12-27 Mondrian（b4541958，API36）R8 单一定点用例 `ordinaryCodecBindingsFilterBeforeConstructionAndStayFrozen`，1 test / 0 failures / 0 errors / 0 skipped，XML 时间09:58:07，构建56秒。原始日志 `shared/build/diagnose-ordinary-codec.log`；没有重跑此前包 Resource、存储恢复或 native 用例，不代表步骤7全部完成。作者自检及非作者 operation_binding_design_review 定点审查完成（2026-12-27，阻断0）；OpenSpec strict 和文档 diff-check 通过，用户已于本轮批准新增声明责任；实现提交11f35328，非作者 optional_operation_code_review 定点代码审查无具名阻断。该局部结果不替代其余 Data/Provider 或后续 Container 判据。

#### ArtifactStore 与 Exporter

将当前含UI语义的`ArtifactManager.import()/export(): Boolean`拆开。公开`ArtifactStore`只负责observe/ingest/open/snapshot/delete/pin，使用stream而非ByteArray，`ArtifactRecord`增加size、digest、owner、retention和availability reason。平台picker产生的source由`ArtifactImportCoordinator`固定后交store；它不在PluginContext中假设Android picker。

**标准包内 Artifact 接线。** 唯一 SDK 的既有 `data` 块提供 `artifact(id, resource, kind, displayName, mediaType)`，引用同 bundle 已经通过 `content.file` 声明的文件，不让所有普通文件自动成为 Artifact，也不重复注册业务实例。最终打包核对文件声明与实际 entry，Host 目录核对字段和唯一 id；数据事实随原 StandardPreparationInput 固定，DataRuntime 打开时仅投影已捕获的 eligible Feature/bundle 声明。Artifact 身份包含精确 Feature 安装、bundle 内容与声明 id，仍进入原 ArtifactStore（现由 DataDatabase 持久化）；打开某个图不删除另一图的目录记录。实际 store/snapshot/reader 持有其可能晚读的材料，管理撤出或 close 不使已交付普通对象失效，不依赖弱引用保持包内 bytes 可用。本段只接通代码 bundle 内显式 Artifact；纯 data-only kind 的分发准入仍属于路线图步骤9，包内文件经 codec 投影成结构化 Resource 尚需接通，不由本项代证。


<a id="packaged-typed-resource"></a>

**包内结构化 Resource：已批准并接通。** 接线前 `FileResourceLibrary.projectPackageResource` 只有旧单元测试调用，且只保存 bytes；本批已原位替换该路径，独立于此前包 Artifact 的证据。本段细化已定的包 Resource 只读、copy-on-edit 和字段子集读取目标；作者自检及非作者 operation_binding_design_review 定点审查完成，阻断0。用户已明确“批准并实施”审查版 `bfdfc516`，授权新增声明形式、捕获视图可见性及正文/文件分开回收规则；实施证据另记，不以批准代替通过。

唯一 SDK 的 `data` 块提供 `resource(id, resource, contract, displayName = id, mediaType = "application/octet-stream")`，引用原 `content.file` 中的 UTF-8 JSON 对象文件；按下方步骤9用户纠正，由框架直接读取，不需要 canonical codec。不增加 ResourceSource 注解、注册器或作者工厂；调用者请求的字段类型仍来自其实际 Kotlin 类型。作者只为已存在文件增加一行 `resource("default-plan", "plan-file", "diagnose.plan.v1")`；调用者仍用原 `resourceLibrary.read<Heading>(key)`，需要修改时用原 copy/update API，不要求先找来源实例。插件自定义格式的显式 codec binding 仍按原 caller/domain 规则；包内结构化正文不参与 codec 选择。

捕获目录核实同 bundle 文件、唯一资源声明及 JSON 资源声明；静态捕获不执行业务 factory。普通 Context 首次取得 ResourceLibrary 时，才读取捕获材料、由框架解析 JSON，并在原 Room 库发布 bytes、结构化正文与精确包来源。JSON解析失败不发布声称可子集读取的记录；解析与映射不占用数据库事务，准备结果再按原短事务发布。ID 包含精确 Feature 安装、bundle 内容、声明 id/contract；schema 和正文不可跨版本按名称复用。不新增独立 package store，原 `projectPackageResource` 被此完整路径替换。

**可见性与保留。** 同 owner 的多个冻结图共用物理库，因此不能把所有曾投影的包版本都当作当前调用者候选，也不能靠打开 v2 删除 v1 记录。包视图由真实 Context 的精确 module/Feature 身份及其冻结声明形成，纳入该精确 Feature 的实际包资源，并按下方用户纠正加入本次 eligible 纯数据 Feature 的显式 Resource；不把同 owner 的其他版本或其他代码 Feature 的私有资源混入。包记录默认不进入共享用户目录，仅由该视图的精确记录集合参与 query、字段匹配、旧 bytes read、显式 ref、copy/update 和导出；新视图拿旧 ref 也不能绕过可见范围。旧 source/snapshot 持有原视图，仍沿原范围使用。普通 user/derived 记录保持原规则。

每个实际持有包视图的 library 使用现有 Room retention 保留精确内容，snapshot/reader 继续独立保留，不增加第二套计数器。原引用计数查询须区分：package 的历史 entry/revision 本身不是永久物理文件根；user/derived 持久引用照旧。发布或复用具体内容、核验非 DELETING、取得 view retention 在同一短事务原子衔接，业务 decode/validate 仍在事务外。管理禁用/撤出不改变已交付视图，新捕获图没有该包便不再列出。

**再次捕获与回收边界。** 保留该不可变 revision 已经确定的 schema、逻辑正文及原 bytes 摘要；实际保留结束只允许回收文件内容，不宣称逻辑正文也被删除。再次捕获同一精确包时，若物理文件已回收，从现有材料 owner 保留的包文件重建 bytes，核对原摘要，在原事务重新关联内容并取得 retention；复用已持久化正文，不重新调用 codec 改写同一 revision。恢复不能拿已进入 DELETING 的 objectKey 直接复活。这样不要求 codec 是纯函数，也不新增通用缓存。逻辑正文随 Resource authority 持久保存是本次已确认的成本；若未来需要连正文一并回收，重解码只能形成新的内容 revision 或明确失败，属于后续另行取舍，不冒充本批已经覆盖。

包记录不可原地编辑或删除；copy-on-edit 成为原 user/derived Resource，拥有自己的持久内容与 provenance，不随原包退出而消失。Resource 业务 migration 不原地改写只读包记录；由新包声明新内容，用户副本仍参与原 migration。原始包 bytes 在首次投影后保留，不能用 codec 重新编码结果冒充它。纯 data-only kind 仍属于后续路线步骤9。

必要验证只扩展真实 Diagnose：同包 v1/v2 提供不同正文；新旧捕获图各只匹配自身包记录，已有用户副本仍可见；撤出并删除原安装后旧对象可首次读取、copy-on-edit 和快照晚读，包原文不被更改；无保留文件内容按原回收路径处理，保留正文后重新捕获能重建精确内容；新视图不能靠显式旧 ref 绕过范围，迁移只更新用户副本。codec 首次拒绝时无可见成功记录。复用最近已通过的 Room 升级与通用迁移恢复证据，不新建资格工程，也不把“schema 存入了数据库”算作上述完整链通过。

**步骤9用户纠正（2026-12-28，已批准实施，代码 e097e42c）。** 撤回 c177d774 的跨 Feature canonical 选择、解释身份／configuration 指纹草案；相关审查只属于已撤回方案，不作新方案门禁。结构化 Resource 直接由框架处理，自定义格式由插件自己的 Operation／contribution 负责转换，不为纯数据包要求业务类、codec 依赖或注册实例。`data.resource` 引用 UTF-8 JSON 对象文件和原 contract，框架使用现有 Jackson 解析，将正文交原 Room 存储，原 bytes/包身份/revision/retention/copy-on-edit 规则保持。删除包资源路径的 canonical 查找、实际 codec 类型核验及 factory/decode 回调；普通显式 codec 在仍有真实消费者的自定义格式路径保留，不因本项全局禁用。

无声明源 Kotlin 类型的 JSON 正文在现有 schemaJson 列保存 JSON null，表示没有源 KType，不推造 Kotlin 类或新增 schema 管理层。每个候选先经原 SQL 请求字段投影，再用原 ResourceDataMapping 按请求 KType 验证（包含整数范围、小数／整数及 enum 成员），覆盖者才参与自动来源选择／歧义判断；未申请字段裁剪，缺失字段失败，显式 null 只覆盖 nullable 请求，不隐式填默认值。Container 沿原捕获正文及投影链使用同一规则，不在 worker 重新选择包。

普通代码 Feature 的私有包视图保持；本次捕获中 eligible 且全部 bundle 已知无业务声明、bytecode/native 的纯数据 Feature，其显式 Resource 纳入捕获域视图。未知目录不视为空，普通文件不自动发布。来源保留精确数据 Feature/bundle/id，禁用／撤出只影响新视图，旧快照和已开流继续持有原材料。没有 canonical 选择，因此不增加解释指纹、配置跟踪、依赖解析器或迁移协议。框架 JSON 包记录使用固定 pkg-json 格式前缀，避免复用旧 pkg 记录中插件解码的正文；不重写旧记录／用户副本，旧快照保留。这个固定表示格式不随 caller 配置变化。

必要验证只改真实 Diagnose：纯数据 JSON 经普通 Operation 申请字段子集，不覆盖请求的其他 JSON 不制造歧义；现有包资源用例保持精确双版本视图、旧 ref 拒绝、原 bytes、copy 与晚读取，codec 调用期望改为零。2026-12-28 原 Diagnose 两项受影响用例在 API36 通过（2/0/0/0，21:21:25），原始结果 shared/build/outputs/android-runtime-qualification/data-only-json/junit.xml，日志 shared/build/diagnose-data-only-json-snapshot.log。随后仅复验新增纯数据方法，验证高精度十进制不截断、嵌套未知字段裁剪及原晚读取，最终1/0/0/0；结果 shared/build/outputs/android-runtime-qualification/data-only-json-precision/junit.xml，日志 shared/build/diagnose-data-only-json-precision-reader.log。随后补齐动态 JSON 候选的实际标量兼容检查，同一方法加入字段齐全但 Int 越界的竞争文档；最终单项1/0/0/0，结果 shared/build/outputs/android-runtime-qualification/data-only-json-candidate-types/junit.xml，日志 shared/build/diagnose-data-only-json-candidate-types.log。最终补齐浮点保值与 construct 的一致性，同一场景同时排除 Int 越界和 Float 无法保值的竞争源，API36 21:29:13 单项1/0/0/0，最终结果 shared/build/outputs/android-runtime-qualification/data-only-json-scalar-match/junit.xml，日志 shared/build/diagnose-data-only-json-scalar-match.log。所有复验均由本批实际修正触发；未重跑已通过的旧包资源方法或 Container 矩阵，不宣称步骤9整体完成。

**实施证据（2026-12-27，`db28c353`）。** SDK 声明经最终 bundle 和原目录/capture 接到真实 Context；使用精确 Feature 的 canonical codec 类型与原 factory。原 FileResourceLibrary 的首次投影在事务外 decode，事务内发布正文、内容和 view retention；各读写入口按同一视图过滤，用户副本共享的原件由自己的持久引用持有，迁移输入/提交均排除 package。原 DataDatabase 只扩 DAO 查询，不新增数据库或 schema；正文保留、文件引用及重建沿原表和 DataContentRetention。没有第二套包仓库或通用引用计数。

物理 Mondrian `b4541958`（23013RK75C，API36），R8 开启，原 `:shared:connectedAndroidDeviceTest` 仅运行 `DiagnoseCallerRuntimeDeviceTest#packagedResourcesKeepExactViewsAndRestoreFilesWithoutDecoding`。最终 `shared/build/diagnose-package-resource-room-observation.log` 为 BUILD SUCCESSFUL 27s，connected/androidMain XML `2026-12-27T09:40:25`：1 test / 0 failures / 0 errors / 0 skipped。实际覆盖初次 codec 拒绝后零发布、无 ref/无 key 字段子集选源、String key 同时匹配既有私有贡献时保留 Ambiguous、双版本视图及显式旧 ref 拒绝、撤出且删除完整旧安装目录后的首次读取、copy 和用户副本迁移、包只读原文、实际释放第二视图后的文件回收，以及 decoder 禁用时同 ref/原正文、新 objectKey 恢复。该次观察到 GC 回收，不承诺确定回收时限。源码独立审查无阻断；没有运行全套单元、Container、data-only 或其它无关门。

过程中的失败分别来自测试删部分安装文件后继续扫描、误把 String key 多来源歧义当成功、测试另开原生 SQLite 观察连接与 Room writer 撞锁。两次连续补充门失败后按规则转 debug：观察改用同一 DataDatabaseHandle/Room 事务，保留原断言，再定点通过；未降低生产安装校验、选源或并发语义。真机证据来自当前工作树，提交排除了已有 JavaCPP 与其它混合改动，不宣称独立干净 checkout 全量通过。

`Exporter`是普通exact contribution或Host built-in sink adapter：输入只能是冻结的ResourceRef/ArtifactRef/run result descriptor，输出到调用方明确选择的平台sink。Resource导出命令显式选择`CURRENT_CONTENT`（默认）或`ORIGINAL_SOURCE`；converted revision的前者输出target contract bytes，后者输出保留的source contract原始bytes，direct/non-imported resource只有存在对应source时才接受后者。`FrozenExportSource.Resource`记录所选view、contract与digest，`ExportCoordinator`在整个写出期间同时持有revision metadata和所选object lease，避免delete/GC竞态。它记录source identity、exporter identity、destination fact和partial/failure；Exporter不拥有或删除源。输出失败返回infrastructure result，不改写OperationOutcome。Android MediaStore/SAF写入是adapter；视觉选择留给UI。

#### Migration

**标准发布入口的细化（既有批准范围，已接入标准 Resource 路径）。** 唯一 SDK 把包级 data facts 合入最终 bundle 目录，`PluginManager.migrateResources` 由精确目标安装解析迁移声明并复用原协调器；手工拼装 descriptor/authority/runtime factory 的旧 Manager 入口已退出。旧 manifest 的 migration 字段不能代替当前 Feature/bundle 路径的真实消费者。此处落实已定的 canonical codec、精确目标闭包和三段迁移决定；运行证据和未覆盖判据记在 gl-c84.6，不把局部成功等同所有迁移种类完成。

作者沿唯一 SDK 的现有 `androidPlugin` 配置声明包级数据事实，不增加 Operation 用途位或专用来源注解。最小写法如下；这是既有 canonical codec、静态声明与三段迁移合同的实施细化：

```kotlin
// Kotlin：仍是普通贡献，稳定 id 用于包级事实引用。
@Contribution(id = "plan.codec")
object PlanCodec : PlanCodecContract { /* 原 codec 实现 */ }

// build.gradle.kts：沿现有唯一 SDK 配置入口。
androidPlugin {
    data {
        canonicalCodec(contract = "plan.v1", contribution = "plan.codec")
        resourceMigration(
            id = "plan.v0-v1", scope = "plan", from = 0, to = 1,
            implementation = "plan.migration",
            sourceContract = "plan.v0", targetContract = "plan.v1",
        )
    }
}
```

`plan.migration` 引用同包已发布、可赋值给 `PluginDataMigration` 的普通实现；它可继续作为普通 Operation 或已有扩展点的 contribution 发布，不新增第二个 migration 实例容器。配置中的名称只定位本 bundle 内生成 publication id；打包器核对唯一性、kind、完整实际服务类型事实、重复 contract owner 与 from/to 合法性后，写入同一声明目录的包级 data facts。canonical 的 contract owner 就是发布该声明的精确 bundle；不同版本分别拥有自己的事实，在目标闭包中选择，不能全局去重同 contract 或取最高版本。生成数据类型事实复用现有泛型/schema分析，补入原 definition provider，不能在发现阶段构造 codec 或执行 `supportedContracts` getter。静态 canonical 声明明确该 codec 支持该 contract；Prepare 构造后还须核对真实 supportedContracts，差异即失败。

取舍：不从codec getter或迁移函数体推断静态声明，因为这会执行业务代码或要求额外表达式求值器；不新增专用annotation，因为现有SDK配置已承接包级files/localization事实。data DSL只补此类包级事实，不成为另一个运行时注册表。打包阶段读取KSP原声明，校验DSL引用后生成最终bundle内同一份declarations.json；Feature/catalog投影只能读取该最终bundle，不能继续取合并前KSP副本。Host持久记录由精确bundle digest绑定最终事实，解析缺失/重复/未知版本必须失败，不能静默忽略后降成手工descriptor。

Host 命令目标为 `migrateResources(targetInstallation, migrationId)`：调用方只点名精确目标安装和迁移声明，不传 codec、authority、runtime factory 或手工幂等 key。Manager 从该安装的精确依赖闭包解析唯一迁移声明、目标 contract owner 与 canonical codec，产生内部 resolved descriptor，并串起原 Resource authority 和原 RuntimeSet；现有公开 `PluginMigrationDescriptor.targetCodec` 移出作者合同，exact codec ref只属于Host解析结果。现有其它 descriptor字段作为执行 context的只读事实保留。migration-only RuntimeSet 的普通构造依赖也必须来自本次冻结的精确依赖/配置图；缺失或歧义具名失败，不借用任意 domain、全局 provider 或最高版本补齐。命令不隐式启用/切换 domain，也不在Prepare前改变已提交scope authority。Freeze记录Manager真实目标安装/依赖闭包的可用性与目录revision，以及Room现有scope authority、schema version和输入revision；Commit重新读取这些事实并CAS，不能用一个总是返回捕获值的selectedIdentity回调冒充live核验。并发命令针对相同旧scope authority时只允许一个提交，其余STALE；命令取消或目标卸载请求阻止尚未提交的迁移，已交付普通对象的可用性不受影响。成功的新目标身份写入同一个Room authority事务，不依赖跨文件写回才使新数据可见；失败保留旧authority和domain选择。幂等身份由owner/scope、from/to、声明id、目标安装及声明工件digest形成，scope authority校验实际fromVersion；失败重试不重新生成语义不同的迁移身份。

typed Resource的迁移同时更新结构化正文。Prepare使用冻结codec的实际完整T解码副本并验证，原输出bytes保持不变；用同一映射组件建立目标schema/逻辑正文。目标类型信息来自原生成provider的纯事实，不按已返回对象的运行类或旧revision schema猜测。已有typed输入缺少目标类型事实时具名失败，不能成功迁成不可查询内容；原bytes-only资源继续按其已声明的bytes能力处理。准备正文在原Room中与prepared object精确身份关联，Commit在原revision事务中一并发布正文、schema、content/original-source引用及schema version/commit marker。失败或重启沿原prepared object回收同属准备态的正文，不另建旁路文件账本。旧revision以及已经物化的snapshot不被修改。

本批实施顺序是同一目录的打包/生成事实 → Manager命令与精确解析 → 原authority/runtime/Room迁移接线 → Diagnose实际命令。可删的是要求调用方拼接descriptor/codec/authority的入口及相应旧专有manifest迁移发现路径；原三段协调器、selection与输入revision CAS、持有材料、失败/取消、幂等marker和恢复职责继续复用。共享Artifact/固定输入存储不随本批迁仓。必要验证只扩展真实Diagnose链：成功后正文子集和导出bytes同属新revision；重复命令不重复执行；准备失败或选择/输入revision改变不覆盖旧authority；既有snapshot保持旧值。进程死亡恢复仍按原独立判据，不能由正常关闭或两例通过代证。

**Settings／Storage 按隔离域与数据代隔离（用户已批准并要求实施）。** 此处是插件持久状态，不是 Host 构造／选择运行图时捕获的 configuration。持久 Host domain 是数据隔离边界；同域内保留独立的新旧数据代，不把版本、执行会话或数据代当成新 domain。Resource 仍使用原 revision、输入 CAS、快照与引用保留规则，不随本节分库或改变迁移语义。

普通 Context 与迁移／恢复共用域、Feature family、bundle family 的精确目录计算。域标识经确定性摘要进入原 plugin-context 根下的 domains 目录，不能以用户字符串直接拼路径；作用域身份由 Host 派生，插件作者不手填内部 scope。Settings 在原目录锁内恢复并读取已提交 authority 的 dataFile，再按实际物理代路径获得 DataStore；Storage 在 Context 创建时捕获 activeRoot，后续同一对象不回读 live authority 切代。旧 DataStore、旧 PluginStorage 和已交付 Path 继续使用旧代，新建 Context 打开当前代。Host 不能撤销普通句柄，也不以管理 close／禁用使旧对象失效；有旧使用者时不删除旧代。

迁移在原包级 data 声明与原三段协调器上增加 settingsMigration／storageMigration，均只声明 id、from/to 与已有实现 publication；Host 命令显式接受目标安装、hostDomainId 与迁移 id。实现与依赖由精确目标图捕获，业务 Context 使用真实目标域而非临时迁移名称。迁移幂等身份含真实域及目标工件，不同域不能互相命中成功记录。Settings 复用 PluginSettingsMigration.migrate(Preferences) 和 DataStore 的 protobuf 读写，作者不手工序列化；Storage 复用 PluginDataMigration 的固定输入副本与输出文件。Resource canonical codec 不参与这两类迁移。

新代只包含捕获输入经过迁移后的结果。捕获完成后旧对象继续写入属于旧代，不合并到新代，也不以旧代内容发生后续变化为提交冲突；Commit 仍须 CAS 作用域 authority／generation 与真实目标可用性，禁止两次迁移覆盖彼此。捕获阶段遇到读取或一致性检查失败可失败重试，不声称普通多文件复制提供任意外部写入下的原子文件系统快照。Settings 使用 DataStore 支持的完整文件快照；Storage 复用现有复制及捕获结束一致性校验。准备失败、取消和 authority 冲突均不切换当前代。旧代保留与主动迁移不等于永久自动历史归档；当前没有可证明所有外部 Path 使用已结束的回收信号，不自动删除旧代或伪造 GC 保证。

原位替换范围：Context 的无域 Settings 定位、Storage 每次访问重新选代、标准迁移中旧内容 fingerprint 的 Commit 阻断；目录计算、命令和启动恢复必须使用同一权威路径。沿用原 staging／authority 原子发布、准备提交转交、恢复账本与普通 factory，不另建并行迁移器或对象仓库。未切换且仍有真实消费者的共享存储职责不随本批删除。

必要验收放在真实 Diagnose：同插件两域各自数据；域 A 迁移后新对象读新代，迁移前的 DataStore／Storage 对象及 Path 仍读写旧代，域 B 不变；捕获后旧写入不流入新代也不阻止该次提交；重复命令幂等，失败保留当前代；通过原 Host 重建入口恢复。Resource 既有场景保持原合同，不增加独立资格工程或重复全套门禁。

下述 canonical codec、source/target contract 校验步骤仅适用于 Resource；Settings／Storage 按上方专节处理。Resource/settings/storage migration descriptor明确owner scope、from/to version、idempotency key和实现exact ref；Resource scope还必须声明source contract与target contract，但不额外公开一个target codec ref。migration implementation读取source-contract inputs并直接输出descriptor声明的target-contract bytes；Resource migration不隐式调用import converter。每个contract owner artifact/module在静态generated descriptor中唯一声明canonical codec。显式update/selection命令先确定target plugin version及其exact dependency closure；Freeze从该closure定位target contract owner和唯一canonical codec，验证其静态support fact并冻结exact refs。caller/domain自定义codec可以继续解析同contract，但不参与group-wide authority migration selection；因此scope跨多个Attack domain时无需逐domain挑validator，也不会因各domain绑定不同supporting codec而猜测或分裂migration。canonical缺失、重复、不在target closure或不支持target contract均在Freeze前/中fail conflict。`PluginMigrationCoordinator`采用三段式生命周期，Manager只在显式选择/更新命令要求时启动：

1. **Freeze（Manager锁内）**：读取显式命令选定的target plugin version/dependency closure、当前scope authority/input revisions和generation，依据已admit的contract owner generated descriptor/manifest static facts解析并验证唯一canonical target codec，取得migration implementation、contract owner与codec的exact installation lease及全部input object leases，把selection/closure、exact refs、support fact与expected availability写`MigrationLedger(PREPARING, expected...)`；锁内不构造或调用插件对象，然后释放`PluginStoreTransactionLock`。
2. **Prepare（锁外）**：在具名、可取消、有deadline的migration-only `PluginRuntimeSet`/module ClassLoader和`PluginContextScope`中构造冻结的exact migration contribution，读取source-contract snapshot并只写声明为target contract的prepared Host objects。插件代码执行期间不持有全局store lock；它不能直接改selection/index/authority。每个output由冻结的target codec完成解析/validation；unsupported contract、错误source/target或decode失败不能进入PREPARED。成功后验证contract/schema/digest并把ledger置为PREPARED；失败/取消/close异常进入唯一failed fact并清理或登记outputs。多输出由output id与冻结input id一一对应；缺失、重复或额外id均失败，不发布部分集合。
3. **Commit（Manager锁内）**：重新读取target selection/dependency closure、scope generation、input revisions、migration implementation availability与canonical target codec exact availability/support fact，以expected值CAS。全部相同才原子发布新metadata/authority和幂等key；任一改变则记STALE并不覆盖新状态。随后锁外关闭runtime/context/leases，pending uninstall才能继续物理删除。

startup recovery对PREPARING/PREPARED ledger只做确定性处理：已存在完整commit marker则完成幂等发布；否则把未引用prepared outputs回收/登记重试，不重新执行插件代码。相同idempotency key重复请求返回已提交facts。多版本并存时不全局扫描、不按最高版本猜测迁移。测试覆盖prepare中selection改变、input revision改变、卸载请求、process death、close failure和重复key。

<a id="host-runtime-kinds"></a>

### 5. 所有插件种类都由现有 package/module/capability 组合表达

#### data-only/profile

manifest module必须显式区分是否含JVM/code registration。仅含`data/resource/i18n`的module由catalog投影到Resource/Artifact，不进入`PluginModuleRuntime`、不要求generated module class，也不创建ClassLoader。若同package另有code module，只加载该module。data-only的依赖、target、selection和provenance仍与普通安装一致。

#### Extractor

Extractor 不新增 Host registry 或专用接口；提取能力以普通 Operation 发布，统一服务聚合可用原 contribution／extension point。调用者使用原构造注入或 `operations.resolve<T>()`，精确选择仍由既有 caller/domain binding 决定；文件类型不能替代有歧义时的精确选择。真正 Extractor 算法及其设备证据属于具体插件任务，本步骤仅闭合普通 Host 承载。

#### Custom

按现行“先绑定普通对象再使用、Operation 只做本地调用”的已批准合同，Custom 调用者也使用同一注入／resolve 路径，直接调用普通方法并接收原返回值／异常。域内选定的具体版本随捕获图固定；禁用、撤出或 runtime close 不撤销已被调用者持有的普通对象。不额外套 PluginProxy、OperationValue、dispatcher、调用关闭门或自动 Container；调用者明确需要跨进程时使用独立 Container 能力。

本段取代旧 PluginInstallationRef／PluginProxy 动态中立值分发要求，与 felix-connect-plugin-runtime 的已批准普通 Operation 语义一致，不恢复已删除 API。尚未选择的 Lua/JS/WebUI 引擎及其动态语言适配不在本批，也不以本地 Kotlin 对象调用证明这些引擎已经可用。

**普通 Operation 既有能力验证记录（dc0f526c，不计作新增 Extractor／Custom 功能）。** 使用真实 Diagnose 的普通具体类 Extractor Operation，以及现有独立 diagnose-plan-provider 产物中的 Custom Operation 调用者；Custom 构造参数直接注入 Extractor。原 SDK、精确图、生成 factory、Host binding 已承担此路径，只有实际用例暴露缺口才修改对应原层。一个新增 Diagnose 设备方法验证两个域选择不同 Extractor 版本，管理撤出／runtime close 后仍直接调用，caller/Extractor PID 与测试进程相同；launcher 若被调用立即失败，并核对原业务异常而非专用结果包装。不得为了“有 Host 改动”再创建一个专用适配层。API36 实际新增方法于2026-12-28 21:39:06通过，1/0/0/0；原始结果 shared/build/outputs/android-runtime-qualification/custom-local-extractor/junit.xml，日志 shared/build/diagnose-custom-extractor-local-catalog.log。首轮仅因测试假定 Feature 单 bundle 而失败，已按真实目录定位 publication 后复验同一方法；未重复旧多版本／Container测试。原 Host/factory/binding 无需新增生产适配层；删除全库无源码消费者的旧 OperationType／BuiltinOperationType 有限类型树，删除后 :plugin-devel:api:compileKotlin 通过（1s）；按现有 updatePluginApiDump 同步公开快照，再独立运行 checkPluginApiDump 通过（1s），对应审查阻断按原条件关闭。只补必要 API 删除检查，不重跑设备用例。


#### Tool capability

按2026-12-28用户纠正，不新建 ToolBindingStore、ToolCapabilityDescriptor、全局工具注册或独立管理机制。构建工具（Kotlin、KSP、D8、NDK）由原 Gradle／SDK 配置和任务输入确定；插件需要运行外部工具时，由插件自己选择程序与参数、处理输出和业务兼容，必要的插件选择复用现有 Operation／contribution binding，跨进程使用原 Container。Host 不因“toolchain”名称重复实现进程或版本管理，也不把普通进程调用包装成新能力。具体工具消费者尚未给出时不创建虚构业务；外部 SDK 本批验证实际编译、处理器、DEX／native 构建和发布工具链。

#### SDK与contract发布

唯一入口为 `org.lsposed.lsprivilege.plugin-sdk`；实际发布包括此 marker／implementation、`lsprivilege-plugin-api` 与 `lsprivilege-operation-ksp`。使用原 `pluginSdkGroup`、`pluginSdkVersion`、`pluginSdkPublishRepository` 发布设置。SDK 工件内携带自身发布坐标，外部项目自动使用同一版本的 API 与处理器；仓库内构建继续绑定原 project 依赖。不要求作者再应用第二个 SDK 插件、手工填写 processor 版本或找到未发布的 JAR。原 Gradle 插件 DSL、Maven publication 和 repository 负责解析／发布，不新增下载器或依赖管理器。

编译合同继续发布现有 `jvm` 工件；Android安装使用同一发布的运行工件和统一plugin.conf／distribution，移除默认Feature产物。Gradle已选组件/variant关联编译与最终工件，不以class-path扫描或GAV代替精确内容。普通具体类 Operation 不强制拆接口或另建合同项目；Class 身份仍由现有精确图和 API 投影保证，不能靠复制多份 SDK／合同类绕过。

外部消费验证直接使用现有 `bundled-plugins/diagnose-plan-provider` 的同一源码／build 脚本，独立 settings 仅从本次 Maven repository 解析唯一 SDK marker、API、处理器及 Diagnose 的 jvm/android 发布工件，不 includeBuild SDK、不引用未发布 SDK JAR、不建 tools/tests 外部示例工程。独立构建产物保存在该真实插件的 build/standalone，避免与主构建产物争写；只将此产物经已有 Diagnose 安装／调用链核验，不重复证明普通 Operation 的既有能力。2026-12-28实际本地Maven发布成功（SDK版本0.1.0-step9，未远程发布）；不传pluginSdkGroup时marker、implementation、API与KSP默认坐标一致。真实provider独立构建7s／40tasks成功；API36外部ZIP经原Host用例1/0/0/0（21:56:01）。日志：shared/build/diagnose-external-sdk-publish-final.log、diagnose-external-sdk-consumer-final.log、diagnose-external-sdk-device.log；原始结果shared/build/outputs/android-runtime-qualification/external-sdk/junit.xml。外部ZIP与测试staging逐字节一致，SHA256 fd8810340131d3ec023c7c2f373e01679197180d2b290c0160865071b5c9d321。审查发现的默认group差异、runner参数与staging不一致、编译器插件提前解析输出目录均已原位修复，独立代码审查无剩余阻断。此门证明外部发布产物进入Host；不证明新增Operation能力、真实Extractor算法或所有native ABI执行。


本批实现提交 `01cb84d5`。外部构建复现：在仓库根执行 `ANDROID_HOME=/Users/nickji/Library/Android/sdk ./gradlew -p bundled-plugins/diagnose-plan-provider androidPluginDistribution -PpluginSdkVersion=0.1.0-step9 -PpluginSdkPublishRepository="$PWD/build/plugin-sdk-repository"`；仓库须先发布该版本 SDK marker／implementation、API、KSP 及 Diagnose 1.0.0。唯一受影响设备门为 `:shared:connectedAndroidDeviceTest -PdiagnoseExternalProvider=true -Pandroid.testInstrumentationRunnerArguments.class=org.lsposed.lsprivilege.data.plugin.DiagnoseCallerRuntimeDeviceTest#customCallerUsesExactLocalExtractorWithoutStartingContainer`，同一 property 同时控制外部 ZIP staging 与 instrumentation 选择。独立构建设置仅在以该插件为根执行时生效，正常 bundled 构建仍使用原 project 依赖。

#### Platform payload与KMP边界

目标平台和最低API由Gradle/AGP单一输入写入统一plugin.conf，原Android准备链读取；MF与code-space的重复权威及独立schema删除。实际DEX/ELF核验、进程ABI选择和冻结材料保留继续原职责。以下5924c940是旧格式实现证据，统一描述尚未实施/验证；不得沿其code-space目标继续扩展生产。

现有 `code-space.json` 投影显式记录 `target.platform=android` 与 SDK `minSdk` 对应的 `target.minimumApi`；不新增载荷目录／管理服务。Android preparation 在创建任何 loader 前核对整个固定输入集合的 target（含纯数据节点），原 materializer 继续拒绝未经 DEX 转换的 JVM class 根。Desktop actual 留待步骤13，不从 classifier 名字推断可运行平台。

native 构建复用既有 NDK llvm-readelf，同时读取实际 ELF header 与动态段；校验库文件与 `jni/<abi>` 的 class、machine、endianness 和 shared-object 类型一致。运行时在原物化拷贝处核实选中 ELF 头，不能仅信目录或投影摘要。Host 与原 worker 共用进程位数对应的 ABI 选择，不用设备首选 ABI 代替当前进程。原 native 固定依赖、冻结材料、JNI/JNA 和晚加载持有路径不变，不新增 native registry、格式兼容层或独立运行时。无 target 的旧开发期投影需要以当前 SDK 重建，不从旧坐标猜测平台；不兼容工件仍可安装并查询声明，但 runtime preparation 必须拒绝。

本批实现 `5924c940`，作者自检及独立代码审查无剩余阻断。必要验证仅运行真实 Diagnose 的 `platformPayloadAdmissionUsesRealDiagnoseDistribution`：修改原 bundled distribution 的 target 为 JVM、最低API为当前设备+1，或将当前ABI JNI库的实际ELF machine改为不匹配值；同步原Repository摘要/大小及native投影摘要，先通过安装完整性，再确认runtime准备在具名平台/native边界失败。正常同包经原Operation/factory/loader调用JNI得到 `one:1`。API36/arm64 2026-12-28 22:03:07，1/0/0/0，`shared/build/outputs/android-runtime-qualification/platform-native/junit.xml`；命令 `:shared:connectedAndroidDeviceTest -Pandroid.testInstrumentationRunnerArguments.class=org.lsposed.lsprivilege.data.plugin.DiagnoseCallerRuntimeDeviceTest#platformPayloadAdmissionUsesRealDiagnoseDistribution`，日志 `shared/build/diagnose-platform-native-final.log`，12s。首轮测试重打包未兼容Repository大写摘要，停在安装校验；只修测试摘要替换并复验该方法，首轮保留 `platform-native-initial/junit.xml`。未重跑既有双版本、冻结、JNI/JNA晚加载矩阵；当前正例不是32位进程、其他ABI执行或步骤11全部native收口的证据。

management/package/registry/activation/resource/artifact/Operation core保持`jvmSharedMain`且architecture gate禁止Android import。Android adapters只实现content URI、private dirs、DataStore路径、ClassLoader、process/KRPC、MediaStore/SAF和Android logger。JVM headless fixture以Desktop target执行compatibility/package/data-only逻辑，证明共享core不依赖Android；不实现Desktop product actual，不把fixture命名为Desktop支持。

<a id="host-worker-services"></a>

### 6. Decision、日志和终结都接入现有 RunHost owner，但不成为 Operation transport

KRPC是显式控制流工具。Container bootstrap/terminal、decision、stop与logging各自拥有具名wire和预算；`Operations.resolve`不读取这些wire，也不因某个方法参数可编码而选择它们。Operation声明者可在自己贡献的local forwarding implementation中显式复用适合的KRPC工具，但必须自行声明远端、生命周期和失败语义，Host不提供通用透明转发。

#### Optional decision lane

**2026-12-29修订草案：独立审查的多client验收覆盖缺口已按原关闭条件补齐；待用户裁定，尚未授权此差异实施。** 原稿的`@Contribution(runCapabilities=[DECISION])`、generated capability/manifest声明、factory专用注入和独立`RunDecisionCoordinator`尚未实现，不将其当作当前API或既有产品需求。该入口与已批准的任意lambda Container不匹配；本次候选将decision作为显式捕获的Host服务，不扩大自动DI或改变普通Operation。

作者/调用者入口保持`Container.execute(suspend () -> R)`不变，新增`Container.decisions: RunDecisionClient`。用法为`val decisions = container.decisions; container.execute { decisions.request(DecisionRequest(kind, payload)) }`。`DecisionRequest`只含业务kind、既有`PluginValue`载荷和schemaVersion；作者不填写runId、requestId或传输deadline。`DecisionResponse`表达Answered(value)/Rejected(reason)，调用取消使用标准`CancellationException`。调用方需要业务期限时直接使用`withTimeout`，不再维护第二套deadline/timeout状态机。普通Operation仍直接调用本地Kotlin方法，不自动创建decision或worker。

Host在原`PluginRunCoordinator`构造入口显式提供可选`suspend (DecisionRequest) -> DecisionResponse` handler。无handler时访问`container.decisions`立即报具名`RunCapabilityUnavailable`，不启动worker或返回假client；未捕获client的普通lambda不创建decision专用service/线程/队列。handler通过普通挂起返回值作答，不暴露另一个submit-response接口。UI属于后续步骤；本批Diagnose使用脚本handler。

捕获client时固定其原handler引用及服务身份，存入现有run所持有的捕获服务集合；worker恢复为该run的远端调用端，不能回读当前Host配置、跨run或换成同名handler。client不是原生Kotlin对象图中的任意闭包深拷贝，不把Host/UI对象序列化到worker；其恢复使用现有Container特殊服务序列化入口。允许同一lambda捕获不同client，按对象身份分配现有服务id，不以全局registry或只允许一份handler的限制省实现。

内部原位将Resource/Artifact专用Host请求/回复分派扩为具名Host服务调用，decision只是另一类请求。复用现有`RunExecutionSessionService`的run-local requestId、pending deferred、`ContainerGraphTransfer`、Host任务集合及取消消息；旧StorageRequest/StorageReply等专用名称和重复分派在消费者切换后删除，不保留平行decision协议或独立pending表。推广分派仍保留Resource/Artifact原有graphId/contextId、Class来源和authority核验，不以通用服务名绕过身份。业务request/response只接受SDK `PluginValue`事实，继承既有值约束与实际传输分块；这仅约束显式decision载荷，不限制普通Container捕获和返回的Kotlin对象；不将同名字段或任意对象当UI语义。

worker取消当前request、run取消/关闭、对端死亡沿现有协程和执行流终结取消Host handler及对应pending。已完成/已撤出的id不能被迟到结果恢复；不同run的事件没有共享pending表。handler显式Rejected是业务结果，handler异常走已有Host调用失败路径，通信/死亡保持原Container infrastructure failure。取消不能退化为等待日志或decision超时；处理器自行屏蔽取消不赋予框架另建watchdog或抢占线程的权力。

必要验证仅在真实bundled Diagnose：同一个Host声明的lambda捕获来自两个不同coordinator、回答可区分的client，交给同一Container worker提问，核各请求回到原handler、不串结果，且不依赖同时捕获插件对象来确定服务来源；改变Host当前container选择不改变旧client路由，但不承诺冻结handler内部可变业务状态；等待handler期间取消并确认其finally执行、消费gate未释放也能结束；handler未提供时在worker启动前失败。Shizuku获授权并可用后复用同一路由验证UID及正常问答，不复制执行owner。既有已通过的日志、普通Operation和Container图能力不重复测试。上述新链在实际执行前保持NOT_RUN。

#### Log writer

现有`RunHostLoggingRpc`的record/barrier身份保留，`Channel.UNLIMITED`改为显式有界queue。worker appender定义满队列策略：错误级别可在有界deadline内背压，其余按合同丢弃并累计dropped/truncated；业务日志不使用无限缓存。2026-12-29用户纠正：上述有界策略不扩展成Binder接收128条满即断开；Binder接收邮箱仅作非阻塞转交，生产者等待复用kRPC现有窗口。保持控制消息可达及原取消/关闭路径，不增加自研流控，亦不宣称kRPC内部及连接总内存都有固定上限。Host `RunLogWriter`状态为ACCEPTING→DRAINING→FLUSHED或TRUNCATED/FAILED，写入run-scoped产品文件并向现有Log4j2 sink重投。

正常完成仍排空日志；运行实际取消/失败（含提前关闭launcher）时，先沿现有kRPC调用取消停止日志消费，原传输scope须活到执行协程cleanup完成；成功结果后的迟到停止请求不截断正常排空。worker将已终结的日志调用视为关闭，不再等待其最终barrier或重试缺失通知。未排空日志仍记录incomplete，不把取消当作flush成功；不得以新增超时或独立终结owner代替取消传播。barrier只证明截至该ID已接收记录的sink flush结果；worker death前没有barrier则标truncated。terminal business outcome和log state作为两个并列事实保存，任何一方不重写另一方。post-processing只消费已关闭writer产物，不持有RunHost process owner。

#### 单一终结顺序

现有RunHost session/controller仍是唯一终结owner。一次run的顺序固定为：停止接受新execution/decision/log输入 → 选择唯一terminal cause/outcome（未知外部效果保持UNKNOWN）→ cancel/finish pending decisions → drain/close log writer到有界终态 → close execution transport/runtime/workspace → 发布一次terminal aggregate。stop、death、deadline和normal result竞态只争同一个terminal transition；decision/log service不得创建第二watchdog或再次发布result。

如果business outcome已交付，后续log/cleanup失败只进入基础设施诊断。若worker在结果前死亡，Host按现有Container合同抛`RunInfrastructureFailure`并保留external effect UNKNOWN；cleanup成功不能把它改为NONE。

#### Physical budgets/version

execution、decision、logging、stop共同携带protocol version和run identity。设计固定可配置但有上限的：KRPC/Binder message bytes、单LogRecord、decision payload、pending decisions、queue records/bytes、FD数量、并发run、connect/request/drain/close deadline及错误code。Android peer在parcel/send前检查，receiver再次检查；超限只关闭受影响lane或按合同终结run，不能让反序列化异常逃成悬挂状态。所有拥有的FD、transport、writer、workspace进入现有resource ledger并各关闭一次。

#### Shizuku parity 与现有 blocked gate

APP_UID与SHIZUKU_SHELL是本change完成门中的两个Android执行域。二者共享同一PluginSet/binding、physical carrier descriptor、request/result/decision/log协议和唯一终结owner；差异只在launcher、真实UID/process连接和平台PFD传递。Shizuku adapter必须证明shell identity、独立worker PID、verified PFD/workspace、cooperative stop、client/host death、transport close和workspace/lease各释放一次，不能以Shizuku service record消失代替目标PID终结。

既有`gl-bvj`已证明部分Shizuku纵切，但client death后daemon(false) worker未物理退出，现保持BLOCKED并继续作为本change Shizuku death验收入口。新worker服务必须接入现有终结owner，禁止为绕过该上游事实新增第二callback/watchdog或定向kill。除非上游行为修复并按原门重验，或用户以后明确知情将Shizuku排除出UI恢复门，否则completion audit不能宣称完整Android Host非UI完成。

<a id="host-sdk-tooling"></a>

### 7. D8/package tooling 从真实producer生成并验证唯一发布物

package Gradle plugin继续是唯一`.glplugin.zip` producer。Android JVM module的compiled classes/JAR由Gradle provider交给D8 task；task从明确Android SDK build-tools或配置artifact定位D8，不扫描PATH。每个target在`build/`内独立staging，输入digest和tool identity成为task inputs，输出必须通过DEX magic/target/重复entry检查。

package task只从provider outputs、HOCON manifest和生成descriptor构建file table；在staging完成schema、manifest语义、path/symlink、payload format、length/digest和最终archive自验证后才原子发布`build/outputs/glplugin/...`. 失败不保留同名final ZIP，不从旧build output补缺失输入。normal Gradle clean/build即可重放，不创建仓库内副本或rollback archive。

外部SDK fixture同时证明published plugin marker能找到processor和D8配置；缺Android SDK/D8时以具名tool-unavailable失败，不能发布data-only假包冒充code package。data-only target完全跳过D8但仍走同一manifest/archive verifier。

<a id="host-non-ui-implementation-batches"></a>

### 8. 实施批次、owner与退出条件

本节原批次编号保留作范围映射；最新恢复顺序与旧root合同取代范围以[H6后继路线图](../felix-connect-plugin-runtime/design.md#roadmap)为准，不再把gl-luo整体完成设为所有业务子任务前置。批次按具名依赖顺序推进；每批单独Beads task、作者自检、适用代码复核和commit。不得因后续批未完成把当前批局部结果写成全系统完成。

1. **Management completion**：扩充`PluginManager`业务快照、activation CRUD、explicit repair、uninstall facts/action descriptors；退出条件是无Runtime也可完整管理，所有mutation在同一锁线性化，UI树零改动。
2. **Fixed import/provenance**：实现source stager、provenance和install-no-auto-select，Android content URI adapter；退出条件是可变输入只读一次且失败零安装/selection副作用。
3. **Repository/update/trust**：repository config/catalog/Ed25519 verification/download/update policy与active-object保护；退出条件是verified catalog原子替换、失败保留LKG catalog、本地导入不受签名限制。
4. **Context services**：公开API和`PluginRuntimeEnvironment/ContextFactory`补locale/bundle、files/storage/DataStore/logger/lifecycle，删除固定en-US占位；Diagnose逐项真实消费。
5. **Resource/Artifact/Exporter**：object store、完整ResourceLibrary、import/hooks/copy-on-edit、ArtifactStore、ExportCoordinator与migration；退出条件是事务崩溃恢复和source/output failure不改变现有refs/outcome。
6. **Runtime kinds/toolchain/contracts**：删除普通Operation透明transport面与`NESTED_OPERATION`自动physical run，保留当前runtime内local proxy/dispatcher；完成data-only、复用既有普通Operation承载Extractor／Custom、原Gradle工具链、published SDK/contract真实bundled插件独立消费和platform payload validation；Desktop actual保持NOT_RUN。
7. **Worker services/tooling与双域**：把Container root bootstrap metadata从普通Operation transport中分离，完成容器内Operation闭包实例化/local dispatch、optional decision、bounded log writer、单一terminal集成、D8/package publish，以及APP_UID/Shizuku真实identity、PFD/workspace、stop/death/close parity；退出条件是真实Android独立进程覆盖两个域在pending decision/log drain时death/stop、`gl-bvj`原Shizuku PID-absence条件关闭，以及external SDK clean build。
8. **Completion audit**：逐条映射六份spec、既有deferred Beads和真实代码/测试/设备证据；只有所有Android Host非UI要求有直接证据、无UI依赖和无残留占位/假adapter时，才解除UI暂停。

主要owner文件方向如下；实施可在不改变owner的前提下按职责拆文件，不能把全部代码堆回`PluginManager.kt`：

| 责任 | 现有/目标 owner |
|---|---|
| 管理/activation/repair/action | `shared/.../plugin/host/PluginManager*`, `PluginActivationStore`, `PluginHostModels` |
| installer/Registry/retention | 现有 `PluginPackageStorage`, `PluginRegistry`, `InstalledDirectoryRetention`，只扩合同不另建authority |
| staging/provenance/repository/update | `shared/.../plugin/host/distribution/`；Android URI/HTTP adapter在`androidMain` |
| Context/files/storage/localization/settings | public types在`plugin-devel/api`；Host实现于`shared/.../plugin/host/context/` |
| object/resource/artifact/export | public ports在`plugin-devel/api`；Host实现于`shared/.../plugin/host/value/` |
| runtime kinds/Custom/tool binding | 普通 Operations API；精确 binding 于`plugin/host`，KSP/package plugin负责生成和artifact |
| decision/log/terminal | wire/共享状态机在`jvmSharedMain`; Android carrier/进程adapter在`androidMain`; 复用现有RunHost终结owner |
| SDK publication/D8/package | `plugin-devel/api`, `operation-ksp`, `sdk-gradle-plugin`, 真实 `bundled-plugins/diagnose-plan-provider` 独立消费 |

## Verification and authorization

<a id="host-non-ui-verification"></a>

### 分层验证矩阵

设计阶段只要求合同可行、owner明确和验证方法闭合；以下PASS只有实施后才可记录，当前均不得提前宣称。

| 能力 | 确定性/JVM证据 | Android/物理证据 | 不能证明的更强结论 |
|---|---|---|---|
| management | snapshot/mutation interleaving、activation CRUD、repair before/after、retention tests | composition root在activation损坏时仍刷新 | 不证明UI视觉或用户接受 |
| import/provenance | changing stream、cancel、crash recovery、provenance corrupt tests |真实content URI导入有效/截断archive | 不证明任意第三方provider可靠 |
| repository/update |签名向量、catalog atomic LKG、digest mismatch、downgrade/update policy、active lease | Android网络下载取消/重启恢复；可用本地受控HTTP fixture | 不证明线上服务端SLA |
| context | locale fallback locator、path/symlink、DataStore migration、closed scope/logger identity | Diagnose App process与独立worker读取真实files/storage/settings/log | 不证明插件必须使用Fluent |
| resource/artifact/export | contract-aware CRUD/import、original source object保留、显式一步converter、target parser、migration CAS、transaction interruption、revision conflict、copy-on-edit、stream budget、sink partial failure | Android URI/MediaStore或SAF adapter；大文件不整块载入 | 不证明具体Extractor/profile正确 |
| runtime kinds/contracts | data-only无ClassLoader、Custom精确绑定后的本地调用、tool conflict、external Maven fixture、本地调用不创建physical run | 外部fixture root由Android Host App UID Container bootstrap后在worker内调用本地provider Operation | 不证明透明跨进程Operation、Shizuku/Desktop支持 |
| worker/tooling | decision状态交错、bounded queue、terminal single-publication、D8/package negative cases |真实APP_UID与Shizuku独立worker在pending decision/log drain时stop/death，归档PID/UID/PFD/workspace/终态/cleanup；Shizuku须关闭`gl-bvj`原PID-absence门 | 不证明攻击成功或external effect NONE |

每批运行定点测试后，适用全量入口至少包括：

- `npm --prefix tools/engineering run --silent openspec -- validate complete-plugin-host-non-ui --strict`；
- `./gradlew :shared:jvmTest --console=plain` 或当前共享JVM全量等价task，并核实际tests/failures/skips；
- `./gradlew :plugin-devel:api:check :plugin-devel:operation-ksp:test --console=plain`，以及 included build 的 `./gradlew -p plugin-devel/package-gradle-plugin test --console=plain`（触及SDK/tooling时）；
- `./gradlew :bundled-plugins:diagnose:verifyAndroidArm64GlPluginPackage :bundled-plugins:diagnose-plan-provider:verifyAndroidArm64GlPluginPackage --console=plain`；
- `./gradlew :androidApp:testDebugUnitTest :androidApp:assembleDebug --console=plain`及现行Allure结果门；
- architecture classification/forbidden import检查，证明共享Host无Android import、通用Host无Diagnose/具体攻击identity分支、UI package未成为业务owner；
- 涉及真实Binder/KRPC/process death/FD/DEX/content URI/MediaStore的批次执行对应Android设备门。AVD只按其场景表述；实体攻击路径仍按原真机门，不由本change替代。

### 作者自检反例与需要独立审查的决定

正式送审前，作者至少用以下能区分方案的场景推演：

1. repository新版本下载完成，旧版本仍被Runtime持有，同时用户选择新版本并请求卸载旧版：installation/provenance先提交，selection只在显式命令改变，旧目录由retention等待holder；任何一步失败都不会让当前run加载半包。
2. worker在decision pending且log queue仍有记录时死亡：RunHost唯一terminal owner先赢得worker-dead，pending decision取消，writer标truncated，runtime/workspace各close一次，Container得到infrastructure failure/UNKNOWN；迟到response和barrier不能复活或改写结果。
3. activation损坏但Registry有效：management refresh不打开Runtime，仍返回所有安装和corrupt record；repair仅在具名命令后删除该record，不自动选择其他Attack/Provider。
4. package或imported resource被编辑且codec在commit前失败：安装/source bytes不变、user revision不可见、Attack当前ref不变，object recovery可回收prepared target bytes。copy成功后共享original-source ref；删除原record不能回收仍被copy引用的source object。
5. legacy profile import声明legacy contract而consumer只接受current profile contract：source codec先验证原始legacy bytes；命令显式选择legacy→current converter，输出由支持current contract的codec验证后，Host才把原始source object与derived target object原子发布为一个target Resource revision及其provenance。未选择converter、错误target contract或target decode失败均零revision且不改变Attack ref；Host不按ResourceType猜codec，也不从converter图自动寻路。
6. 外部独立Provider与caller复制同名contract源码：external fixture应因class identity/contract artifact规则失败；只有共同依赖发布contract artifact时通过。

这些是设计推演，不是运行证据。若推演显示某一局部组件全PASS而上述消费者结果仍可能违约，必须先修本文或收窄本change并重新批准，不能把问题后移给UI。

### 审查、批准与执行门

这是新的L级实质设计。本文和六份spec完成后，作者按`lsprivilege-author-self-check`直接修正文；随后由非作者使用`lsprivilege-design-critic`只读审查本change。critic阻断按原条件关闭；通过或无阻断也不等于用户批准、实现完成或设备PASS。

设计批准前只允许编辑本OpenSpec和建立对应Beads执行图，不修改生产代码。用户批准后按§8批次实施；每批代码交付由非作者走适用code review、验证并独立commit。设计/计划commit与实现commit分离。push仍需用户明确指令。

UI task保持暂停。只有completion audit逐条证明本change全部Android Host非UI capability完成，并明确列出仍`NOT_RUN`的Desktop/真实攻击/线上服务端边界后，才能恢复Host UI集成；不能以OpenSpec valid、单元测试绿或Diagnose一个纵切代替完整审计。
