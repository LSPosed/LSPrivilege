[English](oneplus-7-pro-4.14-followup-C-PASS.md) | [简体中文](oneplus-7-pro-4.14-followup-C-PASS_ZH.md)

# ONEPLUS-414-FOLLOWUP-C device gate: route, Magisk session, root_access, PASS

Commit `71ead405` plus the follow-up working tree (2026-12-09). Candidate native
sha256 `e306a1c1b5baf4cbae803c2f6c0e80df4c02619f3c8c77c4b32fe899147daf15`
(`build/native-verify/lsprivilege`; the same file was packaged into the debug
APK as `liblsprivilege.so`).

## Device and entry point

- OnePlus 7 Pro `GM1910`, Android 11, `uname -r` `4.14.190-perf+`,
  SELinux `Enforcing`, `sys.boot_completed=1`.
- Cold boot for gate 1: `uptime` 37 s. Gate 2 ran later on the same boot after
  the Magisk bootstrap.
- Entry: `adb shell`, uid 2000, `u:r:shell:s0`, `Seccomp: 0`,
  `/proc/modules` has no `kernelsu` line, Magisk `magiskd` not running at start.
- Profiles: `build/kernel-profiles/4.14.190-perf+.bin` (23-field sigreturn
  section).

## Gate 1 — CLI route (cold, no manager package)

Command:

```sh
cd /data/local/tmp/gate-home
LSPRIVILEGE_HOME=/data/local/tmp/gate-home \
LSPRIVILEGE_KSU_LOG=/data/local/tmp/gate-home/gate.log \
TMPDIR=/data/local/tmp/gate-home \
./lsprivilege --load-prebuilt-profile /data/local/tmp/gate-home/profile.bin
```

Result:

- `[+] SIGreturn slide=...` and `[+] sigreturn channel fd=3`.
- `[+] SELinux permissive`; W2 `child ids=0/0/0 0/0/0 securebits=0 caps=ffffffffffffffff`.
- `[+] child is root with full credentials!`; `exploit complete`.
- `handoff: root shell worker pid=14556`, no panic; `getenforce` returned
  `Enforcing` after the run.
- `gate.log`: `[*] session start ... enforce=Permissive` then the new
  `[*] session: done enforce=Enforcing` fallback marker. The marker fix is
  exercised end to end.
- Route kind `sigreturn_stack`; W3 skipped because the entry is adb/shell
  (`no app seccomp filter`).

## Gate 2 — Magisk session (same boot, manager package set)

Payloads: the current `app/src/main/assets/session/*.sh` were pushed to
`/data/local/tmp/gate-home`; `setup.sh` was copied to `session.sh`; the Magisk
binary and libraries came from the installed Magisk APK.

Command adds `--manager-package com.topjohnwu.magisk`.

Result:

- `[+] SIGreturn slide=...`; W1 permissive; W2 `child is root with full
  credentials!`; handoff `sent=1`.
- `[*] handoff: Magisk session settled; KernelSU probe skipped` — the
  `session: done` + `enforce=Enforcing` settle path succeeded.
- `gate2.log`: `magisk: start uid=0 enforce=Permissive`,
  `magisk: ready version=31.1:MAGISK:R enforce=Enforcing`,
  `post-process: mode=magisk builtin=0 modules=0 lsp=0 lsp_running=0
  services=0 force=0 apply=1 need=0`, `session: done enforce=Enforcing`.
- `session.status`: `state=done`, `mode=magisk`, `magisk=31.1:MAGISK:R`,
  `zygisk_builtin=0`, `zygisk_modules=0`, `lsp_module=0`, `lsp_running=0`,
  `enforce=Enforcing`.
- Device stayed alive; `magiskd` pid present; no panic.

## root_access re-gate

- The session `magisk-seed.sh` contains no `root_access` write (only the
  per-uid policies). `gate2.log` contains no `root_access` line.
- The pre-existing DB value stayed `root_access=3` from earlier branch runs;
  the follow-up does not rewrite it.
- Per-uid policy for shell uid 2000 exists (`uid=2000|policy=2`).
- `/debug_ramdisk/magisk su -c id` as shell returned uid 0.
- `run-as org.lsposed.lsprivilege /debug_ramdisk/magisk su -c id` returned uid
  0, so the app-uid post-process transport still works without the global
  grant.

