## ADDED Requirements

### Requirement: Standard runtime integration preserves simple developer entry points

Existing Operation, Contribution, PluginContext, resolve, extensions and Container entry points SHALL remain the default usability baseline. Framework adoption MUST NOT require cosmetic renaming or mandatory DS annotations. Limited declaration translation, instantiation/injection adapters and necessary identity proxies MAY remain; a second generic instance container or ordinary per-method close-admission bridge MUST NOT be introduced.

#### Scenario: Existing context constructor

- **WHEN** a public contribution class takes PluginContext and uses existing SDK annotations
- **THEN** the framework instantiates and injects the original class, then hands ownership to the caller without requiring Component or Activate annotations or retaining the business instance as a framework-owned service

#### Scenario: Existing singleton or factory capability

- **WHEN** an existing contribution uses an object or author factory
- **THEN** a limited adapter SHALL expose a stateless generated definition through the verified declaration catalog, loaded from its exact captured code node and return the target to its caller without registering or caching that business target as a DS-owned instance
- **AND** the framework is not claimed to natively construct arbitrary factory results

### Requirement: Business roles and explicit service publication remain distinct

Operation SHALL mark a business implementation without a required interface or Contribution annotation. ExtensionPoint SHALL mark an extension contract and Contribution its implementation. The framework SHALL instantiate, inject and provide necessary proxies; callers SHALL own delivered business instances. Thin declaration translation MUST NOT add a second container or generic method dispatcher.

#### Scenario: Implementation also has an internal helper interface

- **WHEN** an Operation class or an extension-point Contribution also implements an unmarked helper interface
- **THEN** generated business publication declares only the Operation concrete type or selected extension-point contract and do not infer publication of the helper interface
- **AND** this rule is not treated as caller authorization or package export policy

#### Scenario: No declared business contract

- **WHEN** an implementation has only unmarked interfaces
- **THEN** the default business pipeline does not publish those interfaces merely because the implementation exists
- **AND** ambiguous marked contracts require explicit selection rather than publishing every directly implemented interface

#### Scenario: Standard DS qualification does not remove product semantics

- **WHEN** an ordinary class can be created and called through standard DS
- **THEN** caller/domain selection, caller-owned instances, the actual complete contribution set, frozen identity and resource ownership remain required
- **AND** business authors are not required to duplicate equivalent Component and business annotations

#### Scenario: Final concrete Operation and ordinary Kotlin calls

- **WHEN** an author declares a default-final Operation class and callers resolve its concrete type
- **THEN** callers retain the original resolve-and-call syntax and ordinary Kotlin method semantics without an interface, Contribution, open modifier, call block or handwritten lifetime wrapper
- **AND** final, inherited, inline and suspend methods are not rewritten merely to intercept calls after execution close
- **AND** an existing caller-held object remains usable with its fixed dependencies after management changes or an execution boundary closes

### Requirement: API changes have demonstrable author benefit

Further simplification MAY add fixed-dependency constructor injection, single-source contribution declarations and unambiguous collection injection. Such changes SHALL reduce author responsibilities without guessing named-point selection or weakening lifetime semantics. Existing dynamic lookup SHALL remain available where injection does not express the consumer's need.

#### Scenario: Fixed service dependency

- **WHEN** a contribution declares an unambiguous service dependency as a constructor parameter
- **THEN** the framework injects the selected dependency without creating a second generic injection container or taking ownership of the delivered business instance
- **AND** qualification demonstrates the selected caller binding and diagnoses missing or ambiguous dependencies without exposing LDAP filters to ordinary authors

#### Scenario: One contribution declaration

- **WHEN** source metadata identifies the contribution point and stable identity
- **THEN** the build derives the implementation class registration instead of requiring a second handwritten implementationClass entry

### Requirement: Named extension points aggregate contributions

Plugins SHALL be able to declare named typed extension points and contribute code or declarative data to points owned by other plugins. An owner SHALL be able to consume all applicable contributions and expose an ordinary aggregate service. Default definitions SHALL NOT require OSGi service registration. Created and injected business objects SHALL belong to their callers, not SCR instance maps. Point semantics SHALL remain explicit without a second instance container.

#### Scenario: Two contributions to a plugin-owned point

- **WHEN** independent plugins B and C contribute to plugin A's ALL point
- **THEN** A receives both applicable contributions and provides its aggregate service, without callers knowing B or C and without ranking reducing the set to one
- **AND** a second point using the same interface does not receive these contributions unless they explicitly target it

#### Scenario: Discovery without construction

- **WHEN** a management view lists declared code and data contributions
- **THEN** it reads the generated unified plugin description without constructing plugin objects; original DS/OSGi bytes may be retained without implying an advanced runtime channel
- **AND** an unavailable declared contribution remains distinguishable from an available service reference and an instantiated object
- **AND** preparation that requests unhandled runtime behavior reports UnsupportedRuntimeRequirement rather than ignoring or activating that input

#### Scenario: Lazy use and incomplete activation

- **WHEN** a consumer selects a delayed contribution from metadata or service references
- **THEN** it receives the caller-owned object and reports construction/injection failure explicitly rather than silently omitting the contribution

#### Scenario: Complete frozen contribution set

- **WHEN** an execution opens an ALL point
- **THEN** preparation verifies factory availability and the actual caller-owned contribution/configuration set against the exact selected set, including empty-set and ordering policy
- **AND** if B is available before C, preparation verifies that the final aggregate call actually consumes both selected objects; DS factory-service activation and registry counts alone do not prove the business object set or ownership
- **AND** later management changes do not add, remove or replace entries in that execution; loss of a creation service does not invalidate previously delivered business objects; failures to obtain a still-required dependency are explicit

### Requirement: SDK declarations have one metadata authority

Default SDK declarations SHALL have one generated catalog and definition authority, without automatic DS descriptions or duplicate registration. Original DS/OSGi bytes and interpretable static information MAY be preserved; an unhandled runtime requirement SHALL produce UnsupportedRuntimeRequirement rather than activate an advanced channel. No second generic generator or registry SHALL duplicate this authority.

#### Scenario: Host queries contributions with the existing API

- **WHEN** a caller uses ExtensionArea.extensions with an ExtensionPointName
- **THEN** it receives and owns the complete selected ordinary object list, without framework retention of business targets or per-call borrow blocks; any factory-service usage is distinct from business instance ownership
- **AND** querying a management metadata catalog remains separate and does not instantiate contributions

#### Scenario: Two versions share an author contribution identifier

