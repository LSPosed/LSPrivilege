English | [简体中文](oneplus-414-review-fixes-plan_ZH.md)

# OnePlus 4.14 review fixes plan (2026-12-07)

Status: approved by the user's "write the plan, then execute" directive on
2026-12-07. Level: L (attack-critical route/backend, session ownership, app
control plane, cross-layer profile contract). Execute in the batches below;
each batch is verified and committed before the next starts.

## Current state and baseline

- Branch `feat/oneplus-414-43499`; baseline commit `a02a850f`
  (`fix(native): settle the Magisk session instead of skipping the KSU wait`).
- Shipped source uses the C route: Magisk sessions wait for the per-run
  `session: done` **and** `enforce=Enforcing` marker for the full settle
  budget, then Done; a marker timeout falls back to the original probe. B
  (immediate Done) is rejected and is not a target.
- Device: OnePlus 7 Pro GM1910, `4.14.190-perf+`, Android 11, serial
  `82c9e320`; validated CPU pair 4/5. C passed 3/3 cold app runs.
- A 16-reviewer static review of `main...feat/oneplus-414-43499` found one
  group of P1 defects and a set of P2 quality defects. No source fix has been
  applied yet.

## Goals and constraints

Goals:

1. Close every P1 in the review:
   - route layout publication racing the detached holder;
   - W2 accepting a partial credential write;
   - wrong `ashmem_compat_ioctl_off` in the 4.14 profile;
   - `setup.sh` leaving the device permissive on early failure;
   - daemon-start timeout falling through to an unbounded Magisk command;
   - `runPostProcess` blocking the Binder/main thread;
   - post-processing not mutually exclusive with a new attack;
   - stale `session.status` suppressing post-processing.
2. Close the valid P2 quality defects: route fd/cleanup/error handling, KASLR
   candidate/underflow, C marker provenance, ANSI log rewrite, post-process
   context/overlay/APatch, script idempotency, profile checked conversions,
   build prerequisites, and documentation contradictions.
3. Preserve the C behavior and its 3/3 cold result.

Constraints and non-goals:

- Do not reintroduce B or the immediate-Done path.
- Do not add a route, backend wire id, profile field, or PRIV1 format version.
- Do not change `kernelsnitch/`, the v1 converter, or historical gate records.
- Do not unlock the bootloader or flash a partition.
- No new mutable global; keep `g_exploit_session` and `g_direct_map_end` as the
  only exceptions.
- Attack-critical edits require `cmp_disasm` (6 functions) and a cold 4/5
  device gate before the final PR claim.

## Change list

### Batch 1 — native attack correctness (P1 + route P2)

| File | Change | Reason |
|---|---|---|
| `src/core/route/sigreturn_stack_route.cpp/.h` | Publish `state().layout` once before the holder starts; reject a layout change after publication. Remove the redundant route-level write. Retire both duplicated fds on holder init failure, enforce candidate capacity before `open`, validate geometry in `prepare`, propagate join failure, populate `successes`, require full reads, check `dup2`, remove unused helper/parameter. | Review P1/P2: data race, leaks, silent geometry, false success/cleanup, warning contract. |
| `src/core/session/victim_process.cpp/.hpp` | Extend the `'C'` probe to return uid/gid/securebits/effective caps; `verify_w2_stage` accepts only a complete credential. | W2 could accept uid=0 after a failed caps write. |
| `src/core/session/backend/cve_2026_43499_sigreturn_backend.cpp` | Use the complete W2 verifier; keep pre-verify but make its predicate complete. | Same as above. |
| `src/core/route/sigreturn/kaslr_slide.cpp` | Count all matching candidates in the batch, reject ambiguity, check-add before subtracting, reject IPs below the function window. | First-match freeze and underflow. |
| `src/core/session/backend/cve_2026_43499_backend.cpp`, `cve_2026_98260_backend.cpp` | Resolve the reported manager from the effective session, not a retained package preference. | GKI APatch/KernelSU can be mislabeled after a Magisk selection. |
| `app/src/main/assets/kernel_profiles/4.14.190-perf+.conf` | `ashmem_compat_ioctl_off = 0xd8a380`. | Measured reference target and surrounding fields agree; 64-bit gates do not exercise compat. |
| `src/core/tests/sigreturn_stack_route_test.cpp`, `src/core/tests/profile_binary_test.cpp` | Add boundary tests for geometry, candidate capacity, short read, W2 probe? (W2 is device-only), and the 4.14 compat offset. | Make the fixes mechanically checked where host-testable. |
| `src/Makefile` | Add the nested KASLR header to `HDRS`; add `native_resource.cpp` to the route-test prerequisites. | Stale objects/tests. |

