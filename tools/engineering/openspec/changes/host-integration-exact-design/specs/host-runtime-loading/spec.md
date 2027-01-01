## ADDED Requirements

### Requirement: Host activates AttackSession before execution

PluginContext MUST NOT expose Container. Host SHALL activate exact caller/domain bindings before creating AttackSession. At run time it SHALL bind the applicable Container and call `execute(boundContainer)` exactly once. App UID is first-loop; Shizuku is later.

#### Scenario: preparation 失败

- **WHEN** AttackSession.getQ 抛出 AttackInputException
- **THEN** Host 把错误反馈给 preparation UI
- **AND** 不创建 RunHost physical operation

### Requirement: Container separates business outcome from infrastructure failure

Container MUST hide Binder, PFD, workspace and physical carrier. Attack execution SHALL follow `Host -> AttackSession.execute(boundContainer) -> core -> Container.execute(rootRef,Q)`. Container bootstraps the worker, which instantiates the frozen Operation closure and dispatches root/provider calls locally. Host MUST NOT turn ordinary Operation calls into nested physical runs or force a KRPC interaction lane. A delivered OperationOutcome<R> is business output.

#### Scenario: Later Shizuku increment completes

- **WHEN** core plugin invokes its root Operation through the bound Shizuku Container
- **THEN** worker may deliver one OperationOutcome<R> through Container to AttackSession, which reports it to its runtime UI
- **AND** if no outcome arrives because the worker or transport fails, Host reports RunInfrastructureFailure and releases run occupancy without creating a business result

### Requirement: Infrastructure failure is observed outside business results

Container SHALL throw the public `RunInfrastructureFailure` Exception (message and optional cause) when it cannot deliver an OperationOutcome. AttackSession.execute SHALL propagate it; Host SHALL catch it at that call boundary, release occupancy and display it through AttackUiScope. `onResult` SHALL receive only a delivered OperationOutcome. No result union or failure callback is added.

#### Scenario: Worker panics after partial execution

- **WHEN** the attack worker panics before returning an OperationOutcome
- **THEN** Container throws RunInfrastructureFailure through AttackSession.execute
- **AND** Host catches it at the execute call boundary, releases occupancy and displays it in AttackUiScope without calling onResult

### Requirement: Host freezes generated reference sidecars without interpreting Q

Host MUST use generated Container-root bootstrap metadata to enumerate ResourceRef sidecars required by the first loop and freeze their exact revisions in the run snapshot; ArtifactRef uses the same mechanism in a later consumer increment. This metadata SHALL NOT make ordinary Operations remotely transportable. Worker-scoped ports expose only frozen refs. Host MUST NOT reflect over or interpret business Q fields.

#### Scenario: Declared plan cannot be materialized

- **WHEN** the exact ResourceRef revision is missing or fails decode before Operation entry
- **THEN** Container throws RunInfrastructureFailure through AttackSession.execute and Host releases run occupancy at that call boundary
- **AND** the Diagnose root is not invoked

### Requirement: 合作式终止与日志收尾

取消 MUST 先传递 cooperative stop，由插件清理并退出；Host MUST NOT 默认 kill。cleanup failure MUST 写日志而不得覆写已产生的攻击 outcome。

#### Scenario: 攻击成功但清理日志失败

- **WHEN** Operation 已返回成功且之后 appender close 失败
- **THEN** Host 保留成功 outcome
- **AND** 记录 close failure

### Requirement: Bundled source does not alter runtime identity

After APK discovery, a bundled plugin package MUST use the installed-directory, Registry, caller/domain activation, classloader and Container path shared with imported packages. Source provenance MUST NOT select a different loader or grant implicit binding priority.

#### Scenario: Imported Diagnose version overrides a domain binding

- **WHEN** the user binds one domain to an imported exact Diagnose version while the bundled version remains installed
- **THEN** new sessions in that domain use the imported exact binding
- **AND** other domains may continue using the bundled version

### Requirement: Bundled discovery is generic and manifest-authoritative

Android product assembly SHALL generate one bundled-archive asset index from its configured plugin archive inputs. The index SHALL contain archive paths only; plugin manifest data SHALL remain the sole authority for coordinate, version, target, dependencies and contributions. Host bootstrap SHALL pass every indexed archive through `PluginManager.installBundled` and SHALL NOT branch on a Diagnose path, coordinate, class or contribution ID.

#### Scenario: Two bundled plugins are shipped

- **WHEN** the generated index names Diagnose core and an independent Diagnose Provider archive
- **THEN** Host installs both through the ordinary bundled installer and rebuildable Registry path
- **AND** runtime identity and selection come from each installed manifest rather than its asset filename

#### Scenario: Bundled index is invalid

- **WHEN** an indexed archive is missing, duplicated or rejected by ordinary package admission
- **THEN** bootstrap reports the named archive failure and does not create an active AttackSession
- **AND** no product run path is invoked and previously committed independent installations remain untouched

### Requirement: Host persists one generic per-domain activation record

