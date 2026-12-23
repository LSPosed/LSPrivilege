<a id="p-tool-native-001"></a>

# P-TOOL-NATIVE-001：KernelSnitch bundled 工具插件与阻塞式 mm_struct 查找

## Context and scope

### 模式、基线与目标

CDA 模式为 `EVOLUTION`。基线是 `dev` 的 `9a15abc14af717e8bea59fcf75d087ea94122bbd`：

- P-BACKEND-X-002 已提供 bundled archive、manifest module、generated typed Operation、Android worker、`NATIVE` artifact、JNA shared runtime 与 native search path；
- `bundled-plugins/diagnose` 证明普通 bundled package 可以经 generic Host 安装与运行；
- 当前生产树没有 KernelSnitch 源码或插件；旧 Kotlin/JNI 边界在 `64a56cd6` 删除，backend 内最后源码随后在 `a71c6494` 删除；
- `docs/analysis/kernelsnitch-history-audit.md` 记录了可恢复实现、possible-CPU futex table 修复、scan clamp、资源缺陷及真机证据；
- 用户附件的 Mondrian 实验只证明一次运行中 `768/832/896` 被 preparation 拒绝、`960` 被接受且与 sysfs 相同；它不证明固定 64-byte 对齐、跨 boot 稳定或攻击成功。

目标是在不增加 Host 产品特判的前提下，交付一个 Android ARM64 bundled 工具插件：exact-size Operation 用调用者已确定的 slab size 取得经过验证的 `mm_struct` 地址；另一个独立 Operation 按 sysfs、显式列表或 step window 逐个尝试全部不同 size，返回每个 candidate 的 native match/miss evidence，但不由 native-only match 取得或确认 SLUB stride。两个调用都无状态、同步、阻塞，历史六个 KernelSnitch 步骤只属于 native 内部实现。

### 权威与冲突

本 design/specs 是此新 L 级变更的唯一目标、技术设计和验收权威。P-BACKEND-X-002 继续拥有通用 package/Operation/Host 合同；本 change 只消费这些合同，不复制它们。

`engineering-standards.md#engineering-preserved` 当前要求 `kernelsnitch/` 在顶层重构后归入 backend leak。用户要求“单独的工具插件”会新增独立 tool owner，属于 owner/边界实质变化。推荐裁定是：

1. 工具插件拥有可独立调用、不会进入 payload preparation/Attack/W-stage 的 `mm_struct` 查找；
2. 未来 43499 backend 若需要地址，消费这个已发布 Operation 或从同一有署名 source component 构建自己的 plugin module，不让 Host 共享裸 native session；
3. 不恢复 core/backend 路径，不把工具插件伪装为 43499 backend。

这项裁定必须由用户在知情看到“原约束、变化和代价”后批准；设计工件齐备或 critic PASS 都不能代替批准。

### 证据账本

| ID | 事实或约束 | 分类 | 来源 | 对设计的影响 |
|---|---|---|---|---|
| E1 | Host 已支持 plugin-owned `NATIVE` artifact 和 JNA search path | VERIFIED | package Gradle plugin、`PluginRunRuntime`、P-BACKEND-X-002 | 不改 generic Host loader |
| E2 | 旧 native 边界有六个入口，handle 只在同 DSO/进程有效 | VERIFIED | `64a56cd6^` 的 `NativeKernelSnitch.kt` / `general_jni.c` | 六阶段改为 hidden 内部函数；Operation/adapter 都不接触 handle |
| E2a | 官方上游当前提交是 `lukasmaar/kernelsnitch@3464f1e136f9ddbc342cb928ed73e51a8e998546`；backend 删除前最后源码点是 `91bda87a70672d65abe0fcecb1ce983a63688df3` | VERIFIED | upstream Git remote、`a71c6494^` 与路径历史 | 固定官方提交为源码/许可基线；旧仓库版本只作为 GhostLock 补丁证据，不作为分叉来源 |
| E3 | 旧 C collision 失败可能把 detached waiter 留到进程退出 | VERIFIED | 历史 Kotlin contract 注释与归档 | waiter 改为 context-owned joinable thread，所有终态 wake+join |
| E4 | possible CPU futex table、candidate canonical/tag 与 scan clamp 是已知必要修复 | VERIFIED | history audit 与 `kernelsnitch-leak-fix.md` | 恢复的 KernelSnitch 源必须包含这些适用修复及 host regression |
| E5 | `mm_struct` BTF size 不等于 SLUB stride | USER-STATED，且与实验一致 | 用户附件 | BTF 只生成候选，不产生确认值 |
| E6 | Mondrian 单次 `768,832,896,960` 中只有 960 同时得到有效地址并完成 preparation | USER-STATED | 用户附件 | 只复用候选顺序与有效地址证据；不把 preparation 带入本工具 |
| E7 | 当前没有可用目标真机的事实尚未检查 | UNKNOWN / experiment | 实施后 `adb devices -l` | 不影响架构；决定设备门是否 `NOT_RUN` |
| E8 | 旧 KernelSnitch 源可在当前 NDK/Android API 下无语义漂移地重建 | REQUIRES-MEASUREMENT | NDK build、host tests、真机查找 | 若失败，停批 debug；不换成假实现 |
| E9 | standalone APP_UID physical run 使用 fresh one-shot RunHost process，session close 后杀进程 | VERIFIED | `AppUidPluginRunLauncher.kt:65,293-305`；`AppUidRunHostService.kt:18-27,73-78` | standalone 返回的地址只作该 run 观测证据 |
| E10 | Attack root snapshot 会装入选中 provider，worker 内 proxy 通过 `OperationRegistryImpl.routeFor().invokeBlocking` 本地调用 provider | VERIFIED | `PluginRunSnapshot.kt:590-607`；`OperationRegistryImpl.kt:197-239` | root caller 与 KernelSnitch provider 可共享同一 RunHost `mm_struct` |