### Batch 2 — app control plane (P1 + P2)

| File | Change | Reason |
|---|---|---|
| `app/src/main/kotlin/.../shizuku/LSPrivilegeUserService.kt` | Move `runPostProcess` to a worker with the existing `running` ownership; return immediately and complete via callback. Add the APatch `/system/bin/kp -c` launcher fallback. | Binder/main-thread ANR; APatch transport. |
| `app/src/main/kotlin/.../shizuku/ShizukuExploitRunner.kt`, `AndroidLSPrivilegeRepository.kt` | Share the manager-aware root-command launcher; thread the post-process execution context through. | Avoid duplicate policy and wrong `su`/`kp`. |
| `app/src/main/kotlin/.../data/SessionPayloads.kt`, `RunArtifacts.kt` | Invalidate `session.status` at the run boundary before launch; keep the completed file for status reads; do not delete it during payload preparation. | Stale status suppression (one defect, four reports). |
| `app/src/main/kotlin/.../ui/LSPrivilegeViewModel.kt`, `LSPrivilegeUI.kt` | Make post-processing and attack share one operation guard; store the completed run's Shizuku context; hide the execution sheet before the countdown. | Concurrent attack during zygote restart; wrong workdir; overlay Cancel. |
| `app/src/main/kotlin/.../data/SessionLog.kt` | ANSI-normalize before the exact `KsuPending` comparison; preserve the original line on non-match. | A-build fallback still shows KSU pending. |
| `app/src/test/kotlin/...` | Add status-boundary, ANSI-line, guard/context tests. | Regression coverage. |

### Batch 3 — session scripts

| File | Change | Reason |
|---|---|---|
| `app/src/main/assets/session/setup.sh` | Add an EXIT trap that restores Enforcing; fail on daemon-start timeout; reuse a healthy daemon before mounting a fresh tmpfs; emit `session: done` only when post-process succeeded. | Permissive leak, unbounded Magisk command, daemon kill, false settle. |
| `post-process.sh` | Check mode bits (not `-r`) for mode-000 recovery; run ordinary module `service.sh` independently of Zygisk; keep disabled modules out of live policy. | Recovery no-op, missing services, disabled policy. |
| `zygisk-detect.sh` | Parse the Magisk SQLite `value=1` response. | Built-in Zygisk reported as off. |
| `magisk-zygisk.sh` | Fail on daemon timeout; skip disabled modules when applying `sepolicy.rule`. | Timeout/hang; disabled modules. |

### Batch 4 — profile/profile-core contract (P2)

| File | Change | Reason |
|---|---|---|
| `profile-core/.../route/SigreturnConfig.kt` | Checked Int conversion for `waiter_shift`/`waiter_off` in `from()`/`apply()`. | Silent signed truncation. |
| `app/src/main/kotlin/.../data/AndroidProfileConfigController.kt` | Do not build/cache a native document when validation failed; return invalid paths. | Invalid profile persisted then throws. |
| `profile-core`/app tests | Overflow/underflow and invalid-field regression. | Contract. |

### Batch 5 — native C marker and build/docs

| File | Change | Reason |
|---|---|---|
| `src/core/session/root_child_frontend.cpp` | Record the log size at C entry and accept only a marker after that boundary; keep the full settle and A fallback. | Reused CLI log can satisfy C with an old marker. |
| `src/Makefile` (if not Batch 1) | Build prerequisite fixes. | Build correctness. |
| `docs/analysis/oneplus-414-sigreturn-plan.md/_ZH`, `PROFILE_SCHEMA*`, `SUPPORTED_DEVICES*`, `oneplus-414-cpu-affinity-thermal*`, `pr-note-*` | Correct the shipped tuple (frontend 1/backend 4/middleware 5), holder lifetime/restoration, schema matrix/field consumers, and remove obsolete "native unchanged/fallback" statements; add the C fix outcome. | Review docs findings. |
| `docs/analysis/device-gates/*` | Record the tested commit and requested/observed CPU pair for each gate; add a new gate for the fixed C build. | Reproducibility. |

## Data-flow/control-flow differences

### Native route/credential

```mermaid
sequenceDiagram
  participant M as middleware
  participant R as SigreturnStackRoute
  participant H as detached holder
  participant V as victim child
  M->>R: publish immutable layout (before holder)
  R->>H: start; snapshot layout
  H-->>R: holder table
  R->>V: W2 credential write
  V-->>R: uid+gid+securebits+caps probe
  R->>R: accept only complete credential
  R->>R: disarm / destroy (stdio status checked)
```

