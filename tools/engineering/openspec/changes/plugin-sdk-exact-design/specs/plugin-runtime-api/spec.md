## ADDED Requirements

### Requirement: Public SDK exposes typed Operation proxies

Public SDK SHALL expose Operations.resolve<T>() and generated proxies preserving each contract function as ordinary or suspend. Resolution and dispatch SHALL remain local to the current process or Container runtime. Public SDK SHALL NOT expose OperationClient, OperationExecutor, OperationCatalog, public Service lookup, caller-owned proxy close or a Host-generated transparent remote Operation route.

#### Scenario: Caller invokes a suspend contract

- **WHEN** a caller resolves a suspend Operation contract in its active isolation domain
- **THEN** it receives a typed proxy with the same suspend signature
- **AND** the current local runtime routes the call to the saved caller/domain/shape binding
- **AND** the call does not start another process or physical run

### Requirement: Operation supports functions and classes

@Operation SHALL support top-level functions, ordinary instance members, Kotlin object/companion, JVM static functions and whole class contracts. Ordinary instance implementations SHALL be supplied by an explicit @Contribution implementation or factory; annotating a member alone SHALL NOT trigger hidden construction.

#### Scenario: Existing instance is factory-bound

- **WHEN** a plugin contributes a factory returning an existing implementation instance
- **THEN** every published Operation on that instance uses the explicit binding
- **AND** Host does not construct a second hidden parent object

### Requirement: Contract class and shape are the authority

Generated contract class/interface and its same-source descriptor SHALL be the only contract authority. Plugin versionCode SHALL NOT decide contract compatibility. Same identity and shape SHALL merge; same identity with different shape SHALL conflict.

#### Scenario: Compatible feature is added

- **WHEN** a developer needs a new callable function without breaking an existing class contract
- **THEN** the developer publishes a new single-function contract
- **AND** existing bindings remain unchanged

### Requirement: Extension Point is an ordinary interface

An interface annotated @ExtensionPoint SHALL define a SINGLE or MULTIPLE point. Implementations and explicit factories SHALL use one @Contribution form. ExtensionArea SHALL remain flat and SHALL NOT create nested registries or Provider-specific contribution kinds.

#### Scenario: SINGLE has multiple effective implementations

- **WHEN** activation resolves more than one effective contribution for a caller/domain SINGLE point
- **THEN** Host reports a binding conflict before use
- **AND** the caller does not implement ambiguity handling

### Requirement: PluginContext excludes Container

PluginContext SHALL expose Operations, Extensions, ResourceLibrary, ArtifactStore, PluginStorage, PluginFiles, scoped DataStore<Preferences> and Log4j2 Logger. It SHALL NOT expose Container or RunHost physical APIs.

#### Scenario: Plugin UI obtains its context

- **WHEN** Host renders plugin Compose UI
- **THEN** LocalPluginContext provides ordinary plugin capabilities
- **AND** UI cannot obtain a Container from that context

### Requirement: AttackSession owns Q and attack orchestration

AttackDefinition SHALL be a contribution to the Host global MULTIPLE Attack point and SHALL create one core-owned AttackSession. AttackSession SHALL provide getQ(), execute(bound Container) and final onResult(OperationOutcome<R>). Host SHALL call execute once; the session owns all Operation orchestration through that Container. Host SHALL not inspect or rewrite Q.

#### Scenario: Host starts an attack

- **WHEN** preparation succeeds and the user presses the Host run button
- **THEN** Host binds the globally selected App or Shizuku Container
- **AND** passes it to AttackSession.execute
- **AND** Container bootstraps the frozen run and invokes the published root through a local dispatcher inside the target worker

### Requirement: Container is the only standard attack execution route

Container SHALL treat the declared root OperationRef<Q,R> plus complete Q as an explicit physical-run bootstrap request. It SHALL load the frozen plugin/binding closure in the selected worker and invoke the root there. A delivered business result is returned as OperationOutcome<R>; cancellation requests cooperative stop.

#### Scenario: Plugin needs internal retry confirmation

- **WHEN** an AttackSession chooses to ask the user before another internal retry
- **THEN** the core/plugin UI may implement that control flow
- **AND** the ordinary Container contract remains unchanged

### Requirement: Container runtime keeps Operation dispatch local

The worker SHALL instantiate the selected Operation contributions and invoke the root through its local dispatcher. Operations resolved by that root SHALL remain in the same worker and SHALL NOT automatically create a nested physical run.

#### Scenario: Root calls a selected provider Operation

- **WHEN** the bootstrapped root resolves and calls a selected provider Operation
- **THEN** the provider is invoked through the same worker's local dispatcher
- **AND** Host does not start another physical run for that call

### Requirement: Execution domains name only implemented Container kinds

