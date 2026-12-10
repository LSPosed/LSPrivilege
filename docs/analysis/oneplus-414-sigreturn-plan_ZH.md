[English](oneplus-414-sigreturn-plan.md) | [简体中文](oneplus-414-sigreturn-plan_ZH.md)

# OnePlus 7 Pro 4.14.190 `sigreturn_stack` 接入计划（2026-12-06）

> 后续（2026-12-09）：follow-up 计划删除了四个无消费者的 sigreturn 字段；
> `route.sigreturn_stack` 现为 23 个字段，且路由按这 23 个字段做完整性拒绝。
>
> 当前状态注记（2026-12-07）：已发布 tuple 为 frontend 1 / backend 4 /
> middleware 5。本历史计划中的 `session_root`（wire 3）已被 C 的
> `root_child` settle 取代。`acquire_channel` 恢复并校验
> `ashmem_misc.fops`；`sigreturn_finalize` 只关闭 channel，holder/栈表/候选
> 保留到进程退出。当前修复见 `oneplus-414-review-fixes-plan_ZH.md`。

## 当前状态与基线

- 基线：`bb1a5bab`（"Merge fork PR #1: cve_2026_98260 route"），工作分支 `feat/oneplus-414-43499`。
- 原生执行链为 `Pipeline<root_child, {cve_2026_43499 | cve_2026_98260}, {tcp_zerocopy | select_stack | multicast_waiter | posix_timer_uaf}>`。`cve_2026_64560` 仍是不可用占位。catalog 与 dispatch 由 `src/core/route/component_catalog.hpp` 统一。
- profile 显式携带 `route` 与 `backend` token。Kotlin 接受 `kernel_major` 4、5、6；存在 `image_text_base` 时覆盖编译期基址。
- 已验证的参考链路在仓库外 `other/OnePlus7P_4.14_Jailbreak/`：CVE-2026-43499 + `sys_rt_sigreturn` fpsimd vregs 覆盖；holder 线程把 fake `file_operations` 表停在 `select(2)` 栈上；通过被劫持的 `ashmem` fops 走 `configfs` 读写；直接改写凭据。链路取得会话级 root，激活 Magisk、Zygisk、LSPosed，最后恢复 `Enforcing`。
- 目标设备：OnePlus 7 Pro `GM1910`，Android 11，`4.14.190-perf+`，bootloader 锁定，SELinux enforcing。adb serial `82c9e320`；锁屏密码已取消，zygote 重启不影响 UI 检查。
- App 已有 direct（app uid）与 Shizuku（shell uid）两条执行路径；这是二选一分支，不是自动回退。Shizuku `UserService` 要求 `uid=2000` 且 `Seccomp: 0`。

## 目标与约束

目标：

- 新增 middleware `sigreturn_stack`（wire route id 5）作为 4.14 写原语，并新增一个精确 release profile `4.14.190-perf+` 显式选择它。
- 新增 backend `cve_2026_43499_sigreturn`（wire 4）承载 4.14 原语；现有 `cve_2026_43499` backend 与其 race 函数保持字节不变。backend 自己持有 race 入口，避免改变通用 `run_main_route_threads` 的调用点。
- 产出能跨 zygote 重启的会话 root child，运行脱离的 session 脚本，写状态文件，结束时 SELinux 保持 `Enforcing`。
- 保留两条启动路径。`recommend_shizuku` 只依据真机证据设置；如果 direct app-uid 路径因 seccomp/SELinux 无法运行该 route，则通过 adb 激活 Shizuku 并标为推荐。
- 把 Magisk/Zygisk/LSPosed 会话引导做成 app 驱动的流程，而不是仅限主机的脚本。
- 保持 PR 质量：双语文档、原子提交、host 测试、零告警构建、clang-tidy、`cmp_disasm`、归档真机门禁。

非目标：

- KernelSU LKM 研究、内核 patch、解锁 bootloader、刷写分区、跨重启持久化。
- 修改现有三条 middleware route、43499 的 W1-W3 语句与日志文本、98260 backend、`kernelsnitch/`。
- 替换既有设备的 `root_child` KernelSU handoff。新的 session handoff 是增量能力，由 profile 选择。
- UI 重做；只做该流程需要的模式、进度与状态界面。

## 设计概览

复用现有 backend，把 4.14 的所有机制放进 middleware policy：

