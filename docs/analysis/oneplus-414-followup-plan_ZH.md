[English](oneplus-414-followup-plan.md) | [简体中文](oneplus-414-followup-plan_ZH.md)

# OnePlus 4.14 后续：会话路由与审查修复计划（2026-12-09）

> 当前状态说明（2026-12-11）：下文进度中记录的 GKI 内置 provider 掉 recovery，
> 根因是 SukiSU Nova 随机化的 `libksud.so` 名称识别错误，而不是管理器 CLI 的选择；
> `ManagerScanner.findDaemonBinary` 现在通过已安装 APK 解析它。“内置 provider 使用
> `setprop ctl.restart zygote`”一句已被取代，不需要改脚本。F4 的“共享 daemon 启动
> helper”一项未实现，两处启动块仍并存。见 `post-review-safety-fixes-plan.md`。

状态：已按用户 2026-12-09 的“先写计划文档，然后按文档执行”指示批准。级别：L（会话/profile 契约、App 控制面、攻击相邻的 native 结构）。

## 当前状态与基线

- 分支 `feat/oneplus-414-43499`，基线提交 `71ead405`（`docs(device): record the label fix gates`）。
- 当前后处理策略由状态驱动，但判定分散：卡片由 `SessionStatus.needsPostProcess` 决定是否显示，自动倒计时却只由高级开关 `force_post_process` 触发。会话类型（`magiskSession`）、日志标签、脚本 `MODE`、管理器 CLI 和 `su` 启动器在 `AndroidLSPrivilegeRepository` 与 `LSPrivilegeUserService` 中各自推导。
- `MODE` 来自内核族，管理器却来自所选包。非 GKI 设备若仍保留 KernelSU 选择，会以 `MODE=magisk` 运行却没有 Magisk 二进制，只空等 lspd。
- `main...HEAD` 的审查遗留以下未闭项：1260 行 route 单元；27 个 profile 字段在 native 两套模型中重复，其中 4 个无消费者；3 个仅一个 backend 使用的 device-session hook；3 份 backend setup；fallback 会话脚本的完成标记与等待条件不一致；按管理器改写日志文本但已无法命中；run artifact 清理会删掉 detached 脚本仍在写的日志；编辑器无法创建 `image_text_base`。
- 用户方向已确定：非 GKI 走 Magisk（伪重启 = 重启 zygote），GKI 走 KernelSU/APatch（管理器软重启）。未启用 Zygisk/LSPosed 的用户看到提示；已启用 Zygisk 的用户在主流程后自动进入可打断的 10 秒倒计时。

## 目标

1. 让内核族成为唯一的会话路由权威：非 GKI 为 Magisk 路线；GKI 使用实际加载管理器的 soft-reboot CLI。管理器选择器与选择动作必须拒绝另一族，而不是静默运行不可用的路线。脚本用 `/proc/modules` 选择 `ksud`/`apd`，避免 app 旧选择导致管理器翻转；只有管理器 CLI 完全不存在时才走通用路径。
2. 实现用户可见的后处理策略：
   - 无 Zygisk provider（初次使用）：只显示带安装提示的卡片，不自动启动；
   - 已启用 Zygisk provider（或强制开关开启）：自动显示可打断的 10 秒倒计时，即使会话已完全生效；
   - 取消后保留卡片与手动入口；
   - 高级强制开关保留原义：即使检测为空也自动启动并强制脚本。
3. 将会话推导收敛为一个 `SessionPlan` 与一个 `PostProcessCommand`；删除混淆内核族与启动器选择的 `softReboot` 参数。
4. 关闭不改变攻击行为的契约/死代码问题：fallback 完成标记、4 个无用 sigreturn 字段、`SessionLog`、`RunArtifacts` 重复与日志边界、编辑器的 `image_text_base` 缺口、Kotlin/native 校验漂移。
5. 将 native 结构性简化放入独立批次并以反汇编门禁：从共享 policy 默认值移除 3 个 device-session hook、提取共享 backend setup、拆分 sigreturn route 单元、保留单一 layout 模型。
6. 从 Magisk seed 脚本移除持久化的 `root_access=3`，并将 Magisk APK 信任模型记录为明确的待决问题。

## 非目标

