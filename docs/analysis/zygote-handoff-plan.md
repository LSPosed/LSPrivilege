# Zygote handoff plan (2026-12-03)

English | [简体中文](zygote-handoff-plan_ZH.md)

## Current state and baseline

- Baseline: `main@9951401`.
- The Android layer selects Shizuku with the local `useShizuku` value in
  `LSPrivilegeViewModel`. This value selects the process entry and does not
  cross into native.
- Shizuku remains a gated execution entry. When enabled, the Run button stays
  disabled until `ShizukuStatus.READY`.
- `recommend_shizuku` already exists in the baseline. This plan does not change
  its behavior.
- `LSPrivilegeUserService` requires uid 2000 and `Seccomp: 0` before launching
  native. UserService failures return exit code `1` and do not retry through
  another entry.
- Native currently owns the W3 decision. `attack::process_has_seccomp()` skips
  W3 when the process has no filter.
- The baseline has no zygote helper, no generic root handoff through zygote,
  and no `recommend_zygote` profile field.

## Goals

1. Add one generic seccomp-free root handoff that uses a child forked by
   `zygote64`.
2. Select it after the Shizuku or direct entry has started one native process
   and before W3.
3. Keep the Shizuku entry, authorization gate, Run button, and integer result
   contract unchanged.
4. Keep the native decision stateless. The parent and victim child recompute it
   from existing runtime facts.
5. Preserve W3 as the fallback when the zygote helper is unavailable.
6. Add `recommend_zygote` and a main-screen Zygote switch with the same
   recommendation and preference lifecycle as Shizuku.
7. Apply `recommend_zygote` at every App launch and allow it to coexist with
   `recommend_shizuku`.

## Non-goals

- Do not retry a failed Shizuku UserService through direct or zygote.
- Do not restart native after W1 or W2 fails.
- Do not change W1, W2, the W3 write algorithm, or route selection.
- Do not add a `handoff_mode`, a global variable, a runtime mode field, or a
  new environment variable.
- Do not reuse `w3_attempts` as a zygote selector.
- Do not make `recommend_shizuku` and `recommend_zygote` mutually exclusive.
- Do not let `recommend_zygote` bypass the session switch or select the native
  handoff directly.
- Do not change the zygote helper into a permanent root or persistence feature.
- Do not mark a profile or device supported before its device gate passes.

## Approaches

### Chosen: local predicate computed from existing facts

Both native processes derive:

```cpp
const bool useZygote =
        g_exploit_session.profile.zygote_enabled() &&
        attack::process_has_seccomp() &&
        config::runtime_config_snapshot().zygote_exec_available();
```

The parent uses the value to skip W3. The victim child recomputes the same value
before root handoff. This works because the victim inherits the executable
path and the seccomp state. It needs no mutable session state and no
cross-process transfer.

`recommend_zygote` only seeds the App switch at launch. The session value is
carried as `zygote_enabled` and participates in this predicate.

### Rejected: seccomp and helper availability only

This would always use Zygote on devices with seccomp when the helper is
packaged. The main-screen switch gives users control over their choice.

### Rejected: session `handoff_mode`

This adds a second source of truth that must be initialized, transferred to the
victim child, and kept synchronized with seccomp. It also conflicts with the
repository rule that `g_exploit_session` is the only mutable process singleton.

### Rejected: overload `w3_attempts`

Using zero W3 attempts to mean "use zygote" couples retry policy to execution
context. It cannot represent "disable W3" independently from "prefer zygote."

## Interfaces

### Native helper

Add `src/core/session/ptrace_zygote_exec.c` as a standalone arm64 PIE. Its
interface is:

```text
ptrace-zygote-exec ZYGOTE_PID PROGRAM [ARGS...]
```

`ZYGOTE_PID=0` means discover `zygote64` by scanning numeric
`/proc/<pid>/cmdline` entries. The helper attaches only after W1 has made
SELinux permissive and W2 has rooted the victim. It injects `clone(SIGCHLD)` and
then `execve` into the new child. Native invokes it as:

```text
libzygote_exec.so 0 /system/bin/sh <root-script-path>
```

The helper MUST return nonzero before `execve` on discovery, attach,
`PTRACE_GETEVENTMSG`, register setup, or remote syscall failure.

### Helper path

`RuntimeConfig` owns one `zygote_exec_path` string. Path resolution order is:

1. `LSPRIVILEGE_ZYGOTE_EXEC`, an explicit CLI/testing override.
2. `libzygote_exec.so` next to `/proc/self/exe`.
3. `/data/local/tmp/ptrace-zygote-exec`.

