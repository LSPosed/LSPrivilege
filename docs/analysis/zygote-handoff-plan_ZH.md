# Zygote handoff 计划（2026-12-03）

[English](zygote-handoff-plan.md) | 简体中文

## 当前状态与基线

- 基线为 `main@9951401`。
- Android 层通过 `LSPrivilegeViewModel` 中的局部变量 `useShizuku` 选择
  Shizuku。该值只选择进程入口，不传入 native。
- Shizuku 仍是受门禁控制的执行入口。启用后，按钮在
  `ShizukuStatus.READY` 之前保持禁用。
- `recommend_shizuku` 已存在于基线。本计划不修改其行为。
- `LSPrivilegeUserService` 在启动 native 前要求 uid 为 2000，且
  `Seccomp: 0`。UserService 失败时返回退出码 `1`，不会通过另一个入口重试。
- native 当前负责 W3 决策。`attack::process_has_seccomp()` 在没有过滤器时
  跳过 W3。
- 基线没有 zygote helper、没有通过 zygote 的通用 root handoff，也没有
  `recommend_zygote` profile 字段。

## 目标

1. 新增一个通用的无 seccomp root handoff，使用由 `zygote64` fork 出的子进程。
2. 在 Shizuku 或 direct 入口启动一次 native 后、W3 之前选择该 handoff。
3. 保持 Shizuku 入口、授权门禁、执行按钮和整数结果协议不变。
4. 决策保持无状态。父进程和 victim 子进程从现有运行时事实重新计算。
5. zygote helper 不可用时，保留 W3 作为兜底。
6. 新增 `recommend_zygote` 和首页 Zygote 开关，沿用 Shizuku 的推荐与开关偏好规则。
7. 每次 App 启动应用 `recommend_zygote`，并允许它与 `recommend_shizuku`
   同时为 `1`。

## 非目标

- Shizuku UserService 失败后，不通过 direct 或 zygote 重试。
- W1 或 W2 失败后，不重新启动 native。
- 不修改 W1、W2、W3 写入算法或 route 选择。
- 不新增 `handoff_mode`、全局变量、运行时 mode 字段或环境变量。
- 不把 `w3_attempts` 复用为 zygote 选择器。
- 不把 `recommend_shizuku` 和 `recommend_zygote` 设为互斥。
- 不让 `recommend_zygote` 绕过会话开关，也不用它直接选择 native handoff。
- 不把 zygote helper 扩展成永久 root 或持久化能力。
- 真机门禁通过前，不声明 profile 或设备受支持。

## 方案

### 采用：从现有事实计算局部谓词

父进程和 victim 子进程都计算：

```cpp
const bool useZygote =
        g_exploit_session.profile.zygote_enabled() &&
        attack::process_has_seccomp() &&
        config::runtime_config_snapshot().zygote_exec_available();
```

父进程使用该值跳过 W3。victim 子进程在 root handoff 前重新计算同一值。
victim 已继承 helper 路径和 seccomp 状态，因此既不需要可变 session 状态，
也不需要跨进程传递 mode。

`recommend_zygote` 只在启动时初始化 App 开关。当前会话值通过
`zygote_enabled` 传递，并参与上述运行时谓词。

### 未采用：只看 seccomp 和 helper 可用性

该方案会在打包了 helper 的设备上自动使用 Zygote。首页开关让用户自行选择。

### 未采用：session `handoff_mode`

该方案增加第二个事实来源，需要初始化、传递到 victim 子进程，并与 seccomp
状态同步。它也违反仓库“`g_exploit_session` 是唯一可变进程 singleton”的
约束。

### 未采用：复用 `w3_attempts`

用 W3 次数为零表示使用 zygote，会把重试策略和执行上下文绑在一起，也无法
分别表达“禁用 W3”和“优先 zygote”。

## 接口

### Native helper

新增 `src/core/session/ptrace_zygote_exec.c`，产物为独立 arm64 PIE。接口为：

```text
ptrace-zygote-exec ZYGOTE_PID PROGRAM [ARGS...]
```

