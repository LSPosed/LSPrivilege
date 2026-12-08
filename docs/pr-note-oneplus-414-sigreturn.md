# feat: integrate the OnePlus 7 Pro 4.14 sigreturn route and session post-processing

## Summary

Adds a Linux 4.14 kernel route for the OnePlus 7 Pro (GM1910, Android 11,
`4.14.190-perf+`) that reaches a rooted child from a Shizuku shell and hands it
a detached session script. The script brings up Magisk, Zygisk Next and LSPosed
for the session and restores SELinux to Enforcing. Direct app-UID execution is
selectable but cannot run `perf_event_open` under the untrusted-app SELinux/`perf_event_paranoid` policy; the
profile now recommends Shizuku. The app offers Magisk on non-GKI profiles,
tags session logs by the actual manager, and guides a first-time user through
an interruptible zygote restart (or a GKI soft reboot) once Zygisk/LSPosed are
enabled.

## Changes

- **Route contract**: `sigreturn_stack` (route id 5), `kernel.image_text_base`,
  `route.sigreturn_stack` profile fields (27), Kotlin `SigreturnConfig`, major-4
  acceptance, host/Kotlin tests.
- **Middleware**: `src/core/route/sigreturn_stack_route.{h,cpp}` with a perf
  `futex_wake` KASLR slide, a `file_operations` table parked on the select
  fd_set stack, a configfs channel, and the credential write.
- **Backend**: `cve_2026_43499_sigreturn` (wire id 4) with its own race entry,
  a channel-based `init_task.tasks` walk, the W2 credential write, and the
  detached handoff script.
- **Kernel data addressing**: image data is reached through the KASLR image
  mapping (`image_base + offset`); the linear alias is not valid on this kernel.
- **App session**: `SessionPayloads` copies `session.sh`/seed/zygisk helpers and
  extracts the Magisk runtime from the installed `com.topjohnwu.magisk` APK;
  `RunArtifacts` keeps the detached session files across the zygote restart;
  `minSdk` is 30 for Android 11.
- **Signal probe**: the sigreturn probe uses `SIGRTMIN` and unblocks it on the
  waiter thread, because a Shizuku-spawned child inherits a blocked mask.
- **Manager selection**: `ManagerScanner` classifies Magisk/KernelSU/APatch and
  applies the non-GKI rule (below 5.10): non-GKI shows Magisk only before
  “show all”; GKI does not select Magisk, and “show all” lists it as
  explicitly unsupported and unselectable. Downstream KernelSU managers
  remain discoverable by their ksud library.
- **Log tags**: `[mag]`/`[ksu]`/`[apd]` follow the real manager; the native
  skip line reports Magisk when the Magisk session is active.
- **Post-processing**: a shared `zygisk-detect.sh`/`post-process.sh` detects
  built-in Zygisk, enabled Zygisk modules and LSPosed, writes `session.status`,
  and restarts zygote only when needed. Non-GKI uses the Magisk pseudo reboot;
  GKI uses `setprop ctl.restart zygote` (soft reboot).
- **UI**: a top-of-screen post-processing card for first-time users, a
  cancellable 10-second countdown, and an advanced “force post-processing”
  switch. The new AIDL method reuses the existing Shizuku bind/callback path.
- **Bootloop safety**: skip the heavy stage when `lspd` is live, reset the
  Magisk bootloop counter before the one needed daemon restart, and recover
  mode-000 secure-mode module markers; the app-uid Magisk policy is seeded for
  the direct post-process path.
- **CPU affinity guard**: the Shizuku UserService and direct path log
  `Cpus_allowed_list` and refuse a pair outside it instead of letting
  `RuntimeConfig` silently fall back to 0/1; the 4.14 profile defaults to
  `recommended_cpus 4/5`.
- **Magisk handoff**: C waits for the per-run `session: done` and
  `enforce=Enforcing` marker for the full settle budget, then Done; a marker
  timeout falls back to the original probe. The app also rewrites the old
  `KernelSU module load pending` line for A fallback. The native hard-fails an
  unavailable CPU pair instead of silently running 0/1.
- **Profile**: `app/src/main/assets/kernel_profiles/4.14.190-perf+.conf`,
  `recommend_shizuku = 1`.
- **Docs**: plan, B1 and B2/B3 device gates, `SUPPORTED_DEVICES` entry.

## Verification

