## ADDED Requirements

### Requirement: Custom uses the Advanced dynamic Operation API

Lua, JavaScript and WebUI Custom plugins SHALL discover only published Operation descriptors and invoke them through the current process/runtime's registry-mediated local dispatcher. Dynamic values SHALL be projected against generated owner/type/domain/ref guards. The dynamic invoker SHALL NOT start a process or synthesize remote Operation transport.

#### Scenario: Script invokes an Extractor algorithm

- **WHEN** it selects a published OperationRef and supplies a valid request
- **THEN** generated value projection and the local Registry reach the same provider instance as a typed caller in that runtime
- **AND** the call does not create a physical run

### Requirement: Custom has no bypass

Custom SHALL NOT receive reflection access, provider implementation classes, ServiceContainer, Dispatcher, RunResources, Host native handles or script-only bindings.

#### Scenario: Script names a private helper

- **WHEN** no generated public Operation exists
- **THEN** the call is unavailable before provider/native entry

### Requirement: Direct attack invocation is not AttackRun

Custom MAY call a published attack root as an ordinary Operation only when an implementation is already bound in its current local runtime. That call SHALL return ordinary OperationOutcome and SHALL NOT create AttackRun, Container bootstrap, outer retry or product terminal. If physical execution is required, Custom SHALL use an explicit Container bootstrap surface or a declarer-owned forwarding implementation rather than the ordinary dynamic invoker.

#### Scenario: Script calls attack root directly

- **WHEN** all Q/domain guards pass and a local root implementation is bound
- **THEN** Registry invokes it as an ordinary local call and Host does not promote it to product execution
- **AND** absence of a local implementation does not fall back to transparent physical execution
