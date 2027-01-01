## ADDED Requirements

### Requirement: Each plugin owns one HOCON manifest

Every independently installable plugin SHALL contain one plugin.conf HOCON manifest. The parsed manifest schema SHALL follow the LSPrivilege API version; no separate JSON manifest version authority is required.

#### Scenario: Gradle DSL generates the manifest

- **WHEN** a plugin author supplies mandatory manual fields and Gradle build outputs
- **THEN** the package plugin generates one plugin.conf object matching the API schema
- **AND** hand-authored and generated facts do not create two authorities

The plugin identity in that manifest SHALL include both groupId and pluginId so independently installed versions and group-owned user resources do not rely on distribution directory inference.

#### Scenario: Two groups reuse a local plugin id

- **WHEN** packages declare the same pluginId under different groupId values
- **THEN** Host treats them as different installation coordinates

### Requirement: Group contains isolated plugin directories

A .glplugin.zip group SHALL contain separate plugins/<plugin>/ directories. Group is a distribution/selection boundary, not a shared plugin identity. Users MAY install any subset; each plugin SHALL install, enable, update and coexist by version independently.

#### Scenario: Partial group install

- **WHEN** a user selects only one plugin from a group
- **THEN** installer installs only that plugin directory

### Requirement: files is the per-plugin payload authority

plugin.conf files[] SHALL be the authority for payload files. Each entry SHALL contain path and usage, MAY set `kind` to `file` or `directory` (default `file`), MAY set per-entry platform/architecture target conditions, and MAY contain SHA-256. SHA-256 absent or blank SHALL disable hash verification for that entry. The target conditions apply to that entry's use on a runtime target; they do not authorize deleting other architecture payloads during installation.

#### Scenario: Host does not know custom usage

- **WHEN** an entry has a plugin-specific usage
- **THEN** Host retains and exposes it through PluginFiles
- **AND** does not reject it solely because the usage is unknown

#### Scenario: A usage entry names a directory

- **WHEN** `kind` is `directory` for a native search entry
- **THEN** Host treats `path` as the search directory itself
- **AND** resolves files within it according to that usage and applicable target conditions

### Requirement: Standard usage values have shared minimum semantics

Host SHALL recognize the standard usages below and apply their minimum loader behavior. Per-entry target conditions scope use on a runtime target; they do not remove other packaged ABI payloads during installation. Unknown usages remain available through PluginFiles.

#### Scenario: Loader consumes standard usages

- **WHEN** a package has matching code, module-registration, native-search, resource and i18n entries
- **THEN** generic loaders use those entries for their declared roles
- **AND** plugin-specific usage entries remain visible to the plugin without changing generic loader behavior
- **AND** the standard mapping is: `code` = JAR/DEX/multidex class root; `contract` = generated contract artifact; `module-registration` = generated module registration metadata; `native-search` = owning plugin library search directory; `resource` = typed packaged data for ResourceLibrary; `i18n` = plugin localization resources; `data` = plugin-readable packaged data

### Requirement: Packaged Resource declarations declare their exact contract

Each module `resources[]` declaration SHALL reference a `files[]` payload with `usage = resource` and declare the stable Resource contract identity of its bytes. Host SHALL project that identity into the package Resource revision and ResourceRef; it SHALL NOT infer it from the path, media type, plugin version or ResourceType.

#### Scenario: Package contains a legacy profile

- **WHEN** a resource entry declares the legacy profile contract
- **THEN** Registry records that exact contract for the package revision
- **AND** a current-profile consumer requires an explicitly selected converter before commit as the current contract

### Requirement: Resource migration declares contracts without embedding validator selection

Each Resource migration declaration SHALL include source contract and target contract in addition to its exact migration implementation. It SHALL NOT embed an exact target codec contribution reference. Settings and storage migrations SHALL NOT carry Resource contract fields.

#### Scenario: Resource migration descriptor omits codec identity

- **WHEN** a Resource migration declares source/target contracts and an exact migration implementation without a target codec field
- **THEN** manifest admission accepts that shape
- **AND** validator selection remains a Host Freeze responsibility

### Requirement: Resource contract owner declares one canonical codec

The exact owner artifact/module of every Resource contract SHALL statically identify one canonical codec supporting that contract. During migration Freeze, Host SHALL resolve that codec from the explicitly selected target version's exact dependency closure and record its exact ref in the internal ledger. Caller/domain custom codecs SHALL NOT replace this group-wide authority validator.