`ZYGOTE_PID=0` 表示扫描 `/proc/<pid>/cmdline` 中由纯数字组成的 PID，并查找
`zygote64`。helper 只在 W1 已使 SELinux permissive、W2 已取得 root 后接入。
它注入 `clone(SIGCHLD)`，再向新子进程注入 `execve`。native 调用形式为：

```text
libzygote_exec.so 0 /system/bin/sh <root-script-path>
```

发现 zygote、attach、读取 `PTRACE_GETEVENTMSG`、设置寄存器或远端 syscall
失败时，helper 必须在 `execve` 之前返回非零。

### Helper 路径

`RuntimeConfig` 拥有一个 `zygote_exec_path` 字符串。路径顺序为：

1. `LSPRIVILEGE_ZYGOTE_EXEC`，供 CLI 和 host 测试显式覆盖。
2. `/proc/self/exe` 同目录下的 `libzygote_exec.so`。
3. `/data/local/tmp/ptrace-zygote-exec`。

同目录路径让 direct App 进程和 Shizuku UserService 进程都能使用同一 APK
native library 目录中的 helper。Kotlin 不需要新增环境变量契约；覆盖变量只服务于
CLI 运行和 host 测试。

只有 `zygote_exec_path` 非空且 `access(path, X_OK) == 0` 时，
`RuntimeConfig::zygote_exec_available()` 才返回真。

### Zygote 推荐

新增一个顶层 profile meta 字段和一个主界面开关：

```hocon
recommend_zygote = 1
```

沿用 Shizuku 的查找规则。按设备的完整内核版本匹配，内置 profile 或任意一份
已保存的导入 profile 只要有一份设为 `1`，就产生推荐。即使当前选中的是另一份
profile，匹配的导入项仍可提供推荐。`0` 和缺省都表示该份 profile 未提出推荐。

用户已有显式选择时，先恢复保存的开关值。否则使用计算出的推荐值。每个
`LSPrivilegeViewModel` 首次初始化时，推荐值为 `1` 时会打开开关，覆盖上次保存的关闭值。
手动切换后，从授权页返回、回到前台、或因配置变化重建 Activity 且保留原
ViewModel 时，继续使用手动选择。创建新 ViewModel 时重新应用推荐，包括进程
重启后。如果没有推荐，下次启动会恢复保存的显式选择。

当前会话开关值写入现有 v2 `meta` 段的 `zygote_enabled`。
`recommend_zygote` 和 `recommend_shizuku` 可以同时为 `1`。App 不得拒绝该组合，
也不得为两个建议值定义优先级。两个开关同时打开时，由实际 seccomp 状态决定
是否使用 Zygote。

Shizuku 的运行时选择不使用 PRIV1 字段。`useShizuku` 保持为 App 层布尔值，
用于选择 `runExploitWithShizuku()` 或 `runExploit()`，而
`recommend_shizuku` 只是 profile 建议。Zygote 不同，它的 handoff 在同一个
native 进程启动后、根据 W1/W2 期间看到的实际 seccomp 状态决定。因此 App
需要一个运行时 meta 值把当前 UI 开关传入 native。`zygote_enabled` 沿用现有
`meta.safe_mode` 的运行时 patch 方式，不增加新的进程入口或环境变量。

## 改动清单