### 地址 owner 与生命周期裁定

KernelSnitch 必须查找**执行该 Operation 的当前 RunHost process**的 `mm_struct`，报告同时返回 `ownerPid`、`ownerProcessStartTime` 与 scope `CURRENT_RUNHOST_PROCESS`：

- Attack root 通过 frozen binding plan 加载 KernelSnitch provider，并在 worker 内调用同步 proxy 时，caller 与 provider 位于同一 physical RunHost；caller 比对自身 PID/start-time 后，可在该 root run 的剩余生命周期内使用地址。
- Host 直接发起 standalone tool Operation 时，fresh RunHost 在结果传回后退出；结果只证明该次 run 曾找到地址，不能当作 caller 的活地址。
- 地址不跨另一个 execution domain、PID/start-time 或 physical run 宣称有效；Operation 不为延长地址寿命保留进程、fd 或 handle。

这让“无状态同步 Operation”与“同一 root run 内取得可用 `mm_struct`”同时成立，不修改 Host，也不把进程 owner 偷藏在插件状态中。

质疑记录：`2026-12-20 13:55 -0500 · 软件工程守则/AGENTS §1、§2 上层结果反例 · fresh standalone RunHost 返回后退出，不能交付可继续使用的活 mm_struct · 13:59 以 root snapshot provider 同进程本地 dispatch 证据关闭；合同增加 owner PID/start-time/scope，standalone 明确仅证据`。

质疑记录：`2026-12-20 14:08 -0500 · AGENTS §1、§2 L级设计阶段门/知情强制例外 · 用户要求跳过设计直接编码；已告知 API owner、地址生命周期、detached waiter 与返工代价 · 未收到知情强制确认，拒绝越门并等待裁定`。

强制越权记录：`2026-12-20 14:10 -0500 · 用户明确知情强制越过本次 L 级设计自检、独立设计审查和批准门 · 接受 API/owner/资源终结返工及技术债并要求直接编码 · 按 AGENTS §1 唯一例外进入实现；适用验证、代码审查、真实设备判据和本地提交不豁免；设计分析债须在合并前偿还`。

用户纠正记录：`2026-12-21 · 用户否决 Kotlin 与 native 分属两个 Gradle module，明确要求 native 不能成为单独插件，并要求从已合入主线的版本重新分支修正 · 构建边界改为单一 :bundled-plugins:kernel-snitch module；CODE、NATIVE、host CTest 与设备测试均由该 module 拥有和产出，不保留独立 native producer project`。

实现审查越权记录：`2026-12-21 · 单一 module 设计的非作者审查已先行关闭 KS-DESIGN-001/002；用户随后明确授权越过后续审查并要求立即实现 · 本批不再等待独立代码审查，接受构建接线或产物边界缺陷可能在合并后返工的技术债；适用构建、测试、结构门与本地提交不豁免`。

## Decisions

### 1. 最小边界：一个 package、一个构建模块、零 Host 特判

最终产品只有一个插件 package `org.lsposed.lsprivilege.firstparty/kernel-snitch`，并且 Kotlin 与 native 归属同一个 Gradle module：

