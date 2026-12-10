[English](oneplus-7-pro-4.14-followup-C-PASS.md) | [简体中文](oneplus-7-pro-4.14-followup-C-PASS_ZH.md)

# ONEPLUS-414-FOLLOWUP-C 真机门禁：route、Magisk 会话、root_access，PASS

提交 `71ead405` 加 follow-up 工作树（2026-12-09）。候选 native sha256
`e306a1c1b5baf4cbae803c2f6c0e80df4c02619f3c8c77c4b32fe899147daf15`
（`build/native-verify/lsprivilege`；同一文件已作为 `liblsprivilege.so` 打包进
debug APK）。

## 设备与入口

- OnePlus 7 Pro `GM1910`，Android 11，`uname -r` `4.14.190-perf+`，
  SELinux `Enforcing`，`sys.boot_completed=1`。
- 门禁 1 为冷机：`uptime` 37 秒。门禁 2 在同一启动的稍后阶段、Magisk 引导后执行。
- 入口：`adb shell`，uid 2000，`u:r:shell:s0`，`Seccomp: 0`，
  `/proc/modules` 无 `kernelsu` 行，开始时 `magiskd` 未运行。
- Profile：`build/kernel-profiles/4.14.190-perf+.bin`（23 字段 sigreturn 节）。

## 门禁 1 — CLI route（冷机，无 manager 参数）

命令：

```sh
cd /data/local/tmp/gate-home
LSPRIVILEGE_HOME=/data/local/tmp/gate-home \
LSPRIVILEGE_KSU_LOG=/data/local/tmp/gate-home/gate.log \
TMPDIR=/data/local/tmp/gate-home \
./lsprivilege --load-prebuilt-profile /data/local/tmp/gate-home/profile.bin
```

结果：

- `[+] sigreturn slide=...`、`[+] sigreturn channel fd=3`。
- `[+] SELinux permissive`；W2 `child ids=0/0/0 0/0/0 securebits=0 caps=ffffffffffffffff`。
- `[+] child is root with full credentials!`；`exploit complete`。
- `handoff: root shell worker pid=14556`，无 panic；运行后 `getenforce` 仍为
  `Enforcing`。
- `gate.log`：`[*] session start ... enforce=Permissive`，随后是新标记
  `[*] session: done enforce=Enforcing`。标记修复端到端生效。
- route 为 `sigreturn_stack`；入口是 adb/shell，所以 W3 跳过
  （`no app seccomp filter`）。

## 门禁 2 — Magisk 会话（同一启动，设置 manager 参数）

Payload：当前 `app/src/main/assets/session/*.sh` 推送到
`/data/local/tmp/gate-home`；`setup.sh` 复制为 `session.sh`；Magisk 二进制与
库来自已安装 Magisk APK。

命令追加 `--manager-package com.topjohnwu.magisk`。

结果：

- `[+] sigreturn slide=...`；W1 permissive；W2 `child is root with full
  credentials!`；handoff `sent=1`。
- `[*] handoff: Magisk session settled; KernelSU probe skipped` ——
  `session: done` + `enforce=Enforcing` settle 路径成功。
- `gate2.log`：`magisk: start uid=0 enforce=Permissive`、
  `magisk: ready version=31.1:MAGISK:R enforce=Enforcing`、
  `post-process: mode=magisk builtin=0 modules=0 lsp=0 lsp_running=0
  services=0 force=0 apply=1 need=0`、`session: done enforce=Enforcing`。
- `session.status`：`state=done`、`mode=magisk`、`magisk=31.1:MAGISK:R`、
  `zygisk_builtin=0`、`zygisk_modules=0`、`lsp_module=0`、`lsp_running=0`、
  `enforce=Enforcing`。
- 设备存活；`magiskd` 进程存在；无 panic。

## root_access 再门禁

- 会话 `magisk-seed.sh` 不含 `root_access` 写入（只有 per-uid 策略）；
  `gate2.log` 也没有 `root_access` 行。
- 之前运行留下的 DB 值仍为 `root_access=3`；follow-up 不再改写它。
- shell uid 2000 的 per-uid 策略存在（`uid=2000|policy=2`）。
- shell 下 `/debug_ramdisk/magisk su -c id` 返回 uid 0。
- `run-as org.lsposed.lsprivilege /debug_ramdisk/magisk su -c id` 返回 uid 0，
  说明移除全局授权后 app-uid 后处理传输仍可用。

## App direct 运行（记录，非门禁）

