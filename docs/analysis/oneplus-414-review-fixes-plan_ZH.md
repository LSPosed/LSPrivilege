[English](oneplus-414-review-fixes-plan.md) | 简体中文

# OnePlus 4.14 审查修复计划（2026-12-07）

状态：已按用户“先写计划、再执行”的指示于 2026-12-07 批准。级别：L（攻击关键
route/backend、会话所有权、app 控制面、跨层 profile 契约）。按下列批次执行；
每批验证并提交后再进入下一批。

## 当前状态与基线

- 分支 `feat/oneplus-414-43499`；基线提交 `a02a850f`
  （`fix(native): settle the Magisk session instead of skipping the KSU wait`）。
- 现行源码是 C 路线：Magisk 会话等待本次 `session: done` **且**
  `enforce=Enforcing`，保持完整 settle 预算后 Done；marker 超时回退原探测。
  B（立即 Done）已拒绝，不作为目标。
- 设备：OnePlus 7 Pro GM1910、`4.14.190-perf+`、Android 11、serial
  `82c9e320`；已验证 CPU 对为 4/5。C 已通过 3/3 冷机 app 运行。
- 对 `main...feat/oneplus-414-43499` 的 16 reviewer 静态审查发现一组 P1
  缺陷和一批 P2 质量问题；尚未应用源码修复。

## 目标与约束

目标：

1. 关闭全部 P1：
   - route 布局发布与 detached holder 的数据竞争；
   - W2 接受部分凭据写入；
   - 4.14 profile 的 `ashmem_compat_ioctl_off` 错误；
   - `setup.sh` 早期失败后设备仍为 permissive；
   - daemon 启动超时后继续执行可能无界阻塞的 Magisk 命令；
   - `runPostProcess` 阻塞 Binder/主线程；
   - 后处理与新攻击未互斥；
   - 陈旧 `session.status` 抑制后处理。
2. 关闭有效的 P2：route fd/清理/错误处理、KASLR 候选与下溢、C marker
   来源、ANSI 日志改写、后处理上下文/overlay/APatch、脚本幂等、profile
   受检转换、构建依赖和文档矛盾。
3. 保持 C 行为及其 3/3 冷机结果。

约束与非目标：

- 不恢复 B，不引入立即 Done。
- 不新增 route、backend wire id、profile 字段或 PRIV1 版本。
- 不改 `kernelsnitch/`、v1 转换器和历史门禁记录。
- 不解锁 bootloader、不刷写分区。
- 不新增可变全局；`g_exploit_session` 与 `g_direct_map_end` 仍是唯一例外。
- 攻击关键改动必须跑 `cmp_disasm`（6 函数）和冷机 4/5 门禁，之后 PR 才能
  声明 C 已验证。

## 改动清单

### 批次 1 — native 攻击正确性（P1 + route P2）

| 文件 | 改动 | 原因 |
|---|---|---|
| `src/core/route/sigreturn_stack_route.cpp/.h` | holder 启动前一次性发布 `state().layout`；启动后拒绝不同布局；删除 route 级冗余写入。holder 初始化失败时回收两个 duplicate fd；`open` 前检查候选容量；`prepare` 校验几何；传播 join 失败；填充 `successes`；要求完整读取；检查 `dup2`；移除未用 helper/参数。 | 审查 P1/P2：数据竞争、泄漏、静默几何、假成功/清理、告警约定。 |
| `src/core/session/victim_process.cpp/.hpp` | 扩展 `'C'` 探测为 uid/gid/securebits/effective caps；`verify_w2_stage` 只接受完整凭据。 | W2 可能在 caps 写失败后仅凭 uid=0 通过。 |
| `src/core/session/backend/cve_2026_43499_sigreturn_backend.cpp` | 使用完整 W2 校验；保留 pre-verify，但谓词必须完整。 | 同上。 |
| `src/core/route/sigreturn/kaslr_slide.cpp` | 按批次统计所有候选并拒绝歧义；减法前检查加法；拒绝低于函数窗口的 IP。 | 首候选冻结与下溢。 |
| `src/core/session/backend/cve_2026_43499_backend.cpp`、`cve_2026_98260_backend.cpp` | 用实际会话解析管理器标签，而不是保留的包名偏好。 | GKI 上可能把 APatch/KernelSU 误报为 Magisk。 |
| `app/src/main/assets/kernel_profiles/4.14.190-perf+.conf` | `ashmem_compat_ioctl_off = 0xd8a380`。 | 实测参考与相邻字段一致；64 位门禁未覆盖 compat。 |
| `src/core/tests/sigreturn_stack_route_test.cpp`、`profile_binary_test.cpp` | 增加几何、候选容量、短读和 4.14 compat 偏移的边界测试。 | 让宿主可测部分被机械检查。 |
| `src/Makefile` | `HDRS` 加入嵌套 KASLR 头；route 测试依赖加入 `native_resource.cpp`。 | 陈旧目标/测试。 |

