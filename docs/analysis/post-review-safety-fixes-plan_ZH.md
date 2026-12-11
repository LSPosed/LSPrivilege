[English](post-review-safety-fixes-plan.md) | 简体中文

# 审查后安全与会话等待修复计划（2026-12-11）

状态：经用户 2026-12-11“先写计划，然后执行”的指示批准。
级别：L（攻击相邻的 race 入口、handoff 等待控制流、app 后处理决策、native↔app 日志契约）。

## 当前状态与基线

- 分支 `feat/oneplus-414-43499`，基线提交 `5bb0a5d8`
  （`chore: drop the stale PR note and codegraph index`）。
- 4.14 `sigreturn_stack` route 自带一套 PI race 入口
  （`sigreturn_attack_write`），重新实现了 `PiRace::reset/start/stop/join`，
  只保留触发逻辑。与通用 `run_main_route_threads` 不同，它在
  `ROUTE_DIRTY_FAILURE`（超时）时从不调用 `fail_stop_dirty_race`，join 也没有上限。
  结果是：丢掉的 race 会在可能已损坏的 PI 链上重试，卡住的 waiter 会让进程永久挂起。
- `root_child_frontend.cpp` 的 Magisk handoff 等待是硬编码的 250 × 100 ms。
  该窗口存在的原因是：提前 Done（B 方案）3/3 panic；C 方案等满 post-dispatch 预算，3/3 通过。
- app 用字面量 `KernelSU already has root` 判断“程序被跳过”，而 native 现在打印真实管理器名
  （`Magisk`/`APatch`）。Magisk/APatch 的跳过被当成真实运行，可能启动后处理。
- 失败的 post-process 可能被 detect-only 阶段留下的 `session.status` 掩盖，
  因为 UI 只看状态文件是否可读。
- 审查报告（未跟踪）：`build/review/maintainability-review-2026-12-11.md`。

依据用户 2026-12-11 的回答，已确定：

- 被跳过的运行在任何管理器下都不应弹出后处理提示。
- 应用失败时必须保留提示卡片并显示失败。
- Magisk 等待不应继续硬编码，应从 profile 的 handoff 预算推导（即 A 方案使用的同一预算）。
- 超时必须安全处理，并增加保守的 10 分钟上限。
- `minSdk` 保持 30；上游 PR 可能单独降到 27。
- GKI 内置 provider 掉 recovery 的疑虑已关闭：根因是 SukiSU Nova 随机化的
  `libksud.so` 名称识别错误，现有的 `ManagerScanner.findDaemonBinary` APK 扫描已修复管理器解析。
  本次不为它改脚本行为。

## 目标

1. 在 sigreturn 入口恢复通用 race 入口的安全契约：reset 守卫、dirty 即停、join 有上限。
2. 用 profile 推导的预算替代硬编码 Magisk 等待；在出厂调参下仍是逐字节相同的 25 s，
   且不新增 wire 字段。
3. 让 app 的“跳过”与“失败”判断在所有管理器下都符合各自文档意图，不新增 native↔app 协议。
4. 关闭审查发现的机械缺陷：过期 compat offset 夹具、未定义脚本变量、过期注释、
   缺失的 README/schema 行、不完整的门禁记录头。
5. 保持可交付：双语文档、host 测试、零告警构建、clang-tidy、`cmp_disasm`，
   以及供维护者执行的真机门禁条目。

## 非目标

- 不新增 route、backend、middleware、组件 id、wire 字段或 PRIV1 版本。
- 不改 `kernelsnitch/`、`LegacyProfileConverter.kt`、v1 转换、4.14 profile 取值、既有 route 日志。
- 不重构 `image_text_base` 的地址权威（保持 native/sigreturn 局部；文档写明作用域）。
- 不拆 ViewModel、不改 `RootLauncher`、不重做 shell 引号、不做 profile `0 → null`、
  不改写门禁结论。
- 不改 `minSdk`。

## 改动清单

### 批次 S1 — native race 安全

| 文件 | 改动 | 原因 |
|---|---|---|
| `src/core/route/sigreturn_stack_route.cpp` | 保留 route 本地启动器：调用 `PiRace::reset/start_threads/join` 会增加 LTO 调用点、把这些函数体外置，导致形状门禁失败（`run_main_route_threads` 413→214）。在 reset 前加同样的“有活线程即拒绝”，启动/route/join 为脏时调用 `fail_stop_dirty_race`，并为单次 `sigreturn_attack_write` 加 600 s 看门狗。保留本地触发（不能套用 `outcome_with_counters`，因为 W2/W3 复用通道时 consumer 调用数为 0）。删除 `store_runtime_state` 的不可达分支与过期 `[[maybe_unused]]`。 | P1：在不移动六个受比较函数的前提下恢复 dirty 即停，并给 join 加安全上限。 |