安装带候选 native 的 debug APK 后，在关闭 Shizuku 的 app-uid direct 模式下，
运行失败于 `[-] slide perf open errno=13` /
`sigreturn KASLR slide leak failed`。这是已记录的直接模式限制
（SELinux/perf_event_paranoid）；profile 保持 `recommend_shizuku=1`。由于该冷启动
没有运行 Shizuku server，app 的后处理卡片/倒计时路径未在真机执行。

## 确认弹窗改动后的复跑（2026-12-09，detect-only）

改为确认弹窗后，`setup.sh` 以 `APPLY=0` 调用 `post-process.sh`：会话脚本只写
`session.status`，不得重启 zygote；实际应用由用户在 app 中确认后执行。

- 该构建的第一次冷机尝试在 `exploit start` 之后、会话脚本写日志之前重启。
  按 `KERNEL-PANIC-01` 规则，先做同构建冷机复跑，而不是直接归因于改动。
- 复跑 PASS（冷启动，uptime 37 秒）：`gate5.log`
  `post-process: mode=magisk ... force=0 apply=0 need=1` 与
  `session: done enforce=Enforcing`。
- `session.status`：`state=done mode=magisk zygisk_modules=1 lsp_module=1
  lsp_running=0 enforce=Enforcing`。
- 运行前后 `zygote64`/`zygote` pid 均为 809/810（未重启）；`magiskd` 11769；
  `Enforcing`；`handoff: Magisk session settled; KernelSU probe skipped`。
- app 的确认弹窗本身未在真机执行（Shizuku server 未运行）；由 Kotlin 测试与
  debug APK 构建覆盖。

- 弹窗“立即执行”对应的 on-demand apply 已用
  `/debug_ramdisk/magisk su` 执行 `MODE=magisk FORCE=0 APPLY=1 sh
  post-process.sh`：`gate6.log` 显示 `apply=1 need=1` 与 zygisk 阶段；
  `zygote64`/`zygote` 由 809/810 变为 17001/17002，`lspd` 15790 启动，
  `session.status` 为 `lsp_running=1`、`Enforcing`。
  由于 magiskd 在自己的 su 调用期间重启，`magisk su` 客户端返回 255 与
  `failed to fill whole buffer`；因此 app 以 `session.status` 为结果权威，
  不再把该退出码当作失败。

## GKI 管理器软重启测试（2026-12-10）

- Nothing 初始状态：Zygisk Next 是 live provider
  （`ksud zygisk info` `{"id":"zygisksu",...,"state":"running"}`），SukiSU
  内置为 `enabled:false`。在该状态下用管理器 CLI 执行 FORCE=1 后处理，
  设备重启进 recovery；恢复后 `_a` slot 无 root（`su` 不存在、
  `/proc/modules` 无 `kernelsu`、SukiSU 管理器显示 `未安装`）。
- 通过 Shizuku 用 LSPrivilege 重新 root（`child is root!`、`kernelsu` 已加载、
  `su` uid 0）。
- 内置测试：`ksud module disable zygisksu`，再
  `ksud zygisk switch builtin`；`ksud zygisk info` 变为
  `{"id":"builtin","name":"NyaZygisk","state":"running"}`，
  `ksud zygisk status` 为 `enabled:true`、`fully_active:true`、
  `zygote_injected:true`，monitor/daemon pid 均存在。
- 检测结果为 `builtin=1 modules=0 active=1 lsp=1 lsp_running=1`。
  provider 模块检测现在要求 `bin/zygiskd`（或 `zygisksu` id）；LSPosed 的
  `zygisk/` payload 不再被当作 provider。
- FORCE 后处理日志
  `==> post-process: manager soft reboot (/data/adb/ksud)`，曾有一次结果干净：
  uptime 1287→1307、zygote 1565→12175。后续在 built-in 状态下直接执行
  `ksud soft-reboot`，zygote 重启后设备掉线进 recovery。`ksud` 的
  `soft_reboot()` 会 daemonize、关闭 built-in Zygisk、执行
  emulated-soft-reboot stage 并重放 `post-fs-data`/`services`；Shizuku 路径
  可能在子进程动作前返回。用户批准的兜底：built-in 用
  `ctl.restart zygote`，provider 模块保留管理器 CLI。随后已恢复 Zygisk
  Next（`info` zygisksu running、`zn-daemon` 存活、`disable` 标记已移除）。
- 保留在发布构建中的修复：按 `/proc/modules` 运行时选择管理器；
  删除 `rc!=0` 时改用 zygote 的回退（只有管理器 CLI 完全不存在才走通用路径）；
  active-provider 检测；provider 模块过滤。
- 倒计时不动作的修复：app 之前对倒计时和“立即执行”传 `force=false`；
  `lspd` 已运行时 `post-process.sh` 算出 `need=0` 并跳过重启。现在显式/
  倒计时执行统一 `force=true`。