| Check | Result |
|---|---|
| NDK 28.2 build | success, zero warnings |
| Host tests (`sigreturn_stack_route`, `handoff_probe`, `backend_contract`, `route_policy`, `component_catalog`, `profile_binary`, `route_catalog`, dataflow) | pass |
| `tools/cmp_disasm.py` | PASS; `run_main_route_threads` 413 instructions; other five IDENTICAL/LAYOUT-SHIFT |
| App unit tests | 101 run, only the 3 pre-existing golden failures |
| B1 device gate | cold boot, CLI, exit 0, `child is root!`, `Enforcing`, no panic |
| B2/B3 device gate | cold boot, app + Shizuku, Magisk 31.1, `zn-daemon`, `lspd`, LSPosed 2.2.2 activated, `Enforcing` |
| App post-processing gate | 4.14 picker shows Magisk only before “show all”; `[mag]` logs; card/countdown/cancel; card apply restores `zn-daemon`/`lspd`, `bootloop=0`, `Enforcing` |
| CPU-affinity / A/B/C analysis | App tests 110 (3 known); A 3/3 pass, B rejected 3/3 panic, C 3/3 pass at 4/5; CPU fallback hard-fails; `docs/analysis/oneplus-414-cpu-affinity-thermal.md` |

Gate records:
`docs/analysis/device-gates/oneplus-7-pro-4.14-B1-PASS.md`,
`docs/analysis/device-gates/oneplus-7-pro-4.14-B2-B3-PASS.md`,
`docs/analysis/device-gates/oneplus-7-pro-4.14-app-postprocess-PASS.md`.

## Risks and limits

- Direct app-UID execution fails at `perf_event_open` (`EACCES` from SELinux/`perf_event_paranoid`); Shizuku is
  required for this device and the profile recommends it.
- The session is runtime-only; a reboot returns to the stock, Enforcing state.
  The bootstrap uses the installed Magisk APK's runtime and does not patch or
  flash the boot image.
- `make -C src lint-tidy` fails in this environment on the pre-existing NDK 27
  `PAGE_SIZE` macro conflict (`core/kernel/constants.hpp`); the NDK 28.2 build
  is clean. This is unrelated to the change.
- The Magisk/Zygisk scripts run from the session's root child; the zygisk stage
  goes through `magisk su` so it runs in the magisk domain under Enforcing.
- The GKI soft-reboot path was not exercised by the D4 attack smoke. The
  later D5 frontend/postprocess run had Zygisk Next/LSPosed modules enabled
  and did execute it (`force=1 apply=1 need=1`, `post-process: soft reboot`).
  The 4.14 batch itself had no GKI device.
- The Magisk session must not restart `magiskd` repeatedly; the scripts skip
  when `lspd` is live, reset the bootloop counter before the needed restart,
  and recover secure-mode markers.
- A big core can go offline mid-run; the app preflight rejects an excluded
  pair and logs `Cpus_allowed_list`, but a core going offline under the race
  remains a known issue. The `lmh-dcvs` 75000 readings are thresholds, not
  measured temperature. Do not run back-to-back.
- The native immediate-Done "skip the KernelSU probe" variant (B) is **not
  shipped**: it panics **3/3 on the validated 4/5 pair**, including a cooled
  CLI run. The shipped **C** build keeps the settle without probing KSU: it
  waits for the Magisk session marker (`session: done` and
  `enforce=Enforcing`) for the full post-dispatch budget, then Done; a marker
  timeout falls back to the original probe. C passed 3/3 cold app runs at 4/5
  with no KSU line. The native also hard-fails an unavailable selected pair
  instead of silently running 0/1.

## Review fixes (2026-12-07)

The static review fixes are in `fd2aef42` (native), `bd8a9d4f` (app),
`6ccba375` (session scripts), `e6245270` (profile contract), `503f8731`
(C marker), `20b0646a` (clang-tidy), and `ec00a658` (stale fixtures):

- the sigreturn layout is published once before the holder; W2 verifies all
  credential fields; KASLR rejects ambiguity and underflow;
- the 4.14 compat ioctl offset is `0xd8a380`; an unavailable CPU pair is a
  hard failure instead of a silent 0/1 run;
- post-processing runs off the binder thread and shares the attack operation
  guard; `session.status` is invalidated at the run boundary; the script
  restores Enforcing on failure and only writes the C marker on success.