#### Scenario: Target contract has no unique canonical codec

- **WHEN** the selected target contract owner declares no canonical codec, declares more than one, or its canonical codec does not support the contract
- **THEN** contract admission or migration Freeze returns unsupported-contract or binding-conflict
- **AND** no migration ledger or prepared output is created

#### Scenario: Caller domain binds a custom supporting codec

- **WHEN** a caller/domain binds another codec that declares support for the migration target contract
- **THEN** the caller MAY use that codec for ordinary reads
- **AND** group-wide migration validation still freezes the target contract owner's canonical codec

### Requirement: Directory conventions are defaults only

Recommended code, native, resource and i18n directories MAY guide the Gradle plugin, but runtime SHALL use manifest file references. Moving a payload while updating plugin.conf SHALL not change its semantic role.

#### Scenario: Custom payload directory

- **WHEN** plugin.conf points to a file outside the recommended directory
- **THEN** runtime resolves it by the manifest reference

### Requirement: JVM and native artifacts support real build outputs

Manifest/files SHALL support JAR, DEX and multidex code roots. AAR SHALL be expanded during plugin build. Native search-directory entries SHALL support target conditions and all packaged ABIs SHALL remain installed; incompatible execution MAY fail through normal library loading.

#### Scenario: AAR dependency contains native libraries

- **WHEN** build expands an AAR dependency
- **THEN** its code/resources/native outputs are represented in files entries

### Requirement: Generated contributions remain flat

Manifest SHALL describe generated Operation/module registration and flat Extension Point/Contribution facts. Manifest SHALL NOT define public services, ProviderSlot, Consumer/global Source roles, stateComponents, BackendDefinition registry or nested extension trees.

#### Scenario: Provider contributes core point

- **WHEN** KSP emits a Provider interface implementation
- **THEN** manifest records it as an ordinary flat contribution

### Requirement: Resource contribution contract facts are static

ResourceCodec contribution facts SHALL include supported contract identities; ResourceContractConverter facts SHALL include exact source and target contract. Host SHALL validate these facts before constructing plugin code, and a runtime implementation SHALL NOT expand them.

#### Scenario: Codec implementation claims another contract at runtime

- **WHEN** a ResourceCodec implementation attempts to use a contract absent from its generated descriptor and manifest facts
- **THEN** Host rejects that use as unsupported
- **AND** it does not mutate the admitted support set

### Requirement: Dependencies and contracts are distinct

Manifest dependency coordinates SHALL contain both `groupId` and `pluginId`. They identify the required plugin; manifest version ranges are not used to resolve implementation versions. Host chooses the concrete installation for each caller/domain during activation. Operation/Extension contract dependencies SHALL normally be satisfied through generated contract artifacts and Host binding; plugin `versionCode` SHALL not be treated as contract compatibility.

#### Scenario: Contract-only dependency

- **WHEN** a plugin only calls another contract
- **THEN** it need not copy the implementation plugin into its package
- **AND** Host selects the concrete implementation version using the caller/domain binding

### Requirement: Builtin and imported packages use one installer

APK-bundled groups and externally imported groups SHALL enter the same installer, versioned directory layout, Registry cache, activation and runtime. Source SHALL be metadata, not a separate plugin type.

#### Scenario: Builtin first install

- **WHEN** Host discovers a bundled archive
- **THEN** it invokes the same installer used for imported archives

### Requirement: Install directories are authoritative

Expanded versioned plugin directories SHALL be installed-plugin authority. Registry SHALL be a persistent rebuildable cache. Global enabled state and isolation-domain enabled state SHALL be stored separately and both SHALL be true before an installation contributes in that domain.

#### Scenario: Registry cache is deleted

- **WHEN** Host restarts without the cache
- **THEN** it rebuilds Registry from installed manifests

### Requirement: Package byte identity is not a contract

ZIP byte hash and aggregate semantic content root SHALL NOT be plugin identity or binding input. ZIP CRC remains an archive mechanism; optional files[].sha256 remains per-file integrity only.

#### Scenario: Archive is repacked

- **WHEN** equivalent plugin files are repacked into different ZIP bytes
- **THEN** ZIP byte identity does not alter contract binding
