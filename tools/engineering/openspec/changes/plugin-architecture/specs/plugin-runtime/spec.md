## ADDED Requirements

### Requirement: AttackSession owns business execution

The selected core Attack contribution SHALL create an `AttackSession<Q,R>` that owns preparation state, constructs the complete Q, orchestrates plugin Operations through the Host-bound Container, and receives the business `OperationOutcome<R>`. Host SHALL provide the shared run entry and bound Container without inspecting Q or replacing business results.

#### Scenario: Core invokes its root operation

- **WHEN** Host starts the prepared AttackSession with its bound Container
- **THEN** the session invokes the root `OperationRef<Q,R>` through `Container.execute(ref, Q)`
- **AND** the returned OperationOutcome is delivered to the session's result observer

### Requirement: Infrastructure failure is not a business outcome

Container SHALL throw the public `RunInfrastructureFailure` Exception (message and optional cause) when it cannot deliver an OperationOutcome. AttackSession.execute SHALL propagate it; Host SHALL catch it at that call boundary, release occupancy and display it through AttackUiScope. `onResult` SHALL receive only a delivered OperationOutcome. No result union or failure callback is added.

#### Scenario: Worker panics before returning

- **WHEN** the worker exits after partial execution without delivering OperationOutcome
- **THEN** Container throws RunInfrastructureFailure through AttackSession.execute
- **AND** Host catches it at the execute call boundary, releases occupancy and shows it in AttackUiScope without calling onResult
- **AND** no business result is fabricated

#### Scenario: Cleanup fails after an outcome

- **WHEN** a valid OperationOutcome has arrived but Host resource cleanup fails
- **THEN** the business outcome remains unchanged
- **AND** the cleanup issue is diagnostic logging only

### Requirement: Operations use generated typed proxies

The contract declaration is the sole authority for Operation identity and shape. KSP/Gradle SHALL generate stable descriptors, OperationRef and proxies that preserve ordinary/suspend signatures. Caller resolution SHALL use the activated caller/domain binding; plugin loading order SHALL NOT choose an implementation. Contract identity and canonical method-shape rules are defined in the SDK exact design.

#### Scenario: Caller resolves an Operation

- **WHEN** a caller invokes a generated typed proxy after domain activation
- **THEN** dispatch uses the saved caller/domain binding for that exact contract method
- **AND** no separate OperationClient, OperationExecutor or manually maintained duplicate contract is required

### Requirement: Attack control does not require a mandatory decision lane

An AttackSession MAY implement internal retry, prompt, cancellation handling and other business control flow using its associated UI and available transport. The SDK SHALL NOT require a universal decision/progress protocol or force every Attack to implement a control lane.

#### Scenario: Retry requires user confirmation

- **WHEN** an AttackSession wants confirmation before an internal retry
- **THEN** its selected UI/control implementation may provide that interaction
- **AND** ordinary Operation invocation remains unchanged

### Requirement: First product vertical is ordinary bundled Diagnose

The first product Attack SHALL be the real bundled Diagnose package. It SHALL use the unified installer, exact caller/domain activation, ordinary AttackSession/UI/Resource/Container contracts and a non-privileged App UID default. Host SHALL NOT retain or recreate a diagnostic-v1 special loader, projection, wire or compatibility facade.

#### Scenario: Host starts bundled Diagnose

- **WHEN** the exact Diagnose Attack contribution is globally and domain enabled
- **THEN** Host creates it through the same runtime path as an imported contribution
- **AND** its final report comes from the Container-bootstrapped root outcome after worker-local Operation dispatch