- 不改变攻击原语、waiter/race/payload 序列、PRIV1 v2 格式或版本、`kernelsnitch/`、`LegacyProfileConverter.kt` 与 v1 转换。
- 不新增 route、backend id、组件类型或 wire 版本。
- 本计划不改 `minSdk`；它仍是独立的产品决策。
- 本计划不实现 Magisk APK 签名校验。当前抽取信任已安装包；计划记录风险并在增加信任模型前询问用户。
- 设备门禁与 `cmp_disasm` 由维护者在最终声明前重跑；本计划只要求合入前完成，不作为本地主机检查项。

## 改动清单

### 批次 F1 — App 会话路由与后处理策略

| 文件 | 改动 | 原因 |
|---|---|---|
| `app/.../data/SessionPlan.kt`（新） | `SessionManager`、`SessionPlan`、`SessionPlanner`；集中完成 内核族 → Magisk/KSU/AP、日志标签、脚本 mode、软重启 CLI 的映射 | 唯一权威，删除四处独立推导 |
| `app/.../data/PostProcessCommand.kt`（新） | 从 plan 构建 `LSPRIVILEGE_HOME=… MODE=… MANAGER=… SOFT_REBOOT=… FORCE=… APPLY=… sh …` | direct 与 Shizuku 共用一份命令 |
| `app/.../data/PostProcessPolicy.kt`（新） | 纯函数 `shouldAutoStart(status, force)` 与 `needsPrompt(status)` | 策略可单测，不混 UI/IO |
| `ManagerScanner.kt` | `isSelectable(candidate, nonGki)`、对称的 `isVisibleInPicker`、简化 `managerTag` | 拒绝 GKI 上的 Magisk 与非 GKI 上的 KSU/AP |
| `AndroidLSPrivilegeRepository.kt` | 基于 plan 的 run/post-process/status；移除 `SessionLog`；共用命令构建器 | 去重；修非 GKI KSU 错配 |
| `LSPrivilegeUserService.kt` | 基于 plan 的会话与后处理；共用命令构建器；去掉 `softReboot` | 与 direct 路径同策略 |
| `ILSPrivilegeUserService.aidl`、`ShizukuExploitRunner.kt` | `runPostProcess(force, apply, managerPackage, callback)`；服务内推导 plan | 删除混淆布尔 |
| `RootLauncher.kt` | `command(command, plan)` 按管理器选 `/debug_ramdisk/magisk su`、`kp -c` 或 `su` | 启动器跟随 plan，而非内核族 |
| `LSPrivilegeViewModel.kt`、`LSPrivilegeUI.kt` | 策略驱动的自动倒计时；手动动作强制；卡片标签来自内核族；删除 `postProcessSoftReboot`；选择器守卫 | 符合目标行为 |
| `SessionPayloads.kt`、`RunArtifacts.kt` | 保留 payload 准备；合并重复清理函数，不再删除 per-run 日志 | 清理边界 |
| `app/src/test/...` | `SessionPlan`/`PostProcessPolicy`/picker 测试 | 回归覆盖 |

### 批次 F2 — profile 契约与 handoff 标记

| 文件 | 改动 | 原因 |
|---|---|---|
| `src/core/session/session_markers.h`（新） | 两个完成标记的单一常量 | fallback 与等待不再漂移 |
| `sigreturn_stack_route.cpp`、`root_child_frontend.cpp` | fallback 脚本发出协议标记；等待使用同一常量 | 错误路径能 settle |
| `profile/model.h`、`binary.cpp`、`SigreturnConfig.kt`、`4.14.190-perf+.conf`、测试 | 删除 `waiter_shift`、`rt_sigreturn_off`、`cred_security_off`、`generic_splice_read_off` | 4 个必填但无消费者的键 |
| `docs/kernel_profiles/PROFILE_SCHEMA*.md` | 27 → 23 字段；required 声明与 `layout_complete` 一致 | 契约真实 |
| `AndroidProfileConfigController.kt`、`FieldLabels.kt`、strings | `image_text_base` 可编辑行与校验 | 完整编辑面 |
| `AndroidProfileConfigController.kt` | `waiter_shift`/`waiter_off` 边界与 native 对齐 | 编辑器不能放行 native 拒绝的 profile |

### 批次 F3 — native 结构（反汇编门禁）