### 批次 S2 — profile 推导等待

| 文件 | 改动 | 原因 |
|---|---|---|
| `src/core/profile/model.h` | 新增 `TargetProfile::session_settle_ms()` = `pre_dispatch_settle_ms + module_attempts*module_interval_ms + enforce_attempts*enforce_interval_ms`。 | 唯一预算来源，去掉硬编码窗口。 |
| `src/core/session/root_child_frontend.cpp` | 用上述预算与 profile 的 `handoff.module_poll_interval_ms` 作为轮询步长替换 250 × 100 ms；仍等满预算；预算或步长为 0 时跳过等待，走原 probe 路径。 | 出厂调参下仍是 25 000 ms；设备可调，无需改代码。 |
| `src/core/tests/sigreturn_stack_route_test.cpp` | 断言出厂 handoff 调参下预算为 25 000 ms。 | 锁定推导。 |

### 批次 S3 — app 决策

| 文件 | 改动 | 原因 |
|---|---|---|
| `app/.../data/NativeLogMarks.kt`（新增） | 纯函数 `exploitSkipped(line)`，匹配 `already has root` + `skipping exploit`。 | native 日志文本只放一处并有测试。 |
| `app/.../ui/LSPrivilegeViewModel.kt` | 使用上述判定；倒计时放到主线程，使“最后一拍取消”与状态转换串行；删除未使用的 `pendingPostProcessForce`；转换前 `ensureActive()`。 | 跳过不再弹卡片；取消不会与重启竞态。 |
| `app/.../data/AndroidLSPrivilegeRepository.kt` | 直接路径启动 post-process 前删除 `session.status`。 | 旧 detect-only 状态不能掩盖失败。 |
| `app/.../shizuku/LSPrivilegeUserService.kt` | Shizuku 路径同样失效化。 | 同上。 |
| `app/src/test/.../NativeLogMarksTest.kt` | 覆盖 KernelSU、Magisk、APatch 与不匹配。 | 回归覆盖。 |

### 批次 S4 — 机械修复

| 文件 | 改动 | 原因 |
|---|---|---|
| `src/core/tests/profile_binary_test.cpp` | `ashmem_compat_ioctl_off` 夹具 `0xd8a370 → 0xd8a380`。 | 夹具编码了 review-fixes 已纠正的旧值；错误 offset 不应看起来是绿的。 |
| `app/src/main/assets/session/magisk-zygisk.sh` | 超时行改为输出到继承的 stdout，不再写未定义的 `$LOG`。 | 未定义变量重定向。 |
| `src/core/tests/component_catalog_test.cpp` | 注释列出五个已登记组合。 | 过期注释。 |
| `app/.../data/ManagerScanner.kt` | picker 文档改为实际规则（GKI 的 show-all 下 Magisk 可见但不可选）。 | 注释与代码相反。 |
| `app/.../data/SessionPayloads.kt` | 每个声明一份 KDoc。 | 孤立 KDoc。 |
| `src/core/session/victim_process.hpp` | 注明 `W2Probe.reserved` 为对齐填充。 | 隐式布局字段。 |

### 批次 S5 — 文档

| 文件 | 改动 |
|---|---|
| 本计划（+`_ZH`） | 设计记录 |
| `src/core/README.md` | 列出 `sigreturn_stack`、`posix_timer_uaf` 与新 backend |
| `docs/kernel_profiles/PROFILE_SCHEMA.md`（+`_ZH`） | handoff 等待的推导；`image_text_base` 的 route 作用域 |
| `docs/analysis/oneplus-414-followup-plan.md`（+`_ZH`） | current-state 说明：Nova 根因关闭内置 provider 疑虑；F4 的共享 helper 一行未实现 |
| `docs/analysis/device-gates/*` | 补双语切换行；记录缺失的 commit 出处，不虚构被测哈希 |

### 批次 S6 — 形状门禁覆盖

| 文件 | 改动 | 原因 |
|---|---|---|
| `tools/cmp_disasm.py` | 新增 `sigreturn_waiter_thread` 目标（匿名命名空间写法及回退）。`sigreturn_attack_write` 被 S1 有意修改（286 → 375 条指令：守卫 + 看门狗）；它随下一个基线加入 `TARGETS`，此后由门禁锁定。 | `adding-a-component.md` 要求新攻击路径函数进入 `TARGETS`；被有意修改的函数无法与自身比较。 |

