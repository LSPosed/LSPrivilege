[English](nothing-phone3-6.6.127-D7-COLD-APATCH-PASS.md) | 简体中文

# NOTHING3-6.6.127-D7 真机门禁：Nothing Phone 3，PASS（冷机 APatch 与 SukiSU 后处理）

app `LSPrivilege 1.2+660`（`versionCode=660`），提交 `21762049d6`、
`bf27fcfa25`，分支 `feat/oneplus-414-43499`；日期 2026-12-08。本门禁记录
第一次冷机 W2 reboot 之后的冷机 APatch 运行；同一构建随后完成完整攻击和
管理器特定后处理。另一次冷机选择 SukiSU 后也通过：`KernelSU ready`、
`u:r:ksu:s0`、`ksud` 15644、`lspd` 15749、`lsp_running=1`。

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

## SukiSU 冷机：PASS

APatch 通过后，将 app 的根管理器切换为 `SukiSU Nova`
（`com.sukisu.nova`），冷机重启。app 通过 `monkey` 启动；用
`libshizuku.so` 重新启动 Shizuku；app 显示 `Shizuku 已就绪` 与
`根管理器 com.sukisu.nova`。本次日志目录 `20261208-231322`。

攻击完成，handoff 报告的是 KernelSU，而不是 APatch：

```
[*] W2: fake cred attempt 1/15
[*] === W2: fake cred === target=0xffffff8a71954060 mode=2
[*] === W2: fake uid === target=0xffffff8b5448c5a8 mode=1
[*] child uid = 0
[+] child is root!
[*] [T+4092ms] exploit complete
[*] handoff: child=13752 alive=1 sent=1 errno=0
[+] KernelSU ready
<b> native exited code=0
```

后处理选择 SukiSU/KernelSU CLI：

```
==> post-process: mode=gki builtin=0 modules=1 lsp=1 lsp_running=1 services=1 force=1 apply=1 need=1
==> post-process: manager soft reboot (/data/adb/ksud)
```

运行后的 root 与 daemon：

```
uid=0(root) gid=0(root) groups=0(root) context=u:r:ksu:s0
kernelsu 487424 1 - Live 0x0000000000000000 (O)
root 15644 1 ... S ksud
root 15749 15708 ... S lspd
```

`session.status`：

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

这是 SukiSU 自己提供 root 的冷机，而不是 APatch root 下的
`ksud soft-reboot` 分发：`su` 域为 `u:r:ksu:s0`，加载的模块为
`kernelsu`。`lsp_running=1`，`Enforcing` 保持，无 panic。

## 有效管理器 label（app 663）

D5 的“选择的管理器”finding 已修复，且没有隐藏 APatch（选择 APatch 正是
激活路径）。`RuntimeConfig::manager_name()` 扫描 `/proc/modules`：
`kernelpatch` 报 APatch，`kernelsu` 报 KernelSU；所选 daemon 只作回退。
在同一设备上以 SukiSU root、APatch 选中但未激活验证：

```
[-] KernelSU already has root; skipping exploit
```

选择器仍显示所选包作为偏好；effective label 以及
`ready`/`already has root` 行现在使用已加载模块。

## D6 后续

D6 记录 `lsp_running=0`，原因是 app 655 使用通用
`setprop ctl.restart zygote`。app 660 将 GKI 后处理路由到所选管理器的
soft reboot（`apd` 或 `ksud`），并重新探测状态；本次 D7 冷机 APatch
确认 `lspd 25890` 与 `lsp_running=1`。

## 日志与证据

- `Download/lsprivilege-debug-log/20261208-223829/`（第一次冷机；停在 W2
  `fake cred`；设备 reboot；无 `session.status`）
- `Download/lsprivilege-debug-log/20261208-225613/lsprivilege-shizuku-0.log.txt`
  （第二次冷机 APatch；`child uid = 0`、`child is root`、`APatch ready`、
  `native exited code=0`）
- `Download/lsprivilege-debug-log/20261208-231322/lsprivilege-shizuku-0.log.txt`
  （SukiSU 冷机；`child is root`、`KernelSU ready`、`native exited code=0`）
- `/data/local/tmp/lsprivilege/session.log`
  （`force=1 apply=1 need=1`、`manager soft reboot (/data/adb/apd)`；SukiSU
  为 `manager soft reboot (/data/adb/ksud)`）
- `/data/local/tmp/lsprivilege/session.status`（上面的最终状态块）
- 实时 `pidof lspd` = 25890；`apd` = 28276。

## 边界

- 第一次 W2 reboot 未复现，不归因代码。
- SukiSU 在自己的冷机上通过（`u:r:ksu:s0`、`kernelsu` Live）；APatch 与
  SukiSU 是同一 app 660 的两次独立冷机结果。
- 32 位 ashmem compat 未测试：app 与 D2/D7 都是 arm64，本机没有 32 位
  route 客户端。`ashmem_compat_ioctl_off` 字段在 OnePlus 4.14 profile 中存在
  并通过 layout 校验，但 32 位客户端路径未执行。43499 route 仍不在
  Nothing 门禁内。
