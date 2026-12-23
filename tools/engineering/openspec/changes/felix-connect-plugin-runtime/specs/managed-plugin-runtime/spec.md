## ADDED Requirements

### Requirement: Standard components own ordinary service construction

Ordinary Kotlin/Java services SHALL use plain interface contracts and standard DS components, references and lifecycle. The architecture MUST NOT require project Operation/Contribution annotations, generated holders, per-method dispatchers or a second instance container for ordinary services. Project-specific generation SHALL be limited to an identified boundary or business schema need.

#### Scenario: Direct injected suspend service

- **WHEN** a Kotlin DS component calls an injected ordinary or suspend service
- **THEN** the invocation is an ordinary local typed call with the original method form, without a generated Operation protocol or implicit physical run

#### Scenario: Existing singleton or factory capability

- **WHEN** an author delegates a DS component to an object, top-level function or an existing factory
- **THEN** the capability remains available through ordinary language composition without requiring a universal generated holder framework

### Requirement: Named extension points aggregate contributions

Plugins SHALL be able to declare named typed extension points and contribute code or declarative data to points owned by other plugins. An owner SHALL be able to consume all applicable contributions and expose an ordinary aggregate service. Standard DS/Whiteboard SHALL own code contribution registration, construction and references; point identity, schema and aggregation policy SHALL remain explicit product contracts without a second instance container.

#### Scenario: Two contributions to a plugin-owned point

- **WHEN** independent plugins B and C contribute to plugin A's ALL point
- **THEN** A receives both applicable contributions and provides its aggregate service, without callers knowing B or C and without ranking reducing the set to one
- **AND** a second point using the same interface does not receive these contributions unless they explicitly target it

#### Scenario: Discovery without construction

- **WHEN** a management view lists declared code and data contributions
- **THEN** it reads standard DS descriptions and business Feature extensions without constructing plugin objects
- **AND** an unavailable declared contribution remains distinguishable from an available service reference and an instantiated object

#### Scenario: Lazy use and incomplete activation

- **WHEN** a consumer selects a delayed contribution from metadata or service references
- **THEN** it obtains the object within its execution owner and reports activation failure explicitly rather than silently omitting the contribution

#### Scenario: Complete frozen contribution set

- **WHEN** an execution opens an ALL point
- **THEN** readiness verifies both registry availability and the aggregate owner's actual bound contribution/configuration set against the exact expected set before admitting calls, including the point's empty-set and ordering policy
- **AND** if B registers and the owner activates before C registers, preparation uses standard DS activation/rebinding mechanisms and verifies that the final aggregate call actually consumes both B and C rather than only checking registry counts
- **AND** later management changes do not add, remove or replace entries in that execution; required service loss follows the existing failure and resource-owner contract

### Requirement: Contribution authoring uses standard metadata tooling

The preferred code contribution declaration SHALL combine standard DS Component with a thin ComponentPropertyType annotation for point, contribution identity and display metadata. Standard bnd processing SHALL generate component descriptions; the project SHALL NOT require a component generator, runtime annotation scan, handwritten DS XML or duplicate Feature contribution list for that path. Equivalent standard DS properties SHALL remain valid input.

#### Scenario: Author adds an independent contribution

- **WHEN** an author implements the published interface and supplies Component plus Contribution properties
- **THEN** bnd produces the service and property descriptions without an Operation declaration, generated factory or project-specific DS XML generator
- **AND** the contribution can be discovered without loading its implementation

### Requirement: Point contracts and consumer APIs avoid duplicate runtime authorities

A typed point SHALL be a lightweight API value for point identity, type and cardinality, without registration, instance ownership or collection caching. Ordinary code points SHALL NOT require a second manually maintained Feature definition of the same contract. Standard DS references SHALL remain the direct path for aggregate owners; a thin external query/borrow facade SHALL be limited to actual typed discovery and owner-lifetime needs.

#### Scenario: Owner aggregates without a custom collection container

- **WHEN** an owner needs all applicable contribution instances
- **THEN** standard multiple references supply the instances and the owner provides the ordinary aggregate service
- **AND** the final caller invokes that service without knowing provider identities, point metadata or OSGi release operations

#### Scenario: Host selects a contribution lazily

- **WHEN** a Host view queries declared metadata and selects an execution contribution
- **THEN** selection uses a precise entry key and instance access uses the existing execution borrow owner with paired standard service acquisition and release
- **AND** synchronous use remains synchronous and suspending use can actually suspend, without a second lease protocol or per-method proxy

#### Scenario: Two versions share an author contribution identifier

- **WHEN** two artifact versions or distinct configurations expose the same contribution id
- **THEN** their exact entry keys remain distinct and selection never resolves by display label or contribution id alone
- **AND** an effective runtime configuration that changes the static point or contribution identity fails preparation instead of silently moving the service to another point

### Requirement: Standard artifacts have single authorities

Bundle manifests and DS XML SHALL own module/component facts; Feature SHALL describe independently managed plugin contents and configurations; Repository resources SHALL own generic artifact capabilities and content metadata. Business extensions MUST NOT duplicate those authorities or embed the entire old plugin manifest.

#### Scenario: Offline and online installation

- **WHEN** equivalent Feature/index/artifacts arrive from an offline ZIP or a remote repository
- **THEN** both use the same identity and admission/store path without the old generic plugin.conf or catalog.json protocol

#### Scenario: Data-only and unfamiliar usages

- **WHEN** a Feature has no code bundles and carries data, multiple ABI artifacts or unknown usages
- **THEN** installation preserves the declared artifacts and usages without inventing a component or discarding non-current ABIs

