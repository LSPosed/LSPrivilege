[English](oneplus-7-pro-4.14-B2-B3-PASS.md) | [简体中文](oneplus-7-pro-4.14-B2-B3-PASS_ZH.md)

# ONEPLUS-414-B2/B3 真机门禁：OnePlus 7 Pro 4.14 app + Magisk/Zygisk/LSPosed，PASS

> 出处说明（2026-12-11 复核）：当时未记录被测提交；应用为
> `versionCode=660`。本记录由 `0493dff1`（`docs(gate): record the OnePlus 4.14 app and Magisk/Zygisk/LSPosed pass`）加入。

> 来源注记（2026-12-07 审查）：保留记录未写明实际 CPU 对；本设备验证过的复现对为 4/5。后续 C 修复门禁在 4/5 上 3/3 PASS。本历史 PASS 早于审查修复。


分支 `feat/oneplus-414-43499`；日期 2026-12-06。承接 B1 门禁
（`oneplus-7-pro-4.14-B1-PASS.md`，提交 `2c4fbd12`）。

## 设备与入口

- OnePlus 7 Pro `GM1910`，Android 11 `GM1910_21_220617`，`uname -r`
  `4.14.190-perf+`，bootloader 锁定。冷机启动：`sys.boot_completed=1`、
  `Enforcing`、无 `magiskd`/`lspd`。
- 本分支的 debug app `org.lsposed.lsprivilege`，`minSdk 30`（首台 Android 11
  设备；API 扫描未发现无保护的 API-31 调用）。
- Shizuku `13.6.0.r1086` 通过 adb 用其自带 starter
  （`/data/app/.../moe.shizuku.privileged.api-.../lib/arm64/libshizuku.so`）
  启动；app 的 Shizuku 路径运行在 shell uid 2000、`Seccomp=0`。
- 已安装 Magisk app `com.topjohnwu.magisk`。会话载荷由 app
  （`SessionPayloads`）从该公开 APK 中提取；仓库不内置 Magisk 二进制。

## direct app-UID 路径（未采用）

关闭 Shizuku、以 app 自身 uid 运行：

```text
[+] startup limits pid=12998 NoNewPrivs=0 Seccomp=2 Seccomp_filters=?
[-] slide perf open errno=13
[!] sigreturn KASLR slide leak failed
exit code=255
```

untrusted_app 的 SELinux domain 与 `perf_event_paranoid` 拒绝
`perf_event_open`（`EACCES`；app 的 seccomp filter 已安装，但不是决定因素），
slide 阶段无法开始。因此 profile 设 `recommend_shizuku = 1`，app 会自动打开
Shizuku 开关；direct 路径仍可手动选择。

## Shizuku 路径

第一次 app/Shizuku 运行已通过 holder 泄漏，但 stack-base 探测失败：

```text
[*] sigreturn holder samples=9 votes=7 sf=ffffff80217fbcb0
[!] sigreturn stack-base probe failed
```

native 进程由 Shizuku `UserService`（ART 进程）启动，继承的信号掩码可能让
探测信号在 `exec` 后仍被阻塞，`rt_sigreturn` handler 不执行。修复：探测改用
`SIGRTMIN`，并在 waiter 线程发信号前解除阻塞。下一次运行：

```text
[*] sigprobe samples=10 window=ffffff9c7008a1e0-ffffff9c7008b500 base=ffffff80207b3c30
[+] sigreturn channel fd=3 table=ffffff8020b5bcb0
[+] SELinux permissive
[*] child_pid=17043 child_task=0xffffffccafc69280
[*] W2: cred attempt 1/15
[*] child uid = 0
[+] child is root!
[+] no app seccomp filter (adb/shell flow); skipping W3
[*] handoff: child=17043 alive=1 sent=1 errno=0
```

最终冷机 app/Shizuku 运行重复完整链路并执行分离会话脚本：

```text
==> magisk: start uid=0 enforce=Permissive
==> magisk: ready version=31.1:MAGISK:R enforce=Enforcing
==> zygisk: builtin=0 modules=1 lsp=1 force_z=0 force_lsp=0
==> session: done enforce=Enforcing
```

- Magisk：`magiskd`（root），`magisk -v` = `31.1:MAGISK:R`。
- Zygisk Next：`zn-daemon`、`zn-nsdaemon-zygote`、
  `zn-zygisk-companion64 zygisk_lsposed`；重启后出现新的
  `zygote64`/`zygote` 与 `system_server`。
- LSPosed：`lspd`（root）；管理器 `2.2.2 (7954)` 显示 **已激活**，API 102，
  系统 `11 (API 30)`；`/data/adb/lspd/log/verbose_*.log` 含
  `sent service to bridge`。
- `getenforce` = `Enforcing`；`sys.boot_completed=1`；无 panic、无重启。
- Zygisk 阶段通过 `magisk su` 在 magisk domain 执行；root shell 的 `shell`
  domain 在 Enforcing 下无法读取 `/data/adb/modules` 或重启 zygote。

zygote 重启会杀死 app UI，分离的 root child 继续完成会话；重新打开 app 会
重新连接 Shizuku 并创建新的 `UserService`，运行日志与会话日志/状态保留在
磁盘。

## 证据

设备 `/sdcard/Download/lsprivilege-debug-log/20261206-104102/`：

| 文件 | 内容 |
|---|---|
| `lsprivilege-shizuku-0.log.txt` | app/Shizuku 运行输出 |
| `profile.conf` / `profile.bin` | 生效并送入 native 的 profile |
| `session.log` | 分离 Magisk/Zygisk 会话日志 |
| `session.status` | `state=done`、`enforce=Enforcing` |

`session.status` 在会话末尾写入。门禁构建中 `magisk`/`lspd` 字段为空，因为
状态块运行在 shell domain；当前脚本在 zygisk 阶段前捕获 Magisk 版本，并通过
`magisk su` 查询 `lspd`。这些命令已在活动会话上验证
（`mv=31.1:MAGISK:R`、`lspd=13984`、`enforce=Enforcing`）。

## 范围

- 此内核的 direct app-UID 路径不可用（`perf_event_open` 被拒）；需要 Shizuku。
- 会话仅限运行时：重启即回到 stock 非 root 状态（`Enforcing`、无
  `magiskd`/`lspd`）。不做开机持久化。
- 会话引导使用已安装 Magisk APK 自带的 runtime；不内置、不下载、不修改
  boot image。
