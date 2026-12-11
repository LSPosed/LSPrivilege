[English](oneplus-7-pro-4.14-D7-MAGISK-PASS.md) | [简体中文](oneplus-7-pro-4.14-D7-MAGISK-PASS_ZH.md)

# ONEPLUS7P-4.14-D7 device gate: OnePlus 7 Pro, PASS (Magisk postprocess)

> Provenance (2026-12-11 review): the tested commit was not recorded; the app was
> `versionCode=660`. This record was added in `57c8b558` (`docs(device): record the D7 cold APatch and Magisk gates`).

App `LSPrivilege 1.2+660` (`versionCode=660`), branch
`feat/oneplus-414-43499`; date 2026-12-08. The full 4.14 attack completed and
the handoff settled the Magisk session; `Enforcing` was retained and there was
no panic.

## Device and state

- OnePlus 7 Pro, `4.14.190-perf+`; serial `82c9e320`.
- CPU pair 4/5.
- Root provider: Magisk `31.1:MAGISK:R`; `su -c id` is root; SELinux
  `Enforcing`.
- The device's modules are intentionally disabled in this test state
  (`zygisk_modules=0`, `lsp_module=0`). This is the baseline for this gate, not
  a postprocess failure.

## Attack and handoff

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

`post-process` ran in the Magisk mode with `apply=1 need=0`; no soft reboot
was required because the modules were disabled. The app retained the session
and exited cleanly.

## Final status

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

## Logs and evidence

- `Download/lsprivilege-debug-log/20261208-223535/lsprivilege-shizuku-0.log.txt`
  (full attack, `child is root with full credentials`, handoff, Magisk ready,
  native exit 0)
- `/data/local/tmp/lsprivilege/session.status` (block above)
- `getenforce` = `Enforcing`; no panic.

## Boundaries

This gate covers the non-GKI Magisk route only. The device's modules are
disabled, so `lsp_running=0` is expected and is not a regression. GKI routes,
APatch/SukiSU, the 32-bit ashmem compat path, and the 43499 route are outside
this gate.
