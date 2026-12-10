[English](oneplus-414-app-integration-plan.md) | [简体中文](oneplus-414-app-integration-plan_ZH.md)

# OnePlus 4.14 app 接入：根管理器选择与会话后处理（2026-12-07）

状态：随 OnePlus 4.14 分支（`feat/oneplus-414-43499`）实现。
级别：L（app 控制面、AIDL 跨层契约、shell 资产；不改 wire/profile，不改攻击路径）。

## 会话路由

```mermaid
flowchart LR
  K[内核版本] -->|低于 5.10| M[Magisk 路线：zygote 伪重启]
  K -->|5.10 及以上| G[GKI 路线：管理器软重启]
  S[session.status] --> P{已启用 Zygisk provider？}
  P -->|否| C[仅显示提示]
  P -->|是| A{是否需要后处理？}
  A -->|是| T[10 秒可打断倒计时]
  A -->|否| N[不显示卡片]
```

## 动机

首次 app/Shizuku 验证已跑通利用与 Magisk/Zygisk/LSPosed 会话，但暴露出接入缺口：

- 非 GKI 内核的根管理器列表仍列 KernelSU 系管理器，却没有 Magisk，尽管本会话
  引导的是 Magisk。
- 会话日志因只按 ksud 解析而标成 `[ksu]`。
- Zygisk/LSPosed 状态只存在于 shell 脚本里，app 无法提示首次用户还需要重启
  zygote。
- 缺少强制后处理与可打断倒计时。

## 决策

### 非 GKI 标记

以 profile 的内核版本为标记：`major.minor` 低于 `5.10`（首个 GKI 分支）视为
非 GKI。这样覆盖 `4.14.190-perf+`（OnePlus 7 Pro）和未来的 4.x/5.4 profile，
不新增 wire 字段。GKI（5.10+）继续使用 KernelSU/APatch 流程并隐藏 Magisk。

### 根管理器

`ManagerScanner` 增加 `Kind`（`KERNELSU`、`APATCH`、`MAGISK`、`OTHER`）、
Magisk 包名常量与纯函数 `isNonGki(release)`。

选择器规则：

| Profile | “显示全部”前 | “显示全部”后 |
|---|---|---|
| 非 GKI | 仅 Magisk | Magisk + KernelSU 系 + 其他应用 |
| GKI | KernelSU 系/其他（无 Magisk） | 同左（Magisk 始终不显示） |

自动（`null`）在非 GKI 解析为 Magisk，在 GKI 走原有 ksud/APatch 解析；
`ManagerScanner.BUILTIN` 已列出的下游 KernelSU 分支继续保持兼容。

只有选中 Magisk 或非 GKI 自动时才安装 Magisk 会话引导；选中
KernelSU/APatch 时保留原 native handoff，不安装 `session.sh`。

### 日志标签

app 日志前缀跟随实际管理器：`[mag]`、`[ksu]`、`[apd]`。标签统一由
`ManagerScanner.managerTag` 解析，direct 与 Shizuku 两条传输共用。

### Zygisk/LSPosed 检测与后处理

root 侧状态以 shell 脚本为唯一权威：

- `zygisk-detect.sh` 根据 Magisk sqlite 的 `settings.zygisk` 与
  `/data/adb/modules`（跳过 `disable`/`remove`，要求 `zygisk/` 或
  `id=zygisksu`）设置 `builtin`、`modules`、`lsp`、`lsp_running`。
- `magisk-zygisk.sh` 复用该检测。
- `post-process.sh` 先写 `session.status`，再决定跳过或执行：
  - Magisk/非 GKI：`magisk-zygisk.sh`（zygote 重启、service 阶段、LSPosed
    bridge 重试）——**伪重启**。
  - GKI：实际加载管理器的 soft-reboot CLI（`ksud`/`apd`，按
    `/proc/modules` 选择）——**软重启**。
  - `FORCE=1` 绕过检测；`APPLY=0` 只检测/写状态。
- `session.sh` 通过 `magisk su` 调用 `post-process.sh`，让模块读取与 zygote
  重启在 magisk domain 执行。

app 在 native 退出后读取 `session.status`；若会话未写（GKI 路径），回退到一次
仅检测的后处理调用。

### UI 流程

