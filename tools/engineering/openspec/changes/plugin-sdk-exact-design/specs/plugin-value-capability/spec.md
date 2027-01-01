## ADDED Requirements

### Requirement: ResourceLibrary returns contract-classified typed objects transparently

ResourceLibrary SHALL expose typed query/CRUD through ResourceRef<T> and ResourceType<T>. Every persisted revision, package resource and ResourceRef SHALL carry a stable Resource contract identity that owns its bytes format and semantics. ResourceType SHALL define a typed query/business view and accepted contracts; it SHALL NOT replace or infer the persisted contract.

#### Scenario: Caller reads a saved profile

- **WHEN** a caller opens ResourceRef<ProfileDocument>
- **THEN** ResourceLibrary returns ProfileDocument or a typed decode failure
- **AND** the selected parser has declared support for the ref's exact contract
- **AND** the caller does not manually locate or parse storage bytes

### Requirement: Host parses Resource values through declared contract support

Host SHALL invoke a codec that declares support for the exact persisted contract so callers read and write T without manually moving serialized bytes. Host SHALL not interpret T fields.

#### Scenario: ResourceType accepts several contracts

- **WHEN** a ResourceType accepts two contracts and a ref records one of them
- **THEN** Host selects a codec that declares support for the recorded contract
- **AND** it does not infer the format from ResourceType

### Requirement: Codec declares supported Resource contracts

SDK/KSP SHALL provide a default codec for a generated Resource contract. A ResourceCodec<T> contribution SHALL declare the exact Resource contracts it can parse and emit. Declaring support means decode and validation accept valid bytes for that contract and encode emits bytes of the requested supported contract.

#### Scenario: Type uses default codec

- **WHEN** a generated Resource contract has no custom codec
- **THEN** SDK uses the generated/default codec that declares support for that contract

#### Scenario: Multiple plugin versions provide a codec

- **WHEN** multiple ResourceCodec contributions supporting the same contract are visible to a caller
- **THEN** Host uses the explicit caller/domain binding if present
- **AND** otherwise activation reports an unresolved conflict instead of selecting by load order

### Requirement: Host owns Resource persistence and contract codec selection

Host SHALL own physical transaction, indexing and file/database placement. Host SHALL resolve one supporting codec by `(contractId, domain, caller)`; it SHALL NOT select by ResourceType, media type, plugin version or plugin load order. A binding change SHALL NOT reinterpret or rewrite an existing revision's contract.

#### Scenario: Codec binding changes after a revision is stored

- **WHEN** caller/domain selects another codec that supports the same contract
- **THEN** the existing revision keeps its recorded contract and bytes
- **AND** Host does not rewrite or reinterpret it as another contract

### Requirement: Resource contract conversion is explicit

A ResourceContractConverter contribution SHALL declare one exact source contract and one exact target contract. Host SHALL only invoke steps explicitly selected by the current command and SHALL validate a published target through a codec supporting its target contract. The current external-import command selects exactly one source→target step. Resource migration has its own exact implementation and SHALL NOT implicitly compose the import conversion pipeline.

#### Scenario: Legacy profile is imported for a current profile consumer

- **WHEN** imported bytes declare a legacy profile contract and the selected ResourceType accepts the current profile contract
- **THEN** Host invokes the explicitly selected legacy-to-current converter
- **AND** validates the output with a codec supporting the current profile contract before commit
- **AND** the committed ResourceRef records the current profile contract

#### Scenario: No converter is selected

- **WHEN** a resource contract is not accepted by the requested ResourceType and the command supplies no conversion step
- **THEN** Host returns unsupported-contract without calling an unrelated codec
- **AND** no Resource revision is published or selected
- **AND** the fixed source input is reclaimed or recorded by the same recovery ledger

### Requirement: Host does not infer a conversion graph

Host SHALL NOT search the installed converter graph or infer a path from media type, ResourceType, plugin version or codec binding. This non-inference rule does not prohibit a future named caller from defining and submitting an explicit ordered conversion plan.

#### Scenario: Several indirect converters exist without an explicit plan

- **WHEN** the current command supplies no conversion step but several installed converters could form a chain
- **THEN** Host does not search, construct or run that chain
- **AND** it does not infer conversion from media type, ResourceType, plugin version or codec binding

### Requirement: Matcher and CRUD hooks preserve Host ownership

A ResourceType MAY have caller/domain-bound ResourceMatcher and ResourceCrudHooks contributions. Matcher SHALL only decide semantic suitability of a candidate. CRUD hooks MAY validate or normalize before Host commit and observe a completed commit, but Host SHALL remain the sole transaction/index/path owner.

#### Scenario: Validation rejects an update

- **WHEN** the type hook rejects the proposed value before commit
- **THEN** ResourceLibrary does not publish a new revision
- **AND** the previous ResourceRef remains selected

### Requirement: Provider publishes before selection changes

Provider SHALL publish T to ResourceSelector. ResourceSelector SHALL commit T through ResourceLibrary before writing ResourceRef<T> into AttackSession. Failed, cancelled or stale publication SHALL leave the previous selection unchanged.

#### Scenario: Commit fails

- **WHEN** ResourceLibrary cannot commit published T
- **THEN** Selector leaves the previous ResourceRef selected

### Requirement: Package and user resources share one query view

Data-only package resources, user imports and generated resources SHALL be queryable through the same ResourceLibrary type view. Package resources SHALL remain read-only; editing one SHALL copy it into the user-owned group library.

#### Scenario: Edit packaged resource

- **WHEN** an editor modifies a read-only packaged resource
- **THEN** ResourceLibrary creates a user-owned copy

### Requirement: User resources survive plugin update

User-generated resources SHALL be stored by plugin group independently of installed version directories. Updating, uninstalling or installing another plugin version SHALL not silently delete them.

#### Scenario: Plugin version updates

- **WHEN** a plugin version is replaced or added
- **THEN** group-scoped user resources remain available

### Requirement: Artifact is a file reference, not a fake Document

ArtifactStore SHALL ingest/open/materialize large or opaque files such as KO and boot.img through ArtifactRef. SDK SHALL NOT require them to be loaded into ByteArray or represented as a structured Document.

#### Scenario: Provider publishes KO

- **WHEN** a Provider supplies a KO file
- **THEN** ArtifactStore returns ArtifactRef without loading all bytes as Document

### Requirement: PluginStorage remains available

PluginStorage SHALL expose scoped install/data/cache FileSystem paths. SDK-managed ResourceLibrary SHALL not prevent a trusted plugin from using files, JSON, Room, DataStore or another store directly.

#### Scenario: Plugin stores private JSON

- **WHEN** a plugin chooses its scoped data path
- **THEN** it can persist JSON outside ResourceLibrary

### Requirement: Aggregate identity and cleanup facts are absent

Public values, generated descriptors and RPC SHALL not contain semanticContentRoot, aggregate ZIP identity, RunCleanupFact, cleanup owner ids or cleanup verdicts. Optional per-file SHA remains integrity metadata only.

#### Scenario: Runtime cleanup fails

- **WHEN** cleanup fails after an outcome exists
- **THEN** failure is logged without a public cleanup fact