The sibling path allows both the direct App process and the Shizuku
UserService process to use the helper packaged in the same APK native library
directory. No Kotlin environment-variable contract is needed; the override
exists for CLI runs and host tests.

`RuntimeConfig::zygote_exec_available()` returns true only when the selected
path is non-empty and `access(path, X_OK) == 0`.

### Zygote recommendation

Add one top-level profile meta field and one main-screen switch:

```hocon
recommend_zygote = 1
```

Use the same lookup as Shizuku. For the device’s exact kernel release, the
recommendation is true if the matching built-in profile or any matching stored
imported profile has `recommend_zygote = 1`. A stored import can contribute even
when the user has selected a different profile. A value of `0` or an omitted
field contributes no recommendation.

Restore the saved switch value when the user has an explicit preference.
Otherwise, use the computed recommendation. At the first initialization of
each `LSPrivilegeViewModel`, an affirmative recommendation turns the switch
on, even if the saved value is off. A manual change survives returning from
authorization, bringing the App to the foreground, and configuration changes
that retain the ViewModel. A new ViewModel reapplies the recommendation,
including after process restart. With no affirmative recommendation, a saved
explicit choice carries over to the next session.

The current session switch value is patched into the existing v2 `meta` section
as `zygote_enabled`. `recommend_zygote` and `recommend_shizuku` MAY both be `1`.
The App MUST NOT reject that combination and MUST NOT define a recommendation
priority. If both switches are on, the actual seccomp state determines whether
Zygote is used.

The Shizuku runtime choice does not use a PRIV1 field. `useShizuku` remains an
App-local Boolean that selects `runExploitWithShizuku()` or `runExploit()`.
`recommend_shizuku` is advisory profile data. Zygote differs because the handoff
is selected after one native process has started and W1/W2 inspect the actual
seccomp state. The App therefore needs one runtime meta value to carry the
current UI switch into native. `zygote_enabled` follows the existing
`meta.safe_mode` runtime-patch pattern and does not introduce a new process
entry or environment variable.

## Change list

| File | Change | Reason |
|---|---|---|
| `src/core/session/ptrace_zygote_exec.c` | Add the arm64 PIE helper. | Provide a root child forked by `zygote64` without app seccomp. |
| `src/Makefile` | Add a `zygote-exec` target and package it as a native build output. | Build the helper with the selected NDK. |
| `build.gradle.kts` | Make `prepareLSPrivilegeJniLibs` depend on the helper and copy it to `lib/arm64-v8a/libzygote_exec.so`. | Make the helper a sibling of `liblsprivilege.so` in both App and Shizuku contexts. |
| `src/core/session/runtime_paths.h` | Add a host-testable sibling-path function. | Resolve `/proc/self/exe` to the packaged helper path without ad hoc string logic. |
| `src/core/session/zygote_handoff.h/.cpp` | Add the shared `selected()` predicate. | Keep the W3 skip, the victim handoff, and diagnostics on one read-only decision. |
| `src/core/session/runtime_config.h` | Add `zygote_exec_path` and `zygote_exec_available()`. | Make one read-only authority for helper availability. |
| `src/core/session/runtime_config.cpp` | Resolve `/proc/self/exe`, choose the sibling helper, and keep the `/data/local/tmp` fallback. | Support APK and CLI execution without a new environment variable. |
| `src/core/session/backend/cve_2026_43499_backend.cpp` | Compute `useZygote` after W1, skip W3 when true, and suppress the final W3 failure warning. | Place the handoff decision after Shizuku entry selection and before W3. |
| `src/core/session/victim_process.cpp` | Recompute `useZygote`; execute the helper when true and the root script otherwise. | Select the actual root handoff without persistent mode state. |
| `src/core/session/root_child_frontend.cpp` | Account for zygote-selected runs in pending-module diagnostics. | Do not report a failed W3 when W3 was intentionally skipped. |
| `src/core/tests/runtime_paths_test.cpp` | Cover sibling helper path replacement. | Lock host-safe path behavior. |
| `src/core/tests/host/backend_dataflow_test.cpp` | Cover the four W3 decision cases. | Prove the parent skips W3 only when seccomp and helper availability are both true. |
| `src/core/tests/host/backend_dataflow_test.cpp` | Also cover executable and non-executable helper paths. | Lock `zygote_exec_available()` semantics. |
| `profile-core/.../NativeProfile.kt` | Add `recommend_zygote` and `zygote_enabled` meta serialization and decode with default `0`. | Preserve the recommendation and the current session choice in v2. |
| `profile-core/.../ProfileResolver.kt` | Accept `recommend_zygote` without an exclusive-or rule against `recommend_shizuku`. | Support profiles that recommend both. |
| `app/.../BuiltinProfileCatalog.kt` | Expose `recommendZygote` from built-in profiles. | Match the existing recommendation lookup path. |
| `app/.../UserProfileStore.kt` | Read `recommend_zygote` from imported profiles. | Keep built-in and imported profiles consistent. |
| `app/.../AndroidProfileConfigController.kt` | Hide `recommend_zygote` from the advanced editor. | It is profile-author advice. |
| `app/.../LSPrivilegeModels.kt` | Add `recommendZygote` and `zygoteEnabled` to the snapshot state. | Expose the profile recommendation and session switch to UI. |
| `app/.../AndroidLSPrivilegeRepository.kt` | Save and restore the explicit `zygoteEnabled` preference and patch `meta.zygote_enabled` into the effective PRIV1 blob. | Carry the UI choice into the existing native process. |
| `app/.../LSPrivilegeViewModel.kt` | Apply the startup recommendation once per ViewModel and keep manual changes during refreshes. | Match the Shizuku recommendation UX without changing Shizuku behavior. |
| `app/.../LSPrivilegeUI.kt` | Add the main-screen Zygote switch and status text. | The profile recommendation needs a user-facing control. |
| Android resources | Add Zygote labels and a recommendation hint. | Keep the UI understandable and translatable. |
| `src/core/profile/model.h` | Add `recommend_zygote` and `zygote_enabled` accessors with default `0`. | Expose the meta values to native consumers. |
| `src/core/profile/binary.cpp` | Add `recommend_zygote` and `zygote_enabled` to the v2 `meta` field table. | Preserve the recommendation and runtime choice over the existing wire. |
| Profile templates and schema files | Document `recommend_zygote`, default `0`, and independent use. | Make the authoring contract clear. |
| Profile and App tests | Cover omitted, zero, one, both recommendation fields set to one, every-launch application, session override, and blob patching. | Prevent accidental exclusivity or UX regressions. |