For the Android first slice, public ExecutionDomain SHALL use the exact values APP_UID and SHIZUKU_SHELL. The current implementation value HOST SHALL be migrated rather than treated as the target name; Desktop SHALL not add a placeholder execution value before its Container exists.

#### Scenario: Desktop Container is not implemented

- **WHEN** the shared SDK is compiled for the future Desktop target before a Desktop Container exists
- **THEN** the public execution-domain set does not advertise a placeholder Desktop value

### Requirement: Infrastructure failure stays outside business outcome

Container SHALL throw the public `RunInfrastructureFailure` Exception (message and optional cause) when it cannot deliver an OperationOutcome. AttackSession.execute SHALL propagate it; Host SHALL catch it at that call boundary, release occupancy and display it through AttackUiScope. `onResult` SHALL receive only a delivered OperationOutcome. No result union or failure callback is added.

#### Scenario: RunHost transport closes before terminal

- **WHEN** the RunHost transport closes without a business terminal
- **THEN** Container throws RunInfrastructureFailure through AttackSession.execute
- **AND** Host catches it at the execute call boundary, releases occupancy and displays it in AttackUiScope without calling onResult

### Requirement: Container root bootstrap metadata owns reference discovery

Generated metadata for an Attack root SHALL enumerate ResourceRef and ArtifactRef values carried by Q without Host reflection. It is scoped to Container bootstrap and SHALL NOT make ordinary Operations remotely transportable. Container SHALL freeze exact revisions with the request, and worker resource ports SHALL resolve only those refs. A missing, changed, materialization or decode failure before local root invocation SHALL surface as RunInfrastructureFailure rather than R.

#### Scenario: Resource changed after preparation

- **WHEN** a declared ResourceRef revision cannot be frozen for dispatch
- **THEN** the root Operation is not invoked
- **AND** Host reports infrastructure failure without fabricating OperationOutcome

### Requirement: Host cleanup does not rewrite business outcome

Payload, Finish, domain cleanup and R SHALL remain inside plugin Operation/Attack semantics. Host runtime cleanup failure SHALL be logged internally and SHALL NOT create RunCleanupFact, cleanup verdict or a replacement outcome.

#### Scenario: Runtime close fails after successful attack

- **WHEN** the plugin has returned a successful OperationOutcome<R> and later Host close work fails
- **THEN** the successful outcome remains the business result
- **AND** the close failure appears only in diagnostics/logging

### Requirement: Dynamic access reaches only published Operations

PluginProxy MAY expose published Operations of an exact PluginInstallationRef to Custom/advanced callers in the current runtime. It SHALL NOT expose implementation reflection or synthesize cross-process invocation. Local contracts MAY use native/JNA types. A contract owner needing another process SHALL contribute an explicit local forwarding implementation and own its wire, failure and lifecycle semantics.

#### Scenario: Custom selects a specific backend version

- **WHEN** Custom resolves an enabled PluginInstallationRef explicitly
- **THEN** it can invoke that version's published low-level Operation
- **AND** ordinary caller/domain bindings remain unaffected

### Requirement: Generated SPI is not author API

KSP/Gradle SHALL generate contract descriptors, local proxies, local dispatchers, instance bindings and module registration. Container-root bootstrap metadata MAY be generated for the explicit Attack root boundary, but KSP SHALL NOT infer a transparent remote adapter from an ordinary Operation signature. Plugin authors SHALL NOT be required to implement Generated SPI, OperationClient or Host service interfaces manually.

#### Scenario: Author marks an implementation

- **WHEN** a plugin author annotates a supported function or class
- **THEN** generated build output supplies its proxy and dispatcher glue

### Requirement: Resource behavior uses flat contract-aware contributions

ProviderDefinition, ResourceCodec, ResourceContractConverter, ResourceMatcher and ResourceCrudHooks SHALL be ordinary flat Extension Point contributions resolved for the current caller/domain. ResourceCodec SHALL declare supported contract identities; ResourceContractConverter SHALL declare one exact source and target contract.

#### Scenario: Multiple providers serve one type

- **WHEN** a ResourceSelector opens a type with several effective ProviderDefinition contributions
- **THEN** it lists those definitions under the current caller/domain binding
- **AND** opens only the Provider selected by the user

### Requirement: Resource contributions do not take Host ownership

ProviderDefinition SHALL create an on-demand ResourceProvider UI/session and SHALL NOT own persistence, selection or a nested Provider registry. CRUD hooks SHALL NOT own Host transactions, indexes, physical paths or delete retry.

#### Scenario: CRUD hook validates an update

- **WHEN** Host invokes a ResourceCrudHooks contribution before commit
- **THEN** the hook may validate or normalize the proposed value
- **AND** Host retains transaction, index, physical path and retry ownership
