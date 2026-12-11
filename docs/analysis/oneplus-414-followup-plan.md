[English](oneplus-414-followup-plan.md) | [简体中文](oneplus-414-followup-plan_ZH.md)

# OnePlus 4.14 follow-up: session routing and review fixes plan (2026-12-09)

> Current-state note (2026-12-11): the GKI built-in-provider recovery recorded in
> the progress below was traced to the SukiSU Nova randomized `libksud.so` name,
> not to the manager CLI choice; `ManagerScanner.findDaemonBinary` now resolves
> it through the installed APK. The "built-in provider uses `setprop ctl.restart
> zygote`" sentence is superseded and no script change is required. The F4
> "share one daemon-start helper" item was not implemented; the two start blocks
> remain. See `post-review-safety-fixes-plan.md`.

Status: approved by the user's "write the plan document, then execute it" directive
on 2026-12-09. Level: L (session/profile contract, app control plane, and
attack-adjacent native structure).

## Current state and baseline

- Branch `feat/oneplus-414-43499`, baseline commit `71ead405`
  (`docs(device): record the label fix gates`).
- The current post-process policy is status-driven but scattered:
  the card is shown from `SessionStatus.needsPostProcess`, yet the automatic
  countdown runs only when the advanced `force_post_process` preference is set.
  The session kind (`magiskSession`), the log tag, the script `MODE`, the
  manager CLI, and the `su` launcher are derived independently in
  `AndroidLSPrivilegeRepository` and `LSPrivilegeUserService`.
- `MODE` is derived from the kernel family, but the manager is derived from the
  selected package. A non-GKI device that still carries a KernelSU selection
  therefore runs `MODE=magisk` with no Magisk binary and only burns the lspd
  wait.
- The review of `main...HEAD` left these maintainability and contract findings
  open: a 1260-line route unit; 27 profile fields duplicated in two native
  models with four unused fields; three device-session hooks used by one
  backend; three copies of the backend setup stage; a fallback session script
  whose done marker does not match the wait; per-policy text rewriting that can
  no longer match; run-artifact cleanup deleting a log the detached session
  still writes; and a profile key the editor cannot create.
- The user's direction is fixed: non-GKI boots Magisk (pseudo reboot = zygote
  restart), GKI uses the loaded manager's soft-reboot CLI. Users without
  Zygisk/LSPosed get a prompt; users with Zygisk already enabled get an
  interruptible 10-second automatic countdown.

## Goals

1. Make the kernel family the only session-route authority:
   non-GKI is the Magisk route; GKI uses the loaded manager's soft-reboot CLI
   (`/data/adb/ksud` or `/data/adb/apd`), selected at runtime from
   `/proc/modules`. The manager picker and the selection action must reject the
   other family instead of silently running a route that cannot work.
2. Implement the user-visible post-process policy:
   - no Zygisk provider (first-time user): show the card with the install hint;
     do not start automatically;
   - Zygisk provider already enabled (or the force switch is on): show the
     interruptible 10-second countdown automatically, even when the session is
     already active;
   - cancel keeps the card and the manual action;
   - the advanced force switch keeps its meaning: auto-start and force the
     script even when detection is empty.
3. Collapse the duplicated session derivation into one `SessionPlan` and one
   `PostProcessCommand`; remove the `softReboot` parameter that conflates the
   kernel family with the launcher choice.
4. Close the contract and dead-code findings that do not change attack
   behavior: the fallback done marker, the four unused sigreturn profile
   fields, `SessionLog`, the `RunArtifacts` duplicate and log boundary, the
   editor's `image_text_base` gap, and the Kotlin/native validation drift.
5. Land the native structural simplifications in a separate, disassembly-gated
   batch: remove the three device-session hooks from the shared policy
   defaults, extract the shared backend setup stage, split the sigreturn route
   unit, and keep one sigreturn layout model.
6. Remove the persistent `root_access=3` grant from the Magisk seed script and
   record the Magisk APK trust decision as an explicit open question.

## Non-goals

- No change to the attack primitives, the waiter/race/payload sequences, the
  PRIV1 v2 format or version, `kernelsnitch/`, `LegacyProfileConverter.kt`, or
  the v1 conversion.
- No new route, backend id, component kind, or wire version.
- No change to `minSdk` in this plan; it stays a separate product decision.
- Magisk APK signature verification is not implemented in this plan. The
  current extraction trusts the installed package; the plan records the risk
  and asks the user before adding a trust model.
- Device gates and `cmp_disasm` are re-run by the maintainer for the final
  claim; this plan only requires them before merge, not as local host checks.

## Change list

### Batch F1 — app session routing and post-process policy

| File | Change | Reason |
|---|---|---|
| `app/.../data/SessionPlan.kt` (new) | `SessionManager`, `SessionPlan`, `SessionPlanner`; one place that maps kernel family → Magisk/KSU/AP, log tag, script mode and soft-reboot CLI | Single authority; removes the four independent derivations |
| `app/.../data/PostProcessCommand.kt` (new) | Build the `LSPRIVILEGE_HOME=… MODE=… MANAGER=… SOFT_REBOOT=… FORCE=… APPLY=… sh …` command from a plan | One command builder for the direct and Shizuku paths |
| `app/.../data/PostProcessPolicy.kt` (new) | Pure `shouldAutoStart(status, force)` and `needsPrompt(status)` | Testable policy, no UI or IO inside |
| `ManagerScanner.kt` | `isSelectable(candidate, nonGki)`, symmetric `isVisibleInPicker`, simplified `managerTag` | Reject Magisk on GKI and KSU/AP on non-GKI |
| `AndroidLSPrivilegeRepository.kt` | Plan-based `runExploitBinary`, `runPostProcess`, `sessionStatus`; remove `SessionLog` use; use `PostProcessCommand` | Deduplicate; fix the non-GKI KSU mismatch |
| `LSPrivilegeUserService.kt` | Plan-based session and post-process; use the shared command builder; drop the `softReboot` parameter | Same policy as the direct path |
| `ILSPrivilegeUserService.aidl`, `ShizukuExploitRunner.kt` | `runPostProcess(force, apply, managerPackage, callback)`; plan derived inside the service | Removes the conflated boolean |
| `RootLauncher.kt` | `command(command, plan)` selects `/debug_ramdisk/magisk su`, `kp -c`, or `su` by manager | Launcher follows the plan, not the kernel family |
| `LSPrivilegeViewModel.kt`, `LSPrivilegeUI.kt` | Auto countdown from the policy; manual action forces; card label from the kernel family; remove `postProcessSoftReboot`; picker guards | Matches the requested behaviour |
| `SessionPayloads.kt`, `RunArtifacts.kt` | Keep payload preparation; collapse the duplicate cleanup functions and stop deleting the per-run log | Cleanup boundary |
| `app/src/test/...` | `SessionPlan`/`PostProcessPolicy`/picker tests | Regression coverage |

### Batch F2 — profile contract and handoff marker

| File | Change | Reason |
|---|---|---|
| `src/core/session/session_markers.h` (new) | The two done markers as one shared constant | Native fallback and wait cannot drift again |
| `sigreturn_stack_route.cpp`, `root_child_frontend.cpp` | Fallback script emits the protocol marker; wait uses the same constants | The error path settles |
| `profile/model.h`, `binary.cpp`, `SigreturnConfig.kt`, `4.14.190-perf+.conf`, tests | Remove `waiter_shift`, `rt_sigreturn_off`, `cred_security_off`, `generic_splice_read_off` | Four required-but-unused keys |
| `docs/kernel_profiles/PROFILE_SCHEMA*.md` | 27 → 23 fields; required claim matches `layout_complete` | Contract truth |
| `AndroidProfileConfigController.kt`, `FieldLabels.kt`, strings | `image_text_base` editable row and validation | Complete editable surface |
| `AndroidProfileConfigController.kt` | Align `waiter_shift`/`waiter_off` bounds with native | The editor must not bless a profile native rejects |

### Batch F3 — native structure (disassembly-gated)

| File | Change | Reason |
|---|---|---|
| `route/route_policy.hpp`, `cve_2026_43499_sigreturn_backend.cpp` | Remove the three device-session hooks from `RoutePolicyDefaults`/`MiddlewarePolicy`; backend calls the `route::sigreturn_stack` functions directly | One consumer, no shared interface |
| `session/backend/*.cpp` | Extract `run_common_setup`; keep backend-specific extras | Third copy crossed the threshold |
| `route/sigreturn_stack_route.cpp` + new `route/sigreturn/*` | Split into layout validation, perf/holder, channel, lifecycle, and race units | 1260-line unit |
| `profile/model.h`, `binary.cpp` | One `SigreturnLayout` stored in `RouteGeometry`; `binary.cpp` targets its members | Remove the 27-line converter and duplicate storage |

`cmp_disasm` (6 functions) and a cold device gate are required for this batch.

### Batch F4 — scripts and security

| File | Change | Reason |
|---|---|---|
| `assets/session/magisk-seed.sh` | Remove the global `root_access=3` write; keep the per-uid policies | Persistent broad su grant is out of scope and undocumented |
| `assets/session/setup.sh`, `magisk-zygisk.sh` | Share one daemon-start helper; remove the duplicated block | Script duplication |
| `AndroidLSPrivilegeRepository.kt` | Document the Magisk APK trust boundary in code until a trust model is chosen | Review risk |

### Batch F5 — documentation and PR hygiene

| File | Change | Reason |
|---|---|---|
| `docs/pr-note-oneplus-414-sigreturn.md` | Deleted; the content is the PR description, not a tracked document | Documentation standard |
| `docs/development/adding-a-component.md` (+ `_ZH`) | Add `sigreturn_stack`, `posix_timer_uaf`, the new hooks/capability, and the backend list | The authoritative checklist is stale |
| `docs/analysis/oneplus-414-app-integration-plan.md` (+ `_ZH`) | Language switch, date, Mermaid for the session state machine | Documentation standard |
| `codegraph.json` | Remove from the tree | Local tooling artifact |
| `docs/analysis/oneplus-414-review-fixes-plan*.md` | Mark the open findings this plan closes | Review traceability |

## Data flow

```mermaid
flowchart TD
  A[exploit exits 0] --> B[read session.status]
  B --> C{status available?}
  C -- no --> D[detect-only post-process]
  D --> B
  C -- yes --> E{Zygisk provider enabled?}
  E -- no --> F[show card: install Zygisk/LSPosed]
  E -- yes --> G{needs post-process?}
  G -- no --> H[no card]
  G -- yes --> I[10 s interruptible countdown]
  I -- cancel --> F
  I -- run --> J{non-GKI?}
  J -- yes --> K[Magisk route: zygote pseudo reboot]
  J -- no --> L[GKI route: manager soft reboot]
```

The plan is the only place that decides the route. The repository and the
UserService call the same planner and the same command builder; the UI only
renders the result.

## Verification matrix

| Batch | Commands | Expected |
|---|---|---|
| F1 | `./gradlew :app:testDebugUnitTest`; `./gradlew :profile-core:test` | green; new policy/picker tests |
| F2 | `./gradlew :app:testDebugUnitTest`; `./gradlew :profile-core:test`; host `profile_binary_test`, `sigreturn_stack_route_test`; NDK compile of the touched TUs | green; marker test; 23-field round trip |
| F3 | NDK build of `src`; `make -C src native-host-tests` (ARM host or the maintainer's machine); `tools/cmp_disasm.py build/native/lsprivilege <candidate>` | six functions identical or annotated layout shift; host tests green |
| F4 | shell syntax check; device gate | no `root_access` write; session still adopts |
| F5 | `git diff --check`; link/translation review | no stale checklist or missing `_ZH` |

This machine has the Android SDK and NDK 28.2 but no `make`; native verification
is done by invoking the NDK clang directly and, where possible, by the
maintainer's normal `make -C src` pipeline. The app tests are run by Gradle.

## Progress (2026-12-09)

- F1: `./gradlew :app:testDebugUnitTest :profile-core:test` is green. The new
  `SessionPlan`/`PostProcessPolicy`/picker tests pass.
- F2: `profile_binary_test`, `sigreturn_stack_route_test`, `profile_test` and
  the host attack data-flow harness pass. The four unused fields are gone from
  the wire table, Kotlin mirror, schema, built-in profile and fixtures; the
  fallback script now emits the shared `session: done` marker.
- F3: the device-session hooks are gone from `RoutePolicyDefaults` and the
  middleware concept; the backend calls the route functions directly. The
  shared setup lives in `session/backend/backend_steps.cpp`; the sigreturn
  holder is `route/sigreturn/sigreturn_holder.cpp` with a shared
  `sigreturn_state.h`, leaving `sigreturn_stack_route.cpp` at 844 lines. The
  duplicated layout was collapsed into one `SigreturnLayout` stored in
  `RouteGeometry`.
- F4: `magisk-seed.sh` no longer writes `root_access`; only the per-uid
  policies remain. A device gate must confirm the session still adopts.
- F5: the component checklist is updated; the PR note file was deleted and its
  content is the PR description.
- Verification: a full NDK 28.2 aarch64 build was produced by invoking the
  NDK clang directly (the host has no `make`). `cmp_disasm` reports PASS with
  identical instruction counts for all six functions (owner 69, waiter 917,
  consumer 179, `run_main_route_threads` 413, `do_kernel5_fake_lock_route`
  173, `do_one_write` 126) and annotated address-operand shifts
  (1/15/7/30/12/4) caused by the new translation units and rodata layout.
  A reviewer must accept those annotated shifts; no shape change is present.
- `clang-tidy` (NDK 28.2, `--warnings-as-errors=*`) is clean on every changed
  native unit: `sigreturn_stack_route.cpp`, `sigreturn_holder.cpp`,
  `backend_steps.cpp`, the three backends, `binary.cpp`, and
  `root_child_frontend.cpp`.
- `:app:assembleDebug -x buildLSPrivilegeNative` succeeds, so the AIDL, Kotlin
  and resource changes package. The native task itself needs `make`, which this
  host does not have; the native binary was built and compared manually.
- The shared setup unifies the already-rooted skip warning; the 98260 backend
  now prints the same longer wording as the other two. Log text only.
- The disassembly baseline is the pre-change `build/native/lsprivilege`
  (2026-12-08 23:42); instruction counts are identical, so the comparison is
  meaningful even though the baseline was not rebuilt for this run.
- `git diff --check` reports no whitespace errors (only the expected
  `core.autocrlf` notices).
- Device gate (82c9e320, cold boot, candidate sha256 `e306a1c1…`):
  `docs/analysis/device-gates/oneplus-7-pro-4.14-followup-C-PASS.md`.
  Gate 1: cold CLI route, `child is root with full credentials!`, the new
  `session: done` fallback marker, `Enforcing`, no panic. Gate 2: Magisk
  session with `--manager-package`; `handoff: Magisk session settled;
  KernelSU probe skipped`, `session.status state=done mode=magisk
  enforce=Enforcing`, no panic. root_access: no write in the script or log;
  shell and app-uid `magisk su -c id` both return uid 0 after the change.
- The app direct run fails at `slide perf open errno=13` (documented direct
  limitation). The Shizuku app path and the post-process card/dialog were not
  exercised on the device because the Shizuku server was not running; the
  policy is unit-tested. The final APK (v665) is installed on `82c9e320`
  (OnePlus 4.14) and `00020159N000284` (Nothing A024, 6.6.127); the Nothing
  device has not been run.
- Post-dialog change: `setup.sh` now calls `post-process.sh` with `APPLY=0`
  (detect-only), so the session script no longer restarts zygote before the app
  dialog. Device rerun after a same-build cold retry (the first cold attempt
  hit the known `KERNEL-PANIC-01` reboot): `gate5.log` shows `apply=0 need=1`,
  `session: done enforce=Enforcing`; zygote pids 809/810 were unchanged before
  and after the run; `session.status` has `zygisk_modules=1 lsp_module=1
  lsp_running=0`, `enforce=Enforcing`.
- Zygisk detection now records `zygisk_active` from `ksud zygisk info/status`,
  the Magisk setting, the Zygisk Next monitor processes and `lspd`; the app
  uses the active provider for the countdown. On the Nothing device the active
  provider is the Zygisk Next module (`ksud zygisk info` state `running`); the
  SukiSU built-in Zygisk is off (`enabled:false`), so the earlier `modules=1`
  was real, not a false positive.
- GKI post-process keeps the manager soft-reboot CLI; the script now picks
  `/data/adb/ksud` or `/data/adb/apd` from `/proc/modules`, so a stale app
  selection cannot flip managers. The `rc!=0` zygote fallback is removed; the
  only generic path is when no manager CLI exists at all (original design).
- Countdown no-op fix: the app passed `force=false` for the countdown and
  "run now", so `post-process.sh` computed `need=0` when `lspd` was already
  running and skipped the restart. An explicit/countdown run now calls
  `executePostProcess(force=true)`. Verified on the Nothing in the
  ZN-disabled/built-in state: `force=1 apply=1 need=1`, log
  `manager soft reboot (/data/adb/ksud)`, uptime 721→747, zygote changed,
  no recovery.
- LSPrivilege re-rooted the Nothing through Shizuku after the recovery
  (`child is root!`, `kernelsu` loaded, `su` uid 0). Built-in Zygisk test:
  `ksud module disable zygisksu`, then `ksud zygisk switch builtin` gave
  `info=builtin/NyaZygisk state=running` and
  `status enabled=true fully_active=true zygote_injected=true`. Detection:
  `builtin=1 modules=0 active=1 lsp=1 lsp_running=1`. FORCE post-process used
  `==> post-process: manager soft reboot (/data/adb/ksud)` once appeared clean
  (uptime 1287→1307, zygote 1565→12175). A later direct `ksud soft-reboot`
  under the same built-in provider restarted zygote and then dropped the device
  into recovery. The source explains it: `soft_reboot()` daemonizes, shuts down
  built-in Zygisk, runs the `emulated-soft-reboot` stage, then replays
  `post-fs-data`/`services`. The Shizuku path can return before the daemonized
  child acts. Approved fallback: built-in provider uses
  `setprop ctl.restart zygote`; provider modules keep the manager CLI.
- On-demand apply (`APPLY=1 FORCE=0` via `magisk su`) restarted zygote
  (809/810 → 17001/17002), started `lspd` 15790 and wrote
  `lsp_running=1`. The su client returned 255 because magiskd restarts during
  its own call; the app now uses `session.status` as the outcome instead of
  that exit code.

## Risks and open questions

- The 10-second countdown appears whenever a Zygisk provider is enabled or the
  force switch is on, including an already-active session. The card tap uses
  the cancel / run-now dialog instead. Cancel keeps the card in both flows.
- The manual card action keeps `FORCE=1` so the requested pseudo/soft reboot
  happens even when detection is empty; the automatic path uses `FORCE=0`.
- The Magisk APK extraction intentionally has no signature check; the user
  chose the current installed-APK dependency. Only the broad `root_access` grant
  is removed.
- Removing four profile fields is a v2 in-branch replacement. Cached user
  profiles that supply the keys still decode; the keys are ignored.
- Batch F3 touches attack-adjacent code. It is not merged without `cmp_disasm`
  and a cold device gate, even if the host tests pass.