- `:bundled-plugins:kernel-snitch`：Kotlin contract、KSP contribution、JNA adapter、manifest、native 源码、host CTest、Android ARM64 `.so`、设备测试与 `.glplugin.zip`；
- module 通过同一 Android/AGP producer 取得 `sdkComponents.ndkDirectory`，其 package task 把本 module 的 CODE 与 NATIVE output 绑定到 manifest 中同一个 `kernel-snitch` module。

不得建立第二个 native producer project、第二个插件、runtime service 或共享 native daemon。package manifest 只有一个 module `kernel-snitch`，其 `CODE` 与 `NATIVE` entries 都由同一 Gradle project 产出并归该 exact plugin module。

单一 project 采用 `com.android.library`、Kotlin serialization 与
`org.lsposed.lsprivilege.plugin-package`，不再应用 `org.jetbrains.kotlin.jvm`。
Android Library 的 `release` variant 是 Kotlin/KSP 与 native 的共同 producer：

1. `kspReleaseKotlinAndroid` 生成 Operation adapter 与
   `META-INF/lsprivilege/operations` metadata，package target 的
   `operationOutputs` 直接消费该 task provider；
2. `bundleReleaseAar` 同时消费 `compileReleaseKotlin` 与
   `externalNativeBuildRelease`，生成本 project 的 release AAR；
3. `stageKernelSnitchCode` 从该 AAR 只提取 `classes.jar`，作为 `CODE`
   artifact；`stageKernelSnitchAndroidArm64` 从同一 AAR 只提取
   `jni/arm64-v8a/liblsprivilege_kernel_snitch.so`，作为 `NATIVE`
   artifact；两个 staged output 都以 task/file provider 直接接到
   `packageAndroidArm64GlPlugin`，不发布或解析跨 project configuration；
4. `externalNativeBuildRelease` 同时构建插件 DSO 与设备测试 executable，
   `stageKernelSnitchA301soDeviceTest` 只复制本 project intermediates 中的后者；
5. Kotlin local unit tests 由 Android Library 的 `testReleaseUnitTest` 承担；
   root `kernelSnitchNativeHost` 则直接以本 project 的
   `src/main/cpp`/`src/test/cpp` 为 CMake source/input。

若实际 AGP/KSP task graph 不提供上述 producer 或 `bundleReleaseAar` 未携带
KSP classes/resources 与 ARM64 DSO，实现必须停回本设计，不得恢复第二 project、
从 PATH 猜 NDK 或改 package Gradle plugin 旁路。

```mermaid
flowchart LR
    APP[Android bundled index] --> PKG[kernel-snitch.glplugin.zip]
    PKG --> CODE[generated Operation + Kotlin/JNA code]
    PKG --> SO[liblsprivilege_kernel_snitch.so]
    HOST[Generic Plugin Host] -->|manifest/code/native-search| PKG
    CALLER[Typed Operation caller] --> HOST
    HOST --> WORKER[RunHost worker]
    WORKER --> CODE -->|one blocking call, no handle| SO
```

拒绝的替代：

- 把源码恢复到 `core/backend/cve_2026_43499/leak`：违反用户的独立工具目标并恢复已删除 backend；
- 在 Host 加 `KernelSnitchService`：Host 会按产品名分支，破坏现有 plugin contract；
- 单独 native daemon：没有 privilege/failure isolation之外的收益，却增加 IPC、身份、超时和部署 owner；
- 直接打包旧 JNI：JNI symbol 绑定旧 App package/class，且恢复兼容边界；JNA C ABI 更适合 plugin-owned library。

### 2. 公开 Operation 形状：双方法、同步、阻塞、无状态

`KernelSnitchToolOperation` 使用 contract ID `kernel.snitch.tool.v1`，首批只声明 `ExecutionDomain.APP_UID`。Shizuku domain 在真实 carrier、权限与设备证据到达后另行增加，不把未验证能力写进首批 descriptor。

接口只包含两个非 `suspend` 方法：

```kotlin
fun findMmStruct(request: ExactMmStructFindRequest): OperationOutcome<MmStructFindReport>
fun probeMmStructSlabSize(request: MmStructSlabSizeProbeRequest): OperationOutcome<MmStructSlabSizeProbeReport>
```

