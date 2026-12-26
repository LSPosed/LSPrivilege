# 完整插件系统 Host 非 UI 设计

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
6. Custom 只通过公开 Operation 元数据和 exact `PluginProxy` 调用已发布能力。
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

### 4. Resource 与 Artifact 共用 object storage 原语，保留不同业务索引

#### Internal object store

新增内部 `HostObjectStore` 作为 ResourceLibrary、ArtifactStore、archive staging完成后对象的可复用物理原语，只负责流式写入、长度、SHA-256、immutable object、lease、原子publish和recovery ledger。它不是公开万能仓库；Resource、Artifact和Package各自仍有独立metadata/权限/生命周期owner。object key由Host生成并校验，不允许插件传任意路径。

写入顺序固定为：创建ledger PREPARING → 写临时regular file并流式摘要 → fsync/close → 验证预算/摘要 → move为immutable object → 写业务metadata prepared revision → 原子发布index/revision → ledger COMMITTED/删除。崩溃恢复依据ledger决定完成已具备全部verified inputs的metadata commit或回收无引用object；普通query永不返回prepared revision。

#### ResourceLibrary

**结构化数据库方向（用户授权旁支研究转交，待正式选型批准）。** Host 托管资源优先作为结构化文档由数据库直接执行字段选择、条件、索引和事务；不再默认每次读资源都必须实例化业务来源对象、遍历 getter 后投影。下文普通 factory/读取方法路径只适用于需要实时调用插件的来源，不能反过来成为 Host 文档查询的前置。调用者仍只提交 contract 子集与必要参数，ref 仅可选精确定位，存储选型不改变这一入口。

同一请求分三种实际承接：① Host 已托管结构化数据，目录匹配后直接查询数据库；② 插件主动发布带版本关系的结构化视图，查询该视图并保留其来源/修订事实；③ 数据仍在插件自有数据库或文件且需实时访问，沿其明确公开的普通访问能力读取。插件可选其适用方式，不强制迁库、不自动理解未接入的私有存储，也不为第一、第二种路径强加来源业务对象或新注解。数据库的行/文档字段查询与 Kotlin 返回对象构造分开；Moshi、GraphQL 等调查只用于判断相关环节是否值得复用，不再主导整个 Resource 存储架构。

当前推荐基线为 SQLite JSON + AndroidX BundledSQLiteDriver：官方驱动平台表含 Android 与 JVM Desktop，统一携带的 SQLite 能减少系统版本差异，JSON 能力仍按实际工件核验。若目标包含让成熟库同时承接 Resource 的流式二进制内容、内容寻址及引用回收，Couchbase Lite 的 Blob 路径有更大的删层潜力，需与其平台 SDK/升级成本一起比较。Nitrite 保留为文档数据库候选，不因支持 Android 就认定可替换当前原子发布/恢复：官方事务文档列出 auto-commit 操作，跨记录/跨集合的崩溃一致性还须按选定存储模块证明。此处是研究推荐，不是依赖或实施批准。

必须按当前消费者计算替换收益：FileResourceLibrary 现在使用 catalog/resources.json、sharedState/indexStates、手工 type/acceptedContracts 过滤，发布时另行准备 content/original-source 对象再写索引并处理 deferToRecovery。只有使相应内容的可用性、原始 bytes、revision 与引用事实共同原子发布且可恢复，才能删除相应跨文件发布/恢复逻辑；库管理的外置 Blob 可以由库承接这一责任，不要求物理上把每个字节放进 SQL 行；只换 resources.json 不算整体替代。拟议而尚未实现的 getter 投影器属于避免新增成本，不能算已删除代码。HostObjectStore 还服务 Artifact、固定输入及迁移，不因 Resource 迁库就整体删除；只能退役已经切走的 Resource 分支及其无剩余消费者的辅助逻辑。

数据库保留原承诺：原始内容与处理后内容不因入库就互相覆盖；结构化文档不等于原始输入 bytes，二者需要时分别保存并在同一事务发布对应事实。已核对 AndroidX SQLite 的公开接口：SQLiteStatement.bindBlob/getBlob 接收/返回完整 ByteArray；SQLiteConnection 未公开 sqlite3_blob_open 对应的增量 BLOB 句柄。SQLite C 引擎有增量接口不等于 BundledSQLiteDriver 已提供流式适配。因此 SQLite 基线不能直接计入“删除流式对象存储”的收益；若继续用现有文件对象存储，数据库与文件之间的准备、原子可见性及恢复责任仍保留。不得把当前 64 MiB 实现上限反推成产品要求，或通过强制全量载入、自研分块库/JNI 桥伪造零维护替代。Couchbase Lite Blob 是文档引用的内容寻址对象，支持按需流读取；普通 Document 对象被持有不等于 compaction 必然保留底层 Blob，需要实际保留引用。两条路线都保留 contract/owner、caller/domain 选择、revision、迁移选择与冻结保留政策，数据库只承接其物理实现。

冻结采用短事务固定不可变 revision/内容或实际快照，并保留所需引用，随后释放数据库事务；不让整个运行长期占用读事务。SQLite 长读事务可能阻碍 WAL checkpoint；Couchbase Lite 的文档版本标识也不等于任意历史内容归档。运行后的更新、删除及回收不能影响已冻结内容的晚读，普通 live 访问仍保持实时语义。代码版本、数据 contract 版本、资源 revision 分开，不让数据库替代精确插件运行图或 caller-owned 对象/材料寿命。

