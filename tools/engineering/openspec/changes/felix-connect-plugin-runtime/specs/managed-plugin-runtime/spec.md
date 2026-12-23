## ADDED Requirements

### Requirement: Caller contracts remain independent of the component runtime

The runtime SHALL preserve the existing generated typed Operation and Extension caller contracts. Ordinary calls MUST remain local; only an explicit Container root or an explicitly contributed forwarding implementation may cross a process boundary.

#### Scenario: Typed nested caller

- **WHEN** caller A resolves a contract whose selected provider B resolves another contract
- **THEN** A observes its original ordinary/suspend signature and B uses B's exact caller binding for the nested invocation without starting another physical run

### Requirement: Exact selection precedes module resolution

Host SHALL select exact installations and contributions under the existing enable/domain rules. The framework MUST NOT replace that decision with highest bundle version, service ranking or loading order.

#### Scenario: Two implementations without selection

- **WHEN** a SINGLE contract has two effective candidates and no exact selection
- **THEN** activation fails before publishing Ready even if one candidate has higher service ranking

### Requirement: Module identity is consistent across providers and callers

The runtime SHALL establish one canonical class identity for each shared contract and its required shared types within a runtime. It MUST reject incompatible shapes and ambiguous ownership before invoking plugin constructors.

#### Scenario: Mixed contract and implementation package (pending amendment approval)

- **WHEN** an existing Operation places its canonical contract and private implementation or generated holder in the same package
- **THEN** generated exact private Require-Bundle wiring supplies canonical contract classes while allowing the provider to load its own implementation classes, without importing that mixed package or changing caller source/class names
- **AND** external contract consumers cannot load provider-private classes, and Host verifies both package and bundle wires against frozen artifact/revision identities
- **AND** contract extraction preserves DTO/default implementation/helper type behavior; an unsupported extraction is an unresolved implementation/design gap rather than permission to drop an existing SDK source form

#### Scenario: Import cannot fall back to a local duplicate

- **WHEN** an exact imported package lacks a requested class and a local duplicate could otherwise supply it
- **THEN** loading fails instead of using the local duplicate

### Requirement: Supported module capabilities are explicit

Packaging and admission SHALL enforce design.md section 1's plugin profile and preserve existing SDK source forms, file usages and native-search semantics. Unsupported OSGi features MUST be diagnosed before runtime activation rather than silently approximated.

#### Scenario: Author-supplied Require-Bundle

- **WHEN** an input plugin JAR supplies Require-Bundle rather than the packaging tool generating its canonical contract dependency
- **THEN** packaging rejects it; installation separately verifies generated requirements against canonical ownership instead of trusting arbitrary final headers

#### Scenario: Unsupported runtime fragment

- **WHEN** a plugin package requests a runtime fragment or dynamic import outside the supported profile
- **THEN** admission reports the unsupported feature without partially constructing plugin components

### Requirement: Frozen execution remains independent of management changes

A frozen run SHALL use its recorded exact modules, bindings, contracts, inputs and retained artifacts until termination. Management disable/uninstall MUST NOT change the active run's implementation or remove leased artifacts.

#### Scenario: Late native load after management uninstall

- **WHEN** management uninstalls a selected version while a frozen run still holds it and has not yet called its native code
- **THEN** the run loads its recorded native version from retained artifacts and new activations cannot select the removed installation

### Requirement: Component disposal follows business termination

Host SHALL stop accepting new external calls and coordinate existing calls, nested calls and owned work before disposing components and stopping the framework. Cleanup failures MUST remain distinguishable from delivered business outcomes.

#### Scenario: Closing during a suspended call

- **WHEN** a call is suspended and runtime close begins
- **THEN** new external calls fail, the existing call can complete or cooperatively cancel under its original contract, and its component is not disposed before its owned work terminates

### Requirement: Native loading preserves module ownership

The platform backend SHALL use target-compatible, identity-bound native search paths and retain them for their actual lifetime. It MUST NOT silently substitute a different module's same-name library. Framework stop alone SHALL NOT be reported as native unload.

#### Scenario: Concurrent same-name native versions

- **WHEN** two selected module/revision versions use the same SONAME and same-name dependency libraries in the supported per-module layout
- **THEN** each invocation observes its selected implementation; refusing to load is not success for this scenario, and a platform/JNA failure keeps this capability unverified pending design revision

#### Scenario: Ambiguity inside one module native view

- **WHEN** one module's selected native search view contains libraries whose ownership cannot be uniquely determined
- **THEN** activation reports that exact ambiguity before loading instead of choosing by search order

#### Scenario: No transparent process fallback

- **WHEN** native or shared JNA isolation fails during a local Operation invocation
- **THEN** Host does not create another physical run or rewrite the route; only an already explicit Container or author-defined forwarding boundary may cross processes

### Requirement: Framework adoption does not create implicit product support

Support claims SHALL require the real SDK generation/call chain and applicable product/device evidence defined in design.md section 9. Qualification fixtures MUST NOT replace those gates.

#### Scenario: API 35 experiment versus target 37 product

- **WHEN** a target 35 qualification APK completes on an API 35 AVD
- **THEN** current target 37 product behavior, real device behavior and unresolved physical process-exit gates remain unverified