```mermaid
flowchart LR
    P[HOCON profile<br/>backend=cve_2026_43499_sigreturn<br/>route=sigreturn_stack] --> W[PRIV1 v2<br/>frontend=1 backend=4 middleware=5]
    W --> B[cve_2026_43499_sigreturn backend<br/>W1/W2/W3]
    B -->|自有 race + hooks| M[sigreturn_stack middleware]
    M --> S[session 脚本<br/>setsid worker，状态文件]
    B -->|VictimChain| F[root_child frontend<br/>cmd G，handoff probe]
```

新增 middleware hook（直接静态调用；默认实现保持现有 route 字节不变）：

| Hook | 默认 | `sigreturn_stack` |
|---|---|---|
| `prepare(session)` | `true` | 泄漏 KASLR slide，写入 session，失败返回 false |
| `write_handoff_script(session)` | `attack::write_root_script()` | 写入脱离的 session 引导脚本 |
| `finalize(session)` | 空操作 | 关闭 channel；holder、栈表与候选保留到进程退出 |
| `run(request)` | 现有 route | 首次使用时安装 fops 表，然后通过 channel 执行请求的写 |

slide 是新的只读 session 状态：`ResolvedAddresses::slide`，默认 0，由 image/alias 访问器叠加。profile 新增 `kernel.image_text_base`（可选，默认编译期 `0xffffffc080000000`），使 4.14 的 `_text` 基址与所有 image-relative offset 只有一个权威来源。

新 middleware 的原语映射：

| 阶段 | 请求 | 操作 | 验证 |
|---|---|---|---|
| 安装 | `Zero`，target `ashmem_misc.fops`，value = holder 表 | PI race；`rb_erase` 把 holder 栈表地址写入 `ashmem_misc.fops` | 通过 fake `configfs` 读路径读回 `ashmem_misc.fops` |
| W1 | `Zero`，leaf=0，target `data_alias(selinux_enforcing)` | channel 在 enforcing 字节写一个 0；session 脚本在临时 permissive 窗口内运行 | `verify_selinux_stage` |
| W2 | `Credential`，target `child_task + task_cred` | channel 读 `task->cred`，写 uid/gid 0、securebits 0、permitted/effective/bset 满 caps | `verify_w2_stage`（child uid 0）与 channel 读回 |
| W3 | `Zero`，leaf=1，target flags/mode | channel 写八个 0 | `verify_seccomp_probe_stage` |
| 恢复 | `acquire_channel` | channel 写回 `ashmem_fops` 并校验；holder 保留 | 日志 + 读回；恢复失败是 dirty 终态 |

slide 泄漏使用参考链路已验证的 `pselect` oracle，作为独立原语模块移植，由 `prepare` 在任何 stage 地址计算前运行。它是时序敏感的 C 代码，按 98260 的做法登记为 exception；所有状态通过一个 state accessor 访问，不使用文件级可变全局。

Route 生命周期是 `prepare -> execute -> disarm -> destroy`。holder 线程、fops 表栈和 channel fd 的生命周期长于一次 `run()`；所有权由 route 级 singleton 持有。`acquire_channel` 恢复 fops 表；`sigreturn_finalize` 关闭 channel，但保留 holder/栈表/候选。consumer 无法排空或恢复失败时，route 进入 dirty。

会话 handoff：

- Batch 1 复用 `root_child` frontend 与一个 session 脚本：校验 root、恢复 `Enforcing`、写状态文件。该 profile 的 KernelSU probe 预期为 not-applicable，并在门禁中记录。
- Batch 2 原计划增加 `session_root` frontend（wire 3）；已发布的 C 用 `root_child` settle 取代。
- 脚本由 victim child 既有的 `setsid` worker 执行，因此能跨过 Zygisk 阶段触发的 zygote 重启。

## 改动清单

Native（`src/core/`）：