| 文件 | 改动 | 原因 |
|---|---|---|
| `src/core/session/ptrace_zygote_exec.c` | 新增 arm64 PIE helper。 | 提供由 `zygote64` fork、没有 App seccomp 的 root 子进程。 |
| `src/Makefile` | 增加 `zygote-exec` 目标和 native 构建产物。 | 使用选定 NDK 构建 helper。 |
| `build.gradle.kts` | 让 `prepareLSPrivilegeJniLibs` 依赖 helper，并复制到 `lib/arm64-v8a/libzygote_exec.so`。 | 让 helper 与 `liblsprivilege.so` 同目录，覆盖 App 和 Shizuku 上下文。 |
| `src/core/session/runtime_paths.h` | 增加可主机测试的同目录路径函数。 | 避免在 runtime config 中散落字符串处理。 |
| `src/core/session/zygote_handoff.h/.cpp` | 增加共享的 `selected()` 谓词。 | 让 W3 跳过、victim handoff 和诊断共用同一份只读判定。 |
| `src/core/session/runtime_config.h` | 增加 `zygote_exec_path` 和 `zygote_exec_available()`。 | 建立 helper 可用性的唯一只读权威。 |
| `src/core/session/runtime_config.cpp` | 解析 `/proc/self/exe`，优先选择同目录 helper，并保留 `/data/local/tmp` 兜底。 | 支持 APK 和 CLI 运行，不新增环境变量。 |
| `src/core/session/backend/cve_2026_43499_backend.cpp` | W1 后计算 `useZygote`，为真时跳过 W3，并抑制最终 W3 失败告警。 | 把 handoff 决策放在 Shizuku 入口选择之后、W3 之前。 |
| `src/core/session/victim_process.cpp` | 重新计算 `useZygote`，为真时执行 helper，否则执行 root script。 | 选择实际 root handoff，不保存 mode。 |
| `src/core/session/root_child_frontend.cpp` | 模块待加载诊断考虑 zygote 分支。 | W3 被主动跳过后，不误报为 W3 失败。 |
| `src/core/tests/runtime_paths_test.cpp` | 增加同目录 helper 路径替换测试。 | 固定主机可测试的路径行为。 |
| `src/core/tests/host/backend_dataflow_test.cpp` | 覆盖 4 种 W3 决策分支。 | 证明只有 seccomp 存在且 helper 可用时，父进程跳过 W3。 |
| `src/core/tests/host/backend_dataflow_test.cpp` | 同时覆盖 helper 可执行和不可执行路径。 | 固定 `zygote_exec_available()` 语义。 |
| `profile-core/.../NativeProfile.kt` | 增加 `recommend_zygote` 和 `zygote_enabled` meta 编解码，缺省为 `0`。 | 在 v2 中保留建议值和当前会话选择。 |
| `profile-core/.../ProfileResolver.kt` | 接受 `recommend_zygote`，且不与 `recommend_shizuku` 互斥。 | 支持两个建议同时为 `1`。 |
| `app/.../BuiltinProfileCatalog.kt` | 从内置 profile 暴露 `recommendZygote`。 | 与现有推荐读取路径一致。 |
| `app/.../UserProfileStore.kt` | 从导入 profile 读取 `recommend_zygote`。 | 内置与导入 profile 一致。 |
| `app/.../AndroidProfileConfigController.kt` | 在高级编辑器中隐藏 `recommend_zygote`。 | 它属于 profile 作者建议。 |
| `app/.../LSPrivilegeModels.kt` | 在 snapshot 状态中增加 `recommendZygote` 和 `zygoteEnabled`。 | 向 UI 暴露建议值和会话开关。 |
| `app/.../AndroidLSPrivilegeRepository.kt` | 保存和恢复显式的 `zygoteEnabled` 偏好，并把 `meta.zygote_enabled` patch 进有效 PRIV1 blob。 | 把 UI 选择传入现有 native 进程。 |
| `app/.../LSPrivilegeViewModel.kt` | 每个 ViewModel 初始化时应用一次推荐，刷新时保留手动选择。 | 与 Shizuku 推荐 UX 对齐，但不修改 Shizuku 行为。 |
| `app/.../LSPrivilegeUI.kt` | 增加主界面 Zygote 开关和状态文案。 | profile 建议需要有用户可操作的控件。 |
| Android 资源 | 增加 Zygote 标签和推荐提示。 | 保持 UI 可理解和可翻译。 |
| `src/core/profile/model.h` | 增加缺省为 `0` 的 `recommend_zygote` 和 `zygote_enabled` 访问器。 | 向 native 使用方暴露 meta 值。 |
| `src/core/profile/binary.cpp` | 把 `recommend_zygote` 和 `zygote_enabled` 加入 v2 `meta` 字段表。 | 通过现有 wire 保留建议值和运行时选择。 |
| Profile 模板和 schema 文件 | 记录 `recommend_zygote`、默认值 `0` 和独立使用规则。 | 明确编写契约。 |
| Profile 和 App 测试 | 覆盖省略、0、1、两个建议同时为 1、每次启动应用、会话覆盖和 blob patch。 | 防止误加互斥逻辑或产生 UX 回归。 |

不计划修改 `recommend_shizuku` 行为、route 或 legacy converter。

## 数据流与控制流