No `recommend_shizuku` behavior change, route change, or legacy converter change
is planned.

## Data flow and control flow

```mermaid
flowchart TD
    A[App selects Shizuku or direct entry] --> B[Start one native process]
    B --> C[W1]
    C --> D{Seccomp remains}
    D -->|no| E[Skip W3 through existing no-seccomp probe]
    E --> F[Direct root script]
    D -->|yes| G{Zygote helper executable}
    G -->|yes| H[Skip W3]
    H --> I[W2 obtains root]
    I --> J[Helper discovers or attaches to zygote64]
    J --> K[Zygote child executes root script]
    G -->|no| L[W2 and existing W3 retry]
    L --> M{W3 cleared seccomp}
    M -->|yes| F
    M -->|no| N[Continue to direct root handoff]
```

Detailed ordering:

1. Android applies `recommend_zygote` to the session switch at launch.
2. Android patches `zygote_enabled` into PRIV1.
3. Android chooses Shizuku or direct with the existing `useShizuku` value.
4. One native process starts. Native computes `useZygote` after W1.
5. If `useZygote` is true, the W2/W3 loop does not call W3.
6. W2 obtains temporary root and signals root handoff.
7. The victim child recomputes `useZygote`.
8. When true, the child executes `libzygote_exec.so`. Otherwise it executes
   `/system/bin/sh` with the root script.

Invariants:

- `useShizuku` remains an App-local entry selector.
- `recommend_shizuku` behavior remains unchanged.
- `recommend_zygote` seeds the Zygote switch on each App launch and MAY be `1`
  at the same time as `recommend_shizuku`.
- The session `zygote_enabled` value, not the recommendation alone, participates
  in the native predicate.
- `useZygote` remains a native-local value. It is never persisted or placed in
  `g_exploit_session`.
- `w3_attempts` controls only W3 when `useZygote` is false.
- A Shizuku process with `Seccomp: 0` never invokes the helper.
- A Shizuku process that unexpectedly retains seccomp uses the same decision as
  a direct native process.
- If the helper starts but fails after W2, the run fails. Native MUST NOT retry
  W3 in the same run or restart another entry.

## Compatibility and rollback

- Existing profiles omit `recommend_zygote`, which decodes as `0`.
- Existing `recommend_shizuku` behavior is unchanged.
- The v2 meta section gains `recommend_zygote` and `zygote_enabled` and keeps
  the same transport version.
- Profiles that set both recommendations to `1` remain valid.
- CLI execution keeps `/data/local/tmp/ptrace-zygote-exec` as a fallback path.
- Devices without an executable helper keep the existing W3 path.
- Rollback removes the helper build, the two `useZygote` branches, and the
  `recommend_zygote` profile plumbing. Existing profiles remain readable.