| 文件 | 改动 | 原因 |
|---|---|---|
| `route/route_policy.hpp`、`cve_2026_43499_sigreturn_backend.cpp` | 从 `RoutePolicyDefaults`/`MiddlewarePolicy` 移除 3 个 device-session hook；backend 直接调用 `route::sigreturn_stack` 函数 | 只有一个消费者，不应扩大共享接口 |
| `session/backend/*.cpp` | 提取 `run_common_setup`，各 backend 只保留附加步骤 | 第三份副本越过阈值 |
| `route/sigreturn_stack_route.cpp` + 新增 `route/sigreturn/*` | 拆为 layout 校验、perf/holder、channel、lifecycle、race 单元 | 1260 行单文件 |
| `profile/model.h`、`binary.cpp` | `RouteGeometry` 直接持有 `SigreturnLayout`；字段表指向其成员 | 删除 27 行 converter 与重复存储 |

本批次合入前必须完成 `cmp_disasm`（6 函数）与冷机门禁。

### 批次 F4 — 脚本与安全

| 文件 | 改动 | 原因 |
|---|---|---|
| `assets/session/magisk-seed.sh` | 移除全局 `root_access=3`，保留 per-uid 策略 | 持久化的大范围 su 授权，未在文档声明 |
| `assets/session/setup.sh`、`magisk-zygisk.sh` | 共用一份 daemon 启动 helper，删除重复块 | 脚本重复 |
| `AndroidLSPrivilegeRepository.kt` | 在代码中注明 Magisk APK 信任边界，直到选定信任模型 | 审查风险 |

### 批次 F5 — 文档与 PR 卫生

| 文件 | 改动 | 原因 |
|---|---|---|
| `docs/pr-note-oneplus-414-sigreturn.md` | 删除；内容作为 PR 描述，不再作为受跟踪文档 | 文档规范 |
| `docs/development/adding-a-component.md`（+ `_ZH`） | 补 `sigreturn_stack`、`posix_timer_uaf`、新 hook/capability、backend 列表 | 权威清单已过期 |
| `docs/analysis/oneplus-414-app-integration-plan.md`（+ `_ZH`） | 语言切换、日期、会话状态机 Mermaid | 文档规范 |
| `codegraph.json` | 从工作树移除 | 本地工具产物 |
| `docs/analysis/oneplus-414-review-fixes-plan*.md` | 标注本计划关闭的遗留项 | 审查可追溯 |

## 数据流

```mermaid
flowchart TD
  A[exploit 退出码 0] --> B[读取 session.status]
  B --> C{有状态文件？}
  C -- 否 --> D[detect-only 后处理]
  D --> B
  C -- 是 --> E{已启用 Zygisk provider？}
  E -- 否 --> F[显示卡片：安装 Zygisk/LSPosed]
  E -- 是 --> G{是否需要后处理？}
  G -- 否 --> H[不显示卡片]
  G -- 是 --> I[10 秒可打断倒计时]
  I -- 取消 --> F
  I -- 立即执行 --> J{非 GKI？}
  J -- 是 --> K[Magisk 路线：zygote 伪重启]
  J -- 否 --> L[GKI 路线：管理器软重启]
```

计划是唯一决定路线的地方。Repository 与 UserService 调用同一个 planner 和同一个命令构建器；UI 只渲染结果。

## 验证矩阵

| 批次 | 命令 | 期望 |
|---|---|---|
| F1 | `./gradlew :app:testDebugUnitTest`；`./gradlew :profile-core:test` | 全绿；新增策略/picker 测试 |
| F2 | 同上；host `profile_binary_test`、`sigreturn_stack_route_test`；NDK 编译涉及的 TU | 全绿；标记测试；23 字段 round trip |
| F3 | NDK 构建 `src`；`make -C src native-host-tests`（ARM 主机或维护者机器）；`tools/cmp_disasm.py build/native/lsprivilege <candidate>` | 6 函数 IDENTICAL 或已复核 LAYOUT-SHIFT；host 测试全绿 |
| F4 | shell 语法检查；真机门禁 | 不再写 `root_access`；会话仍能接管 |
| F5 | `git diff --check`；链接/翻译检查 | 无过期清单或缺失 `_ZH` |

本机有 Android SDK 与 NDK 28.2，但没有 `make`；native 验证通过直接调用 NDK clang 完成，最终仍由维护者的 `make -C src` 流程确认。App 测试由 Gradle 执行。