KSP 生成的 dispatcher 可以在其现有 suspend carrier 内调用这两个普通方法，但 contribution 到 native 的调用本身同步阻塞，直到一个 terminal report 产生才返回。正常终态要求本 invocation 的全部 waiter/scan thread 与 mapping 已终结；若 join 等终结无法证明，则返回 `Unknown/HELD`，不 unmap/free 仍可能被线程引用的资源，one-shot RunHost 进程成为最终 owner，probe 不得进入下一 candidate。contribution 对象没有 mutable property，不保存 session、candidate cursor、上次结果、cancel token 或 busy flag；每次调用只使用调用栈可达的 DTO/JNA arena/native call state。因此两个方法没有隐式先后关系：probe 的结果不会写入 find 的默认值，find 必须每次显式收到确定 size。

`ExactMmStructFindRequest` 含：

- 确定的 `mmStructSlabSize`；
- `KernelSnitchConfig`：`mmSlabOrder`、`threadCount`、`collisionCount`、`verbose`、`core`、`directMapStart`、`directMapEnd`、canonical tag/mask 与 scan bounds；
- `deadlineMillis`；
- 调用者提供的 device/kernel label；运行时再采集可得的 `uname`/boot facts。

`MmStructFindReport` 包含 `address: ULong?`、请求使用的 `mmStructSlabSize`、`ownerPid`、`ownerProcessStartTime`、`addressScope=CURRENT_RUNHOST_PROCESS`、runtime identity、内部 stage/status、raw/canonical address、errno、collision-hash evidence、cleanup terminal 与耗时，不提供可继续执行的 token。native `SIZE_MAX/-1` 映射为 `null + NOT_FOUND`，绝不变成 `ULong.MAX_VALUE` 的有效地址。

`MmStructSlabSizeProbeRequest` 包含同一 `KernelSnitchConfig`、`StrideCandidates(preferSysfs, explicitCandidates, StepCandidateWindow)`、`perSizeDeadlineMillis`、`overallDeadlineMillis` 与 identity label。`MmStructSlabSizeProbeReport` 包含 `matchingCandidates: List<ULong>`、保留兼容但不由 native-only probe 填充的 `mmStructSlabSize: ULong?`、同样的 owner identity、总耗时与有界 attempt reports。A301SO 真机观测到 768 在一次调用中取得与 exact 1024 相同的有效地址，证明实际对象位于某些 slab slot 时错误 stride 也可能枚举到它；因此 exact primitive 的 `FOUND` 只形成 candidate match，不能独自确定 SLUB stride。

调用流程：

```mermaid
stateDiagram-v2
    [*] --> Validate
    Validate --> Refused: invalid config/candidates
    Validate --> ExactContext: find exact size
    Validate --> CandidateContext: probe ordered sizes
    ExactContext --> Cleanup: address/not found/failure/deadline
    CandidateContext --> Cleanup: address/not found/failure/deadline
    Cleanup --> NextCandidate: probe attempt terminal
    NextCandidate --> CandidateContext: distinct size remains and deadline permits
    NextCandidate --> NotFound: sizes exhausted
    Cleanup --> Completed: find terminal
    NextCandidate --> Completed: probe sizes exhausted with match evidence
    Cleanup --> UnknownHeld: cleanup not provably complete
    Refused --> [*]
    NotFound --> [*]
    Completed --> [*]
    UnknownHeld --> [*]
```

不公开六个阶段：用户只需要 exact-size 地址查找与 slab-size 步进探测，而 `create` 返回的是进程地址，任何阶段合同都会扩大无用 API 并引入顺序、handle 和 cleanup 风险。内部诊断 stage 只为失败归因，不能由 caller 选择。

### 3. Native C ABI 与实现来源

plugin-owned library 只导出一个前缀化 C ABI：

```c
int glks_find_mm_struct_exact(
    const struct glks_find_request *request,
    struct glks_find_result *result
);
```

request/result 是有 size/version 的 bounded POD；入口只接受一个确定 slab size，同步返回且不返回 session pointer。Kotlin/JNA adapter 是唯一产品调用者：`findMmStruct` 调用一次，`probeMmStructSlabSize` 在 Kotlin 的有界候选循环中按不同 size 逐次调用。历史 create/find/bruteforce/state/destroy/run 变成 hidden/static 内部函数，构建以 `-fvisibility=hidden` 配合唯一显式 export map，并用 ELF dynamic-symbol test 固定边界。native 不使用可变全局；waiter/scan thread、mapping、fd 与内部 session 都由一次 exact primitive 的局部 owner 持有。

