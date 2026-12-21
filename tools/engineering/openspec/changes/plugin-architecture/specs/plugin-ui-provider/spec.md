## ADDED Requirements

### Requirement: Host owns the attack entry and core owns the session

Host SHALL provide attack selection and the shared Run entry. The selected core Attack contribution SHALL create its AttackSession and provide or explicitly select its Attack UI profile. Host SHALL NOT prescribe a mandatory preparation/runtime profile set or a fixed Provider entrance. A plugin may select the minimal Host terminal template where appropriate.

#### Scenario: Attack chooses its UI

- **WHEN** an Attack offers multiple UI profiles or selects the minimal Host terminal template
- **THEN** Host renders the selected profile inside its shared run page and preserves the same AttackSession preparation state

### Requirement: ResourceSelector embeds Providers on demand

An Attack UI MAY expose a ResourceSelector when that Attack needs a typed resource. The selector SHALL offer applicable existing/import routes and effective Provider contributions for the current caller/domain. Provider UI is invoked only after the user chooses it; a Provider may supply its own Compose UI for its input options and SHALL publish a typed T without owning persistence, indexing, CRUD or resource selection.

#### Scenario: Extractor Provider produces a profile

- **WHEN** the user selects a profile extractor from the 43499 ResourceSelector and completes its options
- **THEN** the Provider publishes `ProfileDocument`
- **AND** ResourceSelector persists it through ResourceLibrary before passing its ResourceRef to AttackSession

#### Scenario: Existing indexed resource is selected

- **WHEN** the user opens the selector's existing-resource route
- **THEN** Host provides the resource query/selection UI without invoking Provider UI

Provider discovery SHALL use ordinary caller/domain-bound ProviderDefinition contributions. Contract-supporting codec/converter and type-owned matcher, editor and CRUD hooks SHALL remain flat contributions; Host SHALL retain transaction, revision, index and path ownership.

#### Scenario: Editor validation fails

- **WHEN** a type-owned hook rejects an edited value before commit
- **THEN** Host publishes no new revision
- **AND** the previously selected ResourceRef remains unchanged

### Requirement: ResourceLibrary owns managed resource persistence

Host SHALL provide ResourceLibrary persistence and resource selection support. It SHALL select a codec that declares support for the ResourceRef's exact contract through the caller/domain binding. The generated default codec is the fallback for its generated contract; multiple unresolved codec contributions supporting that contract SHALL fail activation explicitly, and loading order SHALL NOT select one.

#### Scenario: Two extractor versions provide codecs

- **WHEN** multiple codec implementations supporting one exact contract are visible in a domain
- **THEN** the domain binding selects the implementation for the caller
- **AND** absent that binding, activation reports a conflict instead of choosing by load order

### Requirement: Managed and private storage retain distinct scopes

ResourceLibrary user resources SHALL be group-scoped so plugin updates and coexisting versions do not silently lose them. PluginStorage SHALL remain plugin-scoped for install files and plugin-owned data/cache.

#### Scenario: Another plugin version is installed

- **WHEN** a second version of a plugin is installed in the same group
- **THEN** the existing group-owned ResourceLibrary revisions remain available
- **AND** each installation keeps its own PluginStorage scope

### Requirement: Provider output has no business result semantics

Provider completion SHALL publish only its typed document or report its own cancellation/error to its invoking UI. The later AttackSession OperationOutcome belongs to attack execution and SHALL NOT be conflated with Provider output.

#### Scenario: Provider succeeds but save fails

- **WHEN** Provider publishes a T but ResourceLibrary cannot persist it
- **THEN** no ResourceRef is selected or passed to AttackSession
- **AND** the Provider's T is not represented as an attack outcome
