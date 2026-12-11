[English](oneplus-7-pro-4.14-B2-B3-PASS.md) | [简体中文](oneplus-7-pro-4.14-B2-B3-PASS_ZH.md)

# ONEPLUS-414-B2/B3 device gate: OnePlus 7 Pro 4.14 app + Magisk/Zygisk/LSPosed, PASS

> Provenance (2026-12-11 review): the tested commit was not recorded; the app was
> `versionCode=660`. This record was added in `0493dff1` (`docs(gate): record the OnePlus 4.14 app and Magisk/Zygisk/LSPosed pass`).

> Provenance (2026-12-07 review): the preserved record does not state the effective CPU pair; the validated reproduction pair for this device is 4/5. The later C review-fix gate passed 3/3 at 4/5. This historical PASS predates the review fixes.


Branch `feat/oneplus-414-43499`; date 2026-12-06. Follows the B1 gate
(`oneplus-7-pro-4.14-B1-PASS.md`, commit `2c4fbd12`).

## Device and entry

- OnePlus 7 Pro `GM1910`, Android 11 `GM1910_21_220617`, `uname -r`
  `4.14.190-perf+`, bootloader locked. Fresh cold boot: `sys.boot_completed=1`,
  `Enforcing`, no `magiskd`/`lspd`.
- Debug app `org.lsposed.lsprivilege` from this branch, built with `minSdk 30`
  (first Android 11 device; API scan found no unguarded API-31 calls).
- Shizuku `13.6.0.r1086` started over adb with its own starter
  (`/data/app/.../moe.shizuku.privileged.api-.../lib/arm64/libshizuku.so`);
  the app's Shizuku path runs in the shell uid 2000, `Seccomp=0`.
- Magisk app `com.topjohnwu.magisk` installed. The session payload is extracted
  from its public APK by the app (`SessionPayloads`); no Magisk binary is
  bundled in the repository.

## Direct app-UID path (rejected)

Run with the app's own uid, Shizuku off:

```text
[+] startup limits pid=12998 NoNewPrivs=0 Seccomp=2 Seccomp_filters=?
[-] slide perf open errno=13
[!] sigreturn KASLR slide leak failed
exit code=255
```

The untrusted-app SELinux domain and `perf_event_paranoid` refuse
`perf_event_open` (`EACCES`; the app's seccomp filter is installed but is not
the deciding gate); the slide stage cannot start. The profile therefore sets
`recommend_shizuku = 1` and the app turns the Shizuku toggle on. The direct
path stays selectable.

## Shizuku path

The first app/Shizuku run reached the holder leak but failed the stack-base
probe:

```text
[*] sigreturn holder samples=9 votes=7 sf=ffffff80217fbcb0
[!] sigreturn stack-base probe failed
```

The native process is spawned by the Shizuku `UserService` (an ART process);
its inherited signal mask can leave the probe signal blocked across `exec`, so
the `rt_sigreturn` handler never runs. Fix: the probe uses `SIGRTMIN` and
unblocks it on the waiter thread before firing. The next run:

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

The final cold-boot app/Shizuku run repeated the full chain and executed the
detached session script:

```text
==> magisk: start uid=0 enforce=Permissive
==> magisk: ready version=31.1:MAGISK:R enforce=Enforcing
==> zygisk: builtin=0 modules=1 lsp=1 force_z=0 force_lsp=0
==> session: done enforce=Enforcing
```

- Magisk: `magiskd` (root), `magisk -v` = `31.1:MAGISK:R`.
- Zygisk Next: `zn-daemon`, `zn-nsdaemon-zygote`, `zn-zygisk-companion64
  zygisk_lsposed`; new `zygote64`/`zygote` and `system_server` after the
  restart.
- LSPosed: `lspd` (root); manager `2.2.2 (7954)` shows **已激活** (activated),
  API 102, system `11 (API 30)`; `/data/adb/lspd/log/verbose_*.log` contains
  `sent service to bridge`.
- `getenforce` = `Enforcing`; `sys.boot_completed=1`; no panic or reboot.
- The zygisk stage is executed through `magisk su` so it runs in the magisk
  domain; the root shell's `shell` domain cannot read `/data/adb/modules` or
  restart zygote under Enforcing.

The app UI is killed by the zygote restart; the detached root child finishes
the session. Relaunching the app reconnects to Shizuku and creates a fresh
`UserService`; the run log and the session log/status remain on disk.

## Artifacts

Device `/sdcard/Download/lsprivilege-debug-log/20261206-104102/`:

| File | Content |
|---|---|
| `lsprivilege-shizuku-0.log.txt` | app/Shizuku run output |
| `profile.conf` / `profile.bin` | effective profile sent to native |
| `session.log` | detached Magisk/Zygisk session log |
| `session.status` | `state=done`, `enforce=Enforcing` |

`session.status` is written at the end of the session. In the gated build the
`magisk`/`lspd` fields were empty because the status block ran in the shell
domain; the current script captures the Magisk version before the zygisk stage
and queries `lspd` through `magisk su`. Those commands were validated on the
live session (`mv=31.1:MAGISK:R`, `lspd=13984`, `enforce=Enforcing`).

## Limits

- Direct app-UID execution is not usable for this kernel (`perf_event_open`
  denied); Shizuku is required.
- The session is runtime-only: a reboot returns to the stock, non-root state
  (`Enforcing`, no `magiskd`/`lspd`). Boot persistence is out of scope.
- The session bootstrap uses the installed Magisk APK's own runtime; it does
  not bundle, download or patch Magisk, and it does not touch the boot image.