源码以官方 `lukasmaar/kernelsnitch@3464f1e136f9ddbc342cb928ed73e51a8e998546` 为固定算法与 MIT 许可基线。GhostLock 删除前版本 `91bda87a70672d65abe0fcecb1ce983a63688df3` 仅用于审计下列上游尚未包含的 Android/GKI 修补；每项补丁必须能独立测试和追溯，不把历史副本伪装成上游：

- `aaaa6503` 的 possible-CPU futex table size；
- `35b98540`/`73efd632` 的候选 canonical/tag 检查；
- `396e52d`/`35b850b8`/`5dd1a3f9` 的 scan end/shift 安全；
- 正确的 state string table。

不原样恢复旧 JNI、宏驱动 App 配置或 detached-thread owner。每个 candidate 在当前 RunHost process 内创建全新 context；collision waiter 从 detached 改为 context-owned joinable thread，所有 drain/failure/deadline 路径都先 wake 再 join，bruteforce scan thread 也由 context 记录并 join。只有全部访问者终结后才 unmap/destroy context。这样返回的是 caller 所在 physical RunHost 的 `mm_struct`，同时错误 candidate 不把 waiters 或 mapping 留给下一轮。

上游 MIT copyright/SPDX、原 `futex_hash.h` 的 Bob Jenkins/Jozsef Kadlecsik attribution 与任何仍适用的许可必须逐字保留；改写文件标明固定上游 SHA 与 GhostLock 差异。Git 历史只作补丁证据，不建立恢复副本目录或兼容树。

### 4. stride candidate policy

`MmStructSlabSizeProbeRequest` 的候选来源：

1. `preferSysfs=true` 时，读取并严格解析 `/sys/kernel/slab/mm_struct/slab_size`；有效值最先；
2. `explicitCandidates` 按调用者顺序；
3. 可选 `StepCandidateWindow(seedBytes, seedSource, stepBytes, lowerSteps, upperSteps)`；`seedSource` 明确区分 `BTF_TYPE_SIZE` 与 `CALLER_SEED`。

step window 使用 overflow-safe：

```text
base = ceil(seedBytes / stepBytes) * stepBytes
[base - lowerSteps*stepBytes, ..., base, ..., base + upperSteps*stepBytes]
```

按首次出现去重；不排序跨来源候选。每个候选先验证：非零、符合 alignment（若该来源声明）、`candidate <= allocationSize`、`objectsPerSlab = allocationSize / candidate` 在 `1..maxObjectsPerSlab`，所有乘法/移位/计数不溢出。无效候选保留为 `REFUSED_INPUT` evidence，但不创建 native context。

请求还必须显式给出 `perSizeDeadlineMillis`、`overallDeadlineMillis`、device/kernel identity label（运行时另记录 `uname`）以及 KernelSnitch 的 scan/direct-map/canonicalization 边界。每个去重后的不同 size 在一次 probe 中只调用 exact primitive 一次；需要重复测量时由 caller 发起新的完整无状态 probe，不能用跨调用 session 或隐藏 retry 改变结果。

没有自动固定 64-byte step、固定候选数量或隐藏 retry。附件的 `768,832,896,960` 可通过 explicit list 重放，也可用 `seed/base=960, stepBytes=64, lowerSteps=3, upperSteps=0` 生成；step 与上下步数都是输入事实。

### 5. candidate context 与资源终结

exact-size find 每次只创建一个 context；slab-size probe 对每个有效且不同的 size 调用一次相同 primitive，因此每轮也创建一个全新 KernelSnitch context。不 fork 普通子进程，因为那会查找并随后销毁另一个进程的 `mm_struct`：

```mermaid
sequenceDiagram
    participant K as Kotlin Operations
    participant N as Exact-size native primitive
    participant KS as Candidate context
    participant T as owned waiter/scan threads
    alt findMmStruct(exact size)
        K->>N: glks_find_mm_struct_exact(size)
        N->>KS: create one fresh context
        KS->>T: find collisions + scan with deadline checks
        T-->>KS: joined result
        N->>KS: wake/join/close/unmap/destroy
        N-->>K: address report
    else probeMmStructSlabSize(step policy)
      loop ordered distinct sizes
        K->>N: glks_find_mm_struct_exact(candidate)
        N->>KS: create fresh context for current process
        KS->>T: find collisions + scan with deadline checks
        T-->>KS: joined result
        KS-->>N: address evidence or named failure
        N->>KS: wake/join/close/unmap/destroy
        N-->>K: exact-size report
        Note over K: only after terminal cleanup may next size start
      end
      K-->>K: return all candidate matches + evidence; no slab-size inference
    end
```

