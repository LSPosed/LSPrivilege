[English](nothing-phone3-6.6.127-D2-FAIL.md) | 简体中文

# NOTHING3-6.6.127-D2/D3 真机门禁：Nothing Phone 3，FAIL（W2 协议），由 D4 解决

提交 `ec00a658`（app `1.2+648`/`1.2+649`）；native 在 `58337bd7` 之前；
分支 `feat/oneplus-414-43499`（当前 LSPrivilege 分支，不是
`other/Nothing3_6.6.127_Jailbreak/`）。日期 2026-12-08。这两次失败记录
Nothing 冒烟发现的 W2 协议不匹配，作为历史保留。D4 通过记录见
`nothing-phone3-6.6.127-D4-PASS_ZH.md`。

## 设备与入口

- Nothing Phone 3，product `Metroid`，model `A024`，Android 17，
  `uname -r` `6.6.127-android15-8-gf0987337fa35-ab15756704-4k`；serial
  `00020159N000284`。
- 冷机启动；`sys.boot_completed=1`、`Enforcing`；无 `ksud`/`apd` 进程。
- app 识别 6.6.127 profile 为受支持；根管理器 `com.sukisu.nova`；CPU 对
  `2,3`；Shizuku `已就绪`；模块由用户禁用。

## D2（app 648）结果

共享的完整凭据 `victim::verify_w2_stage` 读取 40 字节 `W2Probe`，但 98260
的 ptimer child（`route/posix_timer/posix_timer_cred.c`）仍只写 4 字节 uid。
日志 `20261208-155639/lsprivilege-shizuku-0.log.txt`（354 行）显示：

- `W1: SELinux byte fix`、`SELinux permissive`；
- `W2: fake cred` 与 `W2: fake uid` 重试；
- `child credential read timed out (3s); child silent` 持续到 W2 第 15/15 次；
- 没有 `child is root`、没有 handoff、没有 `native exited`；
- 挂起期间 `getenforce=Permissive`。

操作者重启以恢复 permissive。boot reason 为 `reboot`（不是
`kernel_panic`）；`/sys/fs/pstore` 返回 `Permission denied`，没有 pstore
证据。app 日志也没有 panic 行。

## D3（app 649）结果

中间尝试把 ptimer child 升级为发送 40 字节 `W2Probe`。共享完整校验器读到了
真实植入凭据：

```
child ids=0/0/988636640 0/0/4294967179 securebits=0 caps=0000000000000000
```

suid 与 sgid 没有归零；探测报告 `cap_effective=0`。credential 模板植入
`caps_value=-1`，因此 caps=0 是探测/修复的缺口，不能证明该 route 没有
capabilities。完整校验器拒绝每次尝试；无 root、无 handoff。日志
`20261208-163729`；设备重启恢复 `Enforcing`。

98260 的 W2 请求是 fake uid 写入；uid-only 才是它的契约。把完整凭据
校验套到该 route 是错误的。完整校验仍用于发送 40 字节探测的 4.14
sigreturn 与 43499 child。开放项：若 98260 将来需要完整凭据一致，需要把
修复扩展到 8 字节 uid/gid 之外并修正 capability 回读；不属于本门禁。

## 解决

D4（`nothing-phone3-6.6.127-D4-PASS_ZH.md`，app `1.2+649`，native
`58337bd7`）对 ptimer child 保留 uid-only 校验，并恢复 4 字节 `'C'` 响应。
4.14 sigreturn 与 43499 的 child 发送 40 字节，继续使用完整 W2 校验。
Nothing D4 冒烟随后记录 `child uid = 0`、`child is root!`、
`native exited code=0`、`KernelSU ready`，`Enforcing`。

## 日志

- `Download/lsprivilege-debug-log/20261208-155639`（D2；354 行）
- `Download/lsprivilege-debug-log/20261208-163729`（D3）
- `Download/lsprivilege-debug-log/20261208-165253`（D4 PASS）

## 边界

本记录不验证 APatch `kp`、启用模块或 32 位 ashmem compat。4.14 D2 门禁
仍是独立的 OnePlus 结果。