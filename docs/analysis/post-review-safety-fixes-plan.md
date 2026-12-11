English | [简体中文](post-review-safety-fixes-plan_ZH.md)

# Post-review safety and session-settle plan (2026-12-11)

Status: approved by the user's "write the plan, then execute it" directive on 2026-12-11.
Level: L (attack-adjacent race entry, handoff settle control flow, app post-process decisions, native↔app log contract).

## Current state and baseline

- Branch `feat/oneplus-414-43499`, baseline commit `5bb0a5d8`
  (`chore: drop the stale PR note and codegraph index`).
- The 4.14 `sigreturn_stack` route owns a private PI race entry
  (`sigreturn_attack_write`) that re-implements `PiRace::reset/start/stop/join`
  and keeps only the trigger. Unlike the generic `run_main_route_threads`, it
  never calls `fail_stop_dirty_race` on a `ROUTE_DIRTY_FAILURE` (timeout) and
  joins without a ceiling. A lost race is therefore retried on a possibly
  corrupted PI chain, and a stuck waiter can park the process forever.
- The Magisk handoff settle in `root_child_frontend.cpp` holds a hardcoded
  250 × 100 ms window. The window exists because an early Done (variant B)
  panicked 3/3; variant C holds the full post-dispatch budget and passed 3/3.
- The app decides "the exploit was skipped" from the literal
  `KernelSU already has root`, while native now prints the actual manager name
  (`Magisk`/`APatch`). A skipped Magisk/APatch run is treated as a real run and
  can start post-processing.
- A failed post-process can be hidden by a `session.status` left by the
  detect-only pass, because the UI only checks for a readable status.
- Review report (untracked): `build/review/maintainability-review-2026-12-11.md`.

Decisions taken from the user's answers (2026-12-11):

- A skipped run must not prompt post-processing on any manager.
- A failed apply must keep the prompt card and surface the failure.
- The Magisk settle must not stay a hardcoded duration: derive it from the
  profile's handoff budget (the same budget variant A used).
- Timeout handling must be safe, plus a conservative 10-minute ceiling.
- `minSdk` stays at 30; an upstream PR may lower it to 27 separately.
- The GKI built-in-provider recovery concern is closed: the root cause was the
  SukiSU Nova randomized `libksud.so` name, and the shipped
  `ManagerScanner.findDaemonBinary` APK scan fixes the manager resolution.
  No script behaviour change is made for it.

## Goals

1. Restore the generic race-entry safety contract in the sigreturn entry:
   reset guard, dirty fail-stop, and a bounded join ceiling.
2. Replace the hardcoded Magisk settle with a profile-derived budget that is
   byte-for-byte the same 25 s under the shipped tuning, with no new wire field.
3. Make the app's skip and failure decisions match their documented intent for
   every manager, without adding a new native↔app protocol.
4. Close the mechanical defects found in review: stale compat-offset fixture,
   undefined script variable, stale comments, missing README/schema lines, and
   incomplete gate-record headers.
5. Keep the change PR-ready: bilingual docs, host tests, zero-warning build,
   clang-tidy, `cmp_disasm`, and a device-gate entry for the maintainer.

## Non-goals

- No new route, backend, middleware, component id, wire field, or PRIV1 version.
- No change to `kernelsnitch/`, `LegacyProfileConverter.kt`, the v1 conversion,
  the 4.14 profile values, or the existing route log statements.
- No authority rework for `image_text_base` (it stays a native/sigreturn
  concern; documentation states the scope).
- No ViewModel extraction, `RootLauncher` redesign, shell-quoting redesign,
  profile `0 → null` conversion, or gate-conclusion rewrites.
- No `minSdk` change.

## Change list

### Batch S1 — native race safety

| File | Change | Reason |
|---|---|---|
| `src/core/route/sigreturn_stack_route.cpp` | Keep the route-local starter: calling `PiRace::reset/start_threads/join` adds LTO call sites, emits those bodies out of line, and fails the shape gate (`run_main_route_threads` 413→214). Add the same live-worker refusal before reset, `fail_stop_dirty_race` on a dirty start/route/join, and a 600 s watchdog around one `sigreturn_attack_write`. Keep the local trigger (it must not apply `outcome_with_counters`, because W2/W3 reuse the channel with zero consumer calls). Remove the unreachable branch in `store_runtime_state` and the stale `[[maybe_unused]]`. | P1: restore the documented dirty-fail-stop and bound the join ceiling without moving the compared functions. |