- 成功执行后，若 Zygisk/LSPosed 缺失或 `lspd` 未运行，主界面显示后处理卡片：
  安装/启用提示 + 一个按钮：非 GKI 为 **伪重启**，GKI 为 **软重启**。
- 点击按钮启动 10 秒倒计时对话框；取消可打断且不执行。归零后运行 root 侧脚本，
  设备 UI 重启。
- 高级选项增加 **强制后处理**：每次成功执行后，即使检测为空也走同一倒计时/
  执行流程。

### 传输复用

- 在现有 `ILSPrivilegeUserService` 上新增一个方法：
  `runPostProcess(force, apply, softReboot, callback)`。
- Shizuku runner 通过共享连接 helper 复用现有 bind/callback 模式，不再重复实现
  一套 binder。
- direct 路径回退到 app 进程的 `su -c`；本设备仍以 Shizuku 为支持路径。
- `RunArtifacts` 继续拥有工作目录，并在 zygote 重启期间保留会话资产。

## 验证

- `ManagerScannerTest`/`ManagerScannerScanTest`：非 GKI 判定、Magisk kind、
  标签选择；既有扫描排序。
- `:app:testDebugUnitTest`（仅既有 3 个 golden 失败）与 `:app:assembleDebug`。
- 真机：4.14 管理器选择器在“显示全部”前只显示 Magisk；日志为 `[mag]`；
  LSPosed 未运行时出现后处理卡片；10 秒倒计时可打断；强制后处理按机型执行
  伪重启/软重启；`getenforce` 回到 Enforcing。
- 不改 native 攻击代码；`cmp_disasm` 保持此前的 PASS。

## 验证（真机，2026-12-06）

- 4.14 管理器选择器：“显示全部”前只列 **Magisk**；点开后新增
  **KernelSU-Next**（`com.rifsxd.ksunext`，通过 ksud 库识别）和其余用户应用。
  自动选择仍为 Magisk。
- 会话日志：Magisk 会话行统一为 `[mag]`（`manager: magisk`）；native 跳过行
  现在显示 `Magisk already has root; skipping exploit`。
- 首次使用卡片：停掉 `lspd` 并删除状态后，app 执行一次仅检测，写出
  `lsp_running=0`，在激活卡片上方显示“会话后处理”和
  **伪重启（重启 zygote）**。
- 倒计时：10 秒对话框出现；取消后 zygote pid 不变，脚本未执行。
- 卡片执行：第二次让倒计时走完；脚本恢复 `zn-daemon`/`lspd`、
  `zygisk_modules=1`、`lsp_module=1`、`lsp_running=1`、`bootloop=0`、
  `Enforcing`。
- 调试中发现的回归：反复重启 daemon 触发 Magisk bootloop 保护
  （bootloop=3、mode-000 `disable` 标记、模块被隐藏）。最终设计：`lspd`
  已在运行时跳过后处理；唯一需要的 daemon 重启前重置 `bootloop=0`；恢复时只
  删除 mode-000 的安全模式标记。修复后卡片执行恢复会话且 bootloop 保持 0。

## 集成审查

已复用而非重复实现：

- `ManagerScanner` 仍是包枚举、`Kind`、非 GKI 判定、选择器可见性和日志标签的
  唯一权威。
- `SessionPayloads` 负责工作目录契约；所有管理器共用公共脚本，只有 Magisk
  会话复制 Magisk 专属资产。
- `RunArtifacts` 继续拥有分离会话文件，没有第二个工作目录所有者。
- `ILSPrivilegeUserService` 只新增一个方法；Shizuku runner 在利用与后处理之间
  共用 bind/callback helper，不再复制第二套 binder。
- `zygisk-detect.sh` 同时被 `magisk-zygisk.sh` 与 `post-process.sh` source；
  状态只在一处写。
- 高级开关复用现有 preference 与 `SwitchPreference` 模式；倒计时对话框复用
  `OverlayDialog`。

剩余边界：GKI 软重启路径已实现（管理器 CLI，按 `/proc/modules` 选择）；direct app-UID 仍过不了 4.14 的 `perf_event_open` 策略门禁，本 profile
继续以 Shizuku 为支持路径。非 GKI profile 在“显示全部”后选择 KernelSU
管理器时保留 native handoff，但不属于 Magisk 会话路径；profile 推荐
Shizuku/Magisk。