- **WHEN** two artifact versions or distinct configurations expose the same contribution id
- **THEN** exact internal identities distinguish them without changing the ordinary caller API
- **AND** runtime configuration cannot silently rewrite the static point or contribution identity

### Requirement: Unified plugin descriptions have single authorities

Each independently published unit SHALL have one generated plugin.conf from the sole SDK, Gradle/AGP inputs, annotations and actual artifacts. Obsolete description adapters SHALL be replaced in place without parallel runtime authorities.

#### Scenario: Independent releases are combined

- **WHEN** one release contains multiple modules or a distribution contains independent releases
- **THEN** modules may share their release descriptor, while independent releases retain distinct immutable identities and descriptors
- **AND** combinations reference those descriptors without copying full declarations
- **AND** Feature, default OSGi Bundle semantics, Repository XML and separate code-space/declarations/content/native runtime protocols retire; build intermediate facts are not runtime authorities

#### Scenario: A plugin author publishes without duplicate metadata

- **WHEN** an author uses the sole plugin-sdk, existing Gradle dependency/platform DSL and business annotations
- **THEN** the SDK produces the complete package description without hand-written MF, bnd, Feature or code-space input
- **AND** identity, roots, declarations, factories, necessary API ownership, content and target facts remain available without constructing business objects

#### Scenario: Each producer keeps its resolved dependency versions

- **WHEN** two independently built plugins use different versions of a private dependency
- **THEN** packaging preserves each producer's selected component, variant and final artifact mapping
- **AND** it does not globally re-resolve a combined runtimeClasspath or replace actual content identity with GAV/file names
- **AND** Host caller/domain selection and shared Class/API projection rules remain distinct from build resolution

#### Scenario: Code roots and data-only content remain usable

- **WHEN** a package contains ordered directory roots, nested JARs, data-only modules, multiple native ABIs or unknown usages
- **THEN** the unified description preserves their existing ownership, order and content behavior
- **AND** actual class/ELF facts come from the final artifacts; no component is invented for code-free data and non-current ABI bytes are not discarded

#### Scenario: Offline and online installation use the same authority

- **WHEN** equivalent package content arrives from a local, bundled or repository source
- **THEN** the same installer validates the unified description and immutable content, then uses the original management transaction
- **AND** the root descriptor may hash inner files but SHALL NOT contain the digest of the archive containing itself

#### Scenario: A signed direct catalog is refreshed and reopened

- **WHEN** Host fetches or reopens the repository catalog
- **THEN** it verifies the original catalog bytes and configured signature/key, generation, expiry and configuration revision before publishing the cache
- **AND** the catalog directly identifies the selected release/descriptor, archive digest, length and verified locations without XML/Feature/LDAP relations
- **AND** rollback, equal-generation different-content rejection, stale ticket refusal and atomic cache behavior remain intact

#### Scenario: Candidate verification precedes management changes

- **WHEN** a valid archive does not contain the exact published unit/descriptor named by a verified candidate
- **THEN** installation fails before enable/withdrawal changes
- **AND** a valid candidate P1 restores only exact P1, not P2 in the same distribution; replaceFrom retains original atomic rules without migrating caller bindings
- **AND** equal compared versions do not merge distinct content identities and a ticket fixes its verified download location

#### Scenario: Valid content has missing or corrupt origin

- **WHEN** installed content verifies but origin is missing or corrupt
- **THEN** valid content remains visible with an explicit diagnostic and no invented provenance
- **AND** automatic update is refused while explicit installation retains permission, candidate and downgrade checks

#### Scenario: Format replacement does not duplicate the runtime

- **WHEN** unified inputs replace the standard-description inputs
- **THEN** the existing installer, generated factories, fixed graph loader, Context and Container paths are changed in place
- **AND** obsolete producers, readers and dependencies are removed after their last actual consumer switches
- **AND** ordinary object lifetime, optional Operations, concrete-class multiversion identity and frozen materials remain unchanged

### Requirement: Public APIs are published contracts rather than extracted implementation closures

Shared API types SHALL have exact artifact and Class identity. Operation authors MUST NOT be forced to split an interface from their implementation. Host SHALL check contract identity/shape, actual type-source routes and assignability separately. Concrete-type build projection remains UNKNOWN, including the canonical API/subclass candidate; shared names, shapes or package versions do not establish it. No alternative loader automatically solves this unknown.

#### Scenario: Two implementations use one compatible API

- **WHEN** two different implementation versions run simultaneously
- **THEN** each selected invocation returns its own implementation result while sharing the consumer's API Class and retaining private implementation identities

### Requirement: Selection is distinct from frozen execution

Discovery MAY use compatible ranges and declared default ranking policies. Explicit user selection and already frozen execution MUST NOT be replaced by ranking, installation order or management changes. Creation and injection SHALL use exact selected identities without a duplicate generic service container. Default business metadata SHALL be loaded directly from captured exact code nodes.

#### Scenario: Standard domain management input is captured

- **WHEN** Manager captures preparation input from a standard domain record
- **THEN** it reads domain revision, exact visible installations, global enable/withdrawal state and verified standard content under the same store transaction
- **AND** it preserves exact eligible content and exclusion diagnostics in an independent snapshot that later management changes do not mutate
- **AND** missing or corrupt authority, revision conflict or an unavailable selected caller produces a named failure rather than a substituted caller or an apparently empty valid domain
- **AND** a domain may be stored without a caller, while a caller preparation request requires an actual unambiguous publication
- **AND** this management snapshot alone is not reported as runtime retention, resolved wiring, ready business instances or completed execution freezing

#### Scenario: Captured inputs feed Android provider metadata preparation

- **WHEN** a caller-owned preparation handle acquires captured eligible content and then starts metadata preparation
- **THEN** it owns verified private archive and bundle copies before loader publication and does not reselect from later live management state
- **AND** metadata preparation does not stage or start Framework, Connect, SCR or ConfigAdmin
- **AND** removing the original temporary installation source after acquisition does not prevent loading metadata and resources from the owned copies
- **AND** the complete known publication set and actual Class identities and exact type-source routes are verified without constructing SDK Context or calling business creation

#### Scenario: Metadata preparation cleanup fails

- **WHEN** input acquisition, loader publication or metadata cleanup fails
- **THEN** the previously delivered handle retains ownership of its registered partial resources and failed cleanup items for retry
- **AND** any actual resource still in use prevents deletion of its content; a later local cleanup success does not erase an earlier failed item
- **AND** child source cleanup cannot remove shared archives or siblings, and the parent root is removed only after its prerequisite cleanup succeeds
- **AND** these metadata-only close rules are not applied as a lifetime limit to subsequently delivered ordinary business instances