```mermaid
flowchart TD
    A[App 选择 Shizuku 或 direct 入口] --> B[启动一次 native]
    B --> C[W1]
    C --> D{seccomp 仍存在}
    D -->|否| E[通过现有无 seccomp 探测跳过 W3]
    E --> F[直接执行 root script]
    D -->|是| G{zygote helper 可执行}
    G -->|是| H[跳过 W3]
    H --> I[W2 取得 root]
    I --> J[helper 发现或连接 zygote64]
    J --> K[zygote 子进程执行 root script]
    G -->|否| L[W2 与现有 W3 重试]
    L --> M{W3 已清除 seccomp}
    M -->|是| F
    M -->|否| N[继续 direct root handoff]
```

顺序说明：

1. Android 在启动时把 `recommend_zygote` 应用到会话开关。
2. Android 把 `zygote_enabled` 写入 PRIV1。
3. Android 使用现有 `useShizuku` 选择 Shizuku 或 direct。
4. 启动一次 native。native 在 W1 后计算 `useZygote`。
5. `useZygote` 为真时，W2/W3 循环不调用 W3。
6. W2 取得临时 root，并发出 root handoff 信号。
7. victim 子进程重新计算 `useZygote`。
8. 为真时执行 `libzygote_exec.so`，否则执行 `/system/bin/sh` 和 root script。

不变量：

- `useShizuku` 保持为 App 层局部入口选择值。
- `recommend_shizuku` 行为保持不变。
- `recommend_zygote` 在每次启动时初始化 Zygote 开关，并且可以和
  `recommend_shizuku` 同时为 `1`。
- 参与 native 谓词的是当前会话 `zygote_enabled`，不是建议字段本身。
- `useZygote` 保持为 native 局部值，不持久化，也不写入
  `g_exploit_session`。
- 只有 `useZygote` 为假时，`w3_attempts` 才控制 W3。
- Shizuku 进程的 `Seccomp: 0` 永远不调用 helper。
- Shizuku 异常保留 seccomp 时，与 direct native 使用同一决策。
- W2 后 helper 启动并失败时，本次运行失败。native 不得在同一运行中重试 W3，
  也不得通过另一个入口重新启动。

## 兼容与回滚

- 现有 profile 省略 `recommend_zygote` 时按 `0` 解码。
- 现有 `recommend_shizuku` 行为不变。
- v2 meta 段增加 `recommend_zygote` 和 `zygote_enabled`，传输版本不变。
- 两个建议同时为 `1` 的 profile 保持有效。
- CLI 继续使用 `/data/local/tmp/ptrace-zygote-exec` 作为兜底路径。
- 没有可执行 helper 的设备继续使用现有 W3 路径。
- 回滚时删除 helper 构建、两处 `useZygote` 分支和 `recommend_zygote` profile
  plumbing。现有 profile 不需要迁移。
- helper 与 arm64 绑定。非 arm64 构建报告 helper 不可用，并使用 W3。

## 验证矩阵