### Batch S2 — profile-derived settle

| File | Change | Reason |
|---|---|---|
| `src/core/profile/model.h` | Add `TargetProfile::session_settle_ms()` = `pre_dispatch_settle_ms + module_attempts*module_interval_ms + enforce_attempts*enforce_interval_ms`. | One profile-derived budget, no hardcoded window. |
| `src/core/session/root_child_frontend.cpp` | Replace the 250 × 100 ms loop with the budget above and the profile's `handoff.module_poll_interval_ms` as the poll step; hold the full budget as today; when the budget or poll step is 0, skip the settle and use the existing probe path. | Same 25 000 ms under shipped tuning; device-tunable without a code change. |
| `src/core/tests/sigreturn_stack_route_test.cpp` | Assert the budget equals 25 000 ms for the shipped handoff tuning. | Lock the derivation. |

### Batch S3 — app decisions

| File | Change | Reason |
|---|---|---|
| `app/.../data/NativeLogMarks.kt` (new) | Pure `exploitSkipped(line)` predicate matching `already has root` + `skipping exploit`. | One tested place for the native log text. |
| `app/.../ui/LSPrivilegeViewModel.kt` | Use the predicate; run the countdown on the main dispatcher so a last-tick cancel and the transition are serialized; drop the unused `pendingPostProcessForce`; `ensureActive()` before the transition. | Skipped runs never prompt; cancel cannot race the restart. |
| `app/.../data/AndroidLSPrivilegeRepository.kt` | Delete `session.status` immediately before the direct post-process process starts. | A stale detect-only status cannot hide a failed apply. |
| `app/.../shizuku/LSPrivilegeUserService.kt` | Same invalidation on the Shizuku path. | Same reason. |
| `app/src/test/.../NativeLogMarksTest.kt` | Cover KernelSU, Magisk, APatch and a non-match. | Regression coverage. |

### Batch S4 — mechanical fixes

| File | Change | Reason |
|---|---|---|
| `src/core/tests/profile_binary_test.cpp` | `ashmem_compat_ioctl_off` vector `0xd8a370 → 0xd8a380`. | The fixture encoded the value corrected in the review-fixes batch; a wrong offset must not look green. |
| `app/src/main/assets/session/magisk-zygisk.sh` | Timeout line logs to the inherited stdout instead of the undefined `$LOG`. | Undefined-variable redirect. |
| `src/core/tests/component_catalog_test.cpp` | Comment lists the five catalogued combinations. | Stale comment. |
| `app/.../data/ManagerScanner.kt` | Picker doc states the actual rule (Magisk visible under show-all on GKI, unselectable). | Comment contradicted code. |
| `app/.../data/SessionPayloads.kt` | One KDoc per declaration. | Orphaned doc block. |
| `src/core/session/victim_process.hpp` | Comment `W2Probe.reserved` as alignment padding. | Silent layout field. |

### Batch S5 — documentation

| File | Change |
|---|---|
| this plan (+`_ZH`) | design record |
| `src/core/README.md` | list `sigreturn_stack`, `posix_timer_uaf`, and the new backend |
| `docs/kernel_profiles/PROFILE_SCHEMA.md` (+`_ZH`) | handoff settle derivation; `image_text_base` route scope |
| `docs/analysis/oneplus-414-followup-plan.md` (+`_ZH`) | current-state note: Nova root cause closes the built-in-provider concern; the F4 shared-helper line was not implemented |
| `docs/analysis/device-gates/*` | add the bilingual switch line; record the missing commit provenance without inventing a tested hash |

### Batch S6 — shape-gate coverage

| File | Change | Reason |
|---|---|---|
| `tools/cmp_disasm.py` | Add the `sigreturn_waiter_thread` target (anonymous-namespace spelling plus fallbacks). `sigreturn_attack_write` is intentionally changed by S1 (286 → 375 instructions: guards + watchdog); it joins `TARGETS` with the next baseline so the gate locks it down from then on. | `adding-a-component.md` requires new attack-path functions in `TARGETS`; a deliberately changed function cannot be compared against itself. |

