[English](nothing-phone3-6.6.127-D6-PATCH-PASS.md) | [简体中文](nothing-phone3-6.6.127-D6-PATCH-PASS_ZH.md)

# NOTHING3-6.6.127-D6 device gate: Nothing Phone 3, PASS (APatch attack + GKI show-all Magisk)

Commit `a33bc1140d` (`feat(app): show unsupported Magisk in the GKI show-all
picker`); app `LSPrivilege 1.2+655`; branch `feat/oneplus-414-43499`. Date
2026-12-08. Clean reboot before this run. At boot APatch state existed but
there was no usable root; the unforced attack ran and the handoff established
root.

## Device and clean boot

- Nothing Phone 3, `Metroid`/`A024`, Android 17,
  `6.6.127-android15-8-gf0987337fa35-ab15756704-4k`; serial
  `00020159N000284`; boot reason `reboot,shell`; CPU pair `2,3`
  (main=2, consumer=3), `allowed_cpus=0..7`; Shizuku UserService
  `uid=2000`, `Seccomp=0`.
- After the clean reboot: `/data/adb/apatch` exists (permission denied to the
  adb shell), `/system/bin/kp` is absent, and `su` is **not found** from the
  adb shell. No usable root session existed at that point.
- App `1.2+655` had to be re-enabled (`pm enable org.lsposed.lsprivilege`)
  before launch. `force_post_process=true`, `force_attack_test` absent/false,
  manager initially `com.sukisu.nova`; APatch was selected in the UI picker
  and the preference became `me.bmax.apatch`.
- The app's `ksu_root_owned()` probes `su -c 'id -u'` and
  `/system/bin/kp -c 'id -u'`; at boot both failed, so the normal APatch run
  proceeded without force-attack.

## APatch run

The unforced APatch run executed the full 6.6 attack path. W1 reached
`[+] SELinux permissive`; W2 produced a root child; W3 was skipped because
the child had no seccomp filter:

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

The log is `20261208-193554/lsprivilege-shizuku-0.log.txt`, 118 lines,
appending W1/W2, `child is root`, `handoff`, and `APatch ready`. The
postprocess then fired with `force=1 apply=1 need=1` and executed
`post-process: soft reboot`. The app process ended, `Enforcing` remained, and
there was no panic. `session.status` below is written by the forced call
just before the soft reboot; the GKI path exits at `setprop ctl.restart zygote`
and never re-detects, so post-reboot `lspd` absence rests on the live
`pidof lspd` check, not this file.

```
state=done
mode=gki
zygisk_builtin=0
zygisk_modules=1
lsp_module=1
lsp_running=0
enforce=Enforcing
```

## Post-run root provider

After the handoff, the same shell shows:

```
uid=0(root) gid=0(root) groups=0(root) context=u:r:magisk:s0
kernelpatch 98304 0 - Live 0x0000000000000000 (O)
 20:04:16 up 39 min,  0 users,  load average: 3.17, 3.10, 3.22
```

`/system/bin/su` now exists; `/system/bin/kp` still does not. No `apd` or
`lspd` process was present. Root therefore came from the loaded KernelPatch
module and its sucompat, not from an `apd` daemon; the APatch `kp` path was
not exercised.

The four modules (`hybrid_mount`, `im.angry.openeuicc`, `zygisk_lsposed`,
`zygisksu`) are present, but `lspd` was not running when checked after this
soft reboot; the D5 run had `lsp_running=1`. This is a real gap in the app's
GKI postprocess, not a timing artifact: the script only does
`setprop ctl.restart zygote`, while both zygisk modules are enabled and ship
`emulated-soft-reboot.sh`:
- `zygisk_lsposed`: `lspctl stop --emulated-soft-reboot`
- `zygisksu`: `zygiskd exit`

The manager-specific soft reboot invokes those hooks. A manual
`/data/adb/apd soft-reboot` after D6 returned 0 and started `lspd` 4781 plus
`apd` 4607 and the zygisk companions; the stale `session.status` still said
`lsp_running=0` because it is not re-detected. `/data/adb/ksud soft-reboot` is
the KernelSU equivalent. The current app's generic `setprop` bypasses both;
manager-specific soft reboot is the follow-up fix. D6's PASS scope remains the
APatch attack and GKI show-all Magisk; the LSPosed leg is the open finding.

## GKI show-all Magisk

After `显示全部应用`:

```
Magisk
本设备暂不支持 Magisk
```

The row is muted and disabled. Tapping it leaves the picker open and selects
nothing; the view-model guard also rejects a Magisk selection on GKI. The
picker still lists `APatch`, `KernelSU`, `SukiSU Nova`, and arbitrary apps.
This matches the requested behavior: show Magisk on GKI as unsupported, do
not execute it.

## Logs and evidence

- `Download/lsprivilege-debug-log/20261208-193554/lsprivilege-shizuku-0.log.txt`
  (118 lines; W1/W1b at lines 78-90 with `SELinux permissive`, W2,
  `child is root`, `handoff`, `APatch ready`, native exit 0)
- `/data/local/tmp/lsprivilege/session.log`
  (`force=1 apply=1 need=1`, `post-process: soft reboot`)
- `/data/local/tmp/lsprivilege/session.status` (block above)
- Picker dump: Magisk row + `本设备暂不支持 Magisk`; tapping it does not
  select.
- Post-run: `su -c id` = `u:r:magisk:s0`; `/proc/modules` has `kernelpatch`
  `Live`; `/system/bin/su` exists, `/system/bin/kp` does not; no `apd`/`lspd`.

## Boundaries

The APatch `kp` path was not available (`/system/bin/kp` absent); root came
from the loaded KernelPatch module and sucompat. The 32-bit ashmem compat
path and the 43499 route remain outside this gate. The `lsp_running=0` is the
generic-soft-reboot gap described above; a manager-specific soft reboot is the
follow-up, and the live `lspd` absence (not the stale status) is the evidence.

## D7 follow-up

App `1.2+660` (`21762049d6`, `bf27fcfa25`) routes the GKI postprocess to the
selected manager's soft reboot (`/data/adb/apd` or `/data/adb/ksud`) and
re-detects `lspd` after it. The cold APatch D7 passed with `lspd` 25890 and
`lsp_running=1`, `Enforcing`, no panic; a SukiSU cold run also passed with
`u:r:ksu:s0`, `ksud` 15644, and `lspd` 15749. The generic `setprop` path is
now only a fallback. See
[`nothing-phone3-6.6.127-D7-COLD-APATCH-PASS.md`](nothing-phone3-6.6.127-D7-COLD-APATCH-PASS.md).