## ADDED Requirements

### Requirement: Standard runtime integration preserves simple developer entry points

Existing Operation, Contribution, PluginContext, resolve, extensions and Container entry points SHALL remain the default usability baseline. Framework adoption MUST NOT require cosmetic renaming or mandatory DS annotations. Limited declaration translation and invocation admission bridges MAY remain; a second generic instance container MUST NOT be introduced.

#### Scenario: Existing context constructor

- **WHEN** a public contribution class takes PluginContext and uses existing SDK annotations
- **THEN** generated standard DS constructor-reference metadata lets SCR create the original class without requiring the author to add Component or Activate annotations

#### Scenario: Existing singleton or factory capability

- **WHEN** an existing contribution uses an object or author factory
- **THEN** a limited adapter may publish the target through standard service registration while explicitly owning creation and release responsibilities that SCR does not provide for that target
- **AND** the framework is not claimed to natively construct arbitrary factory results

### Requirement: Business roles and explicit service publication remain distinct

Operation SHALL directly mark a business implementation class without a required interface or Contribution annotation. ExtensionPoint SHALL mark an extension contract and Contribution its implementation. Default authors SHALL retain these roles. Thin translation SHALL emit explicit DS publication and construction metadata; SCR SHALL own ordinary construction, binding and lifecycle. Translation MUST NOT add a second container or generic method dispatcher.

#### Scenario: Implementation also has an internal helper interface

- **WHEN** an Operation class or an extension-point Contribution also implements an unmarked helper interface
- **THEN** generated DS service declarations publish only the declared Operation concrete type or selected extension-point contract and do not infer publication of the helper interface
- **AND** this rule is not treated as caller authorization or package export policy

#### Scenario: No declared business contract

- **WHEN** an implementation has only unmarked interfaces and has not explicitly declared a standard internal service
- **THEN** the default business pipeline does not publish those interfaces merely because the implementation exists
- **AND** ambiguous marked contracts require explicit selection rather than publishing every directly implemented interface

#### Scenario: Standard DS qualification does not remove product semantics

- **WHEN** an ordinary class can be created and called through standard DS
- **THEN** caller/domain selection, invocation admission, the actual complete contribution set, frozen identity and resource ownership remain required
- **AND** business authors are not required to duplicate equivalent Component and business annotations

#### Scenario: Final concrete Operation and suspend admission

- **WHEN** an author declares a default-final Operation class and callers use resolve of that concrete class
- **THEN** ordinary and suspend methods retain transparent admission without requiring an interface, Contribution, open modifier or handwritten wrapper
- **AND** cached references reject calls after closing while accepted suspend work retains its owner until logical completion, not merely COROUTINE_SUSPENDED return
- **AND** qualification must prove concrete-class behavior rather than reuse interface-proxy results

### Requirement: API changes have demonstrable author benefit

Further simplification MAY add fixed-dependency constructor injection, single-source contribution declarations and unambiguous collection injection. Such changes SHALL reduce author responsibilities without guessing named-point selection or weakening lifetime semantics. Existing dynamic lookup SHALL remain available where injection does not express the consumer's need.

#### Scenario: Fixed service dependency

- **WHEN** a contribution declares an unambiguous service dependency as a constructor parameter
- **THEN** the proposed translation uses standard DS references rather than a new injection container
- **AND** qualification demonstrates the selected caller binding and diagnoses missing or ambiguous dependencies without exposing LDAP filters to ordinary authors

#### Scenario: One contribution declaration

- **WHEN** source metadata identifies the contribution point and stable identity
- **THEN** the build derives the implementation class registration instead of requiring a second handwritten implementationClass entry

### Requirement: Named extension points aggregate contributions

Plugins SHALL be able to declare named typed extension points and contribute code or declarative data to points owned by other plugins. An owner SHALL be able to consume all applicable contributions and expose an ordinary aggregate service. Standard services SHALL own registration and references; SCR SHALL construct ordinary classes, with special factories using the stated adapter. Point semantics SHALL remain explicit without a second instance container.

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

### Requirement: SDK declarations have one metadata authority