- RescueParty 根因（通过 SukiSU 管理器自身的“软重启”复现，不是 app）：
  logcat 出现 `RescueParty: Factory reset disabled status: false`、
  `Attempting rescue level FACTORY_RESET`、`uncrypt --reason=RescueParty,null`
  以及 system_server `Rebooting, reason: recovery`。软重启会重放一次启动，
  而 LSPrivilege root + NyaZygisk + LSPosed + hybrid_mount 组合存在不稳定
  启动（例如 traced process SIGABRT），RescueParty 因此升级到
  recovery/factory-reset。管理器 UI 软重启同样进 recovery，所以 app 无法
  把这个原语变安全。
- SukiSU 源码核对：管理器的软重启使用
  `execKsud("soft-reboot", newShell=true, globalMnt=true)`，直接执行其
  `applicationInfo.nativeLibraryDir/libksud.so debug su -g`，没有外层 su。
  `RootLauncher` 现在优先执行 `SessionPlan.daemon`（管理器自带、随机命名的
  libksud），不可执行时回退 `su -mm -c`；`post-process.sh` 用 `setsid` 启动
  管理器 soft-reboot，应对 ksuctl 被拒（`failed to switch to init group:
  Operation not permitted`）。此前 APK 资源是旧版（4431 字节，而非 4532），
  干净重建后确认包含 runner-uid 行。
- 冷启动干净端到端（全新 exploit、内置 active、ZN disabled）：
  `session.log` 出现 `runner uid=0 ctx=u:r:ksu:s0`、`force=1 apply=1 need=1`、
  `manager soft reboot (/data/adb/ksud)`。设备保持在线；zygote
  1561→17056（start 190.26s vs uptime 270.78s）、lspd 17117、
  `fully_active=true/zygote_injected=true`、Enforcing、未进 recovery。
  之前 +39s 的 `pidof` 是 emulation 完成前的过早读取。
- KernelSU 管理器自动打开：上游 `ksud late-load` 第 14 步先 force-stop 再
  start 管理器，以绑定新 ksu fd。实测 root 授权不依赖这次 UI start（手动
  force-stop 已打开的管理器后 `su` 仍为 root）。native 启动时为 KERNELSU
  路由前置一个 PATH 目录，其中 `am` 放行 `force-stop`、丢弃 `start`。选择
  原版 KernelSU 时管理器保持关闭，LSPrivilege 仍是 `topResumedActivity`，
  管理器 pid 不存在，`su -c id` 为 root。
- 选择 APatch 时自动倒计时的修复：APatch handoff 后 provider 已启用但尚未
  inject（`builtin=0 modules=1 active=0 lsp_running=0`）；此前
  `hasZygiskProvider` 只看 active，所以只出现卡片、不启动倒计时。现在改为
  `zygiskBuiltin || zygiskModules || zygiskActive`；禁用模块仍由 provider
  扫描排除。自动执行与卡片一样使用 `force=true`。Nothing + APatch 实测：
  `runner uid=0 ctx=u:r:magisk:s0`、`force=1 apply=1 need=1`、
  `manager soft reboot (/data/adb/apd)`，设备保持在线。
- 跳过 exploit 的修复：日志出现 `KernelSU already has root; skipping
  exploit` 时不再进入 `onRunCompleted`；app 记录
  `post-process: skipped because the exploit did not run`，不显示倒计时。
- 管理器 lib 端到端：`ManagerScanner` 解析到 Nova 随机命名的
  `liblaapkjdiji.so`；以 shell 直接执行 `debug su -g` 返回 uid 0。
  `RootLauncher` 现在直接运行该 daemon（无外层 su）、把后处理命令写入
  stdin；`post-process.sh` 用 `setsid` 启动管理器 soft-reboot。app 强制运行
  → 自动倒计时 → 软重启后设备在线：uptime 46074→46108、zygote 变为
  12106、内置 `fully_active=true/zygote_injected=true`、未进 recovery。
  `session.log`：`force=1 apply=1 need=1`、`manager soft reboot
  (/data/adb/ksud)`。
- Magisk/OnePlus 路径不受影响。

## 未覆盖

- Shizuku app 运行以及真机上的后处理卡片、10 秒倒计时、取消与手动动作
  （策略由单测覆盖）。
- Zygisk provider 自动启动场景：设备当前 `zygisk_modules=0`、`lsp=0`，
  `need=0` 是预期基线。
- 32 位 ashmem compat 客户端。
- Magisk 会话半边的第二次冷启动（门禁 2 在冷机 CLI 门禁之后、同一启动热运行）。