## 进度（2026-12-09）

- F1：`./gradlew :app:testDebugUnitTest :profile-core:test` 全绿；新增
  `SessionPlan`/`PostProcessPolicy`/picker 测试通过。
- F2：`profile_binary_test`、`sigreturn_stack_route_test`、`profile_test` 与
  host attack data-flow 全部通过。4 个无用字段已从 wire 表、Kotlin 镜像、schema、
  内置 profile 与 fixture 中删除；fallback 脚本改为发出共享的 `session: done` 标记。
- F3：`RoutePolicyDefaults` 与 middleware 概念中的 device-session hook 已删除，
  backend 直接调用 route 函数；共享 setup 移到
  `session/backend/backend_steps.cpp`；sigreturn holder 移到
  `route/sigreturn/sigreturn_holder.cpp` 并共享 `sigreturn_state.h`，
  `sigreturn_stack_route.cpp` 降至 844 行；重复的 layout 收敛为
  `RouteGeometry` 中的一个 `SigreturnLayout`。
- F4：`magisk-seed.sh` 不再写 `root_access`，只保留 per-uid 策略；需要真机门禁
  确认会话仍能接管。
- F5：组件清单已更新；PR note 文件已删除，内容作为 PR 描述。
- 验证：本机无 `make`，直接调用 NDK 28.2 aarch64 clang 完成全量构建；
  `cmp_disasm` 为 PASS，六个函数指令数完全一致（owner 69、waiter 917、
  consumer 179、`run_main_route_threads` 413、`do_kernel5_fake_lock_route` 173、
  `do_one_write` 126），只有新 translation unit 与 rodata 布局导致的地址注解差异
  （1/15/7/30/12/4）。这些注解差异需要 reviewer 接受；不存在指令形状变化。
- `clang-tidy`（NDK 28.2，`--warnings-as-errors=*`）在所有改动的 native unit 上
  干净：`sigreturn_stack_route.cpp`、`sigreturn_holder.cpp`、`backend_steps.cpp`、
  三个 backend、`binary.cpp` 与 `root_child_frontend.cpp`。
- `:app:assembleDebug -x buildLSPrivilegeNative` 成功，AIDL/Kotlin/资源可打包。
  native 任务本身需要 `make`，本机没有；native 二进制由手工构建并对比。
- 共享 setup 统一了“已有 root”跳过提示；98260 backend 现在使用与另外两个
  backend 相同的较长文案。仅日志文本变化。
- 反汇编基线为改动前的 `build/native/lsprivilege`（2026-12-08 23:42）；
  六个函数指令数完全一致，因此该对比仍有效，尽管基线未针对本次运行重建。
- `git diff --check` 无空白错误（只有预期的 `core.autocrlf` 提示）。
- 真机门禁（82c9e320，冷启动，候选 sha256 `e306a1c1…`）：
  `docs/analysis/device-gates/oneplus-7-pro-4.14-followup-C-PASS.md`。
  门禁 1：冷机 CLI route，`child is root with full credentials!`，新
  `session: done` fallback 标记，`Enforcing`，无 panic。门禁 2：设置
  `--manager-package` 的 Magisk 会话；`handoff: Magisk session settled;
  KernelSU probe skipped`，`session.status state=done mode=magisk
  enforce=Enforcing`，无 panic。root_access：脚本与日志均无写入；改动后
  shell 与 app-uid 的 `magisk su -c id` 都返回 uid 0。
- app direct 运行失败于 `slide perf open errno=13`（已记录的直接模式限制）。
  由于该冷启动没有运行 Shizuku server，真机未执行 app 的 Shizuku 路径与
  后处理卡片/弹窗；策略由单测覆盖。最终 APK（v665）已安装到
  `82c9e320`（OnePlus 4.14）与 `00020159N000284`（Nothing A024，6.6.127）；
  Nothing 设备尚未运行。
- 弹窗改动后：`setup.sh` 改为 `APPLY=0`（detect-only），会话脚本不再在 app
  弹窗之前重启 zygote。同构建冷机复跑（首次冷机尝试触发已知
  `KERNEL-PANIC-01` 重启）后验证：`gate5.log` 显示 `apply=0 need=1`、
  `session: done enforce=Enforcing`；运行前后 zygote pid 809/810 未变化；
  `session.status` 为 `zygisk_modules=1 lsp_module=1 lsp_running=0`、
  `enforce=Enforcing`。
