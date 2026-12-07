[English](oneplus-7-pro-4.14-B1-PASS.md) | [简体中文](oneplus-7-pro-4.14-B1-PASS_ZH.md)

# ONEPLUS-414-B1 真机门禁：OnePlus 7 Pro 4.14 sigreturn_stack，PASS

> 来源注记（2026-12-07 审查）：保留记录未写明实际 CPU 对；本设备验证过的复现对为 4/5。后续 C 修复门禁在 4/5 上 3/3 PASS。本历史 PASS 早于审查修复。


提交 `fa6ef193`（`fix(route): address kernel image data and walk init_task by pid`），
分支 `feat/oneplus-414-43499`；日期 2026-12-06。

## 设备与入口

- OnePlus 7 Pro `GM1910`，Android 11 `GM1910_21_220617`，`uname -r`
  `4.14.190-perf+`，bootloader 锁定。
- 入口：`adb shell`（serial `82c9e320`），uid 2000，`u:r:shell:s0`，启动时
  SELinux `Enforcing`，`Seccomp: 0`，KernelSU 未加载，
  `home_dir=/data/local/tmp`。
- 命令：
  `LSPRIVILEGE_HOME=/data/local/tmp LSPRIVILEGE_KSU_LOG=/data/local/tmp/session.log TMPDIR=/data/local/tmp ./lsprivilege --load-prebuilt-profile /data/local/tmp/profile.bin`。
- 路由 `sigreturn_stack`，backend `cve_2026_43499_sigreturn`。第一次运行从冷机
  启动开始（`uptime` 0 分钟，`sys.boot_completed=1`）；第二次为热复跑。

## 结果

两次运行，退出码均为 0。冷机运行关键行：

```text
[*] child_pid=7829 child_task=0xffffffd187a5a500
[*] W2: cred attempt 1/15
[*] child uid = 0
[+] child is root!
[+] no app seccomp filter (adb/shell flow); skipping W3
[*] handoff: child=7829 alive=1 sent=1 errno=0
[-] temporary root ready; KernelSU module load pending
```

- W1 通过 rt_sigreturn 覆盖安装 `ashmem_misc.fops` 表，取得 configfs channel，
  恢复真实 fops，并清除 SELinux enforcing 位。
- W2 通过 channel 遍历 `init_task.tasks` 找到目标 task，改写其凭据字段；
  child 报告 `uid=0`。
- W3 跳过：shell 入口为 `Seccomp: 0`。
- Handoff：取得 root 的 child 由 `setsid` worker 执行 session 脚本。session
  日志为 `session start uid=0 enforce=Permissive` →
  `session done enforce=Enforcing`；运行后 `getenforce` 为 `Enforcing`。
- 两次运行均无内核 panic、无重启。`root_child` 的 KernelSU probe 记录
  "temporary root ready; KernelSU module load pending"；这是 session-only
  profile 的预期结果，不是失败。

## 日志

设备 `/sdcard/Download/lsprivilege-debug-log/20261206-b1-cold/`：

| 文件 | 内容 |
|---|---|
| `lsprivilege-cli.log` | 冷机运行 stdout/stderr |
| `lsprivilege-cli-run2.log` | 热复跑 stdout/stderr |
| `session.log` / `session-run2.log` | session 脚本状态（`uid`、`enforce`） |
| `profile.bin` | 送入 native 的精确 PRIV1 profile |

## 变更说明

新增 `sigreturn_stack` middleware（perf `futex_wake` KASLR 泄漏、停在 select
fd_set 栈上的 `file_operations` 表、configfs channel、凭据写）、
`cve_2026_43499_sigreturn` backend（channel task 遍历、W2 凭据写、handoff 脚本）
与 `4.14.190-perf+` profile。

同一构建上记录并修复的失败：

1. 镜像数据（`selinux_state`、`ashmem_misc.fops`）通过 linear-map alias 寻址；
   第一次 PI arm 写到错误地址，确定性触发 panic。路由改用 KASLR 镜像映射
   （`image_base + offset`），与参考链路的 `data_addr` 一致。
2. 通用 perf task 投票会泄漏非 task 的 direct-map 指针，W2 因此丢弃 task。
   4.14 backend 改为通过 channel 遍历 `init_task.tasks` 按 pid 查找。

本次门禁未覆盖：app/Shizuku 入口、Magisk、Zygisk、LSPosed（B2/B3 批次）。