#### Scenario: Provider owns its nested selection

- **WHEN** consumers A and B choose different provider configurations, each of which depends on a codec
- **THEN** each provider receives its own configured codec and does not inherit the calling consumer's choice at method invocation time

#### Scenario: Different callers require different references

- **WHEN** consumers require different static references for the same service contract
- **THEN** they receive objects with the appropriate fixed dependency/configuration identity rather than pretending one object changes its dependencies with the current caller

### Requirement: Callers own ordinary business instances

Callers SHALL own Operation and Contribution instances through ordinary references. Framework bookkeeping MUST NOT retain delivered business graphs in a default long-lived registry or instance cache. Unreachable graphs SHALL be eligible for JVM/ART GC, without an immediate-collection guarantee. Explicit shared objects SHALL retain their documented identity without making all objects framework-owned singletons.

#### Scenario: Caller retains an object across a management change

- **WHEN** a caller retains a resolved Operation or a contribution while its plugin is disabled, updated or removed from future eligibility
- **THEN** the retained object remains usable with its selected code, configuration and dependencies
- **AND** new selection follows the new management state without mutating or disposing the old object

#### Scenario: All business owners release their references

- **WHEN** no caller, active task or other legitimate object still strongly references the business instance graph
- **THEN** framework publication and construction bookkeeping do not themselves keep that graph alive
- **AND** a prototype scope, explicit service-use count, weak wrapper or Cleaner is not accepted as proof if another framework path still strongly retains the referent
- **AND** validation distinguishes object reachability from class-loader unloading and native-resource termination instead of demanding an immediate System.gc result

#### Scenario: Actual work and external resources outlive a local call

- **WHEN** a coroutine, background worker, thread, process or native activity still uses an external resource
- **THEN** its real owner retains that resource until the work ends under its existing cancellation and termination contract
- **AND** garbage collection of a business object is not treated as proof of physical termination
- **AND** these resource requirements do not add a universal close method, call block or per-method admission proxy to ordinary business objects

### Requirement: Frozen artifacts survive management changes

Caller-held objects and actual running work SHALL retain their exact selected code, configuration and potentially late-loaded resources/native artifacts for as long as they can use them. A session boundary MUST NOT prematurely invalidate an existing caller-owned object. Persistent domains SHALL represent business policy rather than a mandatory loader or permanent execution container. Loader isolation SHALL not be mistaken for native or Host-static-state isolation.

#### Scenario: Late load after uninstall

- **WHEN** management uninstalls a selected version before an existing execution first loads its resource or native library
- **THEN** that execution still loads its fixed version and a new execution follows the new eligibility state

### Requirement: Android executes a verified exact dependency graph

Host SHALL derive and verify a frozen graph from final SDK code roots, exact dependency/content facts, same-source declarations and captured caller/domain selections. Android loaders SHALL execute fixed platform, shared API and private routes without first-loadable fallback. Platform/API and content checks remain required. OSGi package solving, Framework/Connect and advanced DS are not presumed product requirements.

#### Scenario: The graph has a missing or conflicting type source

- **WHEN** a required constructor or shared signature/DTO closure has no verified source or more than one incompatible source
- **THEN** the affected creation or typed use fails with named evidence rather than switching providers, filtering SINGLE candidates by assignability or reading live management state
- **AND** final metadata, code-root contents and the selected artifact identities are checked before nodes are published as one immutable graph
- **AND** genuine shared contract/signature Classes come from one actual API node while private dependency versions retain separate identities

#### Scenario: An external artifact explicitly requires OSGi runtime behavior

- **WHEN** captured content requires DS activation, dynamic package solving or another runtime requirement not mapped to the supported exact graph
- **THEN** affected preparation reports UnsupportedRuntimeRequirement and does not activate, silently ignore or downgrade that input
- **AND** installation may preserve original bytes and display unrelated interpretable metadata without claiming the unsupported input is executable
- **AND** the unified description and actual artifacts provide fixed inputs; default Feature/Repository/bnd semantic adapters and Import-Package, Require-Bundle, uses or BundleWiring are not runtime graph authorities

#### Scenario: A selected source lacks a class or resource

- **WHEN** a fixed route selects a provider and that provider lacks the requested material
- **THEN** the request preserves that source and reports its defined failure rather than searching arbitrary neighbours or a local duplicate
- **AND** resource-first and resource-enumeration semantics preserve their fixed root order and complete selected result set

#### Scenario: Dynamic access cannot be completely inferred from source

- **WHEN** a plugin later uses reflection, resources or native loading
- **THEN** its fixed permitted graph and complete retained selected artifacts remain available after preparation or management withdrawal
- **AND** lack of static inference does not invent a global ban on third-party dependencies, reflection or native APIs, nor claim automatic tracking of arbitrary escaped paths

### Requirement: Business resources and explicit physical execution remain distinct from loading infrastructure

Host SHALL retain data transactions, original bytes, revisions, explicit conversion, successful-save-before-selection, process/UID execution, input/resource delivery, cancellation and infrastructure failure semantics. Only explicit execution or declarer-owned forwarding MAY cross processes. Ordinary local references MAY carry native objects without forced serialization.

#### Scenario: Worker fails after partial execution

- **WHEN** the worker exits before delivering a business result
- **THEN** the Host reports infrastructure failure without inventing a business outcome, retrying unknown effects automatically or marking the input Resource invalid

### Requirement: Cleanup facts are not inferred from component disappearance

Ordinary business instances SHALL follow caller reference reachability. Actual task and material owners SHALL retain resources until their real users finish and report completion or failures of asynchronous and external-resource cleanup. Metadata disappearance or loader bookkeeping alone MUST NOT establish that native handles, background work or artifact retention are fully released.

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
- **THEN** it does not close the current direct-definition discovery and caller-private factory execution, unified package/catalog, platform or real product gates of this revised architecture

### Requirement: Bind Operations once with explicit optional absence

Class, object and function Operations SHALL bind to the frozen caller selection before use. Calls on delivered values MUST NOT reselect live implementations. Optional binding SHALL return absence only for a missing candidate, not for ambiguity, invalid explicit selections, type failures or construction failures. Contract API types MUST remain linkable even when implementations are absent.

#### Scenario: Explicit optional lookup without expanding automatic injection