### Requirement: Public APIs are published contracts rather than extracted implementation closures

Cross-plugin API classes and shared DTOs SHALL be authored and published as API artifacts. Felix wiring and package contracts SHALL establish class identity; package evolution MAY use standard version ranges and build-time baselining. Ordinary services MUST NOT require whole-interface shape equality or arbitrary implementation-JAR contract extraction.

#### Scenario: Two implementations use one compatible API

- **WHEN** two different implementation versions run simultaneously
- **THEN** each selected invocation returns its own implementation result while sharing the consumer's API Class and retaining private implementation identities

### Requirement: Selection is distinct from frozen execution

Discovery MAY use compatible ranges and declared default ranking policies. Explicit user selection and already frozen execution MUST NOT be replaced by ranking, installation order or management changes. Standard DS configuration identities and target filters SHALL perform component binding, without a duplicate generic service container.

#### Scenario: Provider owns its nested selection

- **WHEN** consumers A and B choose different provider configurations, each of which depends on a codec
- **THEN** each provider receives its own configured codec and does not inherit the calling consumer's choice at method invocation time

#### Scenario: Different callers require different references

- **WHEN** consumers require different static references for the same service contract
- **THEN** they use different component configuration instances rather than pretending a single object's static reference changes with its caller

### Requirement: Execution scopes own borrowed services and work

The public API SHALL provide simple synchronous and suspending scope-bound service use. A scope SHALL retain selected services and artifacts through accepted calls, nested work and declared background owners. It need not provide automatic method interception for raw objects used after their owner ends.

#### Scenario: Close during a suspended service call

- **WHEN** close begins during an accepted suspended call
- **THEN** new external borrows fail, existing nested work retains its permission and resources, and Host-initiated component disposal waits for business work to finish or cooperatively cancel

#### Scenario: SCR deactivates a component during an accepted call

- **WHEN** A is suspended while calling B and removal of B's mandatory reference C causes SCR to deactivate B
- **THEN** the session stops accepting work and cooperatively cancels affected work without choosing another provider
- **AND** B's deactivation may occur immediately, but resources still used by accepted work remain owned by the execution resource owner until that work actually ends
- **AND** Deactivate only signals invalidation and performs synchronous cleanup that cannot invalidate resources still in use; service reference counts are not treated as preventing SCR deactivation

#### Scenario: Escaped service object

- **WHEN** a caller stores a borrowed raw object beyond the documented owner lifetime
- **THEN** the API makes no promise of per-method closed-state interception; continued legitimate use requires retaining the execution owner

### Requirement: Frozen artifacts survive management changes

A running session SHALL retain its exact selected code, configuration and potentially late-loaded resources/native artifacts. Persistent domains SHALL represent business policy rather than necessarily owning separate permanent frameworks. Framework granularity SHALL not be mistaken for native or Host-static-state isolation.

#### Scenario: Late load after uninstall

- **WHEN** management uninstalls a selected version before an existing execution first loads its resource or native library
- **THEN** that execution still loads its fixed version and a new execution follows the new eligibility state

### Requirement: Android installation enters the Connect path

Android bundles SHALL be connected via the public framework installation path that invokes ModuleConnector, using immutable content and public wiring APIs. A Feature model parser or standard Repository SHALL NOT be reported as providing complete Connect installation/lifecycle management by itself.

#### Scenario: Non-null installation stream

- **WHEN** a proposed deployment runtime always passes a non-null InputStream to installBundle
- **THEN** that path is not accepted as proof that Android ModuleConnector was used

### Requirement: Business resources and explicit physical execution remain distinct from OSGi lifecycle

Host SHALL retain data transactions, original bytes, revisions, explicit conversion, successful-save-before-selection, process/UID execution, input/resource delivery, cancellation and infrastructure failure semantics. Only explicit execution or declarer-owned forwarding MAY cross processes. Ordinary local references MAY carry native objects without forced serialization.

#### Scenario: Worker fails after partial execution

- **WHEN** the worker exits before delivering a business result
- **THEN** the Host reports infrastructure failure without inventing a business outcome, retrying unknown effects automatically or marking the input Resource invalid

### Requirement: Cleanup facts are not inferred from component disappearance

DS SHALL own generic component release. Execution resource owners SHALL report completion and failures of business/asynchronous cleanup. Deactivate logs or Framework STOPPED alone MUST NOT establish that native handles, background work or artifact retention are fully released.

#### Scenario: Cleanup fails after a delivered result

- **WHEN** a component or native cleanup fails after a business result was delivered
- **THEN** the result remains unchanged and cleanup remains separately observable, with unresolved resources retained by their actual owner

### Requirement: Native coexistence requires actual platform evidence

JNI, JNA and explicit native loading SHALL remain available. Required same-name version combinations MUST be verified on their supported platform. A failure MUST NOT be hidden by wrong-handle reuse, transparent RPC or calling a rejected load a successful coexistence test.

#### Scenario: Same SONAME with different dependency content

- **WHEN** two supported versions load the same library names with different dependency behavior
- **THEN** their actual outputs and loaded artifact paths demonstrate correct ownership; otherwise the capability remains unverified and returns to design

### Requirement: Design and qualification do not establish product support

The deletion map SHALL be executed only after corresponding real consumers and design.md section 9 gates pass. Current research is not implementation approval or Android/device validation.

#### Scenario: Earlier holder qualification passes

- **WHEN** an earlier KSP-holder fixture or API35 Connect experiment passed
- **THEN** it does not close the direct-DS, Feature/Repository, current-platform or real product gates of this revised architecture
