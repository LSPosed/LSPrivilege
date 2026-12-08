[English](nothing-phone3-6.6.127-D7-COLD-APATCH-PASS.md) | 简体中文

# NOTHING3-6.6.127-D7 真机门禁：Nothing Phone 3，PASS（冷机 APatch 后处理；SukiSU 待测）

app `LSPrivilege 1.2+660`（`versionCode=660`），提交 `21762049d6`、
`bf27fcfa25`，分支 `feat/oneplus-414-43499`；日期 2026-12-08。本门禁记录
第一次冷机 W2 reboot 之后的冷机 APatch 运行；同一构建随后完成完整攻击和
管理器特定后处理。SukiSU 仍待测，因为本次启动的 root 提供者是 APatch，
不是 SukiSU。

## 设备与运行状态

- Nothing Phone 3，`Metroid`/`A024`，Android 17，
  `6.6.127-android15-8-gf0987337fa35-ab15756704-4k`；serial
  `00020159N000284`。
- app 660 已安装；第一次重启后包需要重新启用
  （`pm enable org.lsposed.lsprivilege`）。直接
  `am start -n org.lsposed.lsprivilege/.ui.MainActivity` 仍返回
  `Error type 3`；改用
  `monkey -p org.lsposed.lsprivilege -c android.intent.category.LAUNCHER 1`
  成功拉起 `MainActivity`
  （`topResumedActivity=.../.ui.MainActivity`）。
- app 中选择的根管理器：`me.bmax.apatch`；`force_post_process=true`；
  Shizuku UserService 已就绪（`shizuku_server` pid 6004）。
- Zygisk/LSPosed 模块已启用（`zygisk_modules=1`、`lsp_module=1`），
  因此后处理预期会 soft reboot 并重新探测。

## 第一次冷机：W2 reboot，未复现

第一次冷机 APatch 使用日志目录 `20261208-223829`。它通过 W1 并进入 W2：

```
[*] W1: SELinux byte fix attempt 1/15
[+] SELinux permissive
[*] W2: fake cred attempt 1/15
[*] === W2: fake cred === target=...
[+] stage  target=... mode=fake attempt=1
```

随后设备从 adb 掉线。重新连接后 `uptime` 为 0 分钟，boot reason 为
`reboot`；没有 `session.status`，后处理未执行。

按项目的 `KERNEL-PANIC-01` 约定，单次 reboot 不能作为代码判定。同一
app 构建在重启后复跑并通过（见下），因此第一次事件记录为
**未复现的环境/时序事件**，不是冷机 APatch 失败。

## 第二次冷机：PASS

日志目录 `20261208-225613`。攻击完成 W1/W2，因 child 没有 seccomp
filter 跳过 W3，完成 handoff，并报告 APatch ready：

```
[+] SELinux permissive
[*] W2: fake cred attempt 1/15
[*] === W2: fake cred === target=0xffffff88d50a5320 mode=2
[*] === W2: fake uid === target=0xffffff803a185628 mode=1
[*] child uid = 0
[+] child is root!
[*] [T+3816ms] exploit complete
[*] handoff: child=23957 alive=1 sent=1 errno=0
<b> native exited code=0
[+] APatch ready
```

后处理选择 APatch CLI，而不是通用 `setprop` 回退：

```
==> post-process: mode=gki builtin=0 modules=1 lsp=1 lsp_running=0 services=1 force=0 apply=0 need=1
==> post-process: mode=gki builtin=0 modules=1 lsp=1 lsp_running=0 services=1 force=1 apply=1 need=1
==> post-process: manager soft reboot (/data/adb/apd)
```

管理器 soft reboot 后 app 重新探测并写入最终状态：

```
state=done
mode=gki
magisk=
zygisk_builtin=0
zygisk_modules=1
lsp_module=1
lsp_running=1
enforce=Enforcing
```

运行后的实时进程：

```
root  25890  25849  ... S lspd
root  28276      1  ... S apd
```

`lspd` 正在运行，`lsp_running=1`，`Enforcing` 保持，没有 panic。这关闭了
D6 中冷机 APatch 路径的 `lsp_running=0` 通用 soft reboot 缺口：app 660
使用 `/data/adb/apd soft-reboot`，等待 `lspd`，之后重新执行
`detect_zygisk_state` / `write_status`。

## SukiSU：待测，不计入 PASS

`com.sukisu.nova` 已安装，`/data/adb/ksud` 报告
`ksud 3.0.0 (uapi: 6)`，但本次启动的 root 是 APatch：`su -c id` 返回
`context=u:r:magisk:s0`，且 `apd` 在运行。在这个状态下选中 SukiSU 运行
app，只会以 APatch root 分发 `/data/adb/ksud soft-reboot`；这不是
SukiSU 自己提供 root 的冷机。

SukiSU D7 需要 SukiSU 自己提供 root 的冷机状态；本门禁没有该状态，因此
SukiSU 记为 **待测**，不计为 PASS。

## D6 后续

D6 记录 `lsp_running=0`，原因是 app 655 使用通用
`setprop ctl.restart zygote`。app 660 将 GKI 后处理路由到所选管理器的
soft reboot（`apd` 或 `ksud`），并重新探测状态；本次 D7 冷机 APatch
确认 `lspd 25890` 与 `lsp_running=1`。

## 日志与证据

- `Download/lsprivilege-debug-log/20261208-223829/`（第一次冷机；停在 W2
  `fake cred`；设备 reboot；无 `session.status`）
- `Download/lsprivilege-debug-log/20261208-225613/lsprivilege-shizuku-0.log.txt`
  （第二次冷机；`child uid = 0`、`child is root`、`APatch ready`、
  `native exited code=0`）
- `/data/local/tmp/lsprivilege/session.log`
  （`force=1 apply=1 need=1`、`manager soft reboot (/data/adb/apd)`）
- `/data/local/tmp/lsprivilege/session.status`（上面的最终状态块）
- 实时 `pidof lspd` = 25890；`apd` = 28276。

## 边界

- 第一次 W2 reboot 未复现，不归因代码。
- SukiSU 待测；需要它自己的 root 冷机。
- 32 位 ashmem compat 与 43499 route 仍不在 Nothing 门禁内，范围与之前
  一致。