| 批次 | 检查 | 预期 |
|---|---|---|
| 路径与可用性 | `make -C src native-host-tests` | 同目录路径、X_OK 拒绝和决策真值表通过 |
| Profile 契约 | 定向 Kotlin 和 native profile 测试 | `recommend_zygote` 缺省为 0、`zygote_enabled` 正确 patch、两个建议可同时为 1 |
| 推荐来源 | App 测试，构造推荐值冲突的 profile | 同一内核未选中的导入 profile 为 `1` 时，即使内置或当前选中的 profile 为 `0`，仍产生推荐。其他内核版本的导入项不影响结果 |
| 推荐与会话 | App 测试，预存关闭值且推荐值为 `1` | 启动时开关打开。手动关闭后，从授权页返回、回到前台、保留原 ViewModel 的 Activity 重建都仍为关闭。新 ViewModel 会再次打开。没有推荐时恢复保存的显式值 |
| 双推荐与 Shizuku 授权 | UI 测试，两个推荐均为 `1`，Shizuku 已运行但未授权 | 两个开关都打开。拒绝或关闭授权弹窗后，执行按钮仍禁用。授权状态变为 `READY` 且满足其他现有条件时，执行按钮可用 |
| Helper 构建 | `ANDROID_NDK_HOME=... make -C src zygote-exec` | arm64 PIE 构建成功，零告警 |
| Native 构建 | `ANDROID_NDK_HOME=... make -C src lsprivilege` | native 构建成功，零告警 |
| Lint | `make -C src lint-tidy` | 零 findings |
| 攻击形状 | `python3 tools/cmp_disasm.py <baseline> build/native/lsprivilege` | 6 个关键函数无变化，或差异已复核为等价重定位 |
| Android 单元测试 | `./gradlew :app:testDebugUnitTest` | 既有失败保持不变，不新增失败 |
| APK 构建 | `./gradlew :app:assembleDebug` | 构建成功 |
| APK 内容 | 检查 `lib/arm64-v8a` | 同时包含 `liblsprivilege.so` 和 `libzygote_exec.so` |
| Shizuku 真机门禁 | 已授权 Shizuku 入口，冷机运行 | 通过：UserService 报告 `Seccomp: 0`，由现有无 seccomp 分支跳过 W3，且不调用 zygote |
| Direct 真机门禁 | direct 入口，helper 可执行 | 通过：W1/W2 完成、W3 跳过、zygote 子进程执行 root script、KernelSU late-load 成功 |
| W3 兜底 | host harness，或 helper 缺失的真机门禁 | host harness 通过；helper 缺失的真机场景未单独执行 |

Direct 真机门禁必须记录设备、内核版本、冷启动次数、CPU 对、route、native
和 zygote 进程中的 `Seccomp` 值、helper 路径、KernelSU 结果和日志文件名。

## 明确保留

- 保留 Shizuku `READY` 门禁、禁用的执行按钮和权限流程。
- 保持 `recommend_shizuku` 行为不变。
- 保留 `RunExploitUseCase` 的整数结果。
- 保留 Shizuku UserService 的 UID 和 seccomp 检查。
- helper 不可用时，保留 W3 写入、探测、重试和日志。
- 除新增 `recommend_zygote` key 外，保留 profile、PRIV1、route、凭据、waiter
  和 `kernelsnitch/` 行为。
- 保留现有 Android 进程边界和文件日志行为。
- 不修改 `LegacyProfileConverter.kt`，不创建新的 profile 传输版本。

## 进度

- [x] 对齐 Shizuku、zygote 和 W3 的执行顺序。
- [x] 在不新增运行时 mode 的前提下加入 `recommend_zygote`。
- [x] 允许两个推荐字段同时为 `1`。
- [x] 在干净的 `main@9951401` worktree 中编写双语计划。
- [x] 按 Plan 对齐实现方案。
- [x] 实现 helper 和构建集成。
- [x] 实现 native 选择和 handoff。
- [x] 添加 profile 和 host 测试。
- [x] 运行静态验证门槛。
- [x] 运行 direct 真机门禁。一次 Xiaomi 运行完成 W1/W2、跳过 W3、
      执行 zygote helper、以 `Seccomp: 0` 运行 root script，并加载 KernelSU。
- [x] 运行 Shizuku 冷启动门禁。
- [x] 在干净冷启动后重复 direct 门禁。

## 验证结果（2026-12-03）

| 检查 | 结果 |
|---|---|
| `make -C src native-host-tests` | 通过 |
| `make -C src host-attack-dataflow-test` | 通过，包含 zygote/W3 真值表和 helper 可用性 |
| 定向 Kotlin 测试（`NativeProfileDocumentTest`、`UserProfileStoreTest`、`ProfileResolverTest`） | 通过 |
| 定向 Android profile 测试 | 通过，包括重新生成的 native-document golden |
| 完整 Android 单元测试 | 共运行 91 项。`ExporterAgreementTest` 和 `ProfileMigrationEquivalenceTest` 仍是 `main@9951401` 已有的两个 fixture 失败。新增 meta 字段后重新生成 golden，`NativeDocumentEquivalenceTest` 已通过 |
| `make -C src lsprivilege` | 使用 NDK 29.0.14206865 通过 |
| `make -C src zygote-exec` | 通过，零警告，arm64 PIE |
| `make -C src lint-tidy` | 通过，零 finding |
| `./gradlew :app:assembleDebug` | 通过；APK 同时包含 `liblsprivilege.so` 和 `libzygote_exec.so` |
| `python3 tools/cmp_disasm.py <baseline> build/native/lsprivilege` | 通过。关键函数完全一致，或只报告带注解的符号/地址布局位移；`do_one_write`、`waiter_thread`、`consumer_thread`、`run_main_route_threads` 和 `do_kernel5_fake_lock_route` 的指令形状不变 |
| 真机门禁 | Xiaomi MIX Fold 3（`serial redacted`）通过。Shizuku 冷启动跳过 W3 且未调用 zygote。direct 冷启动重复完成 W1/W2、跳过 W3、执行 zygote 子进程，root script 报告 `Seccomp: 0`，并成功加载 KernelSU |

