[English](nothing-phone3-6.6.127-D6-PATCH-PASS.md) | 简体中文

# NOTHING3-6.6.127-D6 真机门禁：Nothing Phone 3，PASS（APatch 攻击 + GKI 显示全部 Magisk）

提交 `a33bc1140d`（`feat(app): show unsupported Magisk in the GKI show-all
picker`）；app `LSPrivilege 1.2+655`；分支 `feat/oneplus-414-43499`。日期
2026-12-08。本次运行前干净重启。启动时 APatch 状态存在，但没有可用的
root；未强制攻击正常执行，handoff 后建立 root。

## 设备与干净启动

- Nothing Phone 3，`Metroid`/`A024`，Android 17，
  `6.6.127-android15-8-gf0987337fa35-ab15756704-4k`；serial
  `00020159N000284`；boot reason `reboot,shell`；CPU 对 `2,3`
  （main=2，consumer=3），`allowed_cpus=0..7`；Shizuku UserService
  `uid=2000`，`Seccomp=0`。
- 干净重启后：`/data/adb/apatch` 存在（adb shell 访问被拒绝），
  `/system/bin/kp` 不存在，adb shell 中 `su` **找不到**。此时没有可用的
  root 会话。
- app `1.2+655` 启动前需要重新启用
  （`pm enable org.lsposed.lsprivilege`）。`force_post_process=true`，
  `force_attack_test` 不存在/false，管理器初始为 `com.sukisu.nova`；在
  UI 选择器中选择 APatch 后偏好变为 `me.bmax.apatch`。
- app 的 `ksu_root_owned()` 探测 `su -c 'id -u'` 与
  `/system/bin/kp -c 'id -u'`；启动时两者都失败，因此普通 APatch 运行
  在没有强制攻击的情况下继续。

## APatch 运行

未强制攻击的 APatch 运行执行了完整 6.6 攻击路径。W1 达到
`[+] SELinux permissive`；W2 产生 root child；因为 child 没有 seccomp
filter，W3 被跳过：

```
[*] W1: SELinux byte fix attempt 1/15
[+] SELinux permissive
[*] W2: fake cred attempt 1/15
[*] === W2: fake uid === target=0xffffff8ab0083a48 mode=1
[*] child uid = 0
[+] child is root!
[*] [T+4009ms] exploit complete
[*] handoff: child=28690 alive=1 sent=1 errno=0
<b> native exited code=0
[+] APatch ready
```

日志为 `20261208-193554/lsprivilege-shizuku-0.log.txt`，118 行，包含
W1/W2、`child is root`、`handoff` 与 `APatch ready`。随后后处理以
`force=1 apply=1 need=1` 执行 `post-process: soft reboot`。app 进程结束，
`Enforcing` 保持，无 panic。重启后 `session.status`：

```
state=done
mode=gki
zygisk_builtin=0
zygisk_modules=1
lsp_module=1
lsp_running=0
enforce=Enforcing
```

## 运行后的 root 提供者

handoff 后同一 shell：

```
uid=0(root) gid=0(root) groups=0(root) context=u:r:magisk:s0
kernelpatch 98304 0 - Live 0x0000000000000000 (O)
 20:04:16 up 39 min,  0 users,  load average: 3.17, 3.10, 3.22
```

`/system/bin/su` 现在存在；`/system/bin/kp` 仍不存在。没有 `apd` 或
`lspd` 进程。因此 root 来自已加载的 KernelPatch 模块与 sucompat，不是
`apd` daemon；APatch `kp` 路径未执行。

四个模块（`hybrid_mount`、`im.angry.openeuicc`、`zygisk_lsposed`、
`zygisksu`）存在，但本次 soft reboot 后检查时 `lspd` 未运行；D5 运行时
`lsp_running=1`。记录为后处理 open observation，不是 D6 失败：D6 的
门禁是 APatch 攻击与 handoff，GKI soft reboot 已执行。

## GKI 显示全部 Magisk

点击 `显示全部应用` 后：

```
Magisk
本设备暂不支持 Magisk
```

该行灰显且不可选；点击后选择器保持打开，没有选中任何项；ViewModel 的
guard 也会拒绝 GKI 上的 Magisk 选择。选择器仍列出 `APatch`、
`KernelSU`、`SukiSU Nova` 和任意应用。符合要求：在 GKI 上显示 Magisk
为暂不支持，但不执行。

## 日志与证据

- `Download/lsprivilege-debug-log/20261208-193554/lsprivilege-shizuku-0.log.txt`
  （118 行；W1/W1b 位于第 78-90 行，含 `SELinux permissive`、W2、
  `child is root`、`handoff`、`APatch ready`、native exit 0）
- `/data/local/tmp/lsprivilege/session.log`
  （`force=1 apply=1 need=1`、`post-process: soft reboot`）
- `/data/local/tmp/lsprivilege/session.status`（上面的状态块）
- 选择器 dump：Magisk 行 + `本设备暂不支持 Magisk`；点击不会选中。
- 运行后：`su -c id` = `u:r:magisk:s0`；`/proc/modules` 中 `kernelpatch`
  `Live`；`/system/bin/su` 存在，`/system/bin/kp` 不存在；无
  `apd`/`lspd`。

## 边界

APatch `kp` 路径不可用（`/system/bin/kp` 不存在）；root 来自已加载的
KernelPatch 模块与 sucompat。32 位 ashmem compat 与 43499 route 仍不在
本门禁内。APatch soft reboot 后的 `lsp_running=0` 是与 D5 结果对比的
open postprocess observation。