SDK source declarations SHALL be translated into standard component descriptions and necessary business projections. Authors MUST NOT maintain duplicate component registrations. Native DS annotations MAY remain an advanced input path; one component MUST NOT be registered twice by the two paths. A generic component generator or registry MUST NOT expand beyond the stated declaration adapter responsibilities.

#### Scenario: Host queries contributions with the existing API

- **WHEN** a caller uses ExtensionArea.extensions with an ExtensionPointName
- **THEN** it receives the complete selected ordinary object list and its execution owner retains and releases standard service usage, without requiring per-call borrow blocks
- **AND** querying a management metadata catalog remains separate and does not instantiate contributions

#### Scenario: Two versions share an author contribution identifier

- **WHEN** two artifact versions or distinct configurations expose the same contribution id
- **THEN** exact internal identities distinguish them without changing the ordinary caller API
- **AND** runtime configuration cannot silently rewrite the static point or contribution identity

### Requirement: Standard artifacts have single authorities

Bundle manifests and DS XML SHALL own module/component facts; Feature SHALL describe independently managed plugin contents and configurations; Repository resources SHALL own generic artifact capabilities and content metadata. Business extensions MUST NOT duplicate those authorities or embed the entire old plugin manifest.

#### Scenario: Offline and online installation

- **WHEN** equivalent Feature/index/artifacts arrive from an offline ZIP or a remote repository
- **THEN** both use the same identity and admission/store path without the old generic plugin.conf or catalog.json protocol

#### Scenario: Data-only and unfamiliar usages

- **WHEN** a Feature has no code bundles and carries data, multiple ABI artifacts or unknown usages
- **THEN** installation preserves the declared artifacts and usages without inventing a component or discarding non-current ABIs

### Requirement: Public APIs are published contracts rather than extracted implementation closures

Shared API types SHALL have explicit artifact and Class identity. Operation authors MUST NOT be forced to split an interface from their implementation. Host SHALL retain contract identity/shape compatibility checks; Felix wiring and actual assignability SHALL separately establish runtime type compatibility. Version ranges and baselining MAY assist package evolution but MUST NOT replace business shape checks. Concrete-type build projection remains subject to implementation and verification.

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

Existing typed Operation invocation SHALL retain admission checks through a minimal call bridge. The execution owner SHALL retain selected services and artifacts through accepted calls, nested work and declared background owners. Ordinary extension objects SHALL retain their documented object lifetime without a new universal proxy contract.

#### Scenario: Close during a suspended service call

- **WHEN** close begins during an accepted suspended call
- **THEN** new external borrows fail, existing nested work retains its permission and resources, and Host-initiated component disposal waits for business work to finish or cooperatively cancel

#### Scenario: SCR deactivates a component during an accepted call

- **WHEN** A is suspended while calling B and removal of B's mandatory reference C causes SCR to deactivate B
- **THEN** the session stops accepting work and cooperatively cancels affected work without choosing another provider
- **AND** B's deactivation may occur immediately, but resources still used by accepted work remain owned by the execution resource owner until that work actually ends
- **AND** Deactivate only signals invalidation and performs synchronous cleanup that cannot invalidate resources still in use; service reference counts are not treated as preventing SCR deactivation

#### Scenario: Cached Operation proxy after close

- **WHEN** a caller retains an Operation proxy and invokes it after its execution stops accepting work
- **THEN** the new invocation is rejected while already accepted nested work retains its existing permission
- **AND** a raw extension object is not thereby promised the same per-method interception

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

### Requirement: Android platform runtime variants preserve upstream identity and declared requirements

Approved by the user; implementation remains subject to the stated platform qualification.

Android SHALL retain API 31 and an unmodified official framework. Only SCR 2.3.0 and ConfigAdmin 1.10.0 MAY receive the platform EE adaptation described in design.md section 5. Variants SHALL preserve upstream provenance, source behavior and non-EE requirements, have distinct content identities, and pass actual Android qualification. Plugin authors' explicit EE requirements SHALL remain unchanged.

#### Scenario: A platform library requires JavaSE

