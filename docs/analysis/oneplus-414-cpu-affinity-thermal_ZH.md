[English](oneplus-414-cpu-affinity-thermal.md) | [简体中文](oneplus-414-cpu-affinity-thermal_ZH.md)

# OnePlus 4.14：CPU 对回退、热插拔与 A/B 尝试

状态：已实现 app 侧修复；A/B 无结论并停止。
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
  `SYSCHK(sched_setaffinity(...)): Invalid argument`——cpu 5 在 preflight 与
  pin 之间下线。约 3 小时冷机/攻击循环后设备过热：温度传感器读到 75 °C，
  大核热插拔，随后又上线。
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
| C（A native + 日志改写） | C1 | 0,1 回退 | PANIC（W1） |
| C | C2 | 0,1 回退 | PANIC（W1） |
| D（A native + preflight + 改写） | D | 4,5 允许 | consumer 绑核 EINVAL，exit 255，无 panic |

结论：当天 A/B 被**热插拔/过热污染**（KERNEL-PANIC-01）。B 在 4,5 上 2/2
panic 仍是警告，但在大核热插拔期间不能归因；**B 的 native 改动不发布**。

## 修复（仅 app 侧）

- `CpuAffinity`：读取 `/proc/self/status` 的 `Cpus_allowed_list`；Shizuku
  UserService 与 direct 路径都会记录，并在所选 CPU 对不在允许集合时**拒绝运行**，
  不再让 native 静默回退到 0,1。
- `4.14.190-perf+.conf` 新增
  `execution { recommended_cpus { main = 4; consumer = 5 } }`，新安装/数据丢失后
  默认使用已验证的 4,5。
- `SessionLog`：Magisk 会话下，用户可见的
  `[-] temporary root ready; KernelSU module load pending` 改写为
  `[mag] temporary root ready; Magisk session handed off`。只是显示修正；
  native 探测/时序不变（删除探测就是 B 改动，需等待干净的 A/B）。

测试：app 单测 110 个，仅 3 个既有 golden 失败；`CpuAffinityTest`、
`SessionLogTest` 通过。

## 已知问题 / 待办

- **运行中热插拔**：preflight 通过后，钉住的大核仍可能因过热下线，导致 EINVAL
  或 W1 失败。重载后不要立即运行，并关注温度；native 对核消失的硬失败是后续项。
- **native 静默回退**仍在 `RuntimeConfig::apply_profile`；app preflight 拦住了
  常见路径，但长期应由 native 硬失败（需在设备稳定后做 native A/B）。
- **B（非 GKI 完全不走 KernelSU）**不发布；需要在冷却、空闲、同构建冷机上做
  A vs B 多次 A/B 才能落地。期间 app 日志已不再显示误导性的 KSU 行。
- OnePlus 会话仅限运行时；今天的 panic 后设备回到 stock 启动、`Enforcing`，
  模块仍是用户禁用状态。