- **WHEN** an author needs an optional Operation
- **THEN** explicit resolveOrNull or the equivalent generated function binding returns the selected value or absence
- **AND** existing constructor, dependency/collection injection and declared factory capabilities remain available without adding nullable/default-driven automatic optional injection
- **AND** missing required dependencies fail their dependent binding without preventing unrelated usable bindings

#### Scenario: Bound function receiver and declaration identity

- **WHEN** a caller binds a published member function and invokes that bound value repeatedly
- **THEN** calls reuse its receiver from existing construction/injection or declared factory paths without per-call resolve
- **AND** generated identity distinguishes declarations with equal function types without a new OperationReference annotation or manual registry
- **AND** separately binding methods does not imply a shared instance; shared state requires the same receiver source

#### Scenario: Optional binding does not hide a broken implementation

- **WHEN** an optional candidate exists but is ambiguous, incompatible or fails construction
- **THEN** Host preparation handles ambiguity or invalid exact selection before the affected business entry is delivered; type failures block that preparation and construction failures remain failures rather than null or fallback
- **AND** no missing implementation forces execution of its optional factory during discovery

### Requirement: Optional plugin presentation shares the manifest view

Plugins MAY provide displayName, description and icon using their own i18n and exact Context. Context.manifest and accessible-plugin manifests SHALL share a read-only view. Static identity and loading facts SHALL remain authoritative in plugin.conf. Presentation SHALL NOT change bindings or eligibility.

#### Scenario: Optional author implementation

- **WHEN** a plugin declares a PluginManifest implementation
- **THEN** SDK SHALL record its unique optional entry through existing generation and packaging in plugin.conf
- **AND** authors SHALL NOT need a second descriptor or mandatory Operation documentation


#### Scenario: Missing or unavailable presentation

- **WHEN** no presentation implementation is declared, it is not ready, a field is absent, or ordinary evaluation fails
- **THEN** Host SHALL keep management and selection usable using static defaults, ultimately release.artifact (artifactId) for the name, no description and a generic icon
- **AND** Host SHALL NOT activate a disabled plugin or request Operation conflict choices merely to obtain its name
- **AND** static manifest access and plugin enumeration SHALL NOT execute presentation code

#### Scenario: Locale or installation changes during evaluation

- **WHEN** a display result arrives for an older locale or a different exact Context/installation than the current view
- **THEN** it SHALL NOT replace current presentation or alter selected exact identities
- **AND** current-locale results SHALL use the plugin implementation rather than require a Host-specific translation registry
- **AND** existing captured views and icon resources SHALL retain their original material ownership

#### Scenario: Choose by plugin presentation

- **WHEN** Host presents an unresolved selection
- **THEN** the overview SHALL show one row per contract with its current plugin or an unselected state; every contract name SHALL be visible, using an available localized name or falling back to its declared original name or ID; a count SHALL NOT replace these labels
- **AND** selected plugins in the overview and candidates on the individual selection page SHALL show displayName, full package identity (group:artifact) and exact version without opening technical details; description belongs to plugin details
- **AND** contract signatures and implementation diagnostics SHALL be secondary details, except the minimal discriminator needed to distinguish otherwise identical options
- **AND** multiple eligible implementations within one plugin SHALL NOT be silently reduced to the first implementation

#### Scenario: Edit one contract and save the overview

- **WHEN** a user opens one contract row
- **THEN** only that contract's candidates SHALL be offered; completion SHALL update only its overview draft, while back SHALL discard only the individual edit
- **AND** overview save SHALL submit the request's explicit choices through the existing Host command; overview exit SHALL discard unsaved drafts
- **AND** both themes SHALL use shared component entry points and the same state and navigation semantics, without candidate grouping or persistent plugin preferences

### Requirement: Accessible plugin objects preserve Host ownership

PluginContext SHALL expose captured accessible plugin objects with read-only manifest and Operation access, preserving direct resolve/resolveOrNull. Objects SHALL retain exact installation identity without exposing Host graphs, selection plans or global inventory.

#### Scenario: Browse publications without constructing business objects

- **WHEN** a caller enumerates accessible plugins and their Operation descriptions
- **THEN** it sees each accessible exact installation separately, including manifest information and published Operation identities
- **AND** manifest information projects the existing plugin.conf authority without a second descriptor format
- **AND** enumeration does not invoke factories or native business code, and a descriptor does not imply that invocation is prepared
- **AND** globally installed but inaccessible plugins do not become callable through enumeration; SDK visibility is not an in-process security sandbox

#### Scenario: Access through a selected plugin object

- **WHEN** a caller requests a typed Operation through an accessible plugin object
- **THEN** Host restricts candidates to that exact installation, checks actual Class compatibility and uses existing construction/injection
- **AND** provider-restricted choices do not overwrite direct-resolve choices for the same caller and contract
- **AND** multiple candidates within that installation still require Host preparation, while unknown types remain discoverable as metadata without a new generic reflection dispatcher
- **AND** the selected provider retains its own dependency/configuration routes and existing object/material lifetime

### Requirement: Resolve all effective Operation implementations

Operations SHALL support typed resolveAll in the captured caller scope and in an exact accessible-plugin scope. It SHALL preserve the complete effective set independently of single-selection choices, retain deterministic identity order and reuse existing construction and lifetime rules without adding collection DI.

#### Scenario: A single choice does not trim all implementations

- **WHEN** compatible providers A and B are accessible and direct resolve selects A
- **THEN** resolveAll returns both exact publications, and plugin-scoped resolveAll restricts results to that installation without modifying the direct choice
- **AND** zero candidates yield an empty list, multiple reachability paths do not duplicate a result and distinct versions remain distinct; duplicate publication identities in a catalog remain invalid
- **AND** generated function entrances provide equivalent bind-all access with original declaration/overload identity

#### Scenario: Collection preparation and construction fail honestly

- **WHEN** a requested member has a dependency-choice conflict, invalid type/metadata or a failing constructor
- **THEN** Host handles preparation conflicts before invocation, and construction failure does not silently skip members or return a partial list
- **AND** no business effects are automatically replayed or potentially escaped ordinary objects forcibly closed

### Requirement: Query implementation provenance relative to the compiled reference

Frozen Operation access SHALL offer describe/describeAll metadata aligned with resolve/resolveAll. Provenance SHALL compare the actual provider with the caller's compiled reference origin, not package names, and SHALL expose referenced and selected exact version facts without constructing instances or exposing Host graphs.

#### Scenario: Original provider and compatible replacement