native call 只运行 KernelSnitch 的 collision discovery 与 address scan；不链接或调用 payload-page preparation、route、PI、W1/W2/W3、write、payload 或 handoff。成功报告必须同时满足：

1. collision stage 成功；
2. scan candidate 对所有采集到的 futex 地址满足 KernelSnitch collision-hash predicate；
3. leaked address 不是 sentinel，canonicalize 后落在 request 的 `[directMapStart, directMapEnd)`；
4. owner PID/start-time 与执行 Operation 的当前 RunHost process 相同；
5. context 的 waiters、scan threads、mappings 与 fd 已到具名 terminal cleanup。

exact primitive 先写入 invocation-owned bounded native result slot，只有 context cleanup 完成后才复制到最终 POD：input size、internal stage/status、raw+canonical address、objects per slab、round、errno、created/joined/retained counts、cleanup terminal、elapsed。Kotlin probe 再加 candidate source/order。没有 session pointer、thread ID 或 mapping address进入 DTO。

`findMmStruct` 直接返回这一轮的地址结果。`probeMmStructSlabSize` 在每个 exact primitive 已 terminal cleanup 后继续下一个不同 size，把所有满足上述地址判据的 candidate 记录到 `matchingCandidates`。它返回 `CANDIDATE_MATCHES` 时 `mmStructSlabSize` 仍为空：没有 sysfs 或附件中的 payload-page preparation 等独立判据，KernelSnitch address match 无法排除错误 stride 恰好枚举到真实对象。报告只陈述本 device/kernel/call 与 owner process；不落 profile，也不成为下一次 find 的隐藏默认。

### 6. 阻塞、deadline 与 Operation outcome

同步 Operation 不公开 cancellation handle，也不注册跨线程 stop callback。native call 以 monotonic deadline 驱动 collision/scan loop；waiter 使用可唤醒 futex，scan threads 在固定检查点观察 deadline。若 Host 强制结束整个 worker，进程退出仍是外部最终隔离边界，但这不被伪报为一个已返回的 Operation outcome。调用内部终结顺序固定：

```text
停止创建新 waiter/scan thread
→ 唤醒全部 futex waiter
→ join waiter 与 scan thread
→ close fd
→ unmap/free context
→ 发布一个 terminal report
```

Outcome 映射：

| 情形 | OperationOutcome | effect |
|---|---|---|
| 输入或候选非法 | `Refused` | `NONE` |
| 运行完成且全部终结（找到或未找到都属业务报告） | `Completed` | `NONE` |
| syscall/算法失败或 deadline，且 cleanup 可证明 | `Failed` | `NONE` |
| thread/fd/mapping 终态不明或外部效果不明 | `Unknown` | `HELD`/`UNKNOWN` |

因为 contribution 无状态，不能用永久 busy latch 隐藏未知状态；若 native call 无法证明 context 已终结，该调用返回 `Unknown`，caller 必须终止当前 root run，Host 的 worker close/进程退出是最后隔离边界。cleanup 成功不得把原业务失败改写为成功。

### 7. build、package 与平台

native producer 使用 Gradle KTS 注册的 CMake tasks；Android toolchain 从 `androidComponents.sdkComponents.ndkDirectory` 获取，ABI 固定 `arm64-v8a`，min API 与 plugin target 一致为 31。不得依赖 PATH 中的 NDK、硬编码 host tag、独立 build shell 或链接仓库外 build tree。

host CMake 只编译纯 candidate/hash/bounds/state/ABI 与受控 fake resource tests；真实 futex timing、large mmap、thread ownership与地址扫描行为只由 Android device gate证明。`nativeTestHost` 聚合新增 module host task，Allure summary 的 expected module 同步；现有 `tools/tests/kernelsnitch_hash_test.c` 从 `retired-orphan` 转为本 module 的 host CTest 或由同等测试取代，不能留下两份同义测试。

package task声明：

- code artifact：同 project release AAR 的 `classes.jar` 经现有 D8 转成 Android code root；
- native artifact：logical name `lsprivilege_kernel_snitch`，ELF target 由 package verifier 核验；
- operation metadata：由 KSP 输出；
- target：Android/ARM64/minPlatform 31。

### 8. 逐文件 scope

实施只允许以下文件/目录；发现合同不足必须回设计门扩大，不直接写 Host 临时接口：

