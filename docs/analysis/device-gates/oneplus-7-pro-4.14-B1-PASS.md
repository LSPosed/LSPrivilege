[English](oneplus-7-pro-4.14-B1-PASS.md) | [简体中文](oneplus-7-pro-4.14-B1-PASS_ZH.md)

# ONEPLUS-414-B1 device gate: OnePlus 7 Pro 4.14 sigreturn_stack, PASS

> Provenance (2026-12-07 review): the preserved record does not state the effective CPU pair; the validated reproduction pair for this device is 4/5. The later C review-fix gate passed 3/3 at 4/5. This historical PASS predates the review fixes.


Commit `fa6ef193` (`fix(route): address kernel image data and walk init_task by pid`),
branch `feat/oneplus-414-43499`; date 2026-12-06.

## Device and entry point

- OnePlus 7 Pro `GM1910`, Android 11 `GM1910_21_220617`, `uname -r`
  `4.14.190-perf+`, bootloader locked.
- Entry: `adb shell` (serial `82c9e320`), uid 2000, `u:r:shell:s0`, SELinux
  `Enforcing` at start, `Seccomp: 0`, KernelSU not loaded,
  `home_dir=/data/local/tmp`.
- Command:
  `LSPRIVILEGE_HOME=/data/local/tmp LSPRIVILEGE_KSU_LOG=/data/local/tmp/session.log TMPDIR=/data/local/tmp ./lsprivilege --load-prebuilt-profile /data/local/tmp/profile.bin`.
- Route `sigreturn_stack`, backend `cve_2026_43499_sigreturn`. The first run
  started from a cold boot (`uptime` 0 min, `sys.boot_completed=1`); the second
  was a warm rerun.

## Result

Two runs, both exit code 0. Key lines from the cold run:

```text
[*] child_pid=7829 child_task=0xffffffd187a5a500
[*] W2: cred attempt 1/15
[*] child uid = 0
[+] child is root!
[+] no app seccomp filter (adb/shell flow); skipping W3
[*] handoff: child=7829 alive=1 sent=1 errno=0
[-] temporary root ready; KernelSU module load pending
```

- W1 installs the `ashmem_misc.fops` table through the rt_sigreturn overlay,
  acquires the configfs channel, restores the real fops and clears the SELinux
  enforcing flag.
- W2 finds the victim task by walking `init_task.tasks` through the channel and
  edits its credential fields; the child reports `uid=0`.
- W3 is skipped: the shell entry has `Seccomp: 0`.
- Handoff: the rooted child's `setsid` worker runs the session script. The
  session log is `session start uid=0 enforce=Permissive` →
  `session done enforce=Enforcing`; `getenforce` is `Enforcing` after the run.
- No kernel panic and no reboot during either run. The `root_child` KernelSU
  probe reports "temporary root ready; KernelSU module load pending"; this is
  expected for the session-only profile, not a failure.

## Logs

Device `/sdcard/Download/lsprivilege-debug-log/20261206-b1-cold/`:

| File | Content |
|---|---|
| `lsprivilege-cli.log` | cold-boot run stdout/stderr |
| `lsprivilege-cli-run2.log` | warm rerun stdout/stderr |
| `session.log` / `session-run2.log` | session script status (`uid`, `enforce`) |
| `profile.bin` | exact PRIV1 profile sent to native |

## Change description

Adds the `sigreturn_stack` middleware (perf `futex_wake` KASLR leak, held
select fd_set `file_operations` table, configfs channel, credential write), the
`cve_2026_43499_sigreturn` backend (channel task walk, W2 credential edit,
handoff script), and the `4.14.190-perf+` profile.

Development failures recorded on the same build and fixed before this gate:

1. Image data (`selinux_state`, `ashmem_misc.fops`) was addressed through the
   linear-map alias; the first PI arm wrote through a bogus address and
   deterministically panicked the device. The route now uses the KASLR image
   mapping (`image_base + offset`), matching the reference chain's `data_addr`.
2. The shared perf task vote leaked non-task direct-map pointers, so W2
   discarded the task. The 4.14 backend finds the victim by pid through
   `init_task.tasks` over the channel instead.

Not covered by this gate: the app/Shizuku entry, Magisk, Zygisk and LSPosed
(batches B2/B3).
