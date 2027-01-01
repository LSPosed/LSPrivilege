# Host integration design：消费 typed SDK 与绑定 Container

> 本轮重审入口：用户已允许调用者API变化、忽略迁移成本，要求最大采用成熟标准；[标准化重设计草案](../felix-connect-plugin-runtime/design.md)定点重审本文的Operation/贡献生成、分发协议、构造限制、binding实现及framework粒度。相关旧机制不能作为新方案需求；真实业务不变量仍按需求来源判断。草案尚待裁定，生产实施暂停，本文既有实现/验收沿革不被改写。 最新用户纠正进一步以通用Container.execute(lambda)取代Operation-only root；生成入口/捕获/原R映射、不强制Serializable及Attack/session去root/Q的候选合同见该草案§4。本文相反的旧root/固定参数合同仅保留沿革，不得反向约束本轮设计。

## 0. Authority 与状态

本设计只定义 Host 如何消费 [SDK exact design](../plugin-sdk-exact-design/design.md#sdk-exact-design)。SDK 类型、Provider/Resource语义与manifest不在此重复定义。

较新用户裁定由 [complete-plugin-host-non-ui](../complete-plugin-host-non-ui/design.md#complete-plugin-host-non-ui) 接管本文此前deferred的完整Host非UI业务与物理增量。它可以细化本文现有installer/Registry/activation/RunHost owner，但不得建立第二authority；本文既有首纵切证据保持原范围。Shizuku仍属于Android Host承诺，必须保留真实进程/PFD/workspace/stop/death门；现有上游client-death阻断不因新计划消失。

2026-12-20 用户纠正当前术语与 i18n owner：本设计的 Host 产品入口统一称“执行页”，指原 Paths 页面改名后的页面，不是已删除的终端式 `RunPage`；历史证据中的 `RunPage` 仍只表示当时源码符号。Host App 文案使用 Compose Multiplatform Resources，plugin i18n 独立且可选 Fluent；旧 Host/plugin 共用消息 registry 的目标不再有效。

设计起点记录（截至 `6ca1e64acd61ba631e8a2e9118cbb12bcd8ffd20`）：真正 bundled Diagnose 已经过标准 package、APK asset、installer、runtime、ResourceLibrary、APP_UID Container 与 RunPage 纵切；JVM/Android 构建证据不等于设备运行。该时点 Android Host 仍通过 `AndroidDiagnoseV2Bootstrap`、`DiagnoseAttackBindingStore`、`DiagnoseV2RunPanel` 按 Diagnose 命名和选择，因此只证明首条纵切，不是可复用 Host；旧业务 catalog/run 投影和 Diagnose v1 loader/API/assets/tests 仍在工作树。本设计要求删除旧产品路径，以 Attack 为唯一产品运行权威，并让通用 App/Shizuku RunHost physical carrier、Binder/PFD/workspace、RPC transport 与日志基础设施由 Host Container 使用。该历史状态由下方实现状态更新覆盖；此前保留的 v1 loader/API 已于 2026-12-14 从生产树删除，当前产品链不保留兼容 loader。

实现状态更新（2026-12-14，源码/构建证据，不替代设备验证）：Android Host 已用通用 bootstrap、per-domain activation store 与 exact Attack panel 替换 Diagnose 专用产品链；APK bundled index 由可扩展 archive 列表生成，包含独立 Diagnose core/plan-provider 包，Android `CODE` 由 package Gradle 插件通过 D8 生成 dex code root。`PluginRunCoordinator` 要求显式 `PluginRunLauncher`；Android 产品通过 `PreparedPluginRun`、`IRunHost.prepareExecution`、`:flowhost` 和同一 composite KRPC 的 execution/logging 执行，停止请求走 cooperative command。定向 JVM/Robolectric、`compileDebugAndroidTestKotlin`、Android compile 与 APK assembly 检查通过；无 AVD/device，故真实 Android Host 加载/调用 Provider 与设备执行仍 `NOT_RUN`。Shizuku、外部插件导入 UI、i18n 与 native 设备行为也未由这些构建/测试证明。旧 v1 `RunHostPluginLoader` / API 已从生产树移除，当前产品运行不保留兼容 loader。

实现状态与验证更新（`f953ab22`）：正式源码无 v1/v2 package directories 或 `.java` source；当前 API/Host path 与 AppUid launcher 不带代际 package 名。marker recovery 已实现。App targeted 27/27、recovery 20/20、shared JVM 110/110、AndroidHost 63/63、API 14/UI 1/package 15、architecture 15 项且 violations=0；`compileDebugAndroidTestKotlin`、`assembleDebug` 与四项 OpenSpec strict validation 通过。无 AVD/device，Android Provider 真实运行、Shizuku、Desktop 与 i18n 仍 `NOT_RUN` 或未完成。设备边界以此记录为准。

实现状态与 AVD 纵切更新（2026-12-15）：`GhostLock_6_6`（API 35 / Android 15）运行 1/1，bundled Diagnose core 与独立 plan Provider 经 unique Resource 的 exact type/UUID/revision/SHA/content，通过 `@RunDocument` 到达对应 plan check；main PID/UID 为 4737/10214，flowhost PID/UID 为 4823/10214。source sidecar fix 后 6 项 JVM tests 通过。该证据只证明此 AVD 纵切；Shizuku、Desktop、真实攻击后端与冷重启后的 resource selection 仍 `NOT_RUN` / 未关闭，不据此宣称产品攻击闭环或实体设备成功。

实现状态更新（2026-12-15，通用 Host JVM 证据）：`AttackRuntimeHostTest`
现以普通外部插件归档验证 `PluginManager.installExternal`、module classloader、
manifest/KSP registration、exact Attack/UI bindings、`AttackSession` 与
`ATTACK_ROOT` frozen snapshot；测试 launcher 为 fake，因此不替代 physical
RunHost/Android 设备证据。Host 按 extension point 实际解析 UI profile 并以
`attackId` 匹配，允许 profile 来自其他安装/模块；多个 exact profile 写入
activation，可在 run 不活跃时切换而保留同一 session。Provider definition
延至对应 `prepareProvider` 调用时解析与 `open`，同 handle/point 复用；handle
close 会取消并等待其 preparation 退出后关闭 Container。Activation 测试覆盖
同一 caller 在不同 domain 精确选择不同 Provider 版本、关闭并重建
Store/PluginManager/runtime 后恢复 exact refs，以及卸载已选版本后保持原
record 并失败而不回退。源码仍无 Diagnose identity 分支；这批 JVM 证据不覆盖
Shizuku、Desktop、外部导入 UI、冷启动 resource selection 或真实 43499/Extractor。

实现状态与最终验证更新（`042ec244`–`7f194d56`，2026-12-15）：bundled
index 拒绝重复 archive path 并在错误中列出路径；真实 Robolectric bootstrap
测试覆盖缺失 archive 且无临时/安装残留。批次安装中途失败保留已安装包且不
提前改全局选择，修正后重试通过。同一安装身份在 active PluginSet 保留期间
拒绝内容替换且保持旧内容，释放后按既有策略替换为单一目录。

最终门禁在 `--no-configuration-cache` 下通过：shared JVM 105/105、Android
Host 64/64、Android App unit 51/51、Android main/host-test 与 instrumentation
Kotlin 编译、Debug APK 与 AndroidTest APK 装配；architecture
`ARCH_VIOLATIONS=0`、`UNCLASSIFIED=0`，Host/SDK OpenSpec strict validation 均
通过。KSP configuration-cache 下的 `DefaultProject` 序列化是既有工具链警告；
本次验证使用 `--no-configuration-cache`，不作为 Host 阻断。

`GhostLock_6_6` AVD（API 35 / Android 15）在提交 `e7daf0ff` 后完成两轮
`DiagnoseHostVerticalTest`，各为 1/1、instrumentation exit 0。首次清除 App
数据后，唯一 eligible Attack 自动创建 exact APP_UID activation 并直接进入准备页，
无需点击候选；main PID/flowhost PID 分别为 4276/4349，UID 均为 10209。
未清除数据的第二轮从已保存 activation 恢复并通过同一纵切；PID 分别为
4447/4501，UID 均为 10209。两个 flowhost 均正常退出。第二轮仍由测试创建新
Resource，不证明冷启动后选择已有 Resource。该证据只证明 Diagnose/AppUid
Host vertical，不证明真实攻击后端、Shizuku、Desktop 或任意第三方 Android 插件执行。

## 1. 可复用资产与必须退出的合同

可复用实现资产：

- versioned install directories、package scanning、dependency/classloader基础；
- App UID与Shizuku shell RunHost service、Binder/PFD/private workspace和physical lifecycle；
- Log4j2 App context、worker RPC appender、native callback/fd bridge与flush barrier；
- Compose Multiplatform、AndroidX owners、DataStore；
- Gradle package producer、KSP类型分析及fixture基础。

不得因复用而保留public OperationClient/Executor/Catalog、ServiceKey/Scope/Container、PluginStateComponent、ProviderSlot、Consumer/global Source、RunCleanupFact、semanticContentRoot或mandatory interaction lane。Host internal helper可以重写/复用，但不进入SDK。

## 2. 安装、Registry 与 isolation domain

Host把builtin与外部.glplugin.zip交给同一installer。每个group内plugin独立解压到versioned directory；安装目录是authority，Registry是持久化可重建cache。扫描只需解析plugin.conf建立索引；使用文件前按其非空sha256验证，空/缺省sha不检查。

本系统尚未发布；本批运行目录去代际化不读取或迁移旧 `*-v2` 开发数据，已有本地开发态 activation/resource/data 可能重置。这是用户明确接受的唯一基准切换，不定义发布后的升级策略。

Host分开保存global enabled与domain enabled。历史首闭环只写入/读取单一bundled Diagnose exact Attack + default App UID domain所需的最终binding record。当前完整Host非UI批次把同一store扩成多版本、两层enable及需消歧exact bindings的完整业务authority并保证重启保留；completion audit后产品管理/绑定 UI只展示和命令该store，不另建状态。准备期isolation domain根为用户选定的精确Attack contribution/installation与Host domain ID。

Host在当前完整非UI闭包中建立以下通用binding；历史首闭环只消费过root/Provider子集，不再限制Host实现范围：

- caller/domain/contract → one Operation implementation binding；
- caller/domain/SINGLE EP → one contribution binding；
- caller/domain/MULTIPLE EP → effective contribution list；
- caller/domain/contract → 一个声明支持该 exact contract 的 ResourceCodec binding，默认使用随该 contract 生成的 SDK/KSP codec；零个自定义覆盖用默认值，一个自定义覆盖使用已绑定版本，多个未消歧覆盖报告activation conflict。ResourceType只约束typed view接受哪些contract。

冲突在activation阶段可观察；插件不自行搜索版本。一次AttackRun冻结该run使用的PluginSet/bindings，安装或启用变化只影响新run。

### 2.1 Bundled archive discovery is product assembly, not plugin identity

`androidApp` uses one Gradle-owned bundled-plugin archive input collection. Product assembly stages every configured `.glplugin.zip` under `lsprivilege-plugins/` and generates one asset index containing archive paths only. The index does not repeat plugin coordinate, version, target, contribution, hash or dependency metadata: each package manifest remains the sole identity/content authority. Runtime reads the index, copies every listed archive to private temporary input, and passes the complete collection to `PluginManager.installBundled`. There is no `diagnose.glplugin.zip` constant or `if (pluginId == diagnose)` branch in Host runtime.

The build still explicitly decides which plugin archives ship with the product; generalization does not make APK contents depend on filesystem scanning or an online repository. Duplicate/missing index paths or an archive rejected by the ordinary installer make bootstrap fail with the named archive. Already committed independent installations remain valid and the next startup retries the same idempotent install route; Host does not invent group rollback. `installBundled` may seed global selection only through its existing first-install reconciliation and never overwrites an existing user selection.

### 2.2 One generic activation store

`PluginActivationStore` replaces `DiagnoseAttackBindingStore`. It persists one atomic record per Host domain ID with:

- Host domain ID and `ExecutionDomain`;
- exact domain-enabled `PluginPackageIdentity` values;
- the selected Attack `ExactExtensionRef`;
- caller/contract to exact Operation contribution selections;
- caller/extension-point to ordered exact contribution selections, including the selected Attack UI profile and SINGLE Provider point.

Global enable remains solely in `PluginSelectionStore`; the activation record does not duplicate a `globallyEnabled` flag. An installation participates only when global enable and this domain record both include it. The store serializes Host identity models only, never plugin Q/R/Document fields. On open, Host reconstructs `OperationBindingPlan`, verifies every exact installation/ref against the current admitted runtime, and fails activation without rewriting the record when an installation, contribution or contract is missing or incompatible.

On true first install, a default APP_UID domain may be seeded only when the globally enabled runtime exposes exactly one Attack contribution. Host resolves its available root Operation, all UI profiles whose `attackId` matches that Attack, and each SINGLE Provider contribution, then writes their exact selections before opening the AttackSession. Zero or multiple Attack candidates are an unresolved selection, not a reason to pick by load order. Later Attack selection edits this same record; no migration from the unpublished Diagnose-specific store is retained. If there is no matching UI profile, activation fails rather than silently inventing one.

### 2.3 Exact Attack discovery and opening

`AttackRuntimeHost` lists `AttackRuntimeEntry(id, exactRef)` for the active domain and opens by `ExactExtensionRef`, not by display/business `id`. Duplicate business IDs across installed versions are therefore presentable but never ambiguous internally. The application composition root owns one generic runtime state and one generic Attack run panel/controller; no public/App class or callback is Diagnose-named. The run state is only `NoAttackSelected`, `Loading`, `Ready(exactAttackRef, domainId)` or `Unavailable(reason)`; the selected exact Attack/domain and binding record are the sole product run target. No state invokes a legacy action. An unavailable or loading target cannot execute. The Attack selector is the only backend selection UI.

The current backend-key catalog, projection, session store, presentation registry and legacy RunViewModel action have been removed, along with the Diagnose v1 special loader/API/assets/gates and tests that exist only for those product paths. The old backend-key setting is not migrated into a second run authority; the current path uses its exact Attack/domain selection. If exactly one Attack is eligible and no activation record exists, Host writes that Attack's exact default APP_UID activation before opening it. With zero or multiple candidates Host presents no selected Attack and does not guess. The selected route being absent, still loading or unavailable disables/rejects Run and never calls a removed fallback.

The Host creates the Attack context with the persisted caller/domain plan, resolves the exact selected UI contribution, and then lets the AttackDefinition enumerate its Provider points. No Host code knows Diagnose provider point IDs, implementation classes, resource type IDs or Attack IDs.

### 2.4 Independent Provider proof and multi-version behavior

The existing `org.lsposed.lsprivilege.firstparty/diagnose` package remains the core Attack owner but no longer contains its plan Provider implementation. A second bundled package, `org.lsposed.lsprivilege.firstparty/diagnose-plan-provider`, contributes `ProviderDefinition<DiagnosePlanDocument>` to the point defined by the core package. Its manifest declares a required dependency on the exact core coordinate/module contract boundary. The historical first vertical allowed a non-packaged monorepo contract dependency; external SDK/contract publication is now owned by `complete-plugin-host-non-ui` and its independent repository fixture. In every case the provider package must not embed the core implementation jar.

Both archives enter the same generated APK asset index, ordinary installer, Registry and domain activation. The real product path must load the Provider from its own installation/classloader, commit its document through ResourceLibrary and deliver only the resulting `ResourceRef` to the core AttackSession. This is the production consumer proving cross-plugin contribution; a same-package fallback Provider is removed.

Host tests additionally install two independently admitted versions of the provider. With both domain-enabled, the ONE Provider point fails activation unless the caller/domain extension selection names exactly one contribution. Two domain records may select different provider versions for the same core Attack simultaneously. The selected exact provider survives runtime reopen; removing it leaves the record visible but invalid and does not fall back to another version. This behavior has JVM integration-test evidence; it is not a claim that the complete management UI exists.

<a id="p-backend-x-002-registry-foundation"></a>

### 2.5 Business-first owner split

The plugin-management UI and its business foundation are separate implementation streams. The UI may iterate visually, but the following Host-owned facts do not belong to Compose, navigation or an Android screen:

- `PluginManager` owns installation mutations, selection/global-enable mutations, Registry refresh and one coherent management snapshot;
- a Host-internal persistent Registry owns only a derived index of installed plugin manifests and scan diagnostics; the versioned installation directories remain the sole installed-fact authority;
- `PluginSelectionStore` remains the sole owner of selected/LKG/global-enabled state, and `PluginActivationStore` remains the sole owner of exact per-domain enable/binding records;
- runtime loading consumes those stores but does not own the management inventory;
- the application/UI layer may later map a business snapshot to display models, but it must not reconstruct installation, compatibility, dangling-reference or activation-health facts.

The current `AppContainer.pluginManagementState()` projection from `PluginHostRuntime.inventory` and `PluginHostRuntime.selections` is therefore not the final owner boundary. It may remain as temporary UI wiring while this business batch is implemented, but it cannot define the business contract and is not modified by this batch.

Items whose contract depends on the eventual page/navigation structure remain after the UI structure is chosen: plugin action navigation, Compose owner/theme/window integration, runtime overlay presentation and OS shortcuts. ResourceSelector presentation and file-picker interaction are also later UI work; existing `ResourceLibrary`, Provider and import ports keep their non-UI owners. Online repository catalog/download/update/trust are business capabilities, but remain a separate later business increment because the current design explicitly defers their source/trust/update contract; they are not folded into the Registry batch.

### 2.6 Persistent rebuildable Registry

The first business batch introduces one Host-internal Registry under the plugin runtime root. Its persisted representation is a versioned cache, not a user configuration or a second installation database. Cache entries are a relative-directory-keyed discriminated union:

- `ValidCatalogRecord` contains the relative installation directory, exact installation identity, decoded and semantically valid manifest metadata needed for catalog/compatibility/dependency decisions, and a digest of the exact `plugin.conf` bytes used to derive it;
- `InvalidCatalogRecord` contains the relative installation directory, an available manifest digest or read-failure fact, and the diagnostic, but MUST NOT infer an exact identity from directory names.

Operation-descriptor admission and payload verification remain use-time work and are not cached as catalog authority. Duplicate exact identities are invalid only among valid records; a duplicate relative-directory key, including one valid and one invalid entry, makes the whole cache structurally invalid.

Refresh follows one deterministic route under `PluginStoreTransactionLock` for the plugin runtime root:

1. treat an absent installation root as a valid empty inventory; if the root exists it must be a non-symlink directory that can be listed, otherwise return a catalog failure instead of an empty inventory;
2. enumerate version directories without following symlinks;
3. require each `plugin.conf` itself to be a `NOFOLLOW_LINKS` regular file inside that version directory before reading or digesting it; a symlink, directory, escaped path or other non-regular manifest produces an invalid record;
4. read and digest each valid regular `plugin.conf`;
5. reuse a cached record only when the Registry schema, relative directory and manifest digest all match;
6. otherwise parse and semantically validate that `plugin.conf`, producing either a valid or invalid record;
7. discard cache records for directories no longer present and atomically replace the cache with the complete current scan result;
8. if the cache is absent, truncated, syntactically invalid, has an unsupported schema, contains forbidden duplicate records or points outside the installation root, ignore the entire cache and rebuild from the directories.

Cache read/write failure does not change the authority: a readable installation tree is scanned and returned even when the replacement cache cannot be persisted. The caller receives that persistence diagnostic instead of losing the inventory. An unreadable installation root is a catalog failure and is not converted to an empty installation set.

The Registry cache is never trusted to execute code or open payload files. `PluginDirectoryReader`/runtime admission still validates the current package layout, declared payload set, applicable hashes, operation descriptors and sealed Android code roots before the installation participates in a `PluginSet`. A manifest edit that preserves filesystem timestamps still invalidates the Registry because freshness uses the manifest bytes digest. Payload changes that do not change `plugin.conf` may leave catalog metadata reusable, but cannot bypass the existing use-time admission checks.

### 2.7 Reconciliation and runtime-independent management snapshot

`PluginManager.managementSnapshot()` reads the refreshed Registry plus selection/global-enable state and all persisted activation records while holding `PluginStoreTransactionLock` for the plugin runtime root. That existing reentrant in-process and file-backed cross-instance/process lock is the single linearization boundary for this snapshot. Registry refresh/cache replacement, selection/global-enable reads and writes, activation diagnostic enumeration, and activation strict reads/writes all participate in it. `plugin-state.lock` may remain an inner serialization detail of `PluginManager` mutations but is not a second snapshot authority. `PluginActivationStore` may keep its current direct Android call sites because the store itself acquires `PluginStoreTransactionLock`; nested acquisition on the same root uses the existing reentrant path.

The snapshot returns Host business models only; no Compose annotation, localized string, icon, navigation destination or click callback enters this package.

For every exact installation or persisted reference, the snapshot reports facts rather than silently rewriting authority:

- present/valid manifest, invalid manifest or missing installation;
- Host compatibility and global-enabled state;
- selected and last-known-good identity, including dangling or corrupt selection state;
- per-domain activation health: valid, corrupt record, missing installation, globally disabled installation, incompatible installation, missing contribution or binding conflict;
- Registry cache condition: reused, rebuilt, or rebuilt but not persisted.

Automatic repair is limited to the derived Registry cache and interrupted installer transactions already owned by the installer. Selection, LKG, global-enable and activation records are user/runtime choices and forensic recovery facts; refresh must not delete, replace, disable or load-order-fallback them. A dangling exact provider/Attack remains visible and invalid, preserving the existing no-fallback contract. Later explicit repair commands may rewrite those stores, but require their own business design and are not smuggled into a catalog read.

`PluginSelectionStore` owns both strict execution reads and a diagnostic management read. The diagnostic result preserves every independently decodable selection and identifies each corrupt coordinate; global-enable is separately represented as valid, missing or corrupt. A missing selections root with no selection entries is a valid fresh empty state. Once any valid or corrupt selection entry exists, a missing global-enable authority is a diagnostic state and MUST NOT be silently reconstructed from selected identities. The strict execution read fails closed for missing/corrupt global-enable authority in that non-empty state; management tolerance does not change or replace strict runtime behavior. Writes determine the prior global-enable state before creating the first selection and, under the same linearization lock, persist the resulting enabled set so normal first-install selection does not depend on the removed read fallback. A crash between atomic store files remains observable as a diagnostic rather than being guessed away.

Runtime construction continues to fail closed for an invalid active domain, but that failure is separate from catalog readability. The Android composition root will later hold management state and run/activation state independently, so an invalid activation can disable execution without erasing the installed inventory. That application/UI integration is outside this business batch; the batch completes when the independent snapshot is callable and fully tested without Compose or Android.

### 2.8 First business implementation batch

Baseline is `65d02934bd708f1619dd3ad44c0fc59de7fcdd7c`. The implementation batch is limited to the following owner closure:

- `shared/src/jvmSharedMain/kotlin/org/lsposed/lsprivilege/plugin/host/PluginRegistry.kt` (new): cache schema, validation, rebuild and atomic persistence;
- `PluginHostModels.kt`: Registry/reconciliation/management business facts;
- `PluginHostState.kt`: selection/global-enable diagnostic read, strict execution mapping, first-write ordering and no-fallback semantics while retaining this store as sole owner;
- `PluginPackageStorage.kt`: split catalog manifest reading from existing use-time full package admission without weakening the latter;
- `PluginActivationStore.kt`: make strict reads/writes and diagnostic enumeration participate in `PluginStoreTransactionLock`, while retaining strict `read(domainId)` behavior used by execution;
- `PluginManager.kt`: expose the coherent management snapshot; runtime inventory may consume Registry directory candidates but MUST re-read and fully admit each package before resolution, preserving installer/selection/runtime ownership;
- focused JVM tests for fresh absent/non-directory/unreadable installation roots; cache missing/corrupt/stale/add/remove/non-persistable; symlink/directory/invalid manifests and invalid records without fabricated identity; corrupt selection, corrupt/missing global-enable with existing selections, unchanged store bytes after diagnostic reads, dangling activation references, no fallback, catalog readability despite activation failure, and a deterministic lock interleaving proving a snapshot observes the complete state before or after an activation mutation but never a torn combination;
- architecture inventory only where required to register the new/moved Host owner and tests.

Explicitly preserved: `AppContainer`, all Compose/UI files and UI DTOs; navigation/actions/overlay/shortcuts; online repository/download/signing; ResourceSelector presentation/import picker; existing public SDK contracts; plugin manifest format; installer directory authority; runtime payload verification; RunHost/Container/resource execution; Desktop actuals. No compatibility reader, second Registry, background watcher, retry worker or live-update generation is introduced.

Verification for this batch is JVM business behavior plus applicable architecture and Android compile/assembly gates. It does not claim visual acceptance, Android device execution, Shizuku, Desktop, external online update or real attack support. Production implementation starts only after this L-level refinement passes author self-check, non-author design review and user approval.

## 3. Host App UI 与 AttackSession

Host执行页（原 Paths 页面）拥有Attack选择器和统一运行按钮；它不是旧终端窗口。当前通用化增量从 activation store 读取 exact Attack，枚举模型已经支持以后选择器展示所有 `AttackRuntimeEntry`；完整管理 UI 仍后续。选择一个AttackDefinition并完成domain activation后，Host创建一个core AttackSession，并解析已绑定的 AttackUiProfile/Host最简终端模板；profile切换只销毁UI-local state，保留core preparation。Host不要求每个Attack具备固定的ResourceSelector入口；Attack UI可按需嵌入零个或多个ResourceSelector。

Host在插件Compose根提供LocalPluginContext、标准Lifecycle/ViewModel/SavedState owners、theme/window/locale与Compose resource环境；UI SDK可为插件提供推荐但非强制的Fluent集成。Host App自己的文案直接使用Compose Multiplatform Resources，不进入plugin Fluent/message bundle。Host只共享实际提供的依赖包，不以整个androidx命名空间拒绝插件私有库。

没有可用UI时，只有Attack显式选择的Host模板可用；Host不推断first contribution或注入决策状态机。普通运行必须始终由Host按钮进入。

## 4. ResourceSelector 与 Host存储实现

ResourceSelector由Attack UI按需嵌入，但其通用行为由SDK/Host托管：existing、import、有效ProviderDefinition列表、选择和提交反馈。Provider只publish T。Host ResourceLibrary实现负责group-scoped user resources及package read-only resources、metadata index、revision、事务与索引；PluginStorage负责plugin-scoped install files/data/cache。ResourceCodec按exact contract、domain和caller binding确定性解析；Matcher/CrudHooks与UI ResourceEditor按ResourceType、domain和caller binding解析。contract owner负责bytes格式与语义，type owner负责typed业务视图，而Host保持transaction/index/path/delete-retry owner。

正常顺序：

1. Provider UI产生T；
2. Selector调用Library create/update；
3. 物理commit成功并返回ResourceRef<T>；
4. Selector确认generation仍有效；
5. 更新AttackSession preparation。

任何失败、取消或迟到结果都不改变当前ref。包内受保护resource编辑时复制到user library。ArtifactStore为KO/boot.img等提供stream/path/ref，不把大文件写入Document数据库。

## 5. Host run入口与 Container

运行开始时：

1. Host等待preparation I/O完成并调用AttackSession.getQ()；
2. AttackInputException回到preparation UI，不创建physical run；
3. Host按已选execution domain绑定Container，并只调用一次`AttackSession.execute(boundContainer)`；
4. AttackSession以`Container.execute(rootRef,Q)`显式bootstrap一次RunHost physical carrier；worker装载冻结闭包、实例化Operation contribution并本地dispatch root。root在worker内调用的其它Operation继续走同一runtime本地dispatcher，不自动创建nested physical run；Host不再次直接调用Container；
5. 收到OperationOutcome<R>时，Host调用`AttackSession.onResult(outcome)`并由当前AttackUiScope展示业务结果；
6. 若Container不能交付业务终态，它抛出`RunInfrastructureFailure`。AttackSession.execute不转换或吞掉它，Host在execute调用边界捕获该异常，释放run occupancy并把该基础设施事实交给当前AttackUiScope单独展示；不调用onResult，不合成R或OperationOutcome；
7. Host关闭logging/runtime/workspace；close failure只记日志，不改已收到的outcome。

Container隐藏AIDL、PFD、workspace与physical DTO。取消映射cooperative stop，插件自行清理/exit；Host不默认kill。Host death由worker检测后请求stop、尽量cleanup并exit，不设计restart recovery。

Host不读取Q字段；generated Container-root bootstrap metadata随request列出Q引用的ResourceRef/ArtifactRef，但不把普通Operation变为可传输调用。Container在同一run snapshot冻结exact ref/revision，worker-scoped Library/Artifact ports只解析该snapshot中的ref。历史首闭环只实现ResourceRef；当前完整Host非UI批次同时完成ArtifactRef的同路径冻结/读取。缺失、revision drift、materialize/decode失败发生在worker本地root入口前并由Container抛出RunInfrastructureFailure。

## 6. Logging 与 native

App/Host/插件UI都使用同一产品Log4j2 context中的独立logger。worker plugin logger经RPC appender重投；native callback/fd进入worker插件logger。记录与barrier走日志基础设施，不复活LogHub/LogDraft或混入Operation result。writer/post-processing后续。

Host parent loader为SDK及其明确共享依赖提供稳定identity，包括选定JNA；Android packaging提供匹配jnidispatch。当前target的manifest native-search目录在worker加载前配置。Host不创建插件binding、不解析symbol、不禁止trusted plugin的JNA/JNI/System.load或同进程native类型。

## 7. Bundled Diagnose Host walkthrough

以下是全部能力与UI最终接通后的产品链，不是当前Host非UI批次的UI前置。历史首闭环只取其中统一安装、exact Attack/default App UID binding、Live Provider→ResourceRef、一个由Container bootstrap后在worker内本地dispatch的suspend root与final report路径；当前先完成其余通用Host非UI owner和Shizuku物理门，completion audit后再接管理与运行UI。

1. Android product assembly把 core 与独立 plan-provider archive 写入 generated bundled index；通用 bootstrap 逐项交给普通installer。Registry/run page读取generic exact Attack/default domain record，后续产品管理UI才展示多版本global/domain enabled与binding。后续用户选择不得被bundle更新覆盖。
2. Host列出所有 active exact AttackDefinition，以存储的 exact ref 打开 Diagnose core，按同一 caller/domain binding 解析来自独立插件的 Provider 与 UI contribution；完整Host非UI批次已建立其他Operation、EP、codec/resource-hook的通用binding，即使Diagnose暂未消费也不按加载顺序回退。
3. 用户在ResourceSelector选择existing/import/Live Provider。Provider publish DiagnosePlanDocument；codec/hooks/Library commit成功且generation仍有效后Selector才把ResourceRef写回session。ArtifactStore独立返回optional ArtifactRef。
4. 历史首闭环preparation只需Live Provider与generated/default codec；root Q含ResourceRef。当前Host非UI批次完成额外local Operation承载、Artifact与Payload/Finish通用路径；不为凑测试修改Diagnose root合同，适用处由Diagnose消费，其余由external fixture证明。
5. runtime overlay显示plugin-local Continue/Stop与MinimalRunLog；logs不等于R。Continue后Host按全局设置绑定默认App UID或用户明确选择的Shizuku Container。
6. session调用Container；worker按冻结binding解析root Operation，读取PluginFiles data和frozen resources/artifact，写Log4j2并执行无特权只读检查。基线不要求JNA/native。
7. 收到OperationOutcome<DiagnoseReport>时，Host只把该真实outcome交给onResult并更新runtime overlay。若panic/transport先断，Container抛RunInfrastructureFailure，经AttackSession.execute传播；Host在该execute调用边界释放run占用并由AttackUiScope单独展示，不调用onResult，也不伪造R/outcome；已提交资源仍在Library。

这条链中Host不解释Document字段/Q/诊断阶段，Provider不管理持久化，UI拿不到Container，builtin来源不改变runtime。

## 8. 历史消费者纵切与当前完整 Host 非 UI 增量

首个增量已经与真实 `bundled-plugins/diagnose` 同时交付。当前 Host 通用化增量直接替换首切片的 Diagnose 专用 bootstrap/store/panel，同时把 Provider 移到独立真实 package；它不预建完整管理中心，也不等待 43499。只有这条 product path 与 focused fixtures 同时通过，才可声称 Host 不依赖 Diagnose 特判。

较新用户裁定已经取代“后续由Diagnose caller逐项拉入”的排序。当前`complete-plugin-host-non-ui`先完成existing/import/Artifact/hooks、其它Operation/EP、Payload/Finish、plugin localization/settings/files/storage/logging、Shizuku及多版本binding的非UI实现与证据；Diagnose覆盖适用产品用法，external fixture/Android adapter覆盖distribution、SDK和tooling。多版本binding UI与其余页面接线必须等待completion audit，且只消费同一非UIauthority。

切换不保留v1兼容层；当前没有v1 bundled plugin可回退。某个后续增量失败只阻断该能力，不取消已经观察到的首闭环，也不重新引入diagnostic-v1。

## 9. 验证

- 通用化 product：generated bundled index中至少有 Diagnose core 与独立 provider 两个真实 archive；通用 bootstrap 不含 Diagnose ID/path/class，exact Attack/default-domain record从 generic store恢复，Provider从另一 installation/classloader产生Document并经 ResourceLibrary/Container得到final report。
- 通用化 fixtures：0/1/2 Attack first-install seed；missing/index/install failure；generic record round-trip/corruption/missing ref；同一精确安装身份（坐标、`versionCode` 与 target 相同）的内容替换在 active `PluginSet` 保留期间必须拒绝、释放后按 installer policy 替换；不同 `versionCode` 可并存并由 per-domain exact selection 选择，runtime reopen 后保持选择；selected provider 卸载后不得 load-order fallback；`UiCompositionOwner`/App/Host执行面通用签名 fresh compile。
- 当前Registry/binding：部分安装/升级/多版本、global+domain非UIstate、contract conflict、SINGLE/MULTIPLE与per-caller selection在完整Host非UI门验证；UI只在之后消费该状态。
- 后续UI/Resource/context：UI呈现仍后继；existing/import、codec/matcher/editor/CRUD hooks、Artifact、localization/settings/files/storage、log writer等非UI能力已迁入`complete-plugin-host-non-ui`，由Diagnose适用consumer、external fixture和failure cases分层验证。
- 后续Android：Shizuku、PFD/workspace、cooperative stop、host death、panic/no-outcome和logging barrier已迁入`complete-plugin-host-non-ui`的Android Host完成门；不改变历史App UID首闭环证据范围，但在该新change完成前必须关闭其具名物理门。
- 真实43499 preparation/native/panic风险窗口另按后继真机门验证；Diagnose不标攻击supported。

## 10. Deferred

完整Host插件管理/绑定UI、与页面结构绑定的action navigation/Compose host/overlay/shortcut呈现仍deferred到非UI闭包后。原列的Custom Host port、Exporter、repository/download/update/signing、contract发布、Resource迁移、D8工具、log writer和通用Extractor承载已迁入`complete-plugin-host-non-ui`；具体Custom引擎、真实43499/Extractor业务、optional native/JNA Diagnose probe及Desktop Container/product actual仍deferred/`NOT_RUN`。Registry/cache/reconciliation/runtime-independent management snapshot已完成基础批并由新change继续扩充，不授权UI接线。业务legacy catalog/run与Diagnose v1产品路径的删除属于既有批次，不是远期项。