| 文件 | 改动 | 原因 |
|---|---|---|
| `profile/model.h` | `RouteKind::SigreturnStack = 5` 与 catalog `sigreturn_stack`；`RouteGeometry` sigreturn 字段；`KernelMisc::image_text_base` | 显式 route 身份与设备几何 |
| `profile/binary.cpp` | `route.sigreturn_stack` 字段表、section 映射、decoder allowlist；`image_text_base` key | wire v2 增量契约 |
| `kernel/target_constants.hpp`、`kernel/runtime_struct_offsets.h` | image base 来自 profile（默认编译期），访问器叠加 slide | 4.14 `_text` 基址与 KASLR |
| `memory/address_space.{h,cpp}` | `ResolvedAddresses::slide`（默认 0）与 profile image base | 唯一地址权威 |
| `route/component_catalog.hpp` | `middleware_available`、`combination_supported`、`DispatchTarget::RootChild_Cve43499_Sigreturn`、mapping、name | catalog |
| `route/route_policy.hpp` | 带上述 hook 的 `SigreturnPolicy`；加入 `PiRoutePolicyList` | middleware 注册 |
| `route/sigreturn_stack_route.{h,cpp}` | route 类、holder 线程、perf 栈泄漏、sigreturn 覆盖、channel 读写、恢复 | 4.14 原语 |
| `route/slide/*.{c,h}` | 移植的 slide oracle，经单一 state accessor | root 前 KASLR |
| `session/backend/cve_2026_43499_sigreturn_backend.{hpp,cpp}` | 新 backend：setup、W1/W2/W3、`M::prepare`/脚本/finalize、自有 race 入口 | 4.14 阶段语义；43499 backend 不变 |
| `session/backend/cve_2026_43499_backend.cpp` | 不修改 | race 函数字节不变 |
| `session/exploit_session.hpp` | slide/session 状态字段 | 只读 session 状态 |
| `session/victim_process.cpp` | session 状态路径与脚本选择（batch 2） | 脱离 handoff |
| `session/backend/session_frontend*`（已取代） | `session_root` 提案；C 使用 `root_child` | 非 KernelSU handoff |
| `route/backend_policy.hpp`、`frontend_contract.hpp`（已取代） | 未发布新 frontend identity | registry |
| `route/orchestrator.hpp` | 带 target `static_assert` 的 dispatch case | dispatch |
| `src/Makefile`、`src/CMakeLists.txt` | 新 TU 与 host 测试 | 构建 |

Kotlin（`profile-core`、`app`）：

| 文件 | 改动 | 原因 |
|---|---|---|
| `profile-core/.../route/RouteKind.kt`、新增 `SigreturnConfig.kt` | `SIGRETURN_STACK(5u, "sigreturn_stack")` 与私有字段 | 镜像 native |
| `profile-core/.../data/NativeProfile.kt` | route section 名、kernel section 的 `image_text_base` | wire |
| `profile-core/.../profile/ProfileResolver.kt`、`ProfileMerger.kt` | 已知 key `image_text_base`；接受 `kernel_major = 4` | profile 权威 |
| `app/.../data/AndroidProfileConfigController.kt` | major-4 接受、sigreturn 几何校验、可编辑分支字段 | 校验 |
| `app/.../domain/model/LSPrivilegeModels.kt` | route token 白名单 | app |
| `app/src/main/assets/kernel_profiles/4.14.190-perf+.conf`、`index.conf` | 带实测 offset 的精确 release profile | 设备数据 |
| `app/.../data/RunArtifacts.kt`、`AndroidLSPrivilegeRepository.kt`、`LSPrivilegeViewModel.kt`（batch 2） | 脱离状态文件、下次启动恢复、模式/状态 | session UX |
| `app/src/main/assets/session/*`（batch 3） | Magisk/Zygisk/LSPosed 引导资产 | post-root 流程 |
| 测试 `RouteCatalogAgreementTest`、`NativeProfileDocumentTest`、`ProfileRoundTripTest`、`ProfileExporterTest`、`BuiltinProfilesTest` | 新 route、image base、major 4 | 一致性 |

资产与文档：

| 文件 | 改动 |
|---|---|
| `docs/kernel_profiles/PROFILE_SCHEMA.md`（+`_ZH`） | `image_text_base`、`route.sigreturn_stack` 字段 |
| `docs/kernel_profiles/SUPPORTED_DEVICES.md`（+`_ZH`） | 门禁通过后才加入 OnePlus 7 Pro |
| `README.md`（+`_ZH`）、`src/core/README.md` | 新 route/session 流程 |
| `docs/analysis/device-gates/oneplus-7pro-4.14-{PASS,FAIL}.md` | 归档门禁 |
| 本计划（+`_ZH`） | 设计记录 |

profile 字段（除注明外均为 route-private）：

