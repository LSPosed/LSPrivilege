[English](nothing-phone3-6.6.127-D6-PATCH-PASS.md) | 简体中文

# NOTHING3-6.6.127-D6 真机门禁：Nothing Phone 3，PASS（APatch + GKI 显示全部 Magisk）

提交 `a33bc1140d`（`feat(app): show unsupported Magisk in the GKI show-all
picker`）；app `LSPrivilege 1.2+655`；分支 `feat/oneplus-414-43499`。日期
2026-12-08。本次运行前已干净重启，设备随后处于 APatch 激活状态。

## 设备与干净启动

- Nothing Phone 3，`Metroid`/`A024`，Android 17，
  `6.6.127-android15-8-gf0987337fa35-ab15756704-4k`；serial
  `00020159N000284`。
- 干净重启后，`/data/adb/apatch` 存在（adb shell 访问被拒绝），
  `/system/bin/kp` 不存在，`su -c 'ls /data/adb/modules'` 可用。因此
  APatch 管理器处于激活状态；app 包需要先 `pm enable
  org.lsposed.lsprivilege` 才能启动。
- app `1.2+655`，`force_post_process=true`，`force_attack_test` 不存在/
  false，管理器初始为 `com.sukisu.nova`。在 UI 选择器中选择 APatch 后，
  偏好变为 `me.bmax.apatch`。
- app 的 `ksu_root_owned()` 探测 `su -c 'id -u'` 与
  `/system/bin/kp -c 'id -u'`；在 Shizuku shell 中当时还读不到，因此普通
  APatch 运行在没有强制攻击的情况下继续。

## APatch 运行

未强制攻击的 APatch 运行执行了完整 6.6 攻击路径：

```
[+] child uid = 0
[+] child is root!
[*] handoff: child=28690 alive=1 sent=1 errno=0
<b> native exited code=0
[+] APatch ready
```

随后后处理以 `force=1 apply=1 need=1` 执行 `post-process: soft reboot`。
app 进程结束，`Enforcing` 保持，无 panic。重启后 `session.status`：

```
state=done
mode=gki
zygisk_builtin=0
zygisk_modules=1
lsp_module=1
lsp_running=0
enforce=Enforcing
```

四个模块（`hybrid_mount`、`im.angry.openeuicc`、`zygisk_lsposed`、
`zygisksu`）存在，但本次 soft reboot 后检查时 `lspd` 未运行；D5 运行时
`lsp_running=1`。这记录为后处理 open observation，不是 D6 失败：D6 的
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

## 日志

- `Download/lsprivilege-debug-log/20261208-193554/lsprivilege-shizuku-0.log.txt`
  （W1/W2 成功、`child is root`、`handoff`、`APatch ready`、native exit 0）
- `/data/local/tmp/lsprivilege/session.log`
  （`force=1 apply=1 need=1`、`post-process: soft reboot`）
- `/data/local/tmp/lsprivilege/session.status`（上面的状态块）
- 选择器 dump：Magisk 行 + `本设备暂不支持 Magisk`；点击不会选中。

## 边界

APatch 的 `kp` 路径本身不可用（`/system/bin/kp` 不存在）；APatch 管理器
通过其常规 daemon 生效。32 位 ashmem compat 与 43499 route 仍不在本门禁
内。APatch soft reboot 后的 `lsp_running=0` 是与 D5 结果对比的 open
postprocess observation。