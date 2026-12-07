[English](oneplus-7-pro-4.14-D2-PASS.md) | 简体中文

# ONEPLUS-414-D2 真机门禁：OnePlus 7 Pro 4.14 最终审查修复 app + C，PASS

提交 `ec00a658`（`test(profile): refresh the stale exporter and legacy fixtures`），
native `20b0646a`（`fix(native): satisfy clang-tidy optional access`）；分支
`feat/oneplus-414-43499`。App 构建 `LSPrivilege 1.2+648`，构建时间
2026-12-08 04:35。本门禁覆盖最终审查修复二进制，不是早期 D1。

## 设备与入口

- OnePlus 7 Pro `GM1910`，Android 11，`uname -r` `4.14.190-perf+`，bootloader
  锁定，serial `82c9e320`。
- 每次运行前冷机启动：`sys.boot_completed=1`、`Enforcing`，无
  `magiskd`/`lspd`，CPU 4/5 在线。
- 入口：app → Shizuku UserService，uid 2000，`Seccomp: 0`，SELinux
  `u:r:shell:s0`；CPU 对 4/5；模块由用户禁用；未开启强制攻击。
- 审查修复包含 C marker 等待、完整 W2 凭据探测、`0xd8a380` compat 偏移、
  app 运行/状态 guard，以及会话脚本 fail-safe 路径。

## 结果

三次冷机运行全部通过：

| 运行 | 日志目录 | main/consumer | W2 | native | C handoff | panic |
|---|---|---|---|---|---|---|
| 1 | `20261208-043820` | 4 / 5 | `0/0/0 0/0/0 securebits=0 caps=ffffffffffffffff` | exit 0 | `Magisk session settled; KernelSU probe skipped` | 无 |
| 2 | `20261208-044103` | 4 / 5 | 同上 | exit 0 | 同上 | 无 |
| 3 | `20261208-044329` | 4 / 5 | 同上 | exit 0 | 同上 | 无 |

每次日志都包含 `child is root with full credentials!`、
`==> session: done enforce=Enforcing`，`getenforce=Enforcing`。无
`kernel_panic`；每次冷启动后 `sys.boot.reason` 保持正常 `reboot,shell`。
app 的 `session.status` 为本次新文件（`state=done`、`mode=magisk`）。

## 日志

- `Download/lsprivilege-debug-log/20261208-043820/lsprivilege-shizuku-0.log`
- `Download/lsprivilege-debug-log/20261208-044103/lsprivilege-shizuku-0.log`
- `Download/lsprivilege-debug-log/20261208-044329/lsprivilege-shizuku-0.log`

每个目录还包含 `profile.conf` 与 `profile.bin`，记录解析后的 4.14 profile
和送入 native 的 PRIV1 v2 字节。

## 改动说明

本门禁端到端验证最终审查修复：layout 单次发布与完整凭据回读、KASLR/几何
校验、C 会话 marker 等待、app 状态/操作 guard、fail-safe 会话脚本，以及
刷新后的 profile fixtures。设备运行前 `:app:testDebugUnitTest`、
`:profile-core:test`、`make -C src lint-tidy`、NDK 构建和 `cmp_disasm`
均为绿色；x86 host `tcp_zerocopy_route_test` 的 `yield` 失败仍是既有宿主
限制。

本门禁未覆盖：32 位 `ashmem` compat 回调、APatch `kp`、GKI 内核，以及
启用模块的会话。这些是明确边界，不是已验证声明。