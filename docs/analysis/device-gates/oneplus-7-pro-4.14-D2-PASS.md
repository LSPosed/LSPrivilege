[English](oneplus-7-pro-4.14-D2-PASS.md) | [简体中文](oneplus-7-pro-4.14-D2-PASS_ZH.md)

# ONEPLUS-414-D2 device gate: OnePlus 7 Pro 4.14 final review-fix app + C, PASS

Commit `ec00a658` (`test(profile): refresh the stale exporter and legacy fixtures`),
native `20b0646a` (`fix(native): satisfy clang-tidy optional access`); branch
`feat/oneplus-414-43499`. App build `LSPrivilege 1.2+648`, built 2026-12-08
04:35. This gate covers the final review-fix binary, not the earlier D1.

## Device and entry point

- OnePlus 7 Pro `GM1910`, Android 11, `uname -r` `4.14.190-perf+`, bootloader
  locked, serial `82c9e320`.
- Cold boot before each run: `sys.boot_completed=1`, `Enforcing`, no
  `magiskd`/`lspd`, CPU 4/5 online.
- Entry: app → Shizuku UserService, uid 2000, `Seccomp: 0`, SELinux
  `u:r:shell:s0`; CPU pair 4/5; modules user-disabled; no forced attack.
- The review fixes include the C marker wait, complete W2 credential probe,
  `0xd8a380` compat offset, app run/status guards, and the session-script
  fail-safe paths.

## Result

Three cold runs passed:

| Run | Log directory | Main/consumer | W2 | Native | C handoff | Panic |
|---|---|---|---|---|---|---|
| 1 | `20261208-043820` | 4 / 5 | `0/0/0 0/0/0 securebits=0 caps=ffffffffffffffff` | exit 0 | `Magisk session settled; KernelSU probe skipped` | no |
| 2 | `20261208-044103` | 4 / 5 | same | exit 0 | same | no |
| 3 | `20261208-044329` | 4 / 5 | same | exit 0 | same | no |

Each run logged `child is root with full credentials!`,
`==> session: done enforce=Enforcing`, and `getenforce=Enforcing`. No
`kernel_panic`; `sys.boot.reason` remained the normal `reboot,shell` after each
cold boot. The app's `session.status` was fresh (`state=done`, `mode=magisk`).

## Logs

- `Download/lsprivilege-debug-log/20261208-043820/lsprivilege-shizuku-0.log`
- `Download/lsprivilege-debug-log/20261208-044103/lsprivilege-shizuku-0.log`
- `Download/lsprivilege-debug-log/20261208-044329/lsprivilege-shizuku-0.log`

Each directory also contains `profile.conf` and `profile.bin`, showing the
resolved 4.14 profile and the exact PRIV1 v2 bytes sent to native.

## Change description

The gate validates the final review fixes end to end: the layout publication
and full credential readback, KASLR/geometry validation, the C session-marker
wait, the app status/operation guards, the fail-safe session scripts, and the
refreshed profile fixtures. `:app:testDebugUnitTest`, `:profile-core:test`,
`make -C src lint-tidy`, NDK build, and `cmp_disasm` were green before this
device run; the native x86 `tcp_zerocopy_route_test` `yield` failure remains a
pre-existing host limitation.

Not covered by this gate: the 32-bit `ashmem` compat callback path, APatch
`kp`, GKI kernels, and sessions with modules enabled. These are explicit
boundaries, not claims of validation.