Final D2 (app build `1.2+648`, commit `ec00a658`, native `20b0646a`) passed
3/3 cold runs at 4/5: `20261208-043820`, `20261208-044103`,
`20261208-044329`; each logged
`child ids=0/0/0 0/0/0 securebits=0 caps=ffffffffffffffff`,
`Magisk session settled; KernelSU probe skipped`, and `Enforcing`. The gate
record is `docs/analysis/device-gates/oneplus-7-pro-4.14-D2-PASS.md`.

### GKI smoke (2026-12-08, separate from the 4.14 D2 gate)

A single Nothing Phone 3 run (kernel `6.6.127-android15-8-gf0987337fa35-ab15756704-4k`,
app `1.2+649`, commit `58337bd7`, Shizuku, manager `com.sukisu.nova`, CPU 2/3,
device modules present, app safe-mode default off) completed: `child uid = 0`, `native exited code=0`,
`KernelSU ready`, `Enforcing`, no panic. The 98260 ptimer child keeps the
four-byte uid protocol and the uid-only W2 verifier; the 4.14 sigreturn and
43499 children keep the complete 40-byte credential probe. Log
`20261208-165253`. Post-handoff: `su -c id` returned
`uid=0(root) ... context=u:r:ksu:s0` twice, `kernelsu` was `Live`, and
`getenforce` was `Enforcing`. This is a smoke, not a 3-run GKI gate. The separate D5 frontend/postprocess run had
Zygisk Next/LSPosed modules enabled and exercised the GKI soft reboot
(`force=1 apply=1 need=1`, `post-process: soft reboot`); it also recorded the
inactive-APatch picker/mislabel finding. See
`docs/analysis/device-gates/nothing-phone3-6.6.127-D4-PASS.md` and
`nothing-phone3-6.6.127-D5-PASS.md`.

On a clean reboot the Nothing device booted with the APatch manager installed
(`/data/adb/apatch` present) but no usable root: `su` was not found and
`/system/bin/kp` was absent. The normal APatch run (no force-attack) then
completed W1/W2, `child is root`, the handoff, native exit 0, and
`APatch ready`; the handoff loaded `kernelpatch` and `su` worked afterwards
(`u:r:magisk:s0`). The forced GKI postprocess executed the soft reboot. App `1.2+655` also shows Magisk in the GKI
`Show all apps` list with an explicit `not supported on this device yet`
note and disables selection. See
`docs/analysis/device-gates/nothing-phone3-6.6.127-D6-PATCH-PASS.md`.

## D7 (2026-12-08, app 660)

- OnePlus 4.14 Magisk: full attack + handoff passed; `Magisk 31.1:MAGISK:R`,
  `mode=magisk`, `Enforcing`, no panic. The device modules are disabled in this
  test state (`modules=0`, `lsp=0`), so `need=0` and `lsp_running=0` are the
  expected baseline. Log `20261208-223535`; gate
  `docs/analysis/device-gates/oneplus-7-pro-4.14-D7-MAGISK-PASS.md`.
- Nothing 6.6 cold APatch: a first cold run rebooted during W2; the same build
  then passed after reboot with `APatch ready`, manager soft reboot
  `/data/adb/apd`, `lspd` 25890, `lsp_running=1`, `Enforcing`, no panic. Per
  `KERNEL-PANIC-01` the first reboot is recorded as unreproduced, not a code
  failure. Logs `20261208-223829` and `20261208-225613`; gate
  `docs/analysis/device-gates/nothing-phone3-6.6.127-D7-COLD-APATCH-PASS.md`.
- Nothing SukiSU: PASS on its own cold boot with `com.sukisu.nova` selected;
  `KernelSU ready`, `u:r:ksu:s0`, `kernelsu` Live, `ksud` 15644,
  `lspd` 15749, `lsp_running=1`, `Enforcing`, no panic. Log
  `20261208-231322`; same D7 gate document.
- Effective-manager label (app 663): `RuntimeConfig::manager_name()` scans
  `/proc/modules`; with SukiSU root and APatch selected but inactive the native
  now logs `KernelSU already has root; skipping exploit`, not APatch. APatch
  remains selectable because selection is the activation path.
- 32-bit ashmem compat is not tested: the app and D2/D7 runs are arm64 and
  there is no 32-bit route client. The OnePlus 4.14 profile has the
  `ashmem_compat_ioctl_off` field; the client path is not exercised.
