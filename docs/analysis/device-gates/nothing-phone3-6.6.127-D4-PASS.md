[English](nothing-phone3-6.6.127-D4-PASS.md) | [简体中文](nothing-phone3-6.6.127-D4-PASS_ZH.md)

# NOTHING3-6.6.127-D4 device gate: Nothing Phone 3, PASS (GKI smoke)

Commit `58337bd7` (`fix(native): keep the 98260 ptimer W2 uid protocol`); app
`LSPrivilege 1.2+649`, built from the D4 98260 fix; branch
`feat/oneplus-414-43499`. Date 2026-12-08. This is a single-run GKI smoke of
the existing 6.6 route, not a 3-run gate and not a 4.14 C result.

## Device and entry point

- Nothing Phone 3, product `Metroid`, model `A024`, Android 17,
  `uname -r` `6.6.127-android15-8-gf0987337fa35-ab15756704-4k`; serial
  `00020159N000284`.
- Cold boot after the D3 reset: `sys.boot_completed=1`, `Enforcing`, boot
  reason `reboot,shell`; no `ksud`/`apd` process.
- App profile `6.6.127` supported; root manager `com.sukisu.nova`; CPU pair
  `2,3`; Shizuku `已就绪`; the app safe-mode switch was left at its default
  (off). The device modules were present; D5 records the enabled-module
  postprocess. No forced attack.

## Result

The D4 run passed:

- `W1: SELinux byte fix` wrote `SELinux permissive`; `W1b:
  panic_on_warn=0, no write`.
- `W2: fake cred` then `W2: fake uid` completed; the ptimer child returned
  `child uid = 0`; `child is root!`.
- `no seccomp filter; skipping W3` (the Shizuku shell entry has no seccomp
  filter, so W3 is not applicable on this path).
- `exploit complete`; `handoff: child=28213 alive=1 sent=1 errno=0`;
  `native exited code=0`; `KernelSU ready`.
- `getenforce=Enforcing`; `sys.boot.reason=reboot,shell`; no panic.
- The app stayed alive and the device remained usable.

Log `20261208-165253/lsprivilege-shizuku-0.log.txt` (121 lines) contains the
W1/W2/handoff markers and no error line.

## Post-handoff evidence

The device stayed in the post-run state; the root shell was queried directly:

```
su -c id
uid=0(root) gid=0(root) groups=0(root) context=u:r:ksu:s0
grep -i kernelsu /proc/modules
kernelsu 487424 0 - Live 0x0000000000000000 (O)
su -c id
uid=0(root) gid=0(root) groups=0(root) context=u:r:ksu:s0
getenforce
Enforcing
uptime
 17:17:46 up 37 min, 0 users, load average: 7.77, 6.77, 6.05
sys.boot.reason
reboot,shell
```

The second `su` confirms a stable root shell, not a one-shot race artifact;
the KernelSU module is Live and SELinux is enforcing.

## Logs

- `Download/lsprivilege-debug-log/20261208-165253/lsprivilege-shizuku-0.log.txt`
- The same directory holds `profile.conf` and `profile.bin` for the 6.6.127
  profile.

## Change description

The 98260 ptimer child writes a four-byte uid; its backend uses the uid-only
`verify_w2_uid_stage`. The 4.14 sigreturn and 43499 children send the 40-byte
`W2Probe` and keep the complete W2 verifier. The D2/D3 failure history is in
`nothing-phone3-6.6.127-D2-FAIL.md`.

Host/static checks before this run: NDK build zero warnings; `cmp_disasm` six
4.14 functions PASS; `make -C src lint-tidy` 0; `:app:testDebugUnitTest` and
`:profile-core:test` green; the route host test passes. The full x86
`native-host-tests` is still blocked by the pre-existing
`tcp_zerocopy_route_test` `yield` instruction; the suite minus that target
builds and every remaining host test runs green. The two host warnings are
the pre-existing `profile/binary.cpp` unused-parameter warnings, not from
this batch.

## Boundaries

This is one GKI smoke, not three cold runs. It does not cover APatch `kp`,
GKI routes other than the 6.6.127 profile, or the 32-bit ashmem compat path.
The enabled-module postprocess is covered separately by D5; the 4.14 C result
remains the separate D2 gate.