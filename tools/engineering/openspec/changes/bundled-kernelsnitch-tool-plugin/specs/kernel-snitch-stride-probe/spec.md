## ADDED Requirements

### Requirement: stride 来源与候选顺序可追溯

The blocking `probeMmStructSlabSize` SHALL accept sysfs, explicit and step-window size candidates. A step window SHALL name its seed source, seed bytes, step bytes and lower/upper counts. The probe SHALL preserve source order, remove duplicates by first occurrence, distinguish BTF type size from SLUB `slab_size`, and SHALL NOT treat a seed as confirmed.

#### Scenario: sysfs 可读

- **WHEN** `/sys/kernel/slab/mm_struct/slab_size` yields a valid positive aligned value and sysfs preference is enabled
- **THEN** that value is the first candidate and is marked `SYSFS`
- **AND** it still has to obtain a validated `mm_struct` before success

#### Scenario: 从 seed 步进生成候选

- **WHEN** sysfs is unavailable and the caller supplies seed `S`, step `A`, `N` lower steps and `M` upper steps
- **THEN** the base is the overflow-safe `ceil(S/A)*A`
- **AND** candidates are ordered from `base-N*A` through `base+M*A`
- **AND** zero, underflowed, overflowed or geometrically impossible candidates are refused before native device work

#### Scenario: 显式复现 Mondrian 顺序

- **WHEN** the caller supplies explicit candidates `768, 832, 896, 960`
- **THEN** the invocation attempts them in exactly that order unless an earlier candidate returns a validated `mm_struct`

### Requirement: 每个候选使用独立 native context

The probe SHALL call the exact-size primitive once per ordered distinct size using a fresh context. A next size SHALL start only after all threads are joined and mappings/file descriptors are released. If cleanup cannot be proven, the probe SHALL return `Unknown/HELD`, retain resources until one-shot RunHost exit, and SHALL NOT start another candidate. No native session or pointer SHALL cross cleaned candidate contexts or Operation calls.

#### Scenario: 错误候选后继续

- **WHEN** a candidate finds futex collisions but does not find a valid `mm_struct`
- **THEN** that attempt is recorded as failed at its exact internal stage
- **AND** its context is destroyed and resources reach a named terminal state
- **AND** only then may the next candidate start

#### Scenario: 候选超时

- **WHEN** a candidate exceeds its caller-declared deadline
- **THEN** the exact-size native call stops the candidate, wakes and joins its owned threads, and destroys the context when cleanup is proven
- **AND** records timeout without accepting partial evidence
- **AND** continues only when cleanup is proven and the overall deadline permits
- **AND** otherwise returns `Unknown/HELD` without starting another candidate

### Requirement: 有效 mm_struct 是候选成功的唯一功能判据

A candidate SHALL succeed only when the same isolated attempt obtains the validated `mm_struct` address required by `kernel-snitch-tool-operations`. Futex collision discovery, seed proximity, sysfs equality or any nonzero address alone SHALL NOT be sufficient. The Operation SHALL stop at the first successful candidate and return it as `mmStructSlabSize` with attempt evidence.

#### Scenario: 只有碰撞成功

- **WHEN** an attempt finds the requested futex collisions but returns no valid direct-map object
- **THEN** the candidate is rejected

#### Scenario: 首个获得有效地址的候选

- **WHEN** one candidate obtains a validated `mm_struct`
- **THEN** the Operation returns that address, candidate as `mmStructSlabSize`, source and evidence
- **AND** it does not run later candidates

### Requirement: 查找不进入 payload preparation 或攻击阶段

The Operation SHALL NOT execute payload-page preparation, a PI route, W1, W2, W3, a requested kernel write or privilege handoff. Its result SHALL state that finding a `mm_struct` is not attack success and SHALL NOT create or update a supported profile.

#### Scenario: 地址查找成功

- **WHEN** the Operation returns a validated address
- **THEN** the report's terminal functional stage is `MM_STRUCT_FOUND`
- **AND** no payload-preparation, W-stage, route or handoff event exists
- **AND** the plugin returns the call-scoped `mmStructSlabSize` and evidence only; it does not persist the value into a profile

### Requirement: 单次成功不被扩大为长期支持

The report SHALL include device/kernel identity and boot/session facts supplied or observed for that call. A successful address MAY satisfy the call but SHALL NOT be labeled stable, generally supported or valid for another kernel build.

#### Scenario: 一次成功

- **WHEN** one attempt obtains a valid address with stride `960`
- **THEN** the report states only that `960` produced the returned `mm_struct` on the observed device/kernel/call
- **AND** does not infer that all Mondrian devices or kernel 5.10 builds use `960`
