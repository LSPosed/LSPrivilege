# NOTHING3-6.6.127-D6 device gate: Nothing Phone 3, PASS (APatch + GKI show-all Magisk)

Commit `a33bc1140d` (`feat(app): show unsupported Magisk in the GKI show-all
picker`); app `LSPrivilege 1.2+655`; branch `feat/oneplus-414-43499`. Date
2026-12-08. Clean reboot before this run; the device then had APatch active.

## Device and clean boot

- Nothing Phone 3, `Metroid`/`A024`, Android 17,
  `6.6.127-android15-8-gf0987337fa35-ab15756704-4k`; serial
  `00020159N000284`.
- After the clean reboot, `/data/adb/apatch` exists (permission denied to the
  adb shell), `/system/bin/kp` is absent, and `su -c 'ls /data/adb/modules'`
  works. The APatch manager was therefore active; the app package had to be
  re-enabled (`pm enable org.lsposed.lsprivilege`) before launch.
- App `1.2+655`, `force_post_process=true`, `force_attack_test` absent/false,
  manager initially `com.sukisu.nova`. The APatch manager was selected in the
  UI picker; the preference became `me.bmax.apatch`.
- The app's `ksu_root_owned()` probes `su -c 'id -u'` and
  `/system/bin/kp -c 'id -u'`; from the Shizuku shell this was not yet
  readable, so the normal APatch run proceeded without force-attack.

## APatch run

The unforced APatch run executed the full 6.6 attack path:

```
[+] child uid = 0
[+] child is root!
[*] handoff: child=28690 alive=1 sent=1 errno=0
<b> native exited code=0
[+] APatch ready
```

The postprocess then fired with `force=1 apply=1 need=1` and executed
`post-process: soft reboot`. The app process ended, `Enforcing` remained, and
there was no panic. `session.status` after the reboot:

```
state=done
mode=gki
zygisk_builtin=0
zygisk_modules=1
lsp_module=1
lsp_running=0
enforce=Enforcing
```

The four modules (`hybrid_mount`, `im.angry.openeuicc`, `zygisk_lsposed`,
`zygisksu`) are present, but `lspd` was not running when checked after this
soft reboot; the D5 run had `lsp_running=1`. This is recorded as an open
postprocess observation, not a D6 failure: the APatch attack and handoff are
the gate, and the GKI soft reboot executed.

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

## Logs

- `Download/lsprivilege-debug-log/20261208-193554/lsprivilege-shizuku-0.log.txt`
  (W1/W2 success, `child is root`, `handoff`, `APatch ready`, native exit 0)
- `/data/local/tmp/lsprivilege/session.log`
  (`force=1 apply=1 need=1`, `post-process: soft reboot`)
- `/data/local/tmp/lsprivilege/session.status` (block above)
- Picker screenshots/dumps: Magisk row + `本设备暂不支持 Magisk`; tapping it
  does not select.

## Boundaries

The APatch `kp` path itself was not available (`/system/bin/kp` absent); the
APatch manager was active through its normal daemon. The 32-bit ashmem
compat path and the 43499 route remain outside this gate. The `lsp_running=0`
after the APatch soft reboot is an open postprocess observation to compare
with the D5 result.