| 路径 | 改动 |
|---|---|
| `settings.gradle.kts` | 只注册 `:bundled-plugins:kernel-snitch` build module |
| `androidApp/build.gradle.kts` | 把一个新 archive project 加入通用 bundled list |
| `build.gradle.kts` | 保留 KernelSnitch native host CTest 聚合身份，把 source/input path 迁到单一 module |
| `bundled-plugins/kernel-snitch/build.gradle.kts` | Kotlin/KSP/package 与同 module Android ARM64 native producer 配置；CODE/NATIVE output 不跨 project 消费 |
| `bundled-plugins/kernel-snitch/plugin.conf` | package/module/target manifest，不声明 Attack/UI |
| `bundled-plugins/kernel-snitch/src/main/kotlin/**` | DTO、两个同步 Operation 方法/contribution、JNA adapter、candidate policy、outcome mapping |
| `bundled-plugins/kernel-snitch/src/test/kotlin/**` | generated contract、无状态/阻塞形状、candidate policy、fake native ownership/outcome tests |
| `bundled-plugins/kernel-snitch/src/main/cpp/**` | CMake、单一前缀 C ABI、定点恢复/改写的 KernelSnitch、candidate isolation、资源 owner |
| `bundled-plugins/kernel-snitch/src/test/cpp/**` | hash/bounds/ABI/state/candidate/resource-order host tests及设备测试 |
| `bundled-plugins/kernel-snitch-native/**` | 删除已合入基线的独立 project；源码、许可资源、host/device tests 全部迁入单一 module，不保留 build file、manifest 或 project output |
| `tools/tests/native-test-disposition.tsv` | 退役 orphan 测试归属收口；不复制测试 |
| `docs/development/documentation-standards.md` | 登记 P-TOOL-NATIVE-001 唯一入口 |
| `docs/development/active-plan-target-uml.md` | 加入活跃计划目标结构与调用/资源终结视图 |
| `docs/development/full-process-uml.md` | 仅实现落地同批更新当前视点；设计提交不提前画成事实 |
| `docs/analysis/device-gates/<timestamp>-kernel-snitch-*.md` | 把现有可重放命令/source/output path 迁到单一 module；新的实际真机才新增 PASS/FAIL，未运行不创建虚假记录 |

明确冻结：`plugin-devel/api`、KSP、package Gradle plugin、generic Host/RunHost、Diagnose、43499/43284/98260 backend 候选、profile/KSE、UI 与 Desktop。若现有 Operation DTO/KSP/JNA/package contract不能承载本设计，停止并提交具名缺口，不在冻结范围旁路。

### 9. 风险、可逆性与失效条件

- 高风险：历史 native 行为可能因 NDK、kernel 或资源终结改写而漂移。必须以 host regression + 真机阶段证据判定，不以编译成功替代。
- 高风险：KernelSnitch 会创建大范围 `mmap`、大量 futex waiter 与 scan thread。每 candidate 全新 context、全线程可追踪终结、deadline 与调用内严格串行是安全边界；同一调用不能为了速度并行 candidates。
- 中风险：APP_UID 权限可能阻止 sysfs/perf/`/proc`。这是具名失败，不自动切 Shizuku 或 root。
- 便宜可逆：bundled index/module registration；移除 archive 即停止新安装，但源码回滚只用 Git，不准备 rollback artifact。
- 昂贵可逆：native source ownership/API。一旦外部 plugin消费 contract，变更需新 contract ID；首批不发布跨插件 contract artifact到外部 Maven。
- 重开设计：需要公开内部阶段或跨 invocation raw session、需要可取消异步 API、需要 Host decision lane、需要 Shizuku/root domain、需要 payload preparation/Attack/W-stage、现有 package不能消费 AGP native output、或资源无法在 candidate context/wake/join边界内终结。

## Verification and authorization

### 作者自检判例

判例：Attack root 在同一 RunHost 内先同步调用 `probeMmStructSlabSize` 请求 `768,832,896,960`；probe 返回每个 candidate 的 match/miss 证据，但不从 native-only match 推导确定 stride。调用者只有从 sysfs 或其职责内的额外 preparation 判据取得确定值后，才同步调用 `findMmStruct(mmStructSlabSize=S)`。