### 批次 2 — app 控制面（P1 + P2）

| 文件 | 改动 | 原因 |
|---|---|---|
| `app/src/main/kotlin/.../shizuku/LSPrivilegeUserService.kt` | `runPostProcess` 切 worker，复用现有 `running` 所有权；立即返回并由 callback 报完成。增加 APatch `/system/bin/kp -c` 启动回退。 | Binder/主线程 ANR；APatch 传输。 |
| `.../shizuku/ShizukuExploitRunner.kt`、`AndroidLSPrivilegeRepository.kt` | 共享 manager-aware root 命令启动器；传递后处理执行上下文。 | 避免策略重复和错误 `su`/`kp`。 |
| `.../data/SessionPayloads.kt`、`RunArtifacts.kt` | 启动边界失效 `session.status`；保留完成后的文件供读取；payload 准备时不要删除它。 | 陈旧状态抑制（同一缺陷的四个报告）。 |
| `.../ui/LSPrivilegeViewModel.kt`、`LSPrivilegeUI.kt` | 后处理与攻击共用 operation guard；保存完成运行的 Shizuku 上下文；倒计时前隐藏 execution sheet。 | zygote 重启期间并发攻击；工作目录错误；overlay Cancel。 |
| `.../data/SessionLog.kt` | 精确匹配前先做 ANSI 归一化；不匹配时保留原行。 | A 构建回退仍显示 KSU pending。 |
| `app/src/test/kotlin/...` | 增加状态边界、ANSI 行、guard/上下文测试。 | 回归覆盖。 |

### 批次 3 — 会话脚本

| 文件 | 改动 | 原因 |
|---|---|---|
| `app/src/main/assets/session/setup.sh` | EXIT trap 恢复 Enforcing；daemon 启动超时即失败；在挂载新 tmpfs 前复用健康 daemon；post-process 失败不写 `session: done`。 | permissive 泄漏、无界 Magisk 命令、误杀 daemon、假 settle。 |
| `post-process.sh` | 用 mode bits（不是 `-r`）判断 mode-000 恢复；普通模块 `service.sh` 与 Zygisk 解耦；禁用的模块不应用 live policy。 | 恢复逻辑失效、模块服务缺失、禁用模块生效。 |
| `zygisk-detect.sh` | 解析 Magisk SQLite 的 `value=1` 响应。 | 内置 Zygisk 被误报为关闭。 |
| `magisk-zygisk.sh` | daemon 超时失败；应用 `sepolicy.rule` 时跳过禁用模块。 | 超时挂起、禁用模块。 |

### 批次 4 — profile/profile-core 契约（P2）

| 文件 | 改动 | 原因 |
|---|---|---|
| `profile-core/.../route/SigreturnConfig.kt` | `from()`/`apply()` 对 `waiter_shift`/`waiter_off` 使用受检 Int 转换。 | 静默有符号截断。 |
| `app/src/main/kotlin/.../data/AndroidProfileConfigController.kt` | 校验失败时不构建/缓存 native 文档；返回 invalid paths。 | 非法值持久化后抛异常。 |
| `profile-core`/app 测试 | 溢出/下溢与非法字段回归。 | 契约。 |

### 批次 5 — native C marker 与构建/文档

| 文件 | 改动 | 原因 |
|---|---|---|
| `src/core/session/root_child_frontend.cpp` | C 入口记录日志大小，只接受该边界之后的 marker；保留完整 settle 与 A 回退。 | CLI 复用日志时旧 marker 会满足 C。 |
| `src/Makefile`（若批次 1 未做） | 构建依赖修正。 | 构建正确性。 |
| `docs/analysis/oneplus-414-sigreturn-plan.md/_ZH`、`PROFILE_SCHEMA*`、`SUPPORTED_DEVICES*`、`oneplus-414-cpu-affinity-thermal*`、`pr-note-*` | 修正已发布 tuple（frontend 1/backend 4/middleware 5）、holder 生命周期/恢复点、schema 矩阵/字段消费者，删除“native 未变/仍回退”的旧结论；补充 C 修复结果。 | 审查文档问题。 |
| `docs/analysis/device-gates/*` | 记录每道门禁的被测提交和请求/实际 CPU 对；为修复后的 C 构建新增门禁。 | 可复现性。 |

## 数据流/控制流差异

### Native route/凭据

```mermaid
sequenceDiagram
  participant M as middleware
  participant R as SigreturnStackRoute
  participant H as detached holder
  participant V as victim child
  M->>R: 发布不可变 layout（holder 之前）
  R->>H: 启动并快照 layout
  H-->>R: holder table
  R->>V: W2 凭据写入
  V-->>R: uid+gid+securebits+caps 探测
  R->>R: 仅接受完整凭据
  R->>R: disarm / destroy（检查 stdio 状态）
```