## Data-flow/control-flow differences

Native race entry, after S1:

```mermaid
flowchart LR
  A[sigreturn_attack_write] --> B{route-local reset<br/>any worker joinable?}
  B -- yes --> Z[fail_stop_dirty_race]
  B -- ok --> C[local start<br/>consumer -> owner -> waiter]
  C -- error --> Z
  C --> D[local trigger<br/>bounded route_done]
  D -- dirty/timeout --> Z
  D -- status --> E[stop + join]
  E -- join error --> Z
  E --> F[return status == OK]
```

Invariants: a dirty reset/start/route/join terminates the process exactly like
`run_main_route_threads`; the watchdog fires only when the whole call exceeds
600 s; the local trigger is retained because `PiRace::run` would degrade a
channel-reuse write (zero consumer calls) to retryable.

Settle, after S2:

```
budget_ms = handoff.pre_dispatch_settle_ms
          + handoff.module_poll_attempts  * handoff.module_poll_interval_ms
          + handoff.enforce_poll_attempts * handoff.enforce_poll_interval_ms   // 25 000 with shipped tuning
poll_ms   = handoff.module_poll_interval_ms                                   // 100
```

The marker scan and the "hold the full budget" rule are unchanged. A profile
without handoff tuning has a zero budget and keeps the original probe path.

App, after S3:

```
run exits 0 → session.status → skipped? no prompt : policy prompt/countdown
post-process start → delete session.status → script writes fresh status
failed script before writing → status absent → card stays + failure logged
```

## Compatibility and rollback

- No wire change: `session_settle_ms` is derived from existing execution keys;
  absent tuning keeps compiled defaults at the call site (probe path).
- Default settle stays 25 000 ms and the poll step stays 100 ms, so device
  timing is unchanged for the shipped tuning.
- The skip predicate only widens a match that already exists for KernelSU.
- Status invalidation changes only the failure path; a successful script still
  writes the file.
- Rollback is a revert of the batch commits. No persistent device state.

## Notes and risks

- The settle budget reuses the handoff tuning by construction:
  `pre_dispatch + module window + enforce window` = 25 000 ms with the shipped
  values. Tuning any handoff poll knob moves the settle too; that coupling is
  documented in `PROFILE_SCHEMA`. A dedicated optional wire key was not added
  in this batch so the wire contract stays unchanged.
- Reusing `PiRace::reset/start_threads/join` from the sigreturn unit is not
  free: it adds LTO call sites, emits those bodies out of line, and fails the
  shape gate (`run_main_route_threads` 413 → 214). The route-local starter with
  the same guards is the compliant variant; this is recorded so the duplicate
  is not "cleaned up" again without a new baseline.
- `StageWatchdog` adds one short-lived thread per write (100 ms poll, 600 s
  ceiling). The device gate must confirm no timing or scheduling change on the
  fixed 4/5 pair.
- `build/kernel-profiles/*.bin` is a build artifact and can lag the HOCON
  source: the exported 4.14 bin carried `recommended_cpus 0/1` while the app
  dump carried 4/5. A CLI gate must re-run `exportKernelProfiles` or use an
  app-dumped profile, and verify the pair in the run log
  (`main thread running on cpu=4`).
- `sigreturn_attack_write` grew from 286 to 375 instructions (guards,
  fail-stop calls, watchdog). That change is reviewed here and is not compared
  to its own pre-change shape; it joins `TARGETS` with the next baseline.

## Verification matrix

| Batch | Commands | Expected |
|---|---|---|
| S0 | build the current HEAD binary, copy it to `build/review/baseline-lsprivilege` | baseline captured before edits |
| S1 | NDK 28.2 aarch64 build; `clang-tidy` on the touched unit; `cmp_disasm.py baseline candidate`; host `make -C src native-host-tests` | zero warnings; seven targets identical or annotated layout shift; host tests green |
| S2 | NDK build; `sigreturn_stack_route_test`; device gate | budget 25 000 ms in the host test; device log shows the window and passes |
| S3 | `./gradlew :app:testDebugUnitTest :profile-core:test`; device | tests green; skipped Magisk/APatch run shows no card; failed apply keeps the card |
| S4 | host `profile_binary_test`; `sh -n` on the script | green; syntax clean |
| S5 | `git diff --check`; link/translation review | clean; both languages agree |

