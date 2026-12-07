[English](oneplus-414-cpu-affinity-thermal.md) | [简体中文](oneplus-414-cpu-affinity-thermal_ZH.md)

# OnePlus 4.14：CPU 对回退、核心下线与 A/B 结果

状态：C 已发布——A/B/C 完成（A 3/3 PASS、B 3/3 panic 被拒绝、C 在 4/5 上 3/3 PASS，无 KSU）；native 对不可用 CPU 对改为硬失败。
日期：2026-12-06；分支 `feat/oneplus-414-43499`。

## 现象

测试中 app 数据丢失后，UI 显示“4,5 · 2.42 GHz”的运行实际用了 **0,1**。
4.14 链路只对 4,5 大核对验证过；0,1 会 `sched_setaffinity` EINVAL 或 panic。
最初怀疑为内核构建回归，因此对“Magisk 会话跳过 KernelSU 探测”做了冷机 A/B。

## 证据

- A1 native 日志：`main thread running on cpu=4`、`consumer ... cpu=5`。
- C1/C2 日志：`[-] profile cores 4/5 not in allowed cpuset`，随后
  `selected_cpus.main=0`、`consumer=1`——UserService 进程的 cpuset 排除了大核，
  native 的 `RuntimeConfig` 静默回退。
- D 运行：preflight 记录 `allowed_cpus=0,1,2,3,4,5,6,7` 且 main 钉在 4，随后
  consumer 钉 5 时
  `SYSCHK(sched_setaffinity(...)): Invalid argument`——有核在 preflight 与
  pin 之间下线。`75000` 是 LMH DCVS 的**阈值**，不是实测温度：冷却后检查
  CPU 区约 33 °C，电池 26 °C。
- A1/B1/C1/C2 的 `profile.conf` sidecar 完全相同（recommended 0/1 +
  selected 4/5）；picker/profile 合并本身不是问题。

## A/B 矩阵（冷机、模块禁用）

| 构建 | 入口 | CPU 对 | 结果 |
|---|---|---|---|
| A（保留 KSU 探测） | app 14:49 | 4,5 | PASS |
| A | app A1 | 4,5 | PASS |
| A | CLI CA1 | 4,5 | PASS |
| B（跳过 KSU） | app 14:57（强制测试） | 4,5 | PANIC（W1） |
| B | app 15:02 | 未知 | PANIC（日志 0 字节） |
| B | app B1 | 4,5 | PANIC（W1） |
| B | CLI CB1（冷却后） | 4,5 | native EXIT 0，handoff 后设备 PANIC |
| C | app 冷机 12:21 / 12:26 / 12:32 | 4,5 | PASS ×3；`main=4 consumer=5`、`handoff: Magisk session settled; KernelSU probe skipped`、无 KSU |
| C（A native + 日志改写） | C1 | 0,1 回退 | PANIC（W1） |
| C | C2 | 0,1 回退 | PANIC（W1） |
| D（A native + preflight + 改写） | D | 4,5 允许 | consumer 绑核 EINVAL，exit 255，无 panic |

结论：B 现在在验证过的 4,5 对上 **3/3 panic**，包括一次冷却后的 CLI：native
exit 0 后设备以 `kernel_panic,fatal_exception` 重启。提前返回的“跳过 KSU
探测”改变了 handoff 时序，**不安全，不发布**。C 保留等待但不探测 KSU：
Magisk 会话轮询本次日志的 `session: done` **且** `enforce=Enforcing`，保持完整
post-dispatch 预算后再 Done；marker 超时回退 A 的原探测（最坏情况=A）。C 冷机
app 3/3 PASS。C1/C2 的 0,1 回退已单独拦住：native `apply_profile` 在选定
CPU 对不在 native cpuset 时直接失败。

## 修复（仅 app 侧）

- `CpuAffinity`：读取 `/proc/self/status` 的 `Cpus_allowed_list`；Shizuku
  UserService 与 direct 路径都会记录，并在所选 CPU 对不在允许集合时**拒绝运行**，
  不再让 native 静默回退到 0,1。
- `4.14.190-perf+.conf` 新增
  `execution { recommended_cpus { main = 4; consumer = 5 } }`，新安装/数据丢失后
  默认使用已验证的 4,5。
- `SessionLog`：Magisk 会话下，用户可见的
  `[-] temporary root ready; KernelSU module load pending` 改写为
  `[mag] temporary root ready; Magisk session handed off`。已发布的 C 路线在
  Done 前等待会话 marker；native `apply_profile` 现在拒绝不可用的 CPU 对，
  不再静默回退 0/1。

测试：app 单测 110 个，仅 3 个既有 golden 失败；`CpuAffinityTest`、
`SessionLogTest` 通过。

## 已知问题 / 待办

- **运行中下线**：preflight 通过后，钉住的核仍可能下线，导致 EINVAL/W1 失败。
  不要连续运行；native 对核消失的硬失败是后续项。`lmh-dcvs` 的 75 是阈值，
  不是温度读数。
- **native 硬失败**：选定 CPU 对不在 native cpuset 时 `apply_profile`
  直接返回 -1；app preflight 仍是早期拦截。
- **B（非 GKI 完全不走 KernelSU）**按现有证据拒绝：4,5 上 3/3 panic，包含
  冷却后的 CLI。已发布的 **C** 保留等待但不探测 KSU：等 Magisk 会话 marker、
  保持完整预算，marker 不出现则回退 A 的探测。app 日志已不再显示误导性的
  KSU 行。
- OnePlus 会话仅限运行时；今天的 panic 后设备回到 stock 启动、`Enforcing`，
  模块仍是用户禁用状态。