不变量：holder 启动后 `layout` 只读；第二次不同几何的发布在任何写入前失败。
W2 成功表示请求写入的每个字段都被读回，而不是只看 uid。

### App 会话/状态

```mermaid
flowchart LR
  A[运行开始] --> B[失效 session.status]
  B --> C[native/会话脚本]
  C --> D[session: done + enforce=Enforcing]
  D --> E[app 读取新状态]
  E --> F{需要后处理?}
  F -->|是| G[共享 operation guard 下倒计时]
  G --> H[后处理 worker]
  F -->|否| I[完成]
```

不变量：状态文件绝不接受上一次运行；后处理与新攻击不能重叠；手动后处理
使用完成运行的 Shizuku 上下文。

## 兼容与回滚

- 不改 wire/profile 格式；Kotlin/native 仍为 PRIV1 v2。4.14 修复只改一个
  profile 值。
- app AIDL 事务 id 不变；`runPostProcess` 形状不变。
- 若 native 修复改变攻击窗口，比较基线仍为
  `../LSPrivilege-base/build/native/lsprivilege`。
- 回滚：revert 对应批次提交；上一 C 构建保留在 `build/ls-ab/C3.apk`
  （未跟踪）；源码回到 `a02a850f`。
- B 与 A/B 记录保留为历史，不发布。

## 验证矩阵

| 批次 | 命令 | 期望 |
|---|---|---|
| 1 | NDK `make -C src lsprivilege`；`cmp_disasm` 6 函数；host route/profile 测试；`make -C src native-host-tests`（注意既有 x86 `tcp_zerocopy_route.cpp` `yield` 失败）；app 单测不受影响 | 零告警；cmp PASS 或已复核的注解差异；route/profile 测试通过 |
| 1 设备 | 冷机、4/5 在线、无 root 会话；C app；preflight/日志 `main=4 consumer=5`；3 次冷机 | C 仍 3/3；无 panic；`session: done enforce=Enforcing`；无 KSU 行 |
| 2 | `:app:testDebugUnitTest`；`assembleDebug`；Binder/worker 与状态回归 | 测试通过（记录既有 golden 失败）；无主线程等待 |
| 2 设备 | 完成 C 后处理；倒计时中旋转/重建 Activity；后处理中尝试 Run | 无 ANR；Cancel 可达；Run 被阻止 |
| 3 | `sh -n` 所有脚本；app 测试；模块禁用冷机会话 | 早期失败恢复 Enforcing；超时返回；无假 done |
| 4 | `:profile-core:test`；`:app:testDebugUnitTest`；导出/导入溢出用例 | 受检转换拒绝；非法字段不生成 native 文档 |
| 5 | 文档链接/双语检查；`git diff --check` | 无矛盾；两种语言一致 |

已知基线失败：x86 host `tcp_zerocopy_route_test` 在既有 route 源码中报
`no such instruction: 'yield'`；记录为既有问题，运行不包含该目标的测试。
本计划不“顺手”修它。

## 明确保留

- `kernelsnitch/` 上游代码、`LegacyProfileConverter.kt` v1 转换和历史
  `docs/analysis/device-gates/*` 记录不变（只补新门禁的 provenance/CPU 对）。
- route id 5、backend wire 4、C settle、`recommended_cpus 4/5`、app
  非 GKI/Magisk 策略保持已发布状态。
- 不解锁、不刷写、不改 Magisk/模块启用状态。
- 不新增 PRIV1 版本、route、backend 或 profile 字段。

## 进度

- [x] 批次 1 native 攻击正确性 — `fd2aef42`
- [x] 批次 1 验证 — NDK 零告警；`cmp_disasm` PASS；route/profile/component/backend host 测试通过；x86 `tcp_zerocopy_route_test` 的 `yield` 失败是既有问题
- [x] 批次 2 app 控制面 — `bd8a9d4f`；`ec00a658` 后 app 单测 110 全绿；与 D2 一起构建
- [x] 批次 3 会话脚本 — `6ccba375`；`sh -n` 通过
- [x] 批次 4 profile 契约 — `e6245270`；`:profile-core:test` PASS
- [x] 批次 5 marker/构建/文档 — `503f8731`、`20b0646a`（lint）、`ec00a658`（fixtures）
- [x] 最终冷机 C 门禁 — D2 运行 `20261208-043820`、`20261208-044103`、`20261208-044329`：4/5 上 3/3 PASS，`main=4 consumer=5`，`child ids=0/0/0 0/0/0 securebits=0 caps=ffffffffffffffff`，`Magisk session settled; KernelSU probe skipped`，`Enforcing`，无 panic；见 `docs/analysis/device-gates/oneplus-7-pro-4.14-D2-PASS.md`
- [x] 最终复评与 PR note 更新（仅文档）