Host SHALL persist domain-enabled exact installations, selected Attack `ExactExtensionRef`, Operation selections and ordered Extension selections in one atomic record per Host domain ID. Global enable state SHALL remain solely in the global plugin selection store. Restore SHALL reconstruct the binding plan and verify every exact reference before creating plugin UI or AttackSession; missing or incompatible references SHALL leave the record unchanged and fail activation.

#### Scenario: First install has one Attack

- **WHEN** no domain record exists and the globally enabled runtime exposes exactly one Attack contribution with one eligible root, UI profile and SINGLE Provider contribution
- **THEN** Host writes their exact references to the default APP_UID domain record before opening the Attack
- **AND** a restart restores the same references without a plugin-specific store

#### Scenario: First install is ambiguous

- **WHEN** no domain record exists and zero or multiple Attack contributions are eligible
- **THEN** Host reports unresolved Attack selection
- **AND** it does not choose by module, archive or loading order

### Requirement: Attack is the only product run target

Host SHALL use `NoAttackSelected`, `Loading`, `Ready(exactAttackRef, domainId)` and `Unavailable(reason)` states. The persisted exact selection is the sole run target. Host opens by exact reference; non-ready states never execute.

#### Scenario: Fresh install has one eligible Attack

- **WHEN** no activation record exists and the globally enabled runtime exposes exactly one Attack with eligible root, UI and required SINGLE contributions
- **THEN** Host may seed and persist that exact Attack/default APP_UID selection
- **AND** runtime reopen restores the same exact references

#### Scenario: Fresh install has zero or multiple eligible Attacks

- **WHEN** no activation record exists and the eligible Attack count is zero or greater than one
- **THEN** the run state is `NoAttackSelected` until an exact Attack is selected
- **AND** Host does not select by load, module or archive order

#### Scenario: Upgrade does not migrate the old backend-key preference

- **WHEN** an existing installation is upgraded with an old backend-key preference but no exact Attack/domain activation record
- **THEN** Host does not convert that preference into an Attack selection or invoke its old route
- **AND** the run state remains `NoAttackSelected` until the user selects an exact Attack

#### Scenario: No selection, loading or unavailable target

- **WHEN** the run target is `NoAttackSelected`, `Loading` or `Unavailable(reason)`
- **THEN** Run is disabled or reports the current run state
- **AND** no legacy RunViewModel/backend action is called

#### Scenario: Ready target executes its exact Attack

- **WHEN** the run target is `Ready(exactAttackRef, domainId)`
- **THEN** Host opens and executes only that Attack and its persisted caller/domain bindings
- **AND** an Attack with the same business ID from another installation is not invoked

#### Scenario: Fresh app composition uses the generic owner signature

- **WHEN** the Android app is freshly compiled after Host generalization
- **THEN** `UiCompositionOwner`, app composition and the Host Execution surface use the generic run panel/controller signature
- **AND** they compile without Diagnose-specific panel parameters or a legacy RunViewModel fallback

#### Scenario: Two versions share an Attack ID

- **WHEN** two enabled package versions contribute the same Attack business ID
- **THEN** Host can present both exact entries and opens only the reference stored for the active domain
- **AND** no Host class or branch needs to recognize that Attack's product ID

### Requirement: Retain only currently used physical carriers

The product SHALL remove retired business Host paths and diagnostic-v1 product paths. It SHALL retain generic RunHost transport and logging infrastructure only where the Host Container directly calls it, without diagnostic-v1 assumptions.

#### Scenario: Product path scan

- **WHEN** the Host-generalization increment is complete
- **THEN** a forbidden-source scan finds no `BackendCatalogProjection`, `BackendSelectionAdapter`, `BackendSessionStore`, `BackendPresentationRegistry`, `DiagnoseBackendUi`, `BuiltinPluginSeeder`, `AndroidPluginCatalogStore`, old builtin index authority, RunPage legacy RunViewModel fallback, or diagnostic-v1 loader/API/assets/gates
- **AND** tests serving only those paths are removed
- **AND** the Host Container still reaches the generic physical RunHost carrier and logging transport through its direct callers

### Requirement: Cross-plugin Provider resolution follows caller and domain bindings

An Attack-owned Provider point SHALL resolve contributions from independently installed plugins through the caller/domain Extension binding. A required manifest dependency SHALL make the Provider unavailable when its core contract owner is unavailable. If multiple versions are eligible for a SINGLE Provider point, activation SHALL require one exact contribution selection and SHALL NOT defer ambiguity until Provider execution.

#### Scenario: Domains select different Provider versions

- **WHEN** one Diagnose core and two admitted versions of the same Provider are globally enabled and two domain records select different exact Provider contributions
- **THEN** each domain opens its selected Provider from that installation/classloader
- **AND** runtime reopen preserves both choices

#### Scenario: Selected Provider was removed

- **WHEN** the exact Provider selected by a domain record is no longer installed
- **THEN** activation reports the invalid stored reference before AttackSession/UI creation
- **AND** it does not fall back to another installed Provider version