## App direct run (recorded, not a gate)

The debug APK with the candidate native was installed and the direct
(app-uid, Shizuku off) run failed at
`[-] slide perf open errno=13` / `sigreturn KASLR slide leak failed`. This is
the documented direct-mode limitation (SELinux/perf_event_paranoid); the profile
keeps `recommend_shizuku=1`. The app post-process card/countdown path was not
exercised because the Shizuku server was not running on this cold boot.

## Post-dialog change re-run (2026-12-09, detect-only)

After the confirm-dialog change, `setup.sh` calls `post-process.sh` with
`APPLY=0`: the session script records `session.status` and must not restart
zygote. The app owns the applied run after the user confirms.

- First cold attempt on this build rebooted after `exploit start` and before
  the session script wrote a log. Per `KERNEL-PANIC-01`, a same-build cold
  rerun was performed instead of attributing the reboot to the change.
- Rerun PASS (cold boot, uptime 37 s): `gate5.log`
  `post-process: mode=magisk ... force=0 apply=0 need=1` and
  `session: done enforce=Enforcing`.
- `session.status`: `state=done mode=magisk zygisk_modules=1 lsp_module=1
  lsp_running=0 enforce=Enforcing`.
- `zygote64`/`zygote` pids were 809/810 before and after the run (no restart);
  `magiskd` 11769; `Enforcing`; `handoff: Magisk session settled;
  KernelSU probe skipped`.
- The app confirm dialog itself was not device-tested (Shizuku server was not
  running); it is covered by the Kotlin tests and the debug APK build.

