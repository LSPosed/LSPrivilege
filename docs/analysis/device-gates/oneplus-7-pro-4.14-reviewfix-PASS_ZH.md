[English](oneplus-7-pro-4.14-reviewfix-PASS.md) | [简体中文](oneplus-7-pro-4.14-reviewfix-PASS_ZH.md)

# ONEPLUS-414-REVFIX 真机门禁：OnePlus 7 Pro 4.14 审查修复批次，PASS

提交 `2991dec75d`..`a3790b89b5`，基于 `5bb0a5d8`（`chore: drop the stale PR note and
codegraph index`）；候选二进制 sha256
`f9078342c801105d5f4889cc1ea9c71c822f24a043cf881fd20d085d15b0f44e`，安装包
`versionCode=671`。日期 2026-12-12。

## 设备与入口

- OnePlus 7 Pro `GM1910`，Android 11，`uname -r` `4.14.190-perf+`，bootloader
  锁定，序列号 `82c9e320`。
- CLI 门禁：冷机（`boot_id` `ac99f43b-4e9b-43ad-bf72-6bb8c05ee990`，开始
  `uptime` 0 min），`adb shell` uid 2000，`Seccomp: 0`，SELinux `Enforcing`，
  `/proc/modules` 无 `kernelsu`/`kernelpatch`，CPU 0-7 在线（`cpu4`/`cpu5`
  在线）。profile 选择的 CPU 对为 `4/5`。
- 命令：
  `LSPRIVILEGE_HOME=/data/local/tmp LSPRIVILEGE_KSU_LOG=/data/local/tmp/session.log TMPDIR=/data/local/tmp ./lsprivilege-new --load-prebuilt-profile /data/local/tmp/profile-app.bin --manager-package com.topjohnwu.magisk`
  （使用 app 导出的 profile，recommended 4/5）。
- App 门禁：第二次冷机（`boot_id` `241f3949-…`，开始 `uptime` 0），Shizuku
  13.6.0 `uid=2000 Seccomp=0`，app 671，Magisk `31.1:MAGISK:R`。APK 内打包的
  lib sha256 为
  `f7082aa4017286d3006fed31f426ea59195c974b59397361522ffde5f97665b6`（strip 后的
  候选），包含新的 settle/看门狗字符串。

## 结果

CLI 运行：

```
[*] main thread running on cpu=4
[*] consumer thread running on cpu=5
[+] sigreturn channel fd=3 table=ffffff801168bcb0
[+] SELinux permissive
[+] child is root with full credentials!
[*] handoff: session settle window=25000ms poll=100ms
[*] handoff: Magisk session settled; KernelSU probe skipped
EXIT=0
```

`session.log`（`/data/local/tmp/session.log`）：

```
[*] session start uid=0 enforce=Permissive
[*] session: done enforce=Enforcing
```

运行后 `getenforce` 为 `Enforcing`；uptime 继续增长（无 panic、无重启）。
shell 入口无 seccomp，W3 按设计跳过。

App 运行（Shizuku，完整会话）：

- native：`child is root with full credentials!`，settle 窗口 25 000 ms，
  `Magisk session settled`。
- Magisk 引导：`magisk: ready version=31.1:MAGISK:R`；detect-only 后处理写入
  `lsp_running=0`。
- 后处理已应用（provider active、`lspd` 未运行）：`lspd` pid 18019，
  zygote/zygote64 `19269/19270`，`session.status` 为 `lsp_running=1`、
  `enforce=Enforcing`；zygote 重启杀掉了 app UI，设备回到锁屏。10 秒倒计时
  弹窗未逐帧截图；其执行由新的 `lspd`/zygote pid 与状态文件证明。
- `getenforce`：`Enforcing`。

跳过运行（未重启、Magisk 会话仍在）：

- native：`Magisk already has root; skipping exploit (cold boot for a clean
  run, or enable the forced test)`。
- App：`post-process: skipped because the exploit did not run`；主界面没有
  后处理卡片；退出码 0。

观察：更早一次 CLI 运行使用导出的
`build/kernel-profiles/4.14.190-perf+.bin`，其 recommended 对是默认 0/1；
该次在 0/1 上完成，仅作参考、不是门禁。上面的门禁 profile 是 app 导出的 4/5
版本。

观察：倒计时的“取消”路径未在真机上单独演练；倒计时/应用执行由后处理结果证明。

观察：第一次 app 尝试以
`[-] profile cores 4/5 not in allowed cpuset` 退出 1；待核心稳定后重试，
`main=4 consumer=5` 通过。这与已知的瞬时热插拔/亲和性条件一致；硬失败（B4）
阻止了旧的静默 0/1 回退。

## 日志

- 宿主机证据（未跟踪）：`build/review/gate-run1-4.5.log`、
  `build/review/gate-session1.log`、`build/review/oplus-app-run/`、
  `build/review/oplus-app-skip/`、`build/review/ui-app*.xml`。
- 设备：`Download/lsprivilege-debug-log/20261212-001921/`（完整 app 运行）、
  `20261212-002408/`（跳过）、`20261212-001445/`（第一次尝试，亲和性拒绝）；
  各含 `profile.conf`/`profile.bin` 与会话日志。

## 变更说明

- 恢复 sigreturn race 入口的 dirty 即停与 join 上限（route 本地启动器、
  活线程拒绝、600 s 看门狗）。
- Magisk 等待改由 profile 的 handoff 窗口推导（出厂调参为 25 000 ms），
  不再硬编码。
- App：任何管理器下被跳过的运行都不弹后处理；失败的 apply 不会被旧
  `session.status` 掩盖；倒计时在主线程串行。
- `cmp_disasm` 七个目标（含 `sigreturn_waiter_thread`）PASS，仅有注解地址
  偏移；有意修改的 `sigreturn_attack_write` 随下一个基线加入 `TARGETS`。
- 无 panic；`Enforcing` 保持；会话级 root 符合设计。