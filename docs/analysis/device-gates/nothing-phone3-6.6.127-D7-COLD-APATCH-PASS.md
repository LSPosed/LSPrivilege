[English](nothing-phone3-6.6.127-D7-COLD-APATCH-PASS.md) | [简体中文](nothing-phone3-6.6.127-D7-COLD-APATCH-PASS_ZH.md)

# NOTHING3-6.6.127-D7 device gate: Nothing Phone 3, PASS (cold APatch and SukiSU postprocess)

App `LSPrivilege 1.2+660` (`versionCode=660`), commits
`21762049d6` and `bf27fcfa25`, branch `feat/oneplus-414-43499`; date
2026-12-08. This gate records the cold APatch run after the first cold W2
reboot. The same build then completed the full attack and the manager-specific
postprocess. A second cold boot with SukiSU selected also passed: `KernelSU
ready`, `u:r:ksu:s0`, `ksud` 15644, `lspd` 15749, and `lsp_running=1`.

## Device and run state

- Nothing Phone 3, `Metroid`/`A024`, Android 17,
  `6.6.127-android15-8-gf0987337fa35-ab15756704-4k`; serial
  `00020159N000284`.
- App 660 installed; after the first reboot the package had to be re-enabled
  (`pm enable org.lsposed.lsprivilege`). A direct
  `am start -n org.lsposed.lsprivilege/.ui.MainActivity` still returned
  `Error type 3`; `monkey -p org.lsposed.lsprivilege -c
  android.intent.category.LAUNCHER 1` launched `MainActivity`
  (`topResumedActivity=.../.ui.MainActivity`).
- Root manager selected in the app: `me.bmax.apatch`; `force_post_process=true`;
  Shizuku UserService was ready (`shizuku_server` pid 6004).
- Zygisk/LSPosed modules were enabled (`zygisk_modules=1`, `lsp_module=1`),
  so the postprocess was expected to soft reboot and re-detect.

## First cold run: W2 reboot, not reproduced

The first cold APatch attempt used log directory `20261208-223829`. It reached
W1 and entered W2:

```
[*] W1: SELinux byte fix attempt 1/15
[+] SELinux permissive
[*] W2: fake cred attempt 1/15
[*] === W2: fake cred === target=...
[+] stage  target=... mode=fake attempt=1
```

The device then dropped off adb. On reconnect, `uptime` was 0 minutes and the
boot reason was `reboot`; there was no `session.status` and the postprocess
did not run.

Per the project's `KERNEL-PANIC-01` rule, one reboot is not a code verdict.
The same app build was re-run after the reboot; this time it passed (below),
so the first event is recorded as an **unreproduced environment/timing event**,
not as a cold-APatch failure.

## Second cold run: PASS

Log directory `20261208-225613`. The attack completed W1/W2, skipped W3
because the child had no seccomp filter, handed off, and reported APatch ready:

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

The postprocess selected the APatch CLI rather than the generic `setprop`
fallback:

```
==> post-process: mode=gki builtin=0 modules=1 lsp=1 lsp_running=0 services=1 force=0 apply=0 need=1
==> post-process: mode=gki builtin=0 modules=1 lsp=1 lsp_running=0 services=1 force=1 apply=1 need=1
==> post-process: manager soft reboot (/data/adb/apd)
```

After the manager soft reboot the app re-probed and wrote the final state:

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

Live processes after the run:

```
root  25890  25849  ... S lspd
root  28276      1  ... S apd
```

`lspd` is running, `lsp_running=1`, `Enforcing` is retained, and there was no
panic. This closes the D6 `lsp_running=0` generic-soft-reboot gap for the
cold APatch path: app 660 uses `/data/adb/apd soft-reboot`, waits for `lspd`,
and re-runs `detect_zygisk_state` / `write_status` afterwards.

## SukiSU cold run: PASS

After the APatch pass, the app's root manager was switched to `SukiSU Nova`
(`com.sukisu.nova`) and the device was cold rebooted. The app launched through
`monkey`; Shizuku was restarted with `libshizuku.so`; the app showed
`Shizuku 已就绪` and `根管理器 com.sukisu.nova`. The run used log directory
`20261208-231322`.

The attack completed and the handoff reported KernelSU rather than APatch:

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

The postprocess selected the SukiSU/KernelSU CLI:

```
==> post-process: mode=gki builtin=0 modules=1 lsp=1 lsp_running=1 services=1 force=1 apply=1 need=1
==> post-process: manager soft reboot (/data/adb/ksud)
```

Post-run root and daemons:

```
uid=0(root) gid=0(root) groups=0(root) context=u:r:ksu:s0
kernelsu 487424 1 - Live 0x0000000000000000 (O)
root 15644 1 ... S ksud
root 15749 15708 ... S lspd
```

`session.status`:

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

This is a SukiSU-provided root cold boot, not merely `ksud soft-reboot`
dispatch under APatch: the `su` domain is `u:r:ksu:s0` and the loaded module is
`kernelsu`. `lsp_running=1`, `Enforcing` is retained, and there was no panic.

## Effective manager label (app 663)

The D5 selected-manager finding is fixed without hiding APatch (selecting it
is the activation path). `RuntimeConfig::manager_name()` scans
`/proc/modules` and reports `kernelpatch` as APatch and `kernelsu` as
KernelSU; the selected daemon is only the fallback. Verified on this device
with SukiSU root and APatch selected but inactive:

```
[-] KernelSU already has root; skipping exploit
```

The picker still shows the selected package as the preference; the effective
label and the `ready`/`already has root` lines now name the loaded module.

## D6 follow-up

D6 recorded `lsp_running=0` because app 655 used the generic
`setprop ctl.restart zygote` path. App 660 routes GKI postprocessing to the
selected manager's soft reboot (`apd` or `ksud`) and re-detects the state; this
D7 cold APatch run confirms `lspd 25890` and `lsp_running=1`.

## Logs and evidence

- `Download/lsprivilege-debug-log/20261208-223829/` (first cold run; stops
  after W2 `fake cred`; device rebooted; no `session.status`)
- `Download/lsprivilege-debug-log/20261208-225613/lsprivilege-shizuku-0.log.txt`
  (second cold APatch run; `child uid = 0`, `child is root`, `APatch ready`,
  `native exited code=0`)
- `Download/lsprivilege-debug-log/20261208-231322/lsprivilege-shizuku-0.log.txt`
  (SukiSU cold run; `child is root`, `KernelSU ready`, `native exited code=0`)
- `/data/local/tmp/lsprivilege/session.log`
  (`force=1 apply=1 need=1`, `manager soft reboot (/data/adb/apd)`; SukiSU:
  `manager soft reboot (/data/adb/ksud)`)
- `/data/local/tmp/lsprivilege/session.status` (final block above)
- Live `pidof lspd` = 25890; `apd` = 28276.

## Boundaries

- The first W2 reboot is not reproduced and is not attributed to the code.
- SukiSU passed on its own cold boot (`u:r:ksu:s0`, `kernelsu` Live); the
  APatch and SukiSU results are separate cold runs of the same app 660.
- 32-bit ashmem compat was not tested: the app and D2/D7 runs are arm64, and
  there is no 32-bit route client on this device. The `ashmem_compat_ioctl_off`
  field is present and validated in the OnePlus 4.14 profile, but the 32-bit
  client path is not exercised. The 43499 route remains outside the Nothing
  gate.