## 数据流/控制流差异

S1 之后的 native race 入口：

```mermaid
flowchart LR
  A[sigreturn_attack_write] --> B{route 本地 reset<br/>有活线程？}
  B -- 是 --> Z[fail_stop_dirty_race]
  B -- ok --> C[本地启动<br/>consumer -> owner -> waiter]
  C -- 失败 --> Z
  C --> D[本地触发<br/>有界 route_done]
  D -- 脏/超时 --> Z
  D -- status --> E[停止 + join]
  E -- join 失败 --> Z
  E --> F[返回 status == OK]
```

不变量：reset/启动/route/join 任一为脏时，终止方式与
`run_main_route_threads` 相同；看门狗只在整次调用超过 600 s 时触发；
保留本地触发，因为 `PiRace::run` 会把“复用通道、consumer 调用数为 0”的写入降级为可重试。

S2 之后的等待：

```
budget_ms = handoff.pre_dispatch_settle_ms
          + handoff.module_poll_attempts  * handoff.module_poll_interval_ms
          + handoff.enforce_poll_attempts * handoff.enforce_poll_interval_ms   // 出厂调参下 25 000
poll_ms   = handoff.module_poll_interval_ms                                   // 100
```

marker 扫描与“等满预算”的规则不变。没有 handoff 调参的 profile 预算为 0，走原 probe 路径。

S3 之后：

```
运行退出 0 → session.status → 已跳过？不弹 : 按策略提示/倒计时
post-process 开始 → 删除 session.status → 脚本写入新状态
脚本失败且未写入 → 状态缺失 → 卡片保留并记录失败
```

## 兼容性与回滚

- 无 wire 变更：`session_settle_ms` 由既有 execution 键推导；缺省调参时调用点
  使用编译默认（probe 路径）。
- 出厂调参下默认等待仍是 25 000 ms、轮询 100 ms，设备时序不变。
- 跳过判定只是把 KernelSU 已存在的匹配放宽到全部管理器。
- 状态失效化只影响失败路径；成功的脚本仍会写文件。
- 回滚为按批次 revert。无持久设备状态。

## 说明与风险

- 等待预算按构造复用 handoff 调参：
  `pre-dispatch + module 窗口 + enforce 窗口`，出厂取值下为 25 000 ms。
  调整任一手 handoff 轮询参数都会同时改变该等待；这一耦合已写入
  `PROFILE_SCHEMA`。本批次不新增专用 wire 键，以保持 wire 契约不变。
- 在 sigreturn 单元里复用 `PiRace::reset/start_threads/join` 并非零成本：
  会增加 LTO 调用点、把函数体外置，并导致形状门禁失败
  （`run_main_route_threads` 413 → 214）。带同等守卫的 route 本地启动器才是
  合规变体；记录在此，避免后续在无新基线时再次“清理”这段重复。
- `StageWatchdog` 每次写入增加一个短生命周期线程（100 ms 轮询，600 s 上限）。
  真机门禁需确认固定 4/5 核心上没有时序或调度变化。
- `build/kernel-profiles/*.bin` 是构建产物，可能落后于 HOCON 源：导出的
  4.14 bin 带的是 `recommended_cpus 0/1`，而 app 导出的是 4/5。CLI 门禁必须
  重新执行 `exportKernelProfiles` 或使用 app 导出的 profile，并在运行日志里
  核对 CPU 对（`main thread running on cpu=4`）。
- `sigreturn_attack_write` 从 286 条增至 375 条指令（守卫、即停调用、看门狗）。
  该变化在本文复核，不与自身改动前的形状比较；它随下一个基线加入 `TARGETS`。

## 验证矩阵

| 批次 | 命令 | 期望 |
|---|---|---|
| S0 | 构建当前 HEAD 二进制并复制到 `build/review/baseline-lsprivilege` | 改动前拿到基线 |
| S1 | NDK 28.2 aarch64 构建；对改动单元跑 `clang-tidy`；`cmp_disasm.py baseline candidate`；host `make -C src native-host-tests` | 零告警；七个目标一致或仅有注解布局偏移；host 测试绿 |
| S2 | NDK 构建；`sigreturn_stack_route_test`；真机门禁 | host 测试断言 25 000 ms；设备日志显示窗口并通过 |
| S3 | `./gradlew :app:testDebugUnitTest :profile-core:test`；真机 | 测试绿；跳过的 Magisk/APatch 运行不弹卡片；失败仍保留卡片 |
| S4 | host `profile_binary_test`；脚本 `sh -n` | 绿；语法干净 |
| S5 | `git diff --check`；链接/翻译复核 | 干净；双语一致 |