- The helper is architecture-specific. Non-arm64 builds report helper
  unavailability and use W3.

## Verification matrix

| Batch | Check | Expected |
|---|---|---|
| Paths and availability | `make -C src native-host-tests` | Sibling path, X_OK rejection, and decision truth table pass |
| Profile contract | Targeted Kotlin and native profile tests | `recommend_zygote` defaults to 0, `zygote_enabled` patches correctly, and both recommendations may be 1 |
| Recommendation source | App test with conflicting profiles | A matching unselected import with `1` contributes a recommendation even when the built-in or selected profile has `0`. Imports for other releases have no effect |
| Recommendation lifecycle | App test with a saved off value and an affirmative recommendation | The switch opens on. After turning it off, authorization return, foreground resume, and recreation retaining the same ViewModel keep it off. A new ViewModel turns it back on. With no affirmative recommendation, the saved explicit value is restored |
| Both recommendations and Shizuku authorization | UI test with both recommendations set to `1` and Shizuku running without permission | Both switches appear on. Run stays disabled through denial or dismissal. After authorization reports `READY`, Run becomes available if the other existing conditions are met |
| Helper build | `ANDROID_NDK_HOME=... make -C src zygote-exec` | arm64 PIE builds with zero warnings |
| Native build | `ANDROID_NDK_HOME=... make -C src lsprivilege` | Native builds with zero warnings |
| Lint | `make -C src lint-tidy` | Zero findings |
| Attack shape | `python3 tools/cmp_disasm.py <baseline> build/native/lsprivilege` | Six critical functions unchanged or annotated as reviewed relocations |
| Android unit tests | `./gradlew :app:testDebugUnitTest` | Existing failures remain unchanged, no new failure |
| APK build | `./gradlew :app:assembleDebug` | Build succeeds |
| APK content | Inspect `lib/arm64-v8a` | Contains both `liblsprivilege.so` and `libzygote_exec.so` |
| Shizuku device gate | Authorized Shizuku entry, cold boot | Pass: UserService reports `Seccomp: 0`, W3 is skipped by the existing no-seccomp branch, and zygote is not invoked |
| Direct device gate | Direct entry, cold boot, helper executable | Pass: W1/W2 complete, the zygote child executes the root script, and KernelSU late-load succeeds |
| W3 fallback | Host harness or a gate with helper absent | Existing W3 selection and retry behavior remain intact |

The direct device gate MUST record the device, kernel release, cold-boot count,
CPU pair, route, `Seccomp` values in the native and zygote processes, helper
path, KernelSU result, and log filenames.

## Explicit preservation

- Preserve the Shizuku `READY` gate, disabled Run button, and permission flow.
- Preserve `recommend_shizuku` behavior unchanged.
- Preserve the integer result through `RunExploitUseCase`.
- Preserve the Shizuku UserService UID and seccomp checks.
- Preserve W3 writes, probes, retries, and logs when the helper is unavailable.
- Preserve profile, PRIV1, route, credential, waiter, and `kernelsnitch/`
  behavior apart from the additive `recommend_zygote` key.
- Preserve the existing Android process boundary and file logging behavior.
- Do not modify `LegacyProfileConverter.kt` or create another profile transport
  version.

## Progress

- [x] Align the Shizuku, zygote, and W3 ordering.
- [x] Add `recommend_zygote` to the plan without adding a runtime mode.
- [x] Allow both recommendation fields to be `1`.
- [x] Write the bilingual plan from a clean `main@9951401` worktree.
- [x] Align the implementation approach with the Plan.
- [x] Implement the helper and build integration.
- [x] Implement native selection and handoff.
- [x] Add profile and host tests.
- [x] Run the static verification gates.
- [x] Run the direct device gate. One Xiaomi run completed W1/W2, skipped W3,
      executed the zygote helper, ran the root script with `Seccomp: 0`, and
      loaded KernelSU.
- [x] Run the Shizuku cold-boot gate.
- [x] Repeat the direct gate after a clean cold boot.


## Verification results (2026-12-03)