Invariant: after the holder starts, `layout` is read-only; a second publication
with different geometry fails before any write. W2 success means every field
the request wrote was read back, not just uid.

### App session/status

```mermaid
flowchart LR
  A[run start] --> B[invalidate session.status]
  B --> C[native/session script]
  C --> D[session: done + enforce=Enforcing]
  D --> E[app reads fresh status]
  E --> F{needs post-process}
  F -->|yes| G[countdown under shared operation guard]
  G --> H[post-process worker]
  F -->|no| I[done]
```

Invariant: a status file is never accepted from a previous run; post-processing
and a new attack cannot overlap; the completed run's Shizuku context is used by
the manual post-process.

## Compatibility and rollback

- No wire/profile format change; Kotlin/native remain on PRIV1 v2. The 4.14
  offset correction changes one profile value only.
- The app AIDL transaction ids are unchanged; `runPostProcess` keeps its shape.
- If a native fix changes the attack window, the baseline binary
  `../LSPrivilege-base/build/native/lsprivilege` remains the comparison target
  for `cmp_disasm`.
- Rollback: revert the batch commit. The previous C build remains available as
  `build/ls-ab/C3.apk` (not tracked); the worktree source returns to
  `a02a850f`.
- The rejected B path and its A/B records remain historical; do not ship B.

## Verification matrix

| Batch | Commands | Expected |
|---|---|---|
| 1 | NDK `make -C src lsprivilege`; `cmp_disasm` 6 functions; host route/profile tests; `make -C src native-host-tests` (note the pre-existing x86 `tcp_zerocopy_route.cpp` `yield` failure); app unit tests unaffected | zero warnings; cmp PASS or reviewed annotation-only shifts; route/profile tests pass |
| 1 device | Cold boot, CPU 4/5 online, no root session; app C build; preflight/log `main=4 consumer=5`; 3 cold runs | C still 3/3; no panic; `session: done enforce=Enforcing`; no KSU line |
| 2 | `:app:testDebugUnitTest`; `assembleDebug`; Binder/worker and status regression tests | tests pass (known golden failures documented); no main-thread wait |
| 2 device | Post-process from a completed C run; rotate/recreate the activity during the countdown; attempt Run during post-process | no ANR, countdown Cancel reachable, Run blocked |
| 3 | `sh -n` all session scripts; app tests; cold session with modules disabled | early failure restores Enforcing; timeout returns; no false done |
| 4 | `:profile-core:test`; `:app:testDebugUnitTest`; export/import overflow case | checked conversion rejects; invalid field reported without native doc |
| 5 | docs link/bilingual check; `git diff --check` | no contradictions; both languages agree |

Known baseline failure: the host `tcp_zerocopy_route_test` compilation on x86
hits `no such instruction: 'yield'` in the pre-existing route source; record it
as pre-existing and run the tests that do not include that target. Do not
"fix" it in this plan.

## Explicit preservation

- `kernelsnitch/` upstream code, `LegacyProfileConverter.kt` v1 conversion, and
  the historical `docs/analysis/device-gates/*` records remain unchanged except
  the new provenance/CPU-pair fields.
- The route id 5, backend wire 4, C settle, `recommended_cpus 4/5`, and the app
  non-GKI/Magisk policy stay as shipped.
- No bootloader, partition, Magisk enable/disable, or module changes.
- Do not add a new PRIV1 version, route, backend, or profile field.

## Progress

- [x] Batch 1 native attack correctness — `fd2aef42`
- [x] Batch 1 verification — NDK zero warnings; `cmp_disasm` PASS; route/profile/component/backend host tests pass; the x86 `tcp_zerocopy_route_test` `yield` failure is pre-existing
- [x] Batch 2 app control plane — `bd8a9d4f`; app tests 110 all green after `ec00a658`; D2 co-built
- [x] Batch 3 session scripts — `6ccba375`; `sh -n` clean
- [x] Batch 4 profile contract — `e6245270`; `:profile-core:test` PASS
- [x] Batch 5 marker/build/docs — `503f8731`, `20b0646a` (lint), `ec00a658` (fixtures)
- [x] Final cold C gate — D2 runs `20261208-043820`, `20261208-044103`, `20261208-044329`: 3/3 PASS at 4/5, `main=4 consumer=5`, `child ids=0/0/0 0/0/0 securebits=0 caps=ffffffffffffffff`, `Magisk session settled; KernelSU probe skipped`, `Enforcing`, no panic; `docs/analysis/device-gates/oneplus-7-pro-4.14-D2-PASS.md`
- [x] Final review and PR note update (documentation only)