- **WHEN** a selected publication belongs to the original provider family, module and declaration
- **THEN** its relation is ORIGINAL, with version or artifact differences separately visible
- **AND** another publication is COMPATIBLE only after contract and actual type compatibility checks, irrespective of whether its package name differs
- **AND** incompatible types never receive a COMPATIBLE label, and the relation does not assert publisher authenticity or equivalent business behavior

#### Scenario: Missing origin and re-exported reference

- **WHEN** the reference has no original implementation, ambiguous/missing provenance or a re-exporting wrapper
- **THEN** SDK derives provenance from resolved compile artifacts and original declarations through existing plugin.conf projections, preserving original origin across re-exports when available
- **AND** insufficient evidence is reported as undetermined rather than guessed ORIGINAL/COMPATIBLE, without disabling otherwise type-safe access
- **AND** implementation self-claims or package equality do not establish reference origin

#### Scenario: Describe planned and already used bindings

- **WHEN** a caller inspects metadata before or after resolving through the same captured accessor
- **THEN** metadata identifies the same selected provider, and describeAll has the same effective member order as resolveAll
- **AND** no selected binding yields no selected description; enumeration and descriptions do not construct objects or select a fallback
- **AND** a new Context after update does not describe an old object's provider; retaining the original descriptor/accessor preserves its origin without a global instance registry

### Requirement: Host owns preparation-time implementation choice

Host SHALL handle single-selection ambiguity before constructing or executing the affected entry. It SHALL return candidate metadata, persist exact choices through the existing authority and revalidate before preparing again. Plugin code MUST NOT need an ambiguity chooser; unrelated entries SHALL remain usable.

#### Scenario: Resolve a conflict without executing or retrying business effects

- **WHEN** an entry requires a single Operation with multiple compatible candidates and no effective exact selection
- **THEN** Host returns a needs-selection preparation state without invoking the entry or candidate factories for discovery
- **AND** user cancellation ends only this preparation and unrelated entries remain usable; conflicts outside the requested dependency closure do not disable the whole plugin
- **AND** SINGLE contributions use the same Host choice flow while MULTIPLE contributions retain the complete effective set
- **AND** confirmation revalidates and prepares once before business execution, without replaying partially executed plugin code

#### Scenario: Candidate changes while the choice is displayed

- **WHEN** an implementation is disabled, withdrawn or replaced before confirmation
- **THEN** Host refreshes the candidate choice rather than accepting stale identity or choosing a fallback
- **AND** already delivered objects keep their captured implementation and materials

#### Scenario: Plugin management and launch share one choice flow

- **WHEN** a user opens dependency/implementation choices from plugin management or encounters a preparation conflict
- **THEN** both paths consume the same Host candidate state and selection commands in Material and Miuix
- **AND** no independent isolation-domain tab, UI-side resolver or plugin-side choice graph is added
- **AND** headless preparation reports needs-selection to Host without waiting for UI on a transport thread

#### Scenario: Dynamic lookup must not be mistaken for proven preflight coverage

- **WHEN** a lookup target is determined only inside runtime plugin code and is absent from known preparation inputs
- **THEN** implementation of the new preparation guarantee remains blocked until the existing dynamic consumer has a concrete preparation path preserving its supported use
- **AND** source/KSP metadata alone, late exceptions, replay after side effects, or blocking all visible plugins MUST NOT be accepted as proof
- **AND** this design-only change does not authorize removing dynamic lookup or introducing a mandatory annotation/compiler plugin

### Requirement: One generated JVM class API artifact serves compilation and packaging

SDK SHALL generate a JVM class API JAR from original declarations for callers, third-party compatible implementations and the package API root. Authors MUST NOT maintain duplicate interfaces. Android SHALL derive runtime DEX through the existing build-time D8 path; JVM SHALL use class output. Generation SHALL replace the old full-business-JAR API export with canonical contracts and a separate compile-only development view.

#### Scenario: Compile a caller and replacement from the same API

- **WHEN** a caller and a differently packaged compatible provider depend on the generated API
- **THEN** both compile against the same canonical contracts and origin facts, with DTO and supporting implementation materials supplied only for compilation
- **AND** the API preserves supported Kotlin metadata, properties, defaults, generics, suspend and generated typed binding semantics, rather than merely compiling as Java
- **AND** source, caller compilation and packaged class API use one generation authority, not two separately maintained contracts

#### Scenario: Android consumes the common bytecode format

- **WHEN** the JVM class API is packaged for Android
- **THEN** the unchanged reference artifact remains available and D8 produces a derived runtime root with the required classpath and min API
- **AND** no device compiler service or per-resolve conversion is introduced, and platform-specific API dependencies do not become portable merely by dexing

### Requirement: Compile-only type materials retain exact runtime ownership

API JARs SHALL contain generated Operation contracts and provenance, not recursively extracted DTO or implementation closures. Consumers SHALL obtain required types through a compile-only development view. Host SHALL reuse exact provider materials at runtime. Local calls SHALL retain actual Class identity without serialization or duplicate DTOs.

#### Scenario: A custom DTO calls implementation helpers

- **WHEN** an Operation signature uses a DTO with constructors, data-class methods, getters, defaults or helpers
- **THEN** those real types remain in provider materials and are available to consumer compilation without copying their implementation into the API JAR or consumer runtime package
- **AND** runtime routes preserve their code, dependencies, resources and native behavior rather than replacing them with stubs

#### Scenario: Canonical contracts override original Operation definitions deterministically

- **WHEN** original compilation materials contain a final Operation class with the canonical contract's name
- **THEN** SDK produces a consistent development view using the generated contract and excluding or replacing the conflicting original definition
- **AND** Kotlin metadata and binding semantics agree with that view; classpath ordering is not used to choose between duplicate definitions

#### Scenario: A compatible implementation still uses the original provider's DTO

- **WHEN** caller A selects compatible provider C while their signature types belong to B
- **THEN** the captured graph supplies the same exact B types to A and C without constructing B's original Operation or implicitly enabling its business publications
- **AND** missing or inaccessible B materials fail only affected preparation; selecting C does not eliminate B's type dependency or widen domain visibility

#### Scenario: External dependencies are compile-only for the consumer

- **WHEN** consumer compilation needs an external library supplied by the referenced plugin
- **THEN** SDK uses the actual resolved artifact and records its exact runtime source without copying it into the generated API or consumer package
- **AND** the provider still packages its required runtime materials through the existing model; consumer-owned dependencies keep their ordinary packaging rules
- **AND** dependency scopes do not replace Host preparation, and no runtime network resolution is introduced

#### Scenario: Public type versions and retained objects