| Check | Result |
|---|---|
| `make -C src native-host-tests` | Pass |
| `make -C src host-attack-dataflow-test` | Pass, including the zygote/W3 truth table and helper availability |
| Targeted Kotlin tests (`NativeProfileDocumentTest`, `UserProfileStoreTest`, `ProfileResolverTest`) | Pass |
| Targeted Android profile tests | Pass, including the regenerated native-document golden |
| Full Android unit suite | 91 tests run. `ExporterAgreementTest` and `ProfileMigrationEquivalenceTest` remain as the two fixture failures inherited from `main@9951401`. `NativeDocumentEquivalenceTest` passes after the additive meta fields were added to its golden |
| `make -C src lsprivilege` | Pass with NDK 29.0.14206865 |
| `make -C src zygote-exec` | Pass with zero warnings, arm64 PIE |
| `make -C src lint-tidy` | Pass, zero findings |
| `./gradlew :app:assembleDebug` | Pass; APK contains both `liblsprivilege.so` and `libzygote_exec.so` |
| `python3 tools/cmp_disasm.py <baseline> build/native/lsprivilege` | Pass. The critical functions are identical or report annotated symbol/address layout shifts only; `do_one_write`, `waiter_thread`, `consumer_thread`, `run_main_route_threads` and `do_kernel5_fake_lock_route` keep their instruction shapes |
| Device gates | Pass on Xiaomi MIX Fold 3 (`serial redacted`). The Shizuku cold-boot path skipped W3 without invoking zygote. The direct cold-boot repeat completed W1/W2, skipped W3, executed the zygote child, reported `Seccomp: 0` in the root script, and loaded KernelSU |

The final debug APK is
`build/app/outputs/apk/debug/LSPrivilege-v1.2(611)-arm64-v8a-debug.apk`
with SHA-256
`4dbf2e49bf569bbbd5bb903bb22b70b0de5fb7ddff7a5e99739112f25cf25b83`.

Archived device evidence:

- [ZYGOTE-01 direct gate](device-gates/ZYGOTE-01-20261203-direct-multicast-pass.md)
- [ZYGOTE-02 Shizuku gate](device-gates/ZYGOTE-02-20261203-shizuku-multicast-pass.md)

### Successful direct cold-boot gate

After a clean reboot and unlock on the same Xiaomi MIX Fold 3, a direct run
completed the handoff. The native status file reports `w1a`, `w1b`, `w2a` and
`w2b` completed, while `w3a`/`w3b`/`w3c` remain `not_start`. The native log
contains:

```text
child is root!
zygote handoff selected; skipping W3
handoff: zygote helper path=.../libzygote_exec.so
zygote child=26953 exec submitted
KernelSU ready
```

The root-script log contains:

```text
root script start uid=0 euid=0
seccomp=Seccomp:  0 Seccomp_filters:  0
late-load exit=0
[+] KernelSU module loaded
```

The native log records the direct App process as `Seccomp=2`, the successful
run on `cpu pair: main=3 consumer=4`, and the profile route as
`multicast_waiter`. The device remained online after this run and `su -c id`
returned uid 0 in the `ksu` context.

The final versionCode 611 build required three attempts after a clean boot.
Attempt 1 exhausted the `prepare_kernel_page` retries in `W1a`. Attempt 2
triggered a device reboot during `W1a`. Attempt 3 completed and supplied the
final gate evidence. This matches the repository's documented
`KERNEL-PANIC-01` reliability constraint.

### Successful Shizuku cold-boot gate

The Shizuku cold-boot gate used the existing UserService entry with the Zygote
switch enabled. The native log contains:

```text
no app seccomp filter (adb/shell flow); skipping W3
handoff: root shell worker pid=25677
KernelSU ready
```

The path did not contain `zygote handoff selected` or
`handoff: zygote helper path`. The root-script log reports `Seccomp: 0`, and
KernelSU late-load completed successfully.

The Xiaomi device required `persist.security.adbinput=1` before Shizuku could
approve the ADB input restriction. The property persisted across the subsequent
reboot.

The final versionCode 611 Shizuku gate also required three attempts. Attempts 1
and 2 disconnected ADB while rebooting during the attack. Attempt 3 completed
and supplied the final gate evidence.

### Early failure observation

On 2026-12-03 the direct gate was started on a Xiaomi MIX Fold 3
(`serial redacted`, Android 16, `5.15.194-android13-8-00019-gf4321180a397-ab15212794`).
The test set the session switch to Zygote on and Shizuku off, dismissed the
existing interrupted-run notice, and activated Run through an accessibility
action. The device rebooted immediately afterwards.

After unlocking, the app log was readable. It ends at:

```text
PRIV_STATUS w1a in_progress
W1: SELinux attempt 1/1
[T+2548ms] heap spray done
```

`files/.lsprivilege_run_state.json` also leaves `w1a` in progress. The reboot
therefore happened before the W1 write completed, before W2, and before any
zygote helper execution. Later runs completed the gate and superseded this
observation.