| 字段 | 含义 |
|---|---|
| `waiter_shift` | slide oracle 的 fd_set word shift（本构建为 16） |
| `sigreturn_waiter_off` | vregs 拷贝内 blocked waiter 偏移（0x100） |
| `sigprobe_rt_sigreturn_off` / `sigprobe_low` / `sigprobe_high` | vregs base 的 perf IP 匹配 |
| `holder_get_fd_set_off` / `holder_core_select_off` / `holder_do_select_off` | holder `stack_fds` 的 perf IP 匹配 |
| `ashmem_misc_fops` | image-relative fops 指针槽 |
| `ashmem_fops` | image-relative 真实 fops 表 |
| `cred_uid_off`、`cred_securebits_off`、`cred_caps_off`、`cred_security_off` | 凭据字段偏移 |
| `caps_slots` | 需要填满的 8 字节 capability word 数（3） |
| `slide_*` | 既有 `offset` key；本 profile 提供 4.14 符号 |
| `image_text_base` | 共享 `kernel` key（`0xffffff8008080000`） |

## 数据流/控制流差异

- Profile → wire：`backend` 为 `cve_2026_43499_sigreturn`（wire 4）；`route` 为 `5`；`frontend` 保持 `1`。缺少 `image_text_base` 时保持编译期基址，现有 profile 生成的文档字节不变。
- Native setup：`run_setup` 在 profile 安装后调用 `M::prepare(session)`。slide 模块一次性发布 `session.addresses.slide`；访问器在 image 与 alias 地址上叠加。既有 route 的 slide 为 0，行为不变。
- 写流程：首次 `attack_write<M>` 可能安装 channel。`run()` 只在请求的写验证通过后返回；`finalize` 在 frontend handoff 前恢复 fops 表。
- Handoff：已取得 root 的 child 由既有 `setsid` worker 执行 session 脚本。C 轮询本次 session 日志的 `session: done` 与 `enforce=Enforcing` 后 Done；`root_child` 的 KSU probe 仅作超时回退。
- 所有权：middleware 在本次 run 内持有 holder 线程、栈表与 channel；`finalize` 是明确终点。victim child 与其管道仍归 `VictimContext`。恢复失败时资源保留到进程退出并报告 `dirty`。
- 清理：handoff 前必须恢复 `ashmem_misc.fops`；恢复失败不得静默忽略。dirty 内核状态的恢复手段是重启。

## 兼容性与回滚

- wire v2 为增量：route id `5` 与 `image_text_base` key 不会出现在旧文档中；旧二进制照常解码。
- 现有 profile 生成相同 id 与字段；编译期 image base 与 slide 0 保持当前行为。
- backend 的 W1-W3 语句、日志文本和重试 helper 不变；只在定义点增加 hook 调用，由 `cmp_disasm` 覆盖。
- 回滚即 revert 批次提交。无持久设备状态；重启清除会话。
- 门禁通过前不把该设备列为 supported。

## 验证矩阵

| 批次 | 改动 | 命令 | 预期 |
|---|---|---|---|
| B0 | ids、wire、`image_text_base`、slide 字段、Kotlin 镜像、profile schema、测试 | `make -C src native-host-tests`；`make -C src lint-tidy`；`./gradlew :app:testDebugUnitTest --offline` | 全部通过；现有 round-trip 字节不变 |
| B1 | slide 模块、middleware、hooks、profile 资产、host 测试 | `make -C src lsprivilege`；`make -C src native-host-tests`；`make -C src lint-tidy`；`python3 tools/cmp_disasm.py <baseline> build/native/lsprivilege` | 零告警；六个既有函数 IDENTICAL 或已复核 LAYOUT-SHIFT；新函数登记进 `TARGETS` |
| B1 真机 | 冷机、KernelSU 未加载、route `sigreturn_stack`，优先 Shizuku shell 入口 | app/Shizuku 运行，`Download/lsprivilege-debug-log/<time>/` | `child is root!`、session 脚本状态 `ok`、`Enforcing`、无 panic；两次运行 |
| B2 | root_child handoff + 分离 session 脚本、`session.status`、app 重启 | host + Kotlin 测试；真机门禁 | 状态反映脚本结果；app 重启正常；日志/状态保留 |
| B3 | Magisk/Zygisk/LSPosed 资产与脚本 | 真机门禁 | `magisk -v`、`magiskd`、`zn-daemon`、`lspd`、LSPosed "已激活"；`Enforcing` |

