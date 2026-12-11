[English](oneplus-7-pro-4.14-reviewfix-PASS.md) | [简体中文](oneplus-7-pro-4.14-reviewfix-PASS_ZH.md)

# ONEPLUS-414-REVFIX device gate: OnePlus 7 Pro 4.14 review-fix batch, PASS

Commits `2991dec75d`..`a3790b89b5` on top of `5bb0a5d8` (`chore: drop the stale PR note and
codegraph index`); candidate binary sha256
`f9078342c801105d5f4889cc1ea9c71c822f24a043cf881fd20d085d15b0f44e`, packaged app
`versionCode=671`. Date 2026-12-12.

## Device and entry point

- OnePlus 7 Pro `GM1910`, Android 11, `uname -r` `4.14.190-perf+`, bootloader
  locked, serial `82c9e320`.
- CLI gate: cold boot (`boot_id` `ac99f43b-4e9b-43ad-bf72-6bb8c05ee990`,
  `uptime` 0 min at start), `adb shell` uid 2000, `Seccomp: 0`, SELinux
  `Enforcing`, no `kernelsu`/`kernelpatch` in `/proc/modules`, CPUs 0-7 online
  (`cpu4`/`cpu5` online). CPU pair from the profile: `4/5`.
- Command:
  `LSPRIVILEGE_HOME=/data/local/tmp LSPRIVILEGE_KSU_LOG=/data/local/tmp/session.log TMPDIR=/data/local/tmp ./lsprivilege-new --load-prebuilt-profile /data/local/tmp/profile-app.bin --manager-package com.topjohnwu.magisk`
  with the app-dumped profile (recommended 4/5).
- App gate: second cold boot (`boot_id` `241f3949-…`, `uptime` 0 at start),
  Shizuku 13.6.0 `uid=2000 Seccomp=0`, app 671, Magisk `31.1:MAGISK:R`.
  The packaged lib in the APK is sha256
  `f7082aa4017286d3006fed31f426ea59195c974b59397361522ffde5f97665b6` (stripped
  candidate); it contains the new settle/watchdog strings.

## Result

CLI run:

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

`session.log` (`/data/local/tmp/session.log`):

```
[*] session start uid=0 enforce=Permissive
[*] session: done enforce=Enforcing
```

`getenforce` after the run: `Enforcing`; uptime continued (no panic, no
reboot). W3 was skipped because the shell entry carries no seccomp filter.

App run (Shizuku, full session):

- Native: `child is root with full credentials!`, settle window 25000 ms,
  `Magisk session settled`.
- Magisk bootstrap: `magisk: ready version=31.1:MAGISK:R`;
  post-process detect-only wrote `lsp_running=0`.
- Post-process applied (provider active, `lspd` not running): `lspd` pid
  18019, zygote/zygote64 `19269/19270`, `session.status` shows
  `lsp_running=1`, `enforce=Enforcing`; the app UI was killed by the zygote
  restart and the device returned to the lock screen. The 10 s countdown
  dialog was not captured frame-by-frame; its execution is proven by the
  fresh `lspd`/zygote pids and the status file.
- `getenforce`: `Enforcing`.

Skipped-run case (no reboot, Magisk session alive):

- Native: `Magisk already has root; skipping exploit (cold boot for a clean
  run, or enable the forced test)`.
- App: `post-process: skipped because the exploit did not run`; no
  post-process card on the main screen; exit code 0.

Observation: an earlier CLI run used the exported
`build/kernel-profiles/4.14.190-perf+.bin`, whose recommended pair was the
default 0/1; it completed on 0/1 and is informational only, not a gate. The gate
profile above is the app dump with 4/5.

Observation: the countdown cancel path was not exercised separately on the
device; the countdown/apply execution is proven by the post-process outcome.

Observation: the first app attempt exited 1 with
`[-] profile cores 4/5 not in allowed cpuset`. Retry after the cores settled
passed with `main=4 consumer=5`. This matches the known transient
hotplug/affinity condition; the hard-fail (B4) prevents the old silent 0/1
fallback.

## Logs

- Host evidence (untracked): `build/review/gate-run1-4.5.log`,
  `build/review/gate-session1.log`, `build/review/oplus-app-run/`,
  `build/review/oplus-app-skip/`, `build/review/ui-app*.xml`.
- Device: `Download/lsprivilege-debug-log/20261212-001921/` (full app run),
  `20261212-002408/` (skip), `20261212-001445/` (first attempt, affinity
  rejection); each has `profile.conf`/`profile.bin` and the session log.

## Change description

- Restores the dirty fail-stop and join ceiling for the sigreturn race entry
  (route-local starter, live-worker refusal, 600 s watchdog).
- Derives the Magisk settle from the profile's handoff window (25 000 ms with
  the shipped tuning) instead of a hardcoded loop.
- App: skipped runs never prompt post-processing on any manager; a failed
  apply cannot be hidden by a stale `session.status`; the countdown runs on
  the main dispatcher.
- `cmp_disasm` (seven targets, including `sigreturn_waiter_thread`) PASS with
  annotated address operands only; the intentionally changed
  `sigreturn_attack_write` joins the next baseline.
- No panic; `Enforcing` retained; session-only root as designed.