- Zygisk 检测新增 `zygisk_active`，来源为 `ksud zygisk info` 的 `state=running` 或 `status.fully_active/zygote_injected`、Magisk 设置、`zn-daemon`/`zygiskd`/`zygisk-ptrace`；`lspd` 只设置 `lsp_running`，因此 provider 处于待重启状态时仍显示手动卡片。Nothing 上 active provider 是 Zygisk Next 模块（`ksud zygisk info` 为 `running`）；SukiSU 内置 Zygisk 为关闭（`enabled:false`），所以此前的 `modules=1` 是真实状态，不是误报。
- GKI 后处理保留管理器 soft-reboot；脚本按 `/proc/modules` 选择 `/data/adb/ksud` 或 `/data/adb/apd`，避免 app 旧选择导致管理器翻转。删除了 `rc!=0` 时改用 zygote 的回退；只有管理器 CLI 完全不存在时才走通用路径（原设计）。
- 倒计时不动作的修复：app 对倒计时和“立即执行”传了 `force=false`，而
  `lspd` 已在运行时 `post-process.sh` 算出 `need=0`，于是跳过重启。现在显式
  执行/倒计时结束统一调用 `executePostProcess(force=true)`。在 Nothing 的
  ZN 禁用、内置启用状态下验证：`force=1 apply=1 need=1`，日志
  `manager soft reboot (/data/adb/ksud)`，uptime 721→747、zygote 变化、
  未进 recovery。
- Nothing 恢复后通过 Shizuku 用 LSPrivilege 重新拿到 root（`child is root!`、`kernelsu` 已加载、`su` uid 0）。内置 Zygisk 测试：`ksud module disable zygisksu` 后 `ksud zygisk switch builtin`，得到 `info=builtin/NyaZygisk state=running`、`status enabled=true fully_active=true zygote_injected=true`；检测为 `builtin=1 modules=0 active=1 lsp=1 lsp_running=1`。FORCE 后处理曾显示 `manager soft reboot (/data/adb/ksud)` 且一次干净（uptime 1287→1307、zygote 1565→12175）。后续在同样 built-in 状态下直接执行 `ksud soft-reboot`，zygote 重启后设备掉线进 recovery。源码解释了原因：`soft_reboot()` 会 daemonize、关闭 built-in Zygisk、执行 `emulated-soft-reboot` stage，再重放 `post-fs-data`/`services`。用 SukiSU 管理器自身的软重启也复现了 recovery。logcat 显示真正原因：`RescueParty: Attempting rescue level FACTORY_RESET`、`uncrypt --reason=RescueParty,null`、system_server `Rebooting, reason: recovery`。每次软重启都会重放启动，而 LSPrivilege root + NyaZygisk + LSPosed + hybrid_mount 的不稳定启动让 RescueParty 升级。安全策略：内置已 active 时不倒计时/不重启；pending 时用 `ksud zygisk switch builtin` 实时 rearm；provider 模块保留管理器 CLI。
- on-demand apply（`APPLY=1 FORCE=0`，经 `magisk su`）重启了 zygote
  （809/810 → 17001/17002），启动 `lspd` 15790 并写入 `lsp_running=1`。
  由于 magiskd 在自己的调用期间重启，su 客户端返回 255；app 现在以
  `session.status` 为结果，而不是该退出码。

## 风险与待决问题

- Zygisk provider 已启用或强制开关开启时出现 10 秒倒计时（包括会话已完全生效）；点击卡片走取消/立即执行确认弹窗。两种流程取消后都保留卡片。
- 手动卡片动作保持 `FORCE=1`，以便按用户要求执行伪重启/软重启；自动路径使用 `FORCE=0`。
- Magisk APK 抽取按用户决定不做签名校验；只移除宽泛的 `root_access` 授权。
- 删除 4 个 profile 字段属于分支内 v2 直接替换。仍携带这些键的缓存用户 profile 可正常解码，键被忽略。
- 批次 F3 触及攻击相邻代码；即使 host 测试通过，未完成 `cmp_disasm` 与冷机门禁前不得合入。