Device gate (maintainer, cold boot, CPU 4/5, KernelSU not loaded): one full
4.14 run, one skipped-run case, one post-process apply. Archived under
`docs/analysis/device-gates/` before merge. This host cannot run the device
gate, and `cmp_disasm` alone does not replace it.

## Explicit preservation

- `kernelsnitch/`, `LegacyProfileConverter.kt`, the PRIV1 v2 format and all
  existing field tables, the 4.14 profile values, and the historical gate
  conclusions.
- The three original middleware routes, the 43499/98260 backends, and their
  log statements.
- `minSdk` 30, the ViewModel structure, `RootLauncher`, shell quoting, the
  route-private `image_text_base` authority, and the `0` placeholders in the
  4.14 profile.

## Progress

- [x] S0 baseline binary
- [x] S1 native race safety
- [x] S2 profile-derived settle
- [x] S3 app decisions
- [x] S4 mechanical fixes
- [x] S5 documentation
- [x] S6 shape-gate coverage
- [x] Verification evidence recorded (builds, tests, cmp_disasm)
- [x] Device gate recorded
  (`docs/analysis/device-gates/oneplus-7-pro-4.14-reviewfix-PASS.md`,
  `nothing-phone3-6.6.127-reviewfix-SKIP-PASS.md`); tested with commits
  `2991dec75d`..`a3790b89b5`

### Verification evidence (2026-12-11)

- Baseline binary: `build/review/baseline-lsprivilege`, built from `5bb0a5d8`
  with NDK 28.2 and the Makefile flags; it is shape-identical to the
  maintainer's `build/native/lsprivilege` (6 targets, annotated shifts only).
- Candidate: `build/scripts/build-native.sh build/native-candidate` — built,
  zero compiler warnings.
- `python tools/cmp_disasm.py build/review/baseline-lsprivilege
  build/native-candidate/lsprivilege` — PASS; all seven targets LAYOUT-SHIFT with
  annotated address operands only; `run_main_route_threads` 413 instructions and
  the new `sigreturn_waiter_thread` target 1504. `sigreturn_attack_write` is not a
  target in this batch (intentionally changed 286 → 375; joins the next baseline).
- Host tests (built and run individually in WSL because the pre-existing x86
  `tcp_zerocopy_route_test` `yield` failure stops the aggregate target):
  `sigreturn_stack_route_test`, `profile_binary_test`, `route_policy_test`,
  `component_catalog_test`, `backend_contract_test`, `route_catalog_test`,
  `profile_test`, `route_lifecycle_test` — all pass.
- `make -C src host-attack-dataflow-test` — pass.
- `clang-tidy --warnings-as-errors='*'` on `sigreturn_stack_route.cpp`,
  `root_child_frontend.cpp`, `victim_process.cpp` — zero user-code findings.
- `gradlew.bat :profile-core:test :app:testDebugUnitTest --offline` — BUILD
  SUCCESSFUL.
- `sh -n` on every session script; `git diff --check` — clean.
- OnePlus cold 4/5 CLI gate: PASS (`cpu=4/5`, full credential root, settle
  25 000 ms, `session: done enforce=Enforcing`, no panic). App gate: full
  Shizuku run with Magisk bootstrap and post-process apply (`lspd` 18019,
  `lsp_running=1`), then a skipped run with no post-process card. Record:
  `docs/analysis/device-gates/oneplus-7-pro-4.14-reviewfix-PASS.md`.
- Nothing GKI skip smoke: app 671 installs/launches, manager/profile resolve,
  run stops at the already-rooted guard, no post-process, `Enforcing`. Record:
  `docs/analysis/device-gates/nothing-phone3-6.6.127-reviewfix-SKIP-PASS.md`.
- Observation: the first OnePlus app attempt exited 1 with
  `profile cores 4/5 not in allowed cpuset`; a retry after the cores settled
  passed. This is the known transient hotplug/affinity condition, not a code
  regression; the hard-fail prevents the old 0/1 fallback.