- 768/832/896 的 waiter/scan thread、context 与 mapping 均已终结，960 不继承任何 native state；
- probe 返回全部 candidate match、validation address 与证据，不调用或报告 payload preparation/W1/Attack supported，也不把 match 写成确定 slab size；
- 后续 find 新建自己的 context，显式使用调用者另行确定的 size，不读取 probe 的隐藏状态；即使不先 probe，find 的行为也相同；
- 两份 report 的 owner PID/start-time 与 caller 当前进程相同，因此该 root run 内可使用；若不同则只能作证据；
- contribution 和 C ABI 都没有 raw handle，因此 find 不能误用 probe 的旧指针或 candidate cursor；
- Kotlin 方法在所有 thread 已 join、context 已释放且 result 已完整复制后才同步返回。

若实现无法满足上述调用链，局部 native 成功也不能算本 change 成功。

### 验证矩阵

| 合同/风险 | 方法 | PASS 判据 | 成功层级 |
|---|---|---|---|
| OpenSpec/链接/格式 | `openspec validate --strict`、指定 Markdown lint、Git diff | 工件完整、无重复 authority、链接有效 | 设计 |
| 单一 project 结构 | `gradle projects`/task graph + 定点 `rg` + archive producer inspection | settings/project graph 只有 `:bundled-plugins:kernel-snitch`；除沿革归档外无独立 native project 名、project dependency/configuration或现行命令/path；CODE、NATIVE、KSP metadata、host/device tests与最终 archive均由该 project产出 | build structure |
| generated Operation 与 DTO | `testReleaseUnitTest` + KSP output/package metadata test | 恰有两个非 suspend 方法 `findMmStruct`/`probeMmStructSlabSize`；类型、domain、dispatch一致；无 handle/stage selector | host contract |
| 候选政策 | Kotlin/native host unit tests | sysfs/explicit/BTF顺序、去重、ceil、溢出/非法拒绝 | host logic |
| 历史 hash/scan/state 修复 | native host CTest | possible CPU vectors、2048/4096区分、bounds、sentinel/state全绿 | host native |
| 资源终结顺序 | fake syscall/thread tests + fault injection | success/not-found/fail/deadline各 context 终结一次；wake→join→unmap→return | host native contract |
| native export surface | host/Android ELF dynamic-symbol inspection | 只有 `glks_find_mm_struct_exact` 属于本插件公共 symbol；无 session/stage entry | native contract |
| Android native build | plugin native Gradle task | NDK ARM64 build零 warning；ELF class/machine正确 | build |
| package | `verifyAndroidArm64GlPluginPackage` | code/native/operation entries及archive自验通过 | package |
| generic Host regression | 当前两个 Diagnose package门 + KernelSnitch archive index/unit tests | Host无plugin-name branch；现有插件不回归 | integration |
| 全量适用 host/Kotlin | `./gradlew nativeTestHost :androidApp:testDebugUnitTest`及结果统计 | exit 0且结构化结果0 failure/error | regression |
| 真实 native 查找 | ARM64真机，显式 config | 返回当前 RunHost 的有效地址或可判读失败；无残留thread/mapping、无panic | device behavior |
| Mondrian stride重放 | 设备/kernel与附件一致时显式 `768,832,896,960` | 按序尝试全部允许 candidate并记录每个match/miss；返回`matchingCandidates`且`mmStructSlabSize=null`；附件历史的前三miss/960 match只作该次observation，sysfs/preparation只作独立authority；不进入payload/route/W阶段 | device experiment |
| deadline真机 | 在collision与bruteforce各触发一次 | waiter/scan thread被wake/join，阻塞调用有界返回；不伪报成功 | device lifecycle |

NDK/package/host PASS 不证明 native device behavior。没有匹配设备时，最后三项必须记 `NOT_RUN`，不得把插件标成 device-supported 或宣称 stride 功能真机完成。

### 审查与批准

正式实施前依次满足：

1. 作者按 `lsprivilege-author-self-check` 修正本 design/specs；
2. 非作者按 `lsprivilege-design-critic` 只读审查此新 L 设计，阻断按原条件关闭；
3. 用户明确批准本 design，并知情确认“独立 tool owner 取代现行 backend-only owner 在本范围内的约束”以及“公共合同是两个相互独立、无状态、同步、阻塞的 exact find / stepped probe，不公开内部阶段或 payload preparation”；本次用户已按 AGENTS §1 唯一例外明确强制越过此批准门，并接受列明的返工与技术债；
4. 设计与批准记录进入 Beads，设计单独 commit；之后才使用 `openspec-apply-change` 实施。

实现完成后作者自检、非作者 code review、适用 host/NDK/package/真机门及本地实现 commit照常；push/PR不在本请求授权内。