最终 debug APK 为
`build/app/outputs/apk/debug/LSPrivilege-v1.2(611)-arm64-v8a-debug.apk`，
SHA-256 为
`4dbf2e49bf569bbbd5bb903bb22b70b0de5fb7ddff7a5e99739112f25cf25b83`。

真机证据记录：

- [ZYGOTE-01 direct 门禁](device-gates/ZYGOTE-01-20261203-direct-multicast-pass.md)
- [ZYGOTE-02 Shizuku 门禁](device-gates/ZYGOTE-02-20261203-shizuku-multicast-pass.md)

### Direct 冷启动门禁通过

同一台 Xiaomi MIX Fold 3 在干净重启并解锁后，direct 运行完成了 handoff。
native 状态文件显示 `w1a`、`w1b`、`w2a`、`w2b` 全部为 `completed`，
`w3a`/`w3b`/`w3c` 保持 `not_start`。native 日志包含：

```text
child is root!
zygote handoff selected; skipping W3
handoff: zygote helper path=.../libzygote_exec.so
zygote child=26953 exec submitted
KernelSU ready
```

root script 日志包含：

```text
root script start uid=0 euid=0
seccomp=Seccomp:  0 Seccomp_filters:  0
late-load exit=0
[+] KernelSU module loaded
```

native 日志记录 direct App 进程为 `Seccomp=2`，运行 CPU 为
`main=3 consumer=4`，profile 路由为 `multicast_waiter`。运行完成后设备仍在
线，`su -c id` 在 `ksu` 上下文返回 uid 0。

最终 `versionCode 611` 构建在干净启动后需要三次尝试。第一次尝试在 `W1a`
耗尽 `prepare_kernel_page` 重试，第二次尝试在 `W1a` 导致设备重启，第三次
完成并形成最终门禁证据。这与仓库已知的 `KERNEL-PANIC-01` 可靠性约束一致。

### Shizuku 冷启动门禁通过

Shizuku 冷启动门禁使用现有 UserService 入口并保持 Zygote 开关开启。native
日志包含：

```text
no app seccomp filter (adb/shell flow); skipping W3
handoff: root shell worker pid=25677
KernelSU ready
```

日志中没有 `zygote handoff selected`，也没有
`handoff: zygote helper path`。root script 日志报告 `Seccomp: 0`，KernelSU
late-load 成功。

Xiaomi 设备在 Shizuku 授权 ADB 输入限制前需要
`persist.security.adbinput=1`。该属性在后续重启后仍然保留。

最终 `versionCode 611` 的 Shizuku 门禁同样需要三次尝试。第一次和第二次均在
攻击期间重启并断开 ADB，第三次完成并形成最终门禁证据。

### 早期失败观察

2026-12-03 在 Xiaomi MIX Fold 3（`serial redacted`，Android 16，
`5.15.194-android13-8-00019-gf4321180a397-ab15212794`）上启动 direct 门禁。
测试把会话开关设为 Zygote 开、Shizuku 关，关闭已有的“上次攻击未完成”提示，
然后通过无障碍操作点击“执行”。设备随即重启。

解锁后读取到应用日志，末尾为：

```text
PRIV_STATUS w1a in_progress
W1: SELinux attempt 1/1
[T+2548ms] heap spray done
```

`files/.lsprivilege_run_state.json` 也停在 `w1a`。因此重启发生在 W1 写入完成前、
W2 之前，也没有执行到 zygote helper。后续运行已经完成门禁，取代了这次观察。
