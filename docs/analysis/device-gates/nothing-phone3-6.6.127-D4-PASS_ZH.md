[English](nothing-phone3-6.6.127-D4-PASS.md) | 简体中文

# NOTHING3-6.6.127-D4 真机门禁：Nothing Phone 3，PASS（GKI 冒烟）

提交 `58337bd7`（`fix(native): keep the 98260 ptimer W2 uid protocol`）；app
`LSPrivilege 1.2+649`，由 D4 98260 修复构建；分支
`feat/oneplus-414-43499`。日期 2026-12-08。这是现有 6.6 route 的单次 GKI
冒烟，不是 3 次门禁，也不是 4.14 C 结果。

## 设备与入口

- Nothing Phone 3，product `Metroid`，model `A024`，Android 17，
  `uname -r` `6.6.127-android15-8-gf0987337fa35-ab15756704-4k`；serial
  `00020159N000284`。
- D3 重启后的冷机：`sys.boot_completed=1`、`Enforcing`，boot reason
  `reboot,shell`；无 `ksud`/`apd` 进程。
- app profile `6.6.127` 受支持；根管理器 `com.sukisu.nova`；CPU 对
  `2,3`；Shizuku `已就绪`；app 安全模式开关保持默认（关闭）。设备模块
  存在；D5 单独记录启用模块后的后处理。未开启强制攻击。

## 结果

D4 运行通过：

- `W1: SELinux byte fix` 写入 `SELinux permissive`；`W1b:
  panic_on_warn=0, no write`。
- `W2: fake cred` 后 `W2: fake uid` 完成；ptimer child 返回
  `child uid = 0`；`child is root!`。
- `no seccomp filter; skipping W3`（Shizuku shell 入口没有 seccomp filter，
  此路径 W3 不适用）。
- `exploit complete`；`handoff: child=28213 alive=1 sent=1 errno=0`；
  `native exited code=0`；`KernelSU ready`。
- `getenforce=Enforcing`；`sys.boot.reason=reboot,shell`；无 panic。
- app 保持存活，设备可用。

日志 `20261208-165253/lsprivilege-shizuku-0.log.txt`（121 行）包含
W1/W2/handoff 标记，无 error 行。

## handoff 后证据

设备保持运行后状态，直接查询 root shell：

```
su -c id
uid=0(root) gid=0(root) groups=0(root) context=u:r:ksu:s0
grep -i kernelsu /proc/modules
kernelsu 487424 0 - Live 0x0000000000000000 (O)
su -c id
uid=0(root) gid=0(root) groups=0(root) context=u:r:ksu:s0
getenforce
Enforcing
uptime
 17:17:46 up 37 min, 0 users, load average: 7.77, 6.77, 6.05
sys.boot.reason
reboot,shell
```

第二次 `su` 证明 root shell 稳定，不是一次性竞态产物；KernelSU 模块为
Live，SELinux 为 enforcing。

## 日志

- `Download/lsprivilege-debug-log/20261208-165253/lsprivilege-shizuku-0.log.txt`
- 同目录包含 6.6.127 profile 的 `profile.conf` 与 `profile.bin`。

## 改动说明

98260 ptimer child 写 4 字节 uid；其 backend 使用 uid-only 的
`verify_w2_uid_stage`。4.14 sigreturn 与 43499 的 child 发送 40 字节
`W2Probe`，继续使用完整 W2 校验。D2/D3 失败历史见
`nothing-phone3-6.6.127-D2-FAIL_ZH.md`。

本次运行前的静态检查：NDK 构建零告警；`cmp_disasm` 六个 4.14 函数 PASS；
`make -C src lint-tidy` 0；`:app:testDebugUnitTest` 与
`:profile-core:test` 全绿；route host 测试通过。x86 全套
`native-host-tests` 仍被既有 `tcp_zerocopy_route_test` 的 `yield` 指令
阻断；排除该目标后，其余 host 测试全部构建并运行通过。两个 host warning
是既有的 `profile/binary.cpp` 未用参数告警，不是本次引入。

## 边界

这是单次 GKI 冒烟，不是三次冷机。它不覆盖 APatch `kp`、6.6.127 之外的
GKI route，或 32 位 ashmem compat。启用模块后处理由 D5 单独覆盖；4.14 C
结果仍是独立的 D2 门禁。