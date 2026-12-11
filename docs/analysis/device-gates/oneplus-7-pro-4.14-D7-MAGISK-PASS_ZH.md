[English](oneplus-7-pro-4.14-D7-MAGISK-PASS.md) | 简体中文

# ONEPLUS7P-4.14-D7 真机门禁：OnePlus 7 Pro，PASS（Magisk 后处理）

> 出处说明（2026-12-11 复核）：当时未记录被测提交；应用为
> `versionCode=660`。本记录由 `57c8b558`（`docs(device): record the D7 cold APatch and Magisk gates`）加入。

app `LSPrivilege 1.2+660`（`versionCode=660`），分支
`feat/oneplus-414-43499`；日期 2026-12-08。完整 4.14 攻击完成，handoff
settle 了 Magisk 会话；`Enforcing` 保持，没有 panic。

## 设备与状态

- OnePlus 7 Pro，`4.14.190-perf+`；serial `82c9e320`。
- CPU 对 4/5。
- root 提供者：Magisk `31.1:MAGISK:R`；`su -c id` 为 root；SELinux
  `Enforcing`。
- 本次测试状态下设备模块被有意禁用
  （`zygisk_modules=0`、`lsp_module=0`）。这是本门禁的基线，不是后处理
  失败。

## 攻击与 handoff

```
[*] W2: cred attempt 1/15
[*] === W2: cred === target=0xffffffe42fd78820 mode=2 leaf=0
[*] child ids=0/0/0 0/0/0 securebits=0 caps=ffffffffffffffff
[+] child is root with full credentials!
[*] [T+6187ms] exploit complete
[*] handoff: child=17543 alive=1 sent=1 errno=0
[*] handoff: root shell worker pid=17678
[mag] ==> magisk: start uid=0 enforce=Permissive
[mag] ==> magisk: ready version=31.1:MAGISK:R enforce=Enforcing
[mag] ==> post-process: mode=magisk builtin=0 modules=0 lsp=0 lsp_running=0 services=0 force=0 apply=1 need=0
[mag] ==> session: done enforce=Enforcing
<b> native exited code=0
[*] handoff: Magisk session settled; KernelSU probe skipped
```

`post-process` 以 Magisk 模式运行，`apply=1 need=0`；模块已禁用，所以
不需要 soft reboot。app 保留会话并正常退出。

## 最终状态

```
state=done
mode=magisk
magisk=31.1:MAGISK:R
zygisk_builtin=0
zygisk_modules=0
lsp_module=0
lsp_running=0
enforce=Enforcing
```

## 日志与证据

- `Download/lsprivilege-debug-log/20261208-223535/lsprivilege-shizuku-0.log.txt`
  （完整攻击、`child is root with full credentials`、handoff、Magisk ready、
  native exit 0）
- `/data/local/tmp/lsprivilege/session.status`（上面的状态块）
- `getenforce` = `Enforcing`；无 panic。

## 边界

本门禁只覆盖非 GKI 的 Magisk 路线。设备模块被禁用，因此
`lsp_running=0` 是预期值，不是回归。GKI 路线、APatch/SukiSU、32 位
ashmem compat 与 43499 route 不在本门禁内。