- **WHEN** the approved platform-library variant is built for Android
- **THEN** its original upstream JAR remains unchanged and the derived artifact has distinct coordinates or classifier and verified content identity
- **AND** standard bnd header handling and D8 perform the adaptation; only the platform EE requirement is translated, preserving component/service declarations, tool provenance and all non-EE requirements without claiming Android implements JavaSE
- **AND** the approved Android Framework 7.0.5 baseline records its critical-fixes-only maintenance tradeoff and does not establish Desktop support
- **AND** successful transformation alone does not establish compatibility: actual API 31 and applicable newer Android executions must resolve and start SCR/ConfigAdmin, activate components, apply configuration changes and stop correctly

#### Scenario: An ordinary plugin explicitly requires JavaSE

- **WHEN** an author bundle retains an explicit JavaSE requirement
- **THEN** the platform-library exception is not applied and unresolved requirements are reported instead of silently filtered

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
- **THEN** it does not close the current SDK-to-DS translation, Feature/Repository, platform or real product gates of this revised architecture

### Requirement: Local Kotlin signatures are independent of transport mapping

Local Operations SHALL preserve Kotlin method semantics to the extent supported by the project compiler and qualified invocation bridge. Parameter counts, result wrappers and serializability MUST NOT be restricted by Container or script transport. Container SHALL own explicit argument/result mapping and resource delivery at physical boundaries.

#### Scenario: Rich local method signature

- **WHEN** a local contract uses multiple parameters, nullable results, callbacks, suspend, generics or other qualified Kotlin signature features
- **THEN** local calls retain those semantics without a universal Request, Outcome or OperationValue conversion
- **AND** unsupported compiler or bridge features receive specific diagnostics rather than being claimed as already supported

#### Scenario: Explicit generic Container execution

- **WHEN** a caller uses Container.execute with a Kotlin lambda invoking ordinary or suspend methods
- **THEN** tools generate the code entry, capture mapping and original result type mapping without author-written OperationCalls, root interfaces, transport DTOs or Serializable
- **AND** the body is not restricted to registered Operations; missing boundary capability does not invalidate local use

#### Scenario: Multiple implementations and factory subtypes

- **WHEN** multiple contributions implement a contract or a factory returns a compatible subtype
- **THEN** selection and type compatibility determine validity rather than a global one-implementation rule or exact type-name equality

#### Scenario: Work outlives a method return

- **WHEN** a returned Flow, callback relationship or native handle remains in use after the method returns
- **THEN** the documented execution owner retains the associated work/resources until actual completion rather than treating method return as termination


### Requirement: Container is a generic execution environment

Container SHALL expose a generic suspend execute(block: suspend () -> R): R boundary. Attack definitions and sessions SHALL NOT require an Operation root or Q solely for transport. Host SHALL supply the selected Container at execution time and retain the established execution owner and frozen artifact identities. A plain function invocation without plugin services SHALL NOT require an artificial Operation or extension point.

#### Scenario: Ordinary method without Operation

- **WHEN** a lambda normalizes a string, invokes an ordinary library method and returns Int
- **THEN** execution occurs in the selected worker and returns Int directly without any Operation declaration
- **AND** observed worker PID differs from Host PID for a cross-process test; no silent local fallback is permitted

#### Scenario: Generated closure delivery

- **WHEN** a supported compiled lambda, stored function value or method reference is submitted
- **THEN** the tool-generated entry is resolved against its immutable code artifact and the worker starts a new coroutine with mapped captures
- **AND** no live Host continuation, Job or stack is copied; Android SerializedLambda is not presumed available
- **AND** stored and third-party function values remain required qualification cases; rejecting an unresolved case does not count as support

### Requirement: Mature object graph mapping preserves explicit boundary semantics

Ordinary data graphs SHALL NOT require author serialization annotations or marker interfaces. The implementation SHALL delegate graph traversal, allocation and field encoding to a qualified mature library. The generated entry and exact artifact-aware type registration, SDK identity adapters, resource delivery and lifecycle remain project integration responsibilities. Runtime types SHALL resolve through the frozen class space, not solely by qualified name.