- On-demand apply (the dialog's run action) was exercised with
  `MODE=magisk FORCE=0 APPLY=1 sh post-process.sh` through
  `/debug_ramdisk/magisk su`: `gate6.log` shows `apply=1 need=1` and the
  zygisk stage; `zygote64`/`zygote` changed 809/810 → 17001/17002, `lspd`
  15790 started, `session.status` shows `lsp_running=1`, `Enforcing`.
  The `magisk su` client returned 255 with `failed to fill whole buffer`
  because magiskd restarts during its own su call; the app therefore treats
  `session.status` as the outcome and no longer reports a false failure from
  that exit code.

## GKI manager soft-reboot test (2026-12-10)

- Initial state on the Nothing: Zygisk Next was the live provider
  (`ksud zygisk info` `{"id":"zygisksu",...,"state":"running"}`); the SukiSU
  built-in was `enabled:false`. A FORCE=1 post-process with the manager CLI
  in that state rebooted into recovery. The device came back with slot `_a`
  unrooted (`su` absent, no `kernelsu` in `/proc/modules`, SukiSU manager
  `未安装`).
- LSPrivilege re-rooted it through Shizuku (`child is root!`, `kernelsu`
  loaded, `su` uid 0).
- Built-in test: `ksud module disable zygisksu`, then
  `ksud zygisk switch builtin`; `ksud zygisk info` became
  `{"id":"builtin","name":"NyaZygisk","state":"running"}`, and
  `ksud zygisk status` reported `enabled:true`, `fully_active:true`,
  `zygote_injected:true`, monitor/daemon pids present.
- Detection then reported `builtin=1 modules=0 active=1 lsp=1 lsp_running=1`.
  Provider-module detection now requires a `bin/zygiskd` (or the `zygisksu`
  id); LSPosed's `zygisk/` payload no longer counts as a provider.
- FORCE post-process logged
  `==> post-process: manager soft reboot (/data/adb/ksud)` and one run
  looked clean (uptime 1287→1307, zygote 1565→12175). A later direct
  `ksud soft-reboot` under built-in restarted zygote and then dropped the
  device into recovery. `ksud`'s `soft_reboot()` daemonizes, shuts down
  built-in Zygisk, runs the emulated-soft-reboot stage and replays
  `post-fs-data`/`services`; the Shizuku path can return before that child
  acts. Approved fallback: built-in uses `ctl.restart zygote`; provider
  modules keep the manager CLI. Zygisk Next was restored (`info` zygisksu
  running, `zn-daemon` alive, `disable` marker removed).
- Fixes kept in the shipped build: runtime `/proc/modules` manager selection;
  no `rc!=0` zygote fallback (only a missing manager CLI reaches the generic
  path); active-provider detection; provider-module filter.
- Countdown no-op fix: the app previously passed `force=false` for the
  countdown and "run now"; with `lspd` already running, `post-process.sh`
  computed `need=0` and skipped the restart. The app now executes
  `force=true` for explicit/countdown runs.
- RescueParty root cause (captured via SukiSU manager's own 软重启, not the
  app): logcat shows `RescueParty: Factory reset disabled status: false`,
  `Attempting rescue level FACTORY_RESET`, `uncrypt --reason=RescueParty,null`
  and system_server `Rebooting, reason: recovery`. The soft-reboot boot replay
  feeds RescueParty while the LSPrivilege-root + NyaZygisk + LSPosed +
  hybrid_mount stack has unstable boots (e.g. traced process SIGABRT).
  Manager UI soft reboot also lands in recovery, so the app cannot make this
  primitive safe.
- SukiSU source check: the manager's soft reboot uses
  `execKsud("soft-reboot", newShell=true, globalMnt=true)` and executes its
  own `applicationInfo.nativeLibraryDir/libksud.so debug su -g` without an
  outer su. `RootLauncher` now executes `SessionPlan.daemon` (the bundled
  libksud.so) the same way when executable, with `su -mm -c` as fallback;
  `post-process.sh` wraps the manager soft-reboot in `setsid` for the
  ksuctl-denied context (`failed to switch to init group: Operation not
  permitted`).
- KernelSU manager auto-open: upstream `ksud late-load` step 14 force-stops
  and then starts the manager so it rebinds a fresh ksu fd. Root grants work
  without that UI start (verified by force-stopping the opened manager and
  running `su`). The native launcher now prepends a PATH entry whose `am`
  passes `force-stop` through but drops `start`, only for the KERNELSU route.
  With original KernelSU selected, the manager stays closed, LSPrivilege is
  still `topResumedActivity`, manager pid is absent, and `su -c id` is root.
- APatch-selected auto-start fix: with APatch selected the handoff left the
  provider enabled but not injected (`builtin=0 modules=1 active=0
  lsp_running=0`); `hasZygiskProvider` was active-only, so the card appeared
  but no countdown started. It now includes `zygiskBuiltin || zygiskModules ||
  zygiskActive`; disabled modules remain excluded by the provider scan. Auto
  run uses the same `force=true` as the card. Verified on the Nothing with
  APatch: `runner uid=0 ctx=u:r:magisk:s0`, `force=1 apply=1 need=1`,
  `manager soft reboot (/data/adb/apd)`, device online.
- Skipped-exploit fix: a run that logs `KernelSU already has root; skipping
  exploit` no longer reaches `onRunCompleted`; the app logs
  `post-process: skipped because the exploit did not run` and shows no
  countdown.
- Manager-lib end-to-end: `ManagerScanner` resolved Nova's randomized
  `liblaapkjdiji.so`; executing it as shell with `debug su -g` returned uid 0.
  `RootLauncher` now runs that daemon directly (no su hop), feeds the
  post-process command, and `post-process.sh` wraps the manager soft-reboot
  in `setsid`. A stale APK asset (4431 bytes instead of 4532) had made earlier
  app tests run the old script; after a clean rebuild the APK was verified to
  contain the runner-uid line.
- Clean cold end-to-end (fresh exploit, built-in active, ZN disabled):
  `session.log` showed `runner uid=0 ctx=u:r:ksu:s0`, `force=1 apply=1 need=1`
  and `manager soft reboot (/data/adb/ksud)`. The device stayed up; zygote
  moved 1561→17056 (start time 190.26s vs uptime 270.78s), lspd 17117,
  `fully_active=true/zygote_injected=true`, Enforcing, no recovery. Earlier
  `pidof` at +39s was a premature read before the emulation completed.
- The Magisk/OnePlus paths are unaffected.

## Not covered

- Shizuku app run and the post-process card, 10-second countdown, cancel and
  manual action on the device (unit tests cover the policy).
- Zygisk-provider auto-start case: this device state has `zygisk_modules=0`,
  `lsp=0`; `need=0` is the expected baseline.
- 32-bit ashmem compat client.
- A second cold boot for the Magisk-session half (gate 2 ran warm on the same
  boot after the cold CLI gate).