证据：[AndroidX SQLite 平台与接口](https://developer.android.com/kotlin/multiplatform/sqlite)、[SQLite JSON](https://www.sqlite.org/json1.html)、[SQLite WAL](https://www.sqlite.org/wal.html)、[Couchbase Lite Blob](https://docs.couchbase.com/couchbase-lite/current/android/blob.html)、[Nitrite 事务](https://nitrite.dizitart.com/java-sdk/transaction/index.html)。旁支未改工作区或运行测试；主线程已复核当前 FileResourceLibrary 与 HostObjectStore 消费者及上述 AndroidX/Blob/事务文档。真实 Android 工件、内容体量下流式读写、捕获后删除/回收/晚读与故障恢复均未验证，不建独立资格工程，后续只在实际 Diagnose 链按所选变动验证。

**最小持久模型与删除边界（候选共同职责，非数据库已选定）。** 原位替换 Resource 索引时只保存四类事实，不再另建并行资源仓库：

| 事实 | 用途与事务边界 |
| --- | --- |
| 可见来源及 schema | 精确 owner、数据 contract/schema、已声明参数和查询能力；关联 Host 文档、已发布视图或插件读取 publication。只读元数据，不为发现来源实例化业务对象。 |
| 逻辑条目与当前指向 | 稳定 resource id、当前不可变内容修订、可见/删除状态。更新在短事务内增加修订并切换指向，不能原地覆盖仍被持有的旧内容。 |
| 不可变内容修订 | 结构化正文、原始 bytes/Blob 或现有对象引用、来源与转换事实。文档字段查询只从正文取申请字段，原始格式按原始 bytes 导出；数据库自身 revision 标识不能代替项目保留旧内容的记录。 |
| 保留关系 | 既有 owner 捕获的具体修订/内容引用。捕获与回收互斥地确定可达内容；逻辑删除仅移除可见入口，已捕获内容继续可读。是否持久化取决于原 owner 的跨进程/恢复合同，不新加 TTL 或用管理 session close 强制失效。 |

在 SQLite 路径中，正文、指向和保留关系可由数据库事务提交，原始大内容仍走现有 HostObjectStore 时不能删除跨文件协调。Couchbase Lite 路径中，可将每个不可变内容修订建为独立文档并实际引用 Blob，逻辑条目只切换当前修订；回收先依据真实保留关系删除无引用修订，再使用库的 Blob maintenance。该模型不依赖数据库自动保存全部历史，也不以仍持有一个 Document 对象代替保留事实。两条路径均须验证“捕获→更新/逻辑删除→回收→首次晚读”仍读到原内容，不能只验证保存后立即读回。

数据库可以承接已迁入其中的索引读写、字段筛选和事务；contract 覆盖、caller/domain 选择、请求类型构造、来源参与意图和 owner 释放仍是业务职责。原生存储实现允许保留薄适配，不增加通用 repository 抽象或为每个数据 DTO 生成数据库表。插件自有存储保持不透明；仅其主动托管/发布的视图进入 Host 文档模型，实时访问的普通方法仍由插件负责实际读取。来源发布的最小语法尚待收口，以上模型不批准新增注解或强制接口。

接口证据：[AndroidX SQLiteStatement](https://developer.android.com/reference/kotlin/androidx/sqlite/SQLiteStatement)、[SQLiteConnection](https://developer.android.com/reference/kotlin/androidx/sqlite/SQLiteConnection)、[SQLite C 增量 BLOB](https://www.sqlite.org/c3ref/blob_open.html)。本轮为文档与接口核对，未增加依赖、代码或独立验证工程。

**调用者申请与来源覆盖。** 调用者知道并申请自己需要的 typed 数据 contract 子集，系统自动检测来源合同是否覆盖该申请，再沿既有 caller/domain 精确选择确定来源；Host 托管文档直接查询数据库，需要实时调用插件的来源才经普通 contribution/factory 读取，再构造申请类型。Host 托管数据与插件主动对外提供的自有存储都沿此链访问；不要求调用者逐个挑 codec，不要求插件迁库或为已有普通能力再手写一套 repository 层。底层格式身份和实际 codec 的精确支持检查保留在相应读取/写入路径，不能用格式 ID 相等或手填 acceptedContracts 集合代替上层结构覆盖检测。该要求由用户于2026-12-26再次明确，不再列为是否需要统一访问的选择题。

申请 shape、来源 shape 与精确访问入口是这一机制须提供的事实；以下草案细化其生成、字段身份、覆盖、跨 Class 构造和读取链，尚待用户批准后实施。普通 Operation 的方法签名 shape 不自动等同 Resource 数据字段 shape，同名字段也不证明类型或已声明语义兼容。覆盖满足时按申请类型返回；不匹配、歧义或读取/投影失败不得返回伪造的成功子集。字段投影与筛选/排序/分页语义分开，不因字段存在就推断任意查询能力，也不预设通用 SQL/ORM/查询 DSL。内容冻结仍按实际 revision/快照/副本承接，固定来源代码不等于固定其私有数据库内容。当前 ResourceLibrary 的按 type/contract 目录筛选和完整 bytes 读回只是已实现部分，不作为该目标完成证据。

**申请类型与投影的技术细化（按用户纠正修订，尚非实施批准）。** 采用“生成来源目录与精确读取关联，申请端携带运行时完整类型”的基线，不要求每个申请子集加注解、注册转换或重新发布来源插件。默认申请入口为 `read<Requested>()`，需要定位记录时传入相应 arguments；先声明申请与参数，再由框架检测来源覆盖并选择来源。`read<Requested>(sourceRef)` 仅供已有精确引用或指定来源/修订的场景使用，不是默认前置条件。以下均为接口草图，具体参数容器仍可随成熟方案接入简化，不能把示例名当作已存在 API；inline/reified 外观传入 `typeOf<Requested>()`，非 reified 调用路径传同等完整类型令牌。只传 `KClass` 或 JVM 类名不足以保留嵌套泛型与可空性。请求类型由调用者自己的实际类空间解析，不扫描调用者方法体寻找请求、不要求作者实现 Serializable。

统一可见来源目录同时承接 Host 文档、已发布结构化视图及插件主动公开的读取入口；前两者使用真实文档/schema 与访问事实。对于需要执行插件代码的来源，不把任意返回 DTO 的方法自动认定为数据来源。需要执行插件代码的来源关联一次普通 publication、精确 callable、返回数据类型及定位参数；factory、注入与 caller/domain 选择复用现有链，不新建实例容器。来源作者写一次读取业务及返回类型，生成工具承接关联与类型描述，不为每一种子集写 adapter。来源声明与引用按下文草案收敛，尚未实施；现有 ResourceRef 的 Host revision 不能冒充插件私有数据库 revision；现有 ResourceReadResult.Value 绑定 ResourceRecord 的 length/digest/mediaType，私有来源也不能靠虚构这些物理元数据接入。引用与返回值支持来源实际提供的身份事实，并与 Host 物理记录分清。默认路径从当前 caller/domain 的可见来源目录按结果 contract 覆盖与参数可绑定性筛选候选，再由既有精确选择/歧义规则确定来源；调用者不先 resolve 某个来源 Operation，不手工建立引用。仅在显式传入来源引用时，覆盖检测只检查该来源，不因另一个来源恰好兼容而偷偷换源。两种路径均不暗中拼接多个来源的字段凑成结果。

**来源公开与调用者入口草案。** `@ResourceSource` 是此前草案新增、尚未实现的提议，不是现有 API 或已批准要求；本轮不以增加该注解为前提。来源需要明确参与资源读取；对于需要执行插件代码的来源，参数与返回 shape 应从普通方法声明提取，不让作者重复维护；Host 文档和已发布视图从其真实 schema/访问事实取得这些信息，不要求补写 getter 或 Operation。优先比较既有 contribution/Operation 发布关系及成熟执行器的注册能力如何承接来源目录；不能将所有返回相似 DTO 的普通 Operation 自动当成读取来源，也不能把标记语法先定下来再迁就底层。具体公开方式须随执行器接入方案一起确定，不新增 source 专用实例容器。

Host 托管文档的作者入口优先保留现有 `ResourceProviderScope<T>.publish(value)` 与 `ResourceLibrary.create(type, request)`，不增加来源注解或第二次注册。实际 DiagnosePlanProvider 已经通过 scope.publish 交付 DiagnosePlanDocument；Host 在这次发布中同时保存实际声明类型的 schema、结构化正文及应保留的原始内容，随后可满足新的申请子集。这需要补齐当前 ResourceType 不保存完整 KType 的缺口，不能把 erased 泛型 T 当作已有 schema 证据；可以在现有类型创建/生成入口传入类型事实，不要求作者重写数据类。普通查询不再重新运行 Provider，也不通过原 codec 重建完整 DiagnosePlanDocument 才取 displayName。

作者原有的一次发布与调用者的目标用法如下；read<PlanHeading> 是待实现外观，publish 是现有入口：

```kotlin
// 已有 ResourceProviderScope<DiagnosePlanDocument> 内
scope.publish(document)

// 调用者自己的普通类型，各 public 类型分文件。
data class PlanHeading(val displayName: String)

// 框架从已公开 schema 找到覆盖来源；定位参数另按来源能力传入。
val heading = context.resourceLibrary.read<PlanHeading>()
```

以上无参示例仅适用于其选择/读取合同能够唯一确定内容的情形，不以第一条记录填补定位或基数信息。Host 文档和显式发布视图可复用这次发布；插件私有实时读取仍需要主动公开入口，其最小关联形式尚未定稿。不能因为 Host 发布已经简单就宣称该私有路径也已完成。

以下仅展示私有来源已有业务方法与调用者申请，来源公开关联仍待选型细化，不把省略发布代码解释为已经自动注册；`PrivatePlanStore` 是插件已有业务存储，示意方法名不是新强制接口，各 public 类型分文件：

```kotlin
@Operation
class PrivatePlans(private val store: PrivatePlanStore) {
    suspend fun read(id: String): DiagnosePlanDocument? = store.find(id)

}

// 调用者自己的普通类型，不加 Serializable 或子集注册注解。
data class PlanHeading(val displayName: String)

// 直接申请子集与定位参数，不依赖来源类、来源实例或来源 ref。
val result = context.resourceLibrary.read<PlanHeading>(
    arguments = mapOf("id" to "daily"),
)
// 对声明可无参读取的来源，直接 read<PlanHeading>()。
```

**可选的精确引用路径。** 需要明确固定某个来源/修订时，才使用已有 Host ResourceRef 或来源引用；普通来源作者无须提供 reference 方法。`reference(this::read, key)` 保留为可选的引用绑定草图：保存传入的 bound callable，通过公开 callable 信息与生成声明校验来源用途、实际方法签名、参数类型及其在捕获图中的精确归属，保存实际参数及其所需材料，不执行读取。不得读取 Kotlin 内部 boundReceiver 字段或为此建立全局实例追踪。同一 Class/Method 可能属于多个 factory publication，必须由本次捕获上下文/既有绑定唯一确定 publication；仍有歧义则在 reference 建立时明确报 Ambiguous，不猜第一个，也不重新构造 receiver。它引用已经通过普通 factory 得到的业务对象，不因包装成引用再创建第二个实例。参数可以是插件自己的 PlanKey，无需转换为 Host 统一字符串或 PluginValue；不把引用当跨进程消息。单参数示例不把普通 Operation 限成固定参数格式；读取入口的生成适配负责按其真实参数表保存与调用，同一次发布支持固定对象的无参入口以及有定位参数的入口。已绑定引用不因管理选择变化重新构造/重选来源。

**默认自动解析链。** 请求类型描述输出字段，arguments 描述定位/读取参数，两者独立匹配。可见目录保存文档/视图的 schema 与查询能力，或插件生成声明中的输出 contract、参数名/类型/必填或默认事实及读取入口。先筛选能覆盖申请且能绑定全部所给参数的来源，再应用当前 caller/domain 的精确选择；选中后，结构化数据路径直接执行数据库查询，插件实时访问路径才走普通 factory 创建来源并调用。提供了 id 的请求不能落到忽略 id 的无参方法，缺少必填参数时报告需要的参数，参数不适用或类型不兼容不能被吞掉。无参数请求可匹配无参入口或参数有声明默认值的入口，不意味着调用所有私有库或随意读取第一条记录。参数准备和方法关联由框架/生成工具负责，不要求调用者为每种来源写转换器。候选有多个且既有选择不能唯一确定时报告歧义；不能要求所有正常请求都先取得 ref 来回避自动解析，也不能擅自全库并集或跨来源 join。

静态目录发现的是可调用的数据能力；来源自己决定用数据库查询、文件解析或其他业务方式满足参数。自动匹配不要求预先知道每条私有记录的 key，更不要求调用者先运行插件的 picker。选择/搜索业务返回精确 ref 仍是可用的便捷路径。当前读单项与集合查询的基数必须由操作合同表达，不能把无参数 read 自动解释成全表枚举；筛选/分页/排序的公共表达及成熟执行器接入继续按真实需求评估，不由本次字段覆盖隐式推出。

**引用与结果。** 保留 Host 的 ResourceRef 作为持久条目/指定 revision 的引用；新增 ResourceSourceRef 作为进程内普通对象，持有 exact publication/callable、bound receiver、参数及相应材料所有权。前者不因此获得私有来源字段，后者不伪造 Host revision/digest，也不假装可被现有 ResourceRef 的序列化器保存。Container 的参数/返回值映射仍由原有工具链承接，不要求作者为此另写 Request/Report 或 Serializable。运行时来源引用不冒充可持久化引用；需要保存私有来源位置时，须沿来源本来公开的稳定定位能力保存实际 key，不能序列化 receiver/loader 伪造持久性。跨进程是否读取原来源与冻结数据的交接由既有 Container/Run 的执行合同决定，本批不另立一套 RPC 协议或声称该后端已完成。ResourceSourceRef 的参数遵循普通对象语义，不宣称深层可变 key 被自动冻结；明确请求内容冻结时应完成实际读取和物化，而不是只保存可变参数。

默认自动解析及两个可选引用均进入原 ResourceLibrary 的 typed read 外观，不新建 data facade/数据容器。自动路径产生内部固定的来源查询/调用计划，调用者不负责制作这个计划；后续执行与显式引用共用原读取链。内部沿来源类别分派：Host 结构化 ref 经数据库记录、revision 与保留引用读取；source ref 经其已固定的普通读取方法。Host 来源由文档目录保存数据 contract/schema 事实，导入或显式转换时可使用 codec 建立结构化内容，正常字段查询不要求再构造 codec 或来源 DTO；仅有原始 bytes 而未建立结构化事实的条目不能伪称支持自动字段查询。不要求申请者提供 codec，也不用 request 类型反向猜原始格式；schema 不可解析时报告缺少类型事实，不能通过执行业务 decode 来猜静态覆盖。ResourceReadResult 的成功分支改为 `Value(value, source)`，其中 source 是实际使用的 Host 引用/物理记录事实或插件来源引用；只有 Host 分支携带 ResourceRecord，私有分支无强制 length/digest/mediaType。调用者取得 `.value` 的路径相同，检查具体元数据时再区分来源。错误保留来源身份，分别表达 Missing、NotCovered（字段路径及实际/申请类型）、Ambiguous、ReadFailed、ProjectionFailed，不把取消转成普通失败。来源方法根返回值为 null 表示记录不存在；覆盖以去掉这一根缺失标记后的声明数据类型判断，字段内部的 nullable 仍走结构覆盖规则。reference 建立失败使用具名绑定错误（含 Ambiguous）抛出，不返回可读取引用；读取阶段的业务失败走 ResourceReadResult，二者不得混写为成功。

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

**组件级复用候选。** Moshi Kotlin 的反射适配支持不加序列化注解的普通 Kotlin 模型；1.15.2 的 JsonAdapter.fromJsonValue 可从内存 Map/List/标量读入，Moshi 的 adapterCache 属于实例，可由捕获图/请求所有者持有而非设为全局单例。这是“复用结果对象映射”的具体候选，不是再造一份 JSON 存储，也不需要先把数据编码成字符串。其 Kotlin 适配器仍有 primary constructor、抽象/inner/object/sealed 形态等边界；默认缺值/nullable 行为也不能替代本项目在读取前的覆盖判断。2.0.0-alpha.1 增加值类支持，但不能把预发布分支能力冒充已核对的1.15.2稳定版本能力。是否采用仍需与实际请求类型和必要适配比较，不以删除自研构造器代码为由降低数据合同承诺。[Moshi 说明](https://github.com/square/moshi)、[内存值入口](https://github.com/square/moshi/blob/1.15.2/moshi/src/main/java/com/squareup/moshi/JsonAdapter.java)、[实例缓存](https://github.com/square/moshi/blob/1.15.2/moshi/src/main/java/com/squareup/moshi/Moshi.java)、[Kotlin 适配器](https://github.com/square/moshi/blob/1.15.2/moshi-kotlin/src/main/java/com/squareup/moshi/kotlin/reflect/KotlinJsonAdapter.kt)。

同一个 read<PlanHeading>(arguments={id:"daily"}) 场景中，各方案都仍需接入来源目录、精确选择及材料/内容冻结；只有需要执行插件代码的来源还需普通 factory 和实际读方法，Host 托管文档可直接由数据库查询；不能把这些算成成熟 mapper 能删除的层。GraphQL 能替代字段选择的通用执行及 schema 参数校验，但新增 schema/query 桥、Kotlin 结果构造和缓存所有权适配；Moshi 类组件仅替代结果构造/容器映射，仍需保留覆盖检测与选中字段提取。JDBC/ORM 只在来源实际使用相应存储时复用，插件自有文件不被迫迁库。当前建议优先完成组件级映射与既有发布关系的接入比较，不整套搬入 Spring/Calcite，也不先建立第二套查询容器。

本库的 function-level @Contribution 当前被 DefinitionProviderProcessor 识别为 factory，参数由 DefinitionProviderRenderer 作为构造依赖处理；不能机械把 read(id:String) 改标 @Contribution 就声称 id 已成为请求参数。类级普通贡献和构造链可以复用；来源读取方法与参数绑定的关联仍须在选定方案中准确承接。这里保留真实缺口，不再用新增注解或泛泛“复用现有机制”掩盖它。

以上是能力核对，不是某框架已获选或 Android 运行通过。成熟框架对 Kotlin class 构造、缺字段/default/null、嵌套类型的实际限制不能转化为普通 Operation 的全局类型禁令。schema、读取选择及投影可以分别复用，不要求为一个环节采用某库就同时搬入它整套容器。当前批准对象不再是上一版 ref 优先接口或纯反射实现；完成针对性接入比较后再确定具体实现方案。

投影计划及映射器缓存不得成为全局 loader 根；按实际来源/目标类型和精确捕获图关联，由持有它的请求/对象所有者保持可达，不能以关闭管理会话使普通对象强制失效。冻结来源读取代码仍不冻结内容：Host 数据沿 revision/object lease；插件来源若承诺冻结内容，则须返回其真实快照或把本次所需数据物化成拥有明确生命周期的副本。只支持 live 读取的来源不能伪造 frozen 成功，也不因此禁止普通 live 访问。

实施承接与必要验证：在现有 Resource 读取入口原位增加类型令牌、覆盖与投影，保留 Host 存储事务、原始来源 bytes、CRUD 和导出责任；acceptedContracts/codec 的格式校验保留在底层，不继续充当 typed 子集入口。旧 ContractAwareExtensionArea 桥的真实消费者须迁入既有精确选择后删除，不在旁边新建第二套绑定图。仅在 Diagnose 实际 Host 调用链加入完整来源到独立子集的读取，以及缺字段/nullable 不兼容、不同类空间目标、多版本捕获后来源变更、显式内容快照等能区分正确与伪实现的断言；复用已有测试，不建独立资格工程。现有 bytes/export/Operation 通过不能代证此项完成。

**冻结与真实调用链推演。** 调用者通过 `snapshot<Requested>(arguments = ...)` 获取自动匹配来源后的 typed 内容快照；显式 ref 仅为可选定位形式，两者共用同一选源与读取规则。该快照与现有原始 bytes freeze/export 区分；快照的 `read()` 返回同一申请类型的新值，不要求作者提供序列化器。typed 内容冻结沿同一查询/读取计划保留实际不可变 revision 或物化本次申请字段，并保存确切来源与申请类型事实；需要应用层值树时复用已有不可变 PluginValue，不强制数据库结果再经过一套自研存储表示。若只捕获申请字段，之后要求未捕获字段时明确不覆盖，不回读 live 来源。每次由冻结值构造请求对象，不能让调用者修改一次返回对象就改写后续冻结结果。Host 可证明其原 revision 身份；私有来源的复制只证明本次读取值被固定，不伪造数据库事务 revision 或声称不同查询发生在同一事务。需要数据库一致快照的来源由其读取业务实际提供一致结果/快照；若其读返回对象还依赖 cursor、lazy getter 等晚资源，须在资源有效期间完成读取物化并由所属 owner 终结，普通方法返回后已失效的 cursor 不能被框架修复。无法得到所承诺冻结内容时明确失败，不以固定代码代替内容。普通实时 read 不强制经过 PluginValue，也不强制冻结。

具体输入采用 DiagnosePlanDocument(1, "Default checks", ["app-uid", "runtime"], "")，调用者申请自己的 PlanHeading(displayName: String)。默认请求 read<PlanHeading>(arguments = {id: "daily"}) 先从可见来源中筛出输出覆盖且接受 id:String 的入口，沿当前 caller/domain 规则唯一选择，再捕获精确方法/材料并通过既有 factory 调用 read("daily")；调用者不取得 PrivatePlans，也不预建 ref。Host 分支同样由目录中的可读来源接收定位参数，目标直接在数据库选择本次 contract/revision 的 displayName 字段，不通过完整 DTO/getter 或 codec 读回所有内容，不把 Host 的存储实现暴露给调用者；已有精确 ResourceRef 的场景可以直接进入该分支。二者先分别证明 displayName: String 覆盖，读取后只投影该属性，在调用者真实类空间构造 PlanHeading("Default checks")；不读取 notes/checkIds 的 getter 作为投影步骤，不要求来源认识 PlanHeading。来源同名不同 Class 不能 cast，必须沿上述字段/构造计划。若请求多加 missingField，则在调用读取业务之前返回 NotCovered；如果来源的 displayName 是 String?，不能以这次恰好非空绕过覆盖判断。

请求解析或显式引用捕获来源 A-v1 后，升级/禁用/逻辑撤出不改变该次已固定计划的 receiver/callable；其晚加载材料沿原普通对象持有规则保留。若私有库随后变更，普通 live read 可以看到新内容；已完成 typed 内容冻结则继续返回原捕获字段，不再调用来源。验证在现有 Diagnose 真实路径对比这两者，不能用一次成功读回代证。原 DiagnoseSession 读取完整计划仍能申请 DiagnosePlanDocument；追加独立 PlanHeading 用法证明子集，原 Host Provider 保存/选择/导出链不由测试私造入口替代。

事实依据：[Spring Data projections](https://docs.spring.io/spring-data/commons/reference/repositories/projections.html)、[GraphQL execution](https://graphql.org/learn/execution/)、[Calcite adapters](https://calcite.apache.org/docs/adapter.html)、[JDBC 执行流程](https://docs.oracle.com/javase/tutorial/jdbc/basics/processingsqlstatements.html)、[TypeORM find options](https://typeorm.io/docs/working-with-entity-manager/find-options/)、[KSP 官方能力边界](https://kotlinlang.org/docs/ksp-overview.html)、[Kotlin 反射](https://kotlinlang.org/docs/reflection.html)、[Kotlin 构造调用](https://kotlinlang.org/api/core/kotlin-stdlib/kotlin.reflect/-k-callable/call-by.html)、[Jackson Kotlin 构造与配置](https://github.com/FasterXML/jackson-module-kotlin)。本轮按用户纠正将默认链改为 contract/参数驱动，撤回 b5aba7f9 的 ref 优先实施批准请求；成熟执行器选型仍在比较。以上未改变生产 API、引入运行时依赖或获得实施通过；普通数据请求的实际类型覆盖、来源引用生成和 Android 运行仍待实施证据。

公开 `ResourceLibrary` 从当前仅 `commit/read/freeze` 扩充为 type-scoped query/create/update(expected revision)/delete(expected revision)/freeze，并返回 typed success/conflict/missing/unsupported-contract/decode/validation结果。metadata含ResourceRef、type、exact contract identity、owner group、origin（package/import/provider/derived）、revision、object digest/length/media type、display metadata和provenance。用户资源按plugin group保存，不位于安装目录；package资源由manifest中声明的contract投影为只读revision并进入同一query视图。

codec、converter、matcher、CRUD hooks继续是普通exact contribution。codec声明支持的exact contract集合，Host只按`(caller, domain, contractId)`在支持者中选择实现；`ResourceType`只声明typed view接受的contract，不参与决定持久bytes语义。converter声明一个source contract和一个target contract，只在当前导入或显式转换命令点名时执行；Host不按media type、ResourceType、plugin version、加载顺序或converter可达图猜测转换。当前external import命令只接受一个source→target步骤；未来具名caller可以另行设计显式有序计划，而不是让Host自动寻路。Host负责transaction/index/path/revision；codec负责所声明contract的bytes↔T与validation，matcher只判断业务适配，hooks只做有界pre-commit normalization/observe。hook失败不能提交index。编辑package resource先复制出user-owned revision，再应用hook；安装bytes永不修改。

external resource importer与package importer复用`FixedInput`物理固定原语，但进入各自业务coordinator。importer冻结stream并读取调用方/manifest声明的source contract，先用声明支持该source contract的exact codec验证。目标type直接接受source contract且未经过插件选定处理时，提交的Resource revision直接引用该不可变原始对象，不由Host自动decode→encode改写；不同contract的当前命令必须显式选择一个source→target converter，输出由支持target contract的exact codec解析/验证，并把derived target object与不可变source provenance object作为同一Resource transaction发布。成功后metadata同时记录source/target contract、两个digest与原始名称；不得只保存处理结果。Host将payload按实际bytes保存在不可变对象文件中，序列化索引仅保存引用和描述事实，不序列化业务对象替代原始内容。插件如何解析、规范化或转换由插件决定，既有hook的Accept(value)仍生效；Host不根据contract相同或是否存在hook限制对象数量，只有实际固定bytes相同时才可复用物理对象。source admission、conversion或target validation失败均不发布revision，固定输入按同一recovery ledger回收或登记，AttackSession已有选择保持不变。

每个committed Resource revision的metadata是其content object与可选original-source object的durable owner。未改写内容的直接导入可共用同一object ref；插件处理后的content指向实际输出object，original-source指向原始source object并记录source contract/digest，即使两者contract相同也不强制共用。update从前一revision继承original-source provenance；copy-on-edit或跨记录复制共享同一immutable source ref并新增自己的content ref，不复制或丢弃source。delete只先删除metadata可见性；object GC/recovery从所有committed revisions、共享copies、package projections、prepared/commit ledgers及active frozen/export snapshots计算传递闭包，最后一个metadata owner和lease都消失后才可回收source或target。显式删除全部引用后的回收不违反保留承诺；只要任一derived revision/copy仍存在，原始bytes必须仍可打开。

#### ArtifactStore 与 Exporter

将当前含UI语义的`ArtifactManager.import()/export(): Boolean`拆开。公开`ArtifactStore`只负责observe/ingest/open/snapshot/delete/pin，使用stream而非ByteArray，`ArtifactRecord`增加size、digest、owner、retention和availability reason。平台picker产生的source由`ArtifactImportCoordinator`固定后交store；它不在PluginContext中假设Android picker。

`Exporter`是普通exact contribution或Host built-in sink adapter：输入只能是冻结的ResourceRef/ArtifactRef/run result descriptor，输出到调用方明确选择的平台sink。Resource导出命令显式选择`CURRENT_CONTENT`（默认）或`ORIGINAL_SOURCE`；converted revision的前者输出target contract bytes，后者输出保留的source contract原始bytes，direct/non-imported resource只有存在对应source时才接受后者。`FrozenExportSource.Resource`记录所选view、contract与digest，`ExportCoordinator`在整个写出期间同时持有revision metadata和所选object lease，避免delete/GC竞态。它记录source identity、exporter identity、destination fact和partial/failure；Exporter不拥有或删除源。输出失败返回infrastructure result，不改写OperationOutcome。Android MediaStore/SAF写入是adapter；视觉选择留给UI。

#### Migration

Resource/settings/storage migration descriptor明确owner scope、from/to version、idempotency key和实现exact ref；Resource scope还必须声明source contract与target contract，但不额外公开一个target codec ref。migration implementation读取source-contract inputs并直接输出descriptor声明的target-contract bytes；Resource migration不隐式调用import converter。每个contract owner artifact/module在静态generated descriptor中唯一声明canonical codec。显式update/selection命令先确定target plugin version及其exact dependency closure；Freeze从该closure定位target contract owner和唯一canonical codec，验证其静态support fact并冻结exact refs。caller/domain自定义codec可以继续解析同contract，但不参与group-wide authority migration selection；因此scope跨多个Attack domain时无需逐domain挑validator，也不会因各domain绑定不同supporting codec而猜测或分裂migration。canonical缺失、重复、不在target closure或不支持target contract均在Freeze前/中fail conflict。`PluginMigrationCoordinator`采用三段式生命周期，Manager只在显式选择/更新命令要求时启动：

1. **Freeze（Manager锁内）**：读取显式命令选定的target plugin version/dependency closure、当前scope authority/input revisions和generation，依据已admit的contract owner generated descriptor/manifest static facts解析并验证唯一canonical target codec，取得migration implementation、contract owner与codec的exact installation lease及全部input object leases，把selection/closure、exact refs、support fact与expected availability写`MigrationLedger(PREPARING, expected...)`；锁内不构造或调用插件对象，然后释放`PluginStoreTransactionLock`。
2. **Prepare（锁外）**：在具名、可取消、有deadline的migration-only `PluginRuntimeSet`/module ClassLoader和`PluginContextScope`中构造冻结的exact migration contribution，读取source-contract snapshot并只写声明为target contract的prepared Host objects。插件代码执行期间不持有全局store lock；它不能直接改selection/index/authority。每个output由冻结的target codec完成解析/validation；unsupported contract、错误source/target或decode失败不能进入PREPARED。成功后验证contract/schema/digest并把ledger置为PREPARED；失败/取消/close异常进入唯一failed fact并清理或登记outputs。多输出由output id与冻结input id一一对应；缺失、重复或额外id均失败，不发布部分集合。
3. **Commit（Manager锁内）**：重新读取target selection/dependency closure、scope generation、input revisions、migration implementation availability与canonical target codec exact availability/support fact，以expected值CAS。全部相同才原子发布新metadata/authority和幂等key；任一改变则记STALE并不覆盖新状态。随后锁外关闭runtime/context/leases，pending uninstall才能继续物理删除。

startup recovery对PREPARING/PREPARED ledger只做确定性处理：已存在完整commit marker则完成幂等发布；否则把未引用prepared outputs回收/登记重试，不重新执行插件代码。相同idempotency key重复请求返回已提交facts。多版本并存时不全局扫描、不按最高版本猜测迁移。测试覆盖prepare中selection改变、input revision改变、卸载请求、process death、close failure和重复key。

<a id="host-runtime-kinds"></a>

### 5. 所有插件种类都由现有 package/module/capability 组合表达

#### data-only/profile

manifest module必须显式区分是否含JVM/code registration。仅含`data/resource/i18n`的module由catalog投影到Resource/Artifact，不进入`PluginModuleRuntime`、不要求generated module class，也不创建ClassLoader。若同package另有code module，只加载该module。data-only的依赖、target、selection和provenance仍与普通安装一致。

#### Extractor

Extractor不新增Host registry。它实现公开Operation、ResourceCodec/Matcher或普通Extension Point；caller/domain activation保存exact selection。文件类型/ResourceType只能筛选候选，不能在多个实现中按加载顺序决定。真正Extractor算法和设备证据由后续插件任务拥有；本批用外部fixture及Diagnose测试普通Host承载。

#### Custom

公开`PluginInstallationRef`和`PluginProxy`只允许枚举该exact installation发布的Operation descriptor，并在当前process/runtime把动态调用者的中立结构值投影为本地合同参数后调用dispatcher；当前名为`OperationValue`的树不得因此被解释为Operation transport。Host仍检查installation在Custom caller domain启用和contract shape；它不检查或推断普通Operation的transportability，不自动启动另一个physical run，也不反射implementation或公开ClassLoader/Host internal context。若目标能力必须跨进程，该contract owner需发布一个显式local forwarding implementation；Custom只看见同一Operation合同。中立结构值及Resource contract子集/超集投影由同一批后续差异细化，Resource API不得依赖Operation命名。Custom engine（Lua/JS/WebUI）以后只需适配此port；具体引擎不在本批。

#### Tool capability

toolchain由`ToolCapabilityDescriptor`表达：tool ID/version、supported host/target、input/output kinds、executable/artifact ref。`ToolBindingStore`按caller/domain/target保存exact选择；零候选返回missing，多候选无选择返回conflict。共享core只计算target compatibility、exact binding和provenance plan；Android执行器用显式working directory和argv，不从PATH首项或插件名猜测，并记录tool、输入/输出digest、exit/timeout。JVM headless fixture可以计算Desktop Linux x64 plan但不得启动进程或宣称Desktop tool支持；Desktop process adapter继续`NOT_RUN`。D8作为SDK build tool走Gradle provider，不伪装运行期plugin tool；外部Extractor/profile工具可复用同一artifact/provenance语义。

#### SDK与contract发布

发布集合至少包括：

- `lsprivilege-plugin-api`；
- `lsprivilege-operation-ksp`及KSP provider metadata；
- `org.lsposed.lsprivilege.plugin-package` Gradle plugin marker/implementation；
- schema/manifest tooling所需artifact；
- 每个跨插件Operation合同的独立contract artifact。

它们使用非`unspecified` group/version和一个可配置repository，POM/Gradle metadata声明Java 17/Kotlin兼容性。API dump继续是ABI门；processor/package plugin也有版本一致性测试。`tools/tests`新增真正external fixture：独立settings/build，不引用`:plugin-devel:*` project path或本地未发布JAR，只指向本轮临时Maven repository；生成Provider package和caller package，Host fixture安装后在同一runtime执行跨插件本地Operation，并另以Container root证明worker内冻结闭包的本地调用。fixture不得把Host透明跨进程Operation当成SDK能力。

“同一contract artifact”同时包含编译期和运行期约束：合同由一个manifest exact module拥有并随该owner payload安装；Provider/caller的其他module以compile-only/external方式消费发布artifact，并在manifest依赖owner module。package verifier拒绝非owner payload重复嵌入这些contract classes。ModuleClassLoader沿已解析exact dependency只加载owner的类，因此caller、proxy和contribution看到同一`Class`；仅仅把相同JAR各复制一份不能通过external fixture。

#### Platform payload与KMP边界

manifest/file table显式标记code payload kind和target。Android ClassLoader只接收验证过的DEX/Android-compatiblepayload，Desktop未来接收JAR/classes；native按platform/architecture验证格式。incompatible package仍可安装/列出，但不能进入该Host activation/ClassLoader。

management/package/registry/activation/resource/artifact/Operation core保持`jvmSharedMain`且architecture gate禁止Android import。Android adapters只实现content URI、private dirs、DataStore路径、ClassLoader、process/KRPC、MediaStore/SAF和Android logger。JVM headless fixture以Desktop target执行compatibility/package/data-only逻辑，证明共享core不依赖Android；不实现Desktop product actual，不把fixture命名为Desktop支持。

<a id="host-worker-services"></a>

### 6. Decision、日志和终结都接入现有 RunHost owner，但不成为 Operation transport

KRPC是显式控制流工具。Container bootstrap/terminal、decision、stop与logging各自拥有具名wire和预算；`Operations.resolve`不读取这些wire，也不因某个方法参数可编码而选择它们。Operation声明者可在自己贡献的local forwarding implementation中显式复用适合的KRPC工具，但必须自行声明远端、生命周期和失败语义，Host不提供通用透明转发。

#### Optional decision lane

唯一声明实体是**exact Operation contribution descriptor**，不是Attack、Operation contract或PluginContext。需要decision的实现以`@Contribution(runCapabilities = [DECISION])`（最终annotation拼写由本change API差异拥有）显式声明，并使用factory参数`RunDecisionClient`；该contribution内所有Operation均视为decision-capable，普通Operation应放在未声明能力的另一个contribution。KSP把capability写进generated contribution/manifest descriptor，Host admission核它与factory签名一致。

每次`Container.execute`形成一份physical run；Host只从该run已冻结且实际装载的exact contribution闭包判断是否建立decision lane，并只向其中声明该capability的factory注入client。未声明的contribution不创建service/thread/queue，factory签名不变。声明者在APP_UID/Shizuku worker route中于factory construction时获得client；所选execution domain不支持该显式capability时在构造factory/启动worker前返回具名`RunCapabilityUnavailable`。普通`PluginContext`和Operation contract签名不增加decision字段，也不提供nullable假对象或永久等待。本地`Operations.resolve`本身从不创建decision lane；lane只属于已启动Container run中的显式声明者。

Generated contribution SPI扩为接收Host-owned contribution environment；作者可声明的参数仍是有限白名单（`PluginContext`与本段的`RunDecisionClient`），不是Service locator。Host admission核factory签名、manifest capability与生成descriptor三者一致，防止implementation偷偷索取lane。

wire方向固定：worker `RunDecisionClient`发送`DecisionRequest`到Host；Host `RunDecisionCoordinator`登记pending并把request交给business handler；handler提交`DecisionResponse`；coordinator验证identity/terminal后把completion返回worker。request包含protocol/run identity、requestId、kind、schemaVersion、payload、absolute/remaining deadline；response包含同identity/requestId及answered/rejected/cancelled。UI后继批可以成为handler；本批提供Host business handler port和Diagnose scripted consumer验证，不把Compose callback放进wire或SDK。deadline后handler提交的response是late response，不能改写worker已收到的timeout。

run cancel/stop/death先关闭accepting，令所有pending进入cancelled/worker-dead，再拒绝late response。错误run、unknown ID、duplicate response形成诊断且不修改终态。payload使用`PluginValue`预算，不允许任意对象或FD藏入JSON。

#### Log writer

现有`RunHostLoggingRpc`的record/barrier身份保留，`Channel.UNLIMITED`改为显式有界queue。worker appender定义满队列策略：错误级别可在有界deadline内背压，其余按合同丢弃并累计dropped/truncated；无任何无限内存缓存。Host `RunLogWriter`状态为ACCEPTING→DRAINING→FLUSHED或TRUNCATED/FAILED，写入run-scoped产品文件并向现有Log4j2 sink重投。

barrier只证明截至该ID已接收记录的sink flush结果；worker death前没有barrier则标truncated。terminal business outcome和log state作为两个并列事实保存，任何一方不重写另一方。post-processing只消费已关闭writer产物，不持有RunHost process owner。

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
6. **Runtime kinds/toolchain/contracts**：删除普通Operation透明transport面与`NESTED_OPERATION`自动physical run，保留当前runtime内local proxy/dispatcher；完成data-only、Extractor普通binding、Custom local PluginProxy、tool binding、published SDK/contract external fixture和platform payload validation；Desktop actual保持NOT_RUN。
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
| runtime kinds/Custom/tool binding | public descriptor/proxy在API；resolution于`plugin/host`，KSP/package plugin负责生成和artifact |
| decision/log/terminal | wire/共享状态机在`jvmSharedMain`; Android carrier/进程adapter在`androidMain`; 复用现有RunHost终结owner |
| SDK publication/D8/package | `plugin-devel/api`, `operation-ksp`, `package-gradle-plugin`, `tools/tests` external fixtures |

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
| runtime kinds/contracts | data-only无ClassLoader、Custom exact local proxy、tool conflict、external Maven fixture、本地调用不创建physical run | 外部fixture root由Android Host App UID Container bootstrap后在worker内调用本地provider Operation | 不证明透明跨进程Operation、Shizuku/Desktop支持 |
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