#### Scenario: Shared captures and same-name classes

- **WHEN** captures share an object, contain cycles or contain different classes with the same qualified name from distinct bundle revisions
- **THEN** the whole capture envelope preserves intra-message aliases and cycles, and each decoded class has the correct exact revision identity
- **AND** capture mutations in the worker do not automatically write back to Host; callers avoid concurrent writes during snapshot encoding

#### Scenario: SDK handles inside a graph

- **WHEN** captured objects contain PluginContext, an SDK Operation handle or a resource reference
- **THEN** explicit built-in adapters rebind known identities in the target frozen execution environment, including nested occurrences
- **AND** Host runtime state, arbitrary services and native addresses are not silently copied or presumed remotely usable; unavailable mappings identify the actual object path

#### Scenario: Result or failure delivery

- **WHEN** the body returns R or throws
- **THEN** Container returns R directly or delivers a reconstructable body exception, otherwise a remote exception preserving type/message/stack
- **AND** bootstrap, transport, worker death and result encoding failures are distinct infrastructure failures, do not prove absence of side effects and do not cause automatic retry
- **AND** cancellation is cooperative; execution resources remain owned until actual termination, without promising finally after process death

#### Scenario: Failure origin and cancellation race

- **WHEN** the body throws a type named RunInfrastructureFailure, or caller cancellation races with normal worker completion
- **THEN** the envelope preserves failure origin independently of the exception class, and the execution owner arbitrates one outward delivery
- **AND** cancellation does not imply absence of execution or side effects; worker completion and resource termination remain tracked after the waiter is cancelled

#### Scenario: Android release qualification

- **WHEN** the serializer and compiler integration are evaluated
- **THEN** JVM and Android release-minified tests cover immutable data classes without no-arg constructors, aliases/cycles, nested SDK handles, same-name versions, generated entries and returned original types
- **AND** library documentation or design review does not replace compiler, process or device evidence


### Requirement: Android product delivery precedes Desktop actual implementation

The roadmap SHALL deliver Android modules, runtime, Container, Host services, native qualification and complete Host UI before Desktop platform actual implementation. Host JVM unit and standards compatibility tests MAY support Android development, but Desktop worker, platform actual and UI qualification SHALL NOT block Android delivery. Both-platform goals remain, with Desktop evidence explicitly deferred rather than claimed passed.

#### Scenario: Android completion with Desktop outstanding

- **WHEN** all applicable Android runtime, non-UI and UI gates pass
- **THEN** the Android milestone may close and the separate Desktop implementation task becomes eligible
- **AND** missing Android process-death or native evidence still blocks its original gate; Android evidence does not establish Desktop support

### Requirement: Contract shape and exact domain binding remain authoritative

Host SHALL preserve contract identity/shape compatibility independently of package versions and framework resolution. Equal identity and shape imply structural compatibility, not identical Class objects or merged providers. Conflicting shapes SHALL fail within the effective contract space that must be unified. Candidate eligibility SHALL require global and domain enablement; exact caller/domain bindings SHALL freeze before execution.

#### Scenario: SINGLE ambiguity is not hidden by service filtering

- **WHEN** two effective compatible contributions exist without an explicit SINGLE selection
- **THEN** Host reports ambiguity before configuring DS, regardless of ranking or which service is currently assignable
- **AND** an explicit missing, disabled or incompatible selection fails without fallback

#### Scenario: Two callers in one bundle select different concrete Operation versions

- **WHEN** two callers in one domain and bundle select v1 and v2 of a structurally compatible directly annotated Operation
- **THEN** both use their ordinary static Operation type and receive the respective exact implementation
- **AND** class identity must be established by actual build artifacts and wiring, not by equal names or shape metadata
- **AND** no mandatory author interface split or caller-bundle split substitutes for this requirement

#### Scenario: Old execution retains its selected version

- **WHEN** management updates, disables or uninstalls an implementation after execution freezes
- **THEN** the old execution retains its exact bindings, class space, configuration and potentially late-loaded resources until its owner releases them
- **AND** only new executions adopt new selection state