真机门禁（维护者执行，冷机、CPU 4/5、未加载 KernelSU）：一次完整 4.14 运行、
一次跳过运行、一次后处理应用。合并前归档到 `docs/analysis/device-gates/`。
本机无法执行真机门禁，`cmp_disasm` 也不能替代它。

## 明确保留

- `kernelsnitch/`、`LegacyProfileConverter.kt`、PRIV1 v2 格式与所有既有字段表、
  4.14 profile 取值、历史门禁结论。
- 三条原有 middleware route、43499/98260 backend 及其日志。
- `minSdk` 30、ViewModel 结构、`RootLauncher`、shell 引号、
  route 局部的 `image_text_base` 权威、4.14 profile 的 `0` 占位。

## 进度

- [x] S0 基线二进制
- [x] S1 native race 安全
- [x] S2 profile 推导等待
- [x] S3 app 决策
- [x] S4 机械修复
- [x] S5 文档
- [x] S6 形状门禁覆盖
- [x] 记录验证证据（构建、测试、cmp_disasm）
- [x] 真机门禁已记录
  （`docs/analysis/device-gates/oneplus-7-pro-4.14-reviewfix-PASS.md`、
  `nothing-phone3-6.6.127-reviewfix-SKIP-PASS.md`）；由提交
  `2991dec75d`..`a3790b89b5` 测试

### 验证证据（2026-12-11）

- 基线二进制：`build/review/baseline-lsprivilege`，由 `5bb0a5d8` 在 NDK 28.2 下按
  Makefile 参数构建；与维护者的 `build/native/lsprivilege` 形状一致（6 个目标，
  仅注解偏移）。
- 候选：`build/scripts/build-native.sh build/native-candidate` — 构建成功，零编译告警。
- `python tools/cmp_disasm.py build/review/baseline-lsprivilege
  build/native-candidate/lsprivilege` — PASS；七个目标均为 LAYOUT-SHIFT，仅地址操作数
  注解不同；`run_main_route_threads` 为 413 条指令，新增的
  `sigreturn_waiter_thread` 为 1504 条。`sigreturn_attack_write` 本批次不作目标
  （有意从 286 增至 375，随下一个基线加入）。
- host 测试（因既有 x86 `tcp_zerocopy_route_test` 的 `yield` 失败会中断聚合目标，
  改为逐个构建运行）：`sigreturn_stack_route_test`、`profile_binary_test`、
  `route_policy_test`、`component_catalog_test`、`backend_contract_test`、
  `route_catalog_test`、`profile_test`、`route_lifecycle_test` — 全部通过。
- `make -C src host-attack-dataflow-test` — 通过。
- `clang-tidy --warnings-as-errors='*'` 检查 `sigreturn_stack_route.cpp`、
  `root_child_frontend.cpp`、`victim_process.cpp` — 用户代码零发现。
- `gradlew.bat :profile-core:test :app:testDebugUnitTest --offline` — BUILD SUCCESSFUL。
- 全部 session 脚本 `sh -n`、`git diff --check` — 干净。
- OnePlus 冷机 4/5 CLI 门禁：PASS（`cpu=4/5`、完整凭据 root、settle 25 000 ms、
  `session: done enforce=Enforcing`、无 panic）。App 门禁：Shizuku 完整运行 +
  Magisk 引导 + 后处理应用（`lspd` 18019、`lsp_running=1`），随后一次跳过运行
  无后处理卡片。记录：
  `docs/analysis/device-gates/oneplus-7-pro-4.14-reviewfix-PASS.md`。
- Nothing GKI 跳过冒烟：app 671 安装/启动，管理器与 profile 解析正常，运行在
  “已有 root”守卫处停止，无后处理，`Enforcing`。记录：
  `docs/analysis/device-gates/nothing-phone3-6.6.127-reviewfix-SKIP-PASS.md`。
- 观察：OnePlus 第一次 app 尝试以
  `profile cores 4/5 not in allowed cpuset` 退出 1；待核心稳定后重试通过。
  这是已知的瞬时热插拔/亲和性条件，不是代码回归；硬失败阻止了旧的 0/1 回退。