- **WHEN** selected participants require incompatible types across a local object boundary
- **THEN** Host rejects that binding rather than passing objects between equal-named but incompatible classes
- **AND** private versions remain independent and captured objects retain exact contracts, DTOs and late class/resource/native materials after update or logical removal

### Requirement: SDK generation and package protocols remain build-system independent

SDK generation and packaging SHALL have one build-neutral core with callable or command-line integration. Host SHALL consume plugin.conf, contract artifacts and exact material facts without requiring Gradle, Maven or Ant project models. Build adapters SHALL supply resolved inputs and compiler wiring rather than duplicate generation rules.

#### Scenario: Gradle remains the current integrated adapter

- **WHEN** a plugin uses the existing Gradle SDK extension
- **THEN** its single lsprivilegePlugin entry supplies platform-independent declarations and standard KMP targets supply platform facts
- **AND** current integration does not imply that non-Gradle compiler generation already works

#### Scenario: A non-Gradle build invokes SDK tooling

- **WHEN** equivalent declarations and resolved inputs are supplied outside Gradle
- **THEN** the target integration supports contract, factory and reference generation plus packaging through the same rules, not merely ZIP assembly
- **AND** compiler/platform prerequisites remain explicit without guessing Gradle directories or requiring a second handwritten manifest
- **AND** Maven thin integration remains demand-driven and Ant may invoke the shared tool through standard tasks; this design does not require immediate dedicated Maven and Ant plugins

### Requirement: Reference facts distinguish available contracts from requested bindings

SDK SHALL generate original declaration provenance and caller reference facts from the API artifact and resolved compilation inputs. Host SHALL prepare the requested entry's binding closure, not all contracts present in an imported API JAR. Known typed lookup contracts SHALL NOT be treated as unknowable merely because resolve executes at runtime.

#### Scenario: An unused imported Operation has a conflict

- **WHEN** an API artifact contains Operations A and B but the current entry only requests A and B has multiple implementations
- **THEN** Host prepares A without requiring B to be selected, while an entry requesting B is intercepted before business effects
- **AND** type visibility alone does not imply required construction; optional absence and empty all-results retain their existing semantics

#### Scenario: Preserve origin without an artifact self-hash cycle

- **WHEN** SDK generates the reference artifact and a consumer records its dependency
- **THEN** embedded provenance derives from original declarations/inputs and the consumer records the final resolved artifact identity
- **AND** re-exports preserve the original declaration, while API generation does not embed its own final checksum as an input to itself

#### Scenario: Entry reference coverage must be demonstrated

- **WHEN** lookup usage or target cannot be mapped to a preparation entry from available build facts
- **THEN** it remains a named unresolved shape rather than a global required dependency or a silently removed dynamic feature
- **AND** real typed lookup, generated binding and constructor paths are verified independently of truly runtime-discovered Class targets, without claiming whole-program inference

### Requirement: Distribute local public types with exact version identity

Operation API distribution SHALL identify required public signature type materials without embedding their implementation closure in the contract JAR. SDK SHALL supply those materials for compilation and Host SHALL preserve their exact runtime routes. Local arguments/results SHALL pass as ordinary objects. Shared contracts and DTOs SHALL have compatible actual Class identities. Shape equality MUST NOT replace assignability. Container mapping MUST remain independent of local type delivery.

#### Scenario: Compatible versions and private return subtype

- **WHEN** callers in one bundle bind different implementation versions against a common compatible API
- **THEN** DTOs and callbacks cross the local call using exact shared type routes and selected implementations
- **AND** a private returned subtype is allowed when assignable to the declared shared public type

#### Scenario: Incompatible public DTO versions

- **WHEN** two versions require incompatible public DTO or method types
- **THEN** binding reports the incompatible common type space rather than casting equal names or silently serializing between them

#### Scenario: Frozen bound value survives management changes

- **WHEN** a caller retains a bound object or callable while its plugin is updated or withdrawn
- **THEN** it retains the original receiver, implementation and late-load material ownership without live reselection or forced ordinary-object invalidation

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
- **THEN** Host reports ambiguity before constructing the selected exact factory definitions, regardless of ranking or which service is currently assignable
- **AND** an explicit missing, disabled or incompatible selection fails without fallback

#### Scenario: Two callers in one bundle select different concrete Operation versions

- **WHEN** two callers in one domain and bundle select v1 and v2 of a structurally compatible directly annotated Operation
- **THEN** both use their ordinary static Operation type and receive the respective exact implementation
- **AND** class identity must be established by actual build artifacts and type-source routes, not by equal names or shape metadata
- **AND** no mandatory author interface split or caller-bundle split substitutes for this requirement
- **AND** fixed-graph, standalone Resolver and Felix alternatives share this unresolved concrete-type qualification cost; final/static/inline/suspend semantics, initialization, fields, self-types, inheritance and signature/DTO closure cannot be assumed preserved by a bytecode library
- **AND** actual SDK/Diagnose wiring answers this named unknown before declaring the dependent chain feasible, without blocking unrelated SDK consolidation or creating an independent qualification project

#### Scenario: Old execution retains its selected version

- **WHEN** management updates, disables or uninstalls an implementation after execution freezes
- **THEN** the old execution retains its exact bindings, class space, configuration and potentially late-loaded resources until its owner releases them
- **AND** only new executions adopt new selection state

### Requirement: Default definitions are loaded directly without DS mediation

Default publications SHALL reuse the single generated declaration catalog and definitionProvider. Host SHALL load every expected metadata entry from its exact captured code node and verify ownership, constructor, SDK interface identity and contract/product/dependency Classes against frozen routes. Discovery MUST NOT use an added registry, Activator, global Class.forName or business factory execution.

#### Scenario: Complete metadata precedes caller-private construction

- **WHEN** real bundled Diagnose and independent contributions are prepared from one captured installation/configuration/binding set
- **THEN** every expected publication is matched exactly; missing, duplicate, invalid or unloadable entries receive named diagnostics without dropping contributions
- **AND** metadata reads do not call business factories, definition(input), graph.get or create SDK Contexts
- **AND** caller-private factories use exact publication keys and the provider's own frozen Context/configuration; MULTIPLE retains the full selected set and SINGLE ambiguity or invalid explicit bindings never fall back
- **AND** actual Class identity/assignability and contract shape are checked separately from business candidate selection; equal names or shapes do not unify different Classes
- **AND** updates affect only later captures; delivered ordinary objects and their late resource/native loads retain the transferred materials without per-method close gates or application-wide strong instance caches

#### Scenario: Default plugin has no advanced component demand

- **WHEN** Diagnose uses only default Operation/Contribution definitions
- **THEN** its normal SDK output has no automatically generated DS XML/extender requirement or componentResource field and preparation needs no provider ServiceTracker, ServiceReference borrowing, component.id association or default SCR/CM staging
- **AND** declarations, type/factory adapters, platform requirements, actual platform/API requirements and exact publication/content identity remain checked or explicitly diagnosed; unsupported OSGi inputs are not silently claimed as supported
- **AND** previous DS qualifications do not establish this new chain as implemented or passing

### Requirement: Runtime removal preserves product responsibilities and historical evidence

Framework, Connect, default DS mediation and SCR/ConfigAdmin SHALL retire from the proposed production path only through the design's actual consumer switch and cleanup mapping. Advanced DS is not a current core product requirement and SHALL NOT force retaining a Framework. Historical qualifications SHALL remain scoped evidence and SHALL NOT be relabelled as passing the exact-graph chain.

#### Scenario: The actual bundled consumers switch

- **WHEN** real Diagnose, independent contributions and directly annotated KernelSnitch Operation use the new SDK, loading and construction path
- **THEN** the old production startup path is disconnected without two simultaneous selection or construction authorities
- **AND** behavior checks for exact selection, complete contributions, platform compatibility, content identity and material lifetime remain with their new owners
- **AND** tests bound only to obsolete infrastructure may retire while preserved product behavior still requires actual evidence

### Requirement: SDK consolidation uses real bundled consumers

Only android-plugin SHALL be a public SDK Gradle entry. Its actual implementation/configuration SHALL live under plugin-devel; root buildSrc SHALL remain a thin bootstrap compatible with the single IDEA tree. Existing duplicate producer IDs and obsolete dedicated packers SHALL retire when their real consumers switch, without wrapping legacy glplugin bytes in a standard distribution.

#### Scenario: Bundled migration remains a product path

- **WHEN** the new default chain is qualified
- **THEN** actual Diagnose/independent Provider and KernelSnitch standard outputs enter the application builtin install and invocation path, preserving files/i18n/native and existing Context checks
- **AND** KernelSnitch uses a directly annotated concrete Operation without a required interface plus Contribution split
- **AND** test business scenarios use Diagnose rather than independent examples or a renamed copy of the old scan suite
- **AND** this change does not advance arbitrary lambda Container or worker implementation stages or report an unavailable real business path as completed migration

### Requirement: Construction executes exact generated factories

The default construction bridge SHALL execute generated concrete constructor, object or explicit factory expressions using frozen exact keys and each provider's own Context. A caller-private immutable factory index SHALL replace the Koin Scope/qualifier bridge as the single implementation of the approved construction bridge. It SHALL NOT add author registration, type-based selection, automatic scopes or a second production chain.

#### Scenario: Nested or reentrant construction fails

- **WHEN** A creates B and B synchronously requests A, including through PluginContext operations or extensions
- **THEN** the active creation interval propagates one path and reports a named ConstructionCycle rather than starting an empty path at graph.get
- **AND** independent concurrent top-level requests have separate paths; all return and throw paths release interval state without retaining it in Context or later ordinary calls
- **AND** failed products are not cached, selected providers are not replaced and already escaped dependencies are not arbitrarily closed

#### Scenario: Repeated creation and retained objects

- **WHEN** two requests create an ordinary factory publication
- **THEN** each executes its factory without default instance caching or concurrent coalescing; author object or explicit factory sharing retains its own declared identity
- **AND** exact constructor dependencies and the complete ordered contribution list retain their fixed selection and actual Class checks
- **AND** definition closures and lookup state do not become application-wide roots; existing caller-held objects and late material access survive preparation completion

### Requirement: Host product metadata has one static authority and optional localized presentation

The SDK SHALL generate optional product metadata in the sole plugin.conf. Context.manifest and management views SHALL project the same facts. Existing exact release identity and version comparison SHALL remain authoritative.

#### Scenario: Product fields and localization

- **WHEN** versionName, integer versionCode, author or updateUrl are declared
- **THEN** they are generated alongside the existing presentation fields; ID maps to artifact identity and group is not shown as author
- **AND** versionCode does not independently decide update ordering, while names and descriptions may use plugin-owned i18n without a second translation registry

#### Scenario: Metadata before activation

- **WHEN** a disabled plugin has no prepared Context or dynamic presentation
- **THEN** its details show static identity and declared metadata, with explicit missing-value fallbacks, without constructing business instances
- **AND** opening details does not select an Attack or resolve every Operation

#### Scenario: Optional update address

- **WHEN** a plugin declares an updateUrl without a matching configured trusted repository
- **THEN** the Host reports that the source requires configuration rather than treating the URL as trust or using a naked archive download path
- **AND** configured checks and updates reuse the existing verified catalog, precise ticket and installer

### Requirement: UI configurations show names instead of runtime identities

AttackUiProfile SHALL expose ordinary name and description properties with empty defaults. The Host SHALL read localized text from profiles already constructed for the selected backend and use that profile's captured static Contribution fields as fallback. It SHALL publish backend and configuration text in one locale snapshot, without constructing candidates merely for display.

#### Scenario: Configuration selection and identity visibility

- **WHEN** the execution page displays configuration choices
- **THEN** its existing themed selection component shows names and descriptions, with a localized generic label and ordinal for unnamed choices
- **AND** selection retains exact references internally; package coordinates and runtime object strings are not displayed outside detail pages
- **AND** the paused installation assistant and conflict pages remain paused; their former package visibility rule is superseded for their eventual resumption

### Requirement: Ordinary Compose contributions are separate from Attack actions

PluginUi SHALL be a MULTIPLE extension point with title and Composable Content, constructed through existing factories and Context injection. No Attack SHALL be required. The Host SHALL hide Open when no PluginUi is declared and SHALL hide Action when no AttackDefinition is declared. AttackUiProfile alone SHALL imply neither capability.

#### Scenario: Several UI entries in one plugin

- **WHEN** a plugin publishes several PluginUi contributions
- **THEN** Open presents the precise entry set and prepares only the selected entry's required construction closure
- **AND** unavailable dependencies of unused pages do not block the selected page, and missing titles fall back to declaration identities without constructing all entries

#### Scenario: Page navigation and frozen objects

- **WHEN** an opened UI page outlives plugin update or withdrawal
- **THEN** its captured Context and material identity remain fixed, and returning from the page releases its owner references without invalidating other caller-held objects
- **AND** the UI entry does not overwrite the persistent Attack caller

