## ADDED Requirements

### Requirement: KernelSnitch 作为普通 bundled 工具插件交付

The system SHALL package KernelSnitch as an Android ARM64 plugin containing a generated typed Operation contract, JVM implementation and plugin-owned native library. Host SHALL discover, install, activate and load it only through the existing generic bundled package, module, Operation and native-search contracts; generic Host code SHALL NOT select behavior by KernelSnitch plugin ID, class or library name.

#### Scenario: APK 首次发现 KernelSnitch

- **WHEN** Android Host reads the generated bundled archive index on a compatible ARM64 device
- **THEN** KernelSnitch enters the same installer and exact activation model as other bundled plugins
- **AND** its code and native payload are resolved from manifest entries
- **AND** no KernelSnitch-specific Host branch is required

### Requirement: 对外是两个独立的无状态同步阻塞 Operation

The plugin SHALL expose exactly two non-suspending, blocking methods: exact-size `findMmStruct(request)` and stepped `probeMmStructSlabSize(request)`. Each SHALL return only after its native work has produced one terminal report. A `Completed` or `Failed` outcome SHALL require proven terminal cleanup; when join or release cannot be proven, the method SHALL instead return `Unknown/HELD`, retain every resource that may still be referenced, and leave the one-shot RunHost process as final owner.

#### Scenario: 调用者查找 mm_struct

- **WHEN** the caller invokes `findMmStruct` with a valid exact `mmStructSlabSize` and KernelSnitch inputs
- **THEN** the calling Operation dispatch remains blocked while KernelSnitch runs
- **AND** it returns one terminal `OperationOutcome<MmStructFindReport>`
- **AND** the report contains a validated address and the exact input size on success, or typed evidence on failure
- **AND** no follow-up call is needed to continue or clean the operation

#### Scenario: probe 后由调用者显式选择 find 的 size

- **WHEN** `probeMmStructSlabSize` returns candidate match evidence and the caller uses an independent authority to choose explicit size `S` for `findMmStruct`
- **THEN** find creates a fresh invocation and fresh native context
- **AND** it cannot observe or reuse the probe's native handle, cursor or result
- **AND** find would behave identically with explicit size `S` if no probe had run first

### Requirement: KernelSnitch 内部阶段不属于公共合同

Neither Operation request or result SHALL expose native `create`, `findCollisions`, `bruteforce`, `state`, `destroy` or `run` as callable stages. The plugin-owned library SHALL export only one exact-size adapter primitive shared by both Operations; historical KernelSnitch stages SHALL remain internal implementation functions and native handles SHALL NOT cross the library boundary.

#### Scenario: 检查生成合同与 native 动态符号

- **WHEN** the generated Operation metadata and packaged native dynamic symbol table are inspected
- **THEN** the metadata contains only `findMmStruct` and `probeMmStructSlabSize`
- **AND** no public request field selects an internal KernelSnitch stage
- **AND** the only plugin export is the exact-size blocking primitive, not a reusable KernelSnitch session API

### Requirement: 每次调用只有调用内资源 owner

Each invocation SHALL own every native resource it creates. `Completed` or `Failed` SHALL require wake, join and context release. If cleanup cannot be proven, the invocation SHALL return `Unknown/HELD`, retain resources that may remain referenced, and leave final ownership to the one-shot RunHost process. State SHALL remain invocation-local; the contribution SHALL NOT retain a session, size, cursor or result across calls or use mutable native globals.

#### Scenario: 碰撞发现失败

- **WHEN** an invocation does not find the required collisions
- **THEN** no later internal bruteforce step runs for that candidate
- **AND** every candidate waiter/scan thread is woken or stopped and joined before a clean terminal outcome
- **AND** an unproven join instead produces `Unknown/HELD` and retains the context until RunHost exit
- **AND** the report does not claim a leaked `mm_struct`

#### Scenario: 调用内 deadline

- **WHEN** a candidate or overall caller-declared deadline expires during native work
- **THEN** the blocking native call stops creating candidates, wakes and joins the current context's threads, and returns a deadline result
- **AND** it reports unknown cleanup rather than clean completion if thread or mapping termination cannot be proven

### Requirement: 成功只返回经过验证的 mm_struct

The exact-size `findMmStruct` SHALL report success only when its input size obtains a non-sentinel address, canonicalizes it according to the declared kernel-address rules, verifies that it lies within the caller-declared direct-map interval, and satisfies KernelSnitch's collision-hash predicate for every collected futex address. Native sentinel values such as `SIZE_MAX` SHALL become typed absence/failure and SHALL NOT be surfaced as valid unsigned addresses.

#### Scenario: 未找到 mm_struct

- **WHEN** internal bruteforce finishes with the native not-found sentinel or an address outside the declared interval
- **THEN** the report contains no successful address
- **AND** names not-found or invalid-address separately from invalid input and syscall failure

#### Scenario: 找到 mm_struct

- **WHEN** the same candidate attempt returns an internally identified canonical address inside the declared direct-map interval
- **THEN** the report returns that exact unsigned address and echoes the exact input `mmStructSlabSize`
- **AND** it includes the evidence used to validate the address
- **AND** it does not claim payload preparation, a W-stage or attack success

### Requirement: 地址 owner 与物理 RunHost 绑定

The report SHALL identify the physical RunHost process whose `mm_struct` was found using owner PID, process start time and scope `CURRENT_RUNHOST_PROCESS`. A caller SHALL be able to distinguish a same-process local provider result from a standalone one-shot result; the plugin SHALL NOT claim that the address remains live across another PID, process start time, execution domain or physical run.

#### Scenario: Attack root 本地调用 provider

- **WHEN** an Attack root and the selected KernelSnitch provider execute in the same frozen physical RunHost and the report owner identity equals the caller process identity
- **THEN** the address refers to that shared RunHost process for the remainder of its lifetime

#### Scenario: standalone tool 调用

- **WHEN** a standalone tool invocation returns through a fresh one-shot RunHost that then exits
- **THEN** the report remains observation evidence only
- **AND** no caller may treat it as a live address in another process