真机门禁条件：冷机、profile 固定 CPU 对、单 route、KernelSU 未加载、`sys.boot_completed=1`、记录运行次数。Batch 1 的就绪判据定义为：root child、session 状态 `ok`、精确 `Enforcing`、无内核 panic；把 `root_child` 的 KernelSU probe 记录为 not-applicable，而不是声称 KernelSU 就绪。失败按同样格式归档。

## 明确保留（范围外）

- `kernelsnitch/`、`futex_hash.h`、`put32/put64`、`FIELD` 宏、无析构的 `PayloadPage`，以及 `engineering-standards.md` §5.4 的已登记例外。
- `cve_2026_43499` 的 W1-W3 语句、日志文本与重试 helper；98260 backend 与 `posix_timer` core；现有三条 middleware route。
- 既有设备的 `root_child` 行为、KernelSU/APatch handoff probe、`LegacyProfileConverter.kt`。
- 现有 profile 资产与导出二进制；wire v2 版本与字段语义。
- App 现有 direct/Shizuku 传输与 AIDL 契约；只增量增加 session 状态与模式界面。

## 风险与待确认项

- zero-value leaf 形状只在 5.x/6.1 验证过，未在本 4.14 构建验证；W1/W3 走 channel 写，避免裸 zero 写。[INFERENCE] 若 channel 安装本身失败，route 报告 dirty 并停止。
- slide oracle 时序敏感；按原尝试次数移植，输掉竞争可能 panic（已知 `KERNEL-PANIC-01` 行为）。归因前必须同构建冷机复跑。
- holder 窗口期内 `ashmem` 读写被劫持，直到 `finalize`；恢复前崩溃需要重启。channel 写只作用于请求的 target 字节/字。
- direct app-uid 执行继承 app 的 seccomp 与 domain；Shizuku 的 shell `Seccomp: 0` 是主门禁路径。**真机结果：** direct 在 `perf_event_open` 处失败（`EACCES`，SELinux/perf_event_paranoid），因此 profile 设 `recommend_shizuku = 1`，app 保留开关。
- app `minSdk` 降为 30（首台 Android 11 设备）；API 扫描未发现无保护的 API-31 调用，PR 中记录。
- 会话复用现有 `root_child` frontend 与 C settle：native 写 `.lsprivilege_root.sh`，存在 app 提供的 `session.sh` 时 exec 它；未新增 `session_root` route 组件。
- Magisk 引导需要 Magisk 运行时文件来源。Batch 3 优先使用已安装的 Magisk APK（参考设备已安装），而不是网络下载；若不可用，计划记录该依赖，不打包二进制。
- zygote 重启会杀死 app UI；脱离脚本与状态文件是唯一连续性。Batch 2 必须在真机验证下次启动恢复。
- Batch 1 的 `root_child` KernelSU probe 会对 session-only 流程记录 not-ready；batch 2 用 `session_root` frontend 替换。门禁明确记录该差异。

## 进度

- [x] B0：契约、wire、`image_text_base`、Kotlin 镜像、schema、测试
  （host route_catalog/profile_binary/profile/component_catalog/backend_contract/
  route_policy/address_space 通过；NDK 28.2 构建通过；`cmp_disasm` 仅 LAYOUT-SHIFT；
  profile-core 测试通过；app 101 个测试，仍为 3 个既有 golden 失败）
- [x] B1：slide 模块、`sigreturn_stack` middleware、`cve_2026_43499_sigreturn` backend、
  profile 资产、host 测试（NDK 28.2 零告警；host 套件通过；自有 race 入口后
  `cmp_disasm` PASS，`run_main_route_threads` 为 413 条指令）
- [x] B1 门禁：冷机 root child + session 状态 + Enforcing
  （`docs/analysis/device-gates/oneplus-7-pro-4.14-B1-PASS.md`；两次运行退出码 0，
  无 panic，`getenforce` 为 Enforcing）
- [x] B2：app/Shizuku 入口（`minSdk 30`）、分离 session 脚本、状态文件、
  app 重启；门禁 `docs/analysis/device-gates/oneplus-7-pro-4.14-B2-B3-PASS.md`
- [x] B3：从已安装 Magisk APK 引导 Magisk/Zygisk/LSPosed、门禁、文档、
  supported-device 条目