### Requirement: Backend display properties are ordinary interface members

AttackDefinition SHALL expose mandatory Composable name and description String properties. Implementers MAY use their own localization through these getters. The selected App instance SHALL own configuration, execution UI and business state, without open or AttackSession; callers SHALL read it directly without a generated info wrapper or manifest round trip.

#### Scenario: Backend implementation supplies localized text

- **WHEN** a backend implements AttackDefinition
- **THEN** Kotlin requires name and description implementations and callers can access them through the interface
- **AND** the existing Contribution registration remains sufficient, without a dedicated metadata annotation or generated data class

#### Scenario: Unconstructed candidates remain lazy

- **WHEN** the Host lists candidates without constructed backend instances
- **THEN** adding these properties does not trigger candidate construction or session execution
- **AND** existing Contribution name and description values flow through the original SDK declaration projection into plugin.conf; missing static names fall back to the declaration ID and missing descriptions are omitted

#### Scenario: Selected backend display follows its captured instance

- **WHEN** an already constructed backend is selected or its Context locale changes
- **THEN** the page composition reads its Composable name and description from that exact captured instance
- **AND** blank or failed fields fall back to the captured static declaration, cancellation propagates, and stale locale or replaced-handle results cannot overwrite the current display
- **AND** unselected candidates remain static without construction, while Action menus, the execution selector and Home use the same projected name

### Requirement: Attack selection and business status share the existing Host owner

The current prepared handle SHALL belong to the existing application owner, not to execution-page composition. AttackDefinition SHALL offer a read-only status flow with only Available and Unavailable. Home and execution SHALL observe the same captured instance; Host readiness SHALL NOT be interpreted as business availability, and business status SHALL NOT create another execution admission gate.

#### Scenario: Backend supplies localized availability text

- **WHEN** the selected definition reports Available or Unavailable with optional localized title and description
- **THEN** Home displays the supplied text, using generic available/unavailable text only for an absent title
- **AND** reasons such as missing configuration remain backend text, without a separate MissingConfiguration category or Host preparation-failure description

#### Scenario: Action and persistent execution selector

- **WHEN** a plugin declares one AttackDefinition or several definitions
- **THEN** Action respectively selects that exact definition directly or offers a menu before navigating to execution, without executing automatically
- **AND** the execution page retains its definition selector after an initial selection

#### Scenario: Navigation or selection during a run

- **WHEN** the user leaves the execution page or requests another definition while a run is active
- **THEN** navigation does not close the run, and the existing owner atomically rejects the selection with a visible busy result without cancelling or queuing it

#### Scenario: Home status before business reporting

- **WHEN** no definition is selected or the selected session has not reported availability
- **THEN** the Host shows No selection or Unavailable respectively, never deriving Available from permission, GKI, loaded code or a prepared runtime

#### Scenario: Preparation fails or finishes after a run starts

- **WHEN** a proposed replacement fails, is cancelled, needs user selection, or completes after the previous session starts running
- **THEN** the previous handle, configuration and persisted selection remain intact, and the uncommitted replacement references are released
- **AND** replacement commit and run start share the existing owner arbitration point; only a current successful commit may release the previous prepared reference


### Requirement: Repository UI reuses the existing download and installation chain

Repository controllers SHALL expose configured sources, verified catalog state and existing candidate/download states through the existing application owner. No configured server SHALL be a valid explicit unconfigured state, not an empty-success or network-failure result. Failures SHALL preserve last good display data without allowing invalid or expired catalogs to authorize new installations.

#### Scenario: Installation or update via a repository

- **WHEN** the user chooses an exact available release for installation or replacement
- **THEN** the controller uses the original download ticket, cancellation, identity verification and installer, refreshes state after success and preserves prior installations on failure
- **AND** already captured plugin objects do not reselect a current release as a side effect


### Requirement: Backend execution UI uses the existing modal dialog

The Host SHALL leave ConfigurationContent on the execution page and render Content in the existing dual-theme component Dialog during execution. Plugins SHALL own their log and interaction layout. The Host SHALL reuse existing sizing and cancellation, reject in-app dismissal until the run reaches a terminal state, then retain results until dismissal. No notification mechanism SHALL be added.

#### Scenario: Waiting for plugin interaction

- **WHEN** the accepted run is executing or waiting for plugin interaction
- **THEN** back, outside tap and in-app dismissal SHALL NOT hide the dialog
- **AND** the Host stop action SHALL request existing cancellation without treating that request as terminal completion
- **AND** plugin interaction SHALL remain reachable within bounded content, including short windows and keyboard display

#### Scenario: Completion and dismissal

- **WHEN** the existing run owner reports success, failure or cancellation
- **THEN** plugin content and existing Host results or errors SHALL remain visible until the user dismisses the dialog
- **AND** back or outside tap SHALL close the terminal dialog and return to the execution page without restarting execution
- **AND** failure to read executeParam before admission SHALL leave the configuration page and its existing error visible

#### Scenario: Composition and system navigation

- **WHEN** the dialog recomposes or a live application returns from Home, app switching or lock screen
- **THEN** it SHALL use the same run and App backend instance without starting or cancelling execution from composition
- **AND** the Host SHALL NOT block system navigation, add notifications or promise process-death run recovery
- **AND** phone and large-window layouts SHALL use existing Material and Miuix dialog rules without introducing SDK dimensions or mandatory plugin buttons

### Requirement: Attack execution receives separate frozen payload and finish scripts

AttackDefinition SHALL retain its generic input T and accept a separate scripts parameter in execute. The Host SHALL capture configured payload and finish inputs for the run and provide them separately through existing Container material transport. Plugins MAY execute or combine them. Existing rendering and result semantics SHALL remain authoritative; plugins SHALL NOT be required to implement the result protocol.

#### Scenario: Real Diagnose runs harmless configured scripts

- **WHEN** the user selects a harmless custom payload and finish, configures Diagnose and starts it through the execution page
- **THEN** the original definition receives UI callbacks while its worker copy receives T and both captured scripts
- **AND** native and shell results remain independently observable, including UID, PID, nonce, ordered payload and finish results
- **AND** later editor changes do not alter that run, and App-private paths or live URIs are not used as worker materials

#### Scenario: Separate invocation preserves result state

- **WHEN** the plugin invokes the generated payload and finish separately in their intended order
- **THEN** finish uses the same run's recorded payload results for required and alwaysRun decisions, without relying on shell variables or descriptors surviving between invocations
- **AND** a missing or incomplete payload record is not interpreted as successful execution
