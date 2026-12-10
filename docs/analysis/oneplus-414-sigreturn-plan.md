[English](oneplus-414-sigreturn-plan.md) | [简体中文](oneplus-414-sigreturn-plan_ZH.md)

# OnePlus 7 Pro 4.14.190 `sigreturn_stack` integration plan (2026-12-06)

> Follow-up (2026-12-09): The follow-up plan removed four unused sigreturn fields; `route.sigreturn_stack` now carries 23 fields and the route rejects exactly those.
>
> Current-state note (2026-12-07): the shipped tuple is frontend 1 / backend 4
> / middleware 5. The `session_root` frontend (wire 3) in this historical plan
> was superseded by the `root_child` settle in C. `acquire_channel` restores
> and verifies `ashmem_misc.fops`; `sigreturn_finalize` closes the channel and
> deliberately retains the holder/stack/candidates until process exit. See
> `oneplus-414-review-fixes-plan.md` for the current fixes.

## Current state and baseline

- Baseline: `bb1a5bab` ("Merge fork PR #1: cve_2026_98260 route"), work branch `feat/oneplus-414-43499`.
- Native execution is `Pipeline<root_child, {cve_2026_43499 | cve_2026_43499_sigreturn | cve_2026_98260}, {tcp_zerocopy | select_stack | multicast_waiter | posix_timer_uaf | sigreturn_stack}>`. `cve_2026_64560` remains the unavailable placeholder. Catalogue and dispatch agree through `src/core/route/component_catalog.hpp`.
- The profile carries explicit `route` and `backend` tokens. Kotlin accepts `kernel_major` 4, 5 or 6; `image_text_base` overrides the compiled base when present.
- The validated reference chain lives outside this repository in `other/OnePlus7P_4.14_Jailbreak/`: CVE-2026-43499 with a `sys_rt_sigreturn` fpsimd vregs overlay, a holder thread parking the fake `file_operations` table on a `select(2)` stack, `configfs` read/write over the hijacked `ashmem` fops, and direct credential edits. It produced a session-only root, activated Magisk, Zygisk and LSPosed, and restored `Enforcing` at the end.
- Target device: OnePlus 7 Pro `GM1910`, Android 11, `4.14.190-perf+`, bootloader locked, SELinux enforcing. adb serial `82c9e320`; the lock-screen password was removed so a zygote restart does not block UI checks.
- The app already has a direct app-UID path and a Shizuku shell-UID path. The selection is a branch, not a fallback. Shizuku `UserService` requires `uid=2000` and `Seccomp: 0`.

## Goals and constraints

Goals:

- Add middleware `sigreturn_stack` (wire route id 5) as the 4.14 write tactic, and one exact-release profile `4.14.190-perf+` that selects it explicitly.
- Add backend `cve_2026_43499_sigreturn` (wire 4) for the 4.14 primitive; keep the existing `cve_2026_43499` backend and its race functions byte-identical. The backend owns the race entry so the generic `run_main_route_threads` call sites do not change.
- Produce a session root child that survives the zygote restart, runs a detached session script, writes a status file, and leaves SELinux `Enforcing` at the end.
- Keep both launch paths. Mark `recommend_shizuku` only from device evidence; if the direct app-UID path cannot run the route (seccomp or SELinux), activate Shizuku over adb and recommend it.
- Ship the Magisk/Zygisk/LSPosed session bootstrap as an app-driven flow, not as a host-only script.
- Keep the change PR-ready: bilingual docs, atomic commits, host tests, zero-warning build, clang-tidy, `cmp_disasm`, and archived device gates.

Non-goals:

- KernelSU LKM research, kernel patching, bootloader unlock, partition flashing, or persistence across reboot.
- Changing the three existing middleware routes, the 43499 W1-W3 statements and log text, the 98260 backend, or `kernelsnitch/`.
- Replacing the `root_child` KernelSU handoff for existing devices. The new session handoff is additive and selected by the profile.
- A UI redesign; only the mode, progress and status surfaces needed for this flow.

## Design overview

Reuse the existing backend; put every 4.14-specific mechanism behind the middleware policy:

```mermaid
flowchart LR
    P[HOCON profile<br/>backend=cve_2026_43499_sigreturn<br/>route=sigreturn_stack] --> W[PRIV1 v2<br/>frontend=1 backend=4 middleware=5]
    W --> B[cve_2026_43499_sigreturn backend<br/>W1/W2/W3]
    B -->|own race + hooks| M[sigreturn_stack middleware]
    M --> S[session script<br/>setsid worker, status file]
    B -->|VictimChain| F[root_child frontend<br/>cmd G, handoff probe]
```

New middleware hooks (direct static calls, neutral defaults keep existing routes byte-identical):

| Hook | Default | `sigreturn_stack` |
|---|---|---|
| `prepare(session)` | `true` | Leak the KASLR slide, publish it in the session, return false on failure |
| `write_handoff_script(session)` | `attack::write_root_script()` | Write the detached session bootstrap script |
| `finalize(session)` | no-op | Close the channel; the holder, stack table and candidates stay for process lifetime |
| `run(request)` | existing route | Install the fops table on first use, then perform the requested write through the channel |

The slide is new read-only session state: `ResolvedAddresses::slide`, zero by default, added by the image/alias accessors. The profile gains `kernel.image_text_base` (optional, default compiled `0xffffffc080000000`) so the 4.14 `_text` base and every image-relative Offset resolve through one authority.

Primitive mapping for the new middleware:

| Stage | Request | Operation | Verified by |
|---|---|---|---|
| Install | `Zero`, target `ashmem_misc.fops`, value = holder table | PI race; `rb_erase` writes the holder stack table address into `ashmem_misc.fops` | Read back `ashmem_misc.fops` through the fake `configfs` read path |
| W1 | `Zero`, leaf=0, target `data_alias(selinux_enforcing)` | Channel writes one zero byte at the enforcing flag; the session script runs under the temporary permissive window | `verify_selinux_stage` |
| W2 | `Credential`, target `child_task + task_cred` | Channel reads `task->cred`, writes uid/gid zero, securebits zero, permitted/effective/bset caps full | `verify_w2_stage` (child uid 0) and channel read-back |
| W3 | `Zero`, leaf=1, target flags/mode | Channel writes eight zero bytes | `verify_seccomp_probe_stage` |
| Restore | `acquire_channel` | Channel writes back `ashmem_fops` and verifies; the holder stays | log + read-back; a failed restore is a dirty terminal state |

The slide leak is the reference chain's validated `pselect` oracle, ported as its own primitive module and run from `prepare` before any stage address is computed. It is timing-sensitive C and is registered as an exception, like the 98260 primitive; all state goes through one state accessor instead of file-scope mutable globals.

The route lifecycle is `prepare -> execute -> disarm -> destroy`. The holder thread, the fops table stack and the channel fd outlive one `run()` call; ownership is a documented route-level singleton. `acquire_channel` restores the fops table; `sigreturn_finalize` closes the channel but retains the holder/stack/candidates. A consumer that cannot be drained, or a failed restore, leaves the route dirty.

Session handoff:

- Batch 1 uses the existing `root_child` frontend and a session script that verifies root, restores `Enforcing`, and writes a status file. The KernelSU probe logs are expected not-applicable for this profile and are recorded as such in the gate.
- Batch 2 originally proposed a `session_root` frontend (wire 3); it was superseded by the shipped C settle in `root_child`.
- The script itself runs from the victim child's existing `setsid` worker, so it survives the zygote restart that the Zygisk stage triggers.

## Change list

Native (`src/core/`):

| File | Change | Reason |
|---|---|---|
| `profile/model.h` | `RouteKind::SigreturnStack = 5`, catalog `sigreturn_stack`; `RouteGeometry` sigreturn fields; `KernelMisc::image_text_base` | explicit route identity and per-device geometry |
| `profile/binary.cpp` | `route.sigreturn_stack` field table, section mapping, decoder allowlist; `image_text_base` key | wire v2 additive contract |
| `kernel/target_constants.hpp`, `kernel/runtime_struct_offsets.h` | image base from the profile (default compiled), slide added by accessors | 4.14 `_text` base and KASLR |
| `memory/address_space.{h,cpp}` | `ResolvedAddresses::slide` (zero default) and profile image base | one address authority |
| `route/component_catalog.hpp` | `middleware_available`, `combination_supported`, `DispatchTarget::RootChild_Cve43499_Sigreturn`, mapping, name | catalogue |
| `route/route_policy.hpp` | `SigreturnPolicy` with the hooks above; add to `PiRoutePolicyList` | middleware registration |
| `route/sigreturn_stack_route.{h,cpp}` | route class, holder thread, perf stack leaks, sigreturn overlay, channel R/W, restore | 4.14 primitive |
| `route/slide/*.{c,h}` | ported slide oracle behind one state accessor | KASLR before root |
| `session/backend/cve_2026_43499_sigreturn_backend.{hpp,cpp}` | new backend with setup, W1/W2/W3, `M::prepare`/script/finalize, own race entry | 4.14 stage semantics; 43499 backend untouched |
| `session/backend/cve_2026_43499_backend.cpp` | no change | byte-identical race functions |
| `session/exploit_session.hpp` | slide/session status fields | read-only session state |
| `session/victim_process.cpp` | session status path and script selection (batch 2) | detached handoff |
| `session/backend/session_frontend*` (superseded) | `session_root` frontend proposal; C uses `root_child` | non-KSU handoff |
| `route/backend_policy.hpp`, `frontend_contract.hpp` (superseded) | no new frontend identity shipped | registry |
| `route/orchestrator.hpp` | dispatch case with target `static_assert` | dispatch |
| `src/Makefile`, `src/CMakeLists.txt` | new TUs and host tests | build |

Kotlin (`profile-core`, `app`):

| File | Change | Reason |
|---|---|---|
| `profile-core/.../route/RouteKind.kt`, new `SigreturnConfig.kt` | `SIGRETURN_STACK(5u, "sigreturn_stack")` and private fields | mirror native |
| `profile-core/.../data/NativeProfile.kt` | route section name, `image_text_base` in the kernel section | wire |
| `profile-core/.../profile/ProfileResolver.kt`, `ProfileMerger.kt` | known key `image_text_base`; accept `kernel_major = 4` | profile authority |
| `app/.../data/AndroidProfileConfigController.kt` | major-4 acceptance, sigreturn geometry validation, editable branch fields | validation |
| `app/.../domain/model/LSPrivilegeModels.kt` | route token whitelist | app |
| `app/src/main/assets/kernel_profiles/4.14.190-perf+.conf`, `index.conf` | exact-release profile with measured offsets | device data |
| `app/.../data/RunArtifacts.kt`, `AndroidLSPrivilegeRepository.kt`, `LSPrivilegeViewModel.kt` (batch 2) | detached status file, next-launch recovery, mode/status | session UX |
| `app/src/main/assets/session/*` (batch 3) | Magisk/Zygisk/LSPosed bootstrap assets | post-root flow |
| tests `RouteCatalogAgreementTest`, `NativeProfileDocumentTest`, `ProfileRoundTripTest`, `ProfileExporterTest`, `BuiltinProfilesTest` | new route, image base, major 4 | agreement |

Assets and docs:

| File | Change |
|---|---|
| `docs/kernel_profiles/PROFILE_SCHEMA.md` (+`_ZH`) | `image_text_base`, `route.sigreturn_stack` fields |
| `docs/kernel_profiles/SUPPORTED_DEVICES.md` (+`_ZH`) | OnePlus 7 Pro only after the device gate passes |
| `README.md` (+`_ZH`), `src/core/README.md` | new route/session flow |
| `docs/analysis/device-gates/oneplus-7pro-4.14-{PASS,FAIL}.md` | archived gate |
| this plan (+`_ZH`) | design record |

Profile fields (route-private unless stated):

| Field | Meaning |
|---|---|
| `waiter_shift` | slide-oracle fd_set word shift (16 on this build) |
| `sigreturn_waiter_off` | blocked waiter offset inside the vregs copy (0x100) |
| `sigprobe_rt_sigreturn_off` / `sigprobe_low` / `sigprobe_high` | perf IP matching for the vregs base |
| `holder_get_fd_set_off` / `holder_core_select_off` / `holder_do_select_off` | perf IP matching for the holder `stack_fds` |
| `ashmem_misc_fops` | image-relative fops pointer slot |
| `ashmem_fops` | image-relative real fops table |
| `cred_uid_off`, `cred_securebits_off`, `cred_caps_off`, `cred_security_off` | credential field offsets |
| `caps_slots` | number of 8-byte capability words to fill (3) |
| `slide_*` | existing `offset` keys; this profile supplies the 4.14 symbols |
| `image_text_base` | shared `kernel` key (`0xffffff8008080000`) |

## Data-flow/control-flow differences

- Profile → wire: `backend` is `cve_2026_43499_sigreturn` (wire 4); `route` is `5`; `frontend` stays `1`. Absence of `image_text_base` keeps the compiled base and produces byte-identical documents for existing profiles.
- Native setup: `run_setup` calls `M::prepare(session)` after profile installation. The slide module publishes `session.addresses.slide` once; accessors add it to image and alias addresses. Existing routes run with slide 0 and are unchanged.
- Write flow: the first `attack_write<M>` may install the channel. `run()` returns only after the requested write is verified; `finalize` restores the fops table before the frontend handoff.
- Handoff: the rooted child's existing `setsid` worker executes the session script. C polls the per-run session log for `session: done` and `enforce=Enforcing`, then Done; the `root_child` KSU probe remains only as a timeout fallback.
- Ownership: the middleware owns the holder thread, the stack table and the channel for the run; `finalize` is the explicit endpoint. The victim child and its pipes remain `VictimContext`-owned. A failed restore keeps the resources until process exit and reports `dirty`.
- Cleanup: restoring `ashmem_misc.fops` is mandatory before handoff; a failed restore must not be silently ignored. Reboot remains the recovery for a dirty kernel state.

## Compatibility and rollback

- Wire v2 is additive: route id `5` and the `image_text_base` key are absent from existing documents; existing binaries decode unchanged.
- Existing profiles produce the same ids and fields; the compiled image base and a zero slide preserve current behavior.
- The backend's W1-W3 statements, log text and retry helper stay unchanged; only hook calls are added at defined points, covered by `cmp_disasm`.
- Rollback is a revert of the batch commits. No persistent device state; a reboot clears the session.
- The device is not listed as supported until the gate passes.

## Verification matrix

| Batch | Changes | Commands | Expected |
|---|---|---|---|
| B0 | ids, wire, `image_text_base`, slide field, Kotlin mirrors, profile schema, tests | `make -C src native-host-tests`; `make -C src lint-tidy`; `./gradlew :app:testDebugUnitTest --offline` | all pass; existing round-trips byte-identical |
| B1 | slide module, middleware, hooks, profile asset, host tests | `make -C src lsprivilege`; `make -C src native-host-tests`; `make -C src lint-tidy`; `python3 tools/cmp_disasm.py <baseline> build/native/lsprivilege` | zero warnings; six existing functions IDENTICAL or reviewed LAYOUT-SHIFT; new functions recorded in `TARGETS` |
| B1 device | cold boot, KSU not loaded, route `sigreturn_stack`, Shizuku shell entry first | app/Shizuku run, `Download/lsprivilege-debug-log/<time>/` | `child is root!`, session script status `ok`, `Enforcing`, no panic; two runs |
| B2 | root_child handoff + detached session script, `session.status`, app relaunch | host + Kotlin tests; device gate | session status reflects the script; app relaunch is clean; log/status persist |
| B3 | Magisk/Zygisk/LSPosed assets and scripts | device gate | `magisk -v`, `magiskd`, `zn-daemon`, `lspd`, LSPosed "activated"; `Enforcing` |

Device gate conditions: cold device, fixed CPU pair from the profile, one route, KernelSU not loaded, `sys.boot_completed=1`, and a recorded run count. The batch 1 gate defines readiness as: root child, session status `ok`, exact `Enforcing`, no kernel panic. It records the `root_child` KernelSU probe as not-applicable instead of claiming KernelSU readiness. Failures are archived on the same terms.

## Explicit preservation (out of scope)

- `kernelsnitch/`, `futex_hash.h`, `put32/put64`, the `FIELD` macro, `PayloadPage` without a destructor, and the registered exceptions in `engineering-standards.md` §5.4.
- The `cve_2026_43499` W1-W3 statements, log text and retry helper; the 98260 backend and `posix_timer` core; the three existing middleware routes.
- `root_child` behavior for existing devices, the KernelSU/APatch handoff probes, and `LegacyProfileConverter.kt`.
- Existing profile assets and their exported binaries; the wire v2 version and field semantics.
- The app's existing direct/Shizuku transports and AIDL contracts; only additive session status and mode surfaces.

## Risks and open questions

- The zero-value leaf shape is proven on 5.x/6.1, not on this 4.14 build; the W1/W3 channel writes avoid the raw zero write. [INFERENCE] If the channel install itself fails, the route reports dirty and the run stops.
- The slide oracle is timing-sensitive; it is ported with its original attempt bounds and may panic on a lost race (known `KERNEL-PANIC-01` behavior). A same-build cold rerun is required before attributing a panic to the port.
- The holder window leaves `ashmem` read/write hijacked until `finalize`; a crash before restore needs a reboot. The channel writes are byte/word scoped to the requested target only.
- Direct app-UID execution inherits the app seccomp filter and domain; Shizuku's shell `Seccomp: 0` path is the primary gate. **Device result:** direct mode fails at `perf_event_open` (`EACCES`, SELinux/perf_event_paranoid), so the profile sets `recommend_shizuku = 1` and the app keeps the toggle.
- The app's `minSdk` is 30 (first Android 11 device). The API scan found no unguarded API-31 calls; record this in the PR.
- The session reuses the existing `root_child` frontend and the C settle: the native writes `.lsprivilege_root.sh`, execs the app-provided `session.sh` when present, and no separate `session_root` component is needed.
- The Magisk bootstrap needs a source for the Magisk runtime files. Batch 3 prefers the installed Magisk APK (already present on the reference device) over a network download; if that path is unavailable, the plan records the dependency instead of bundling binaries.
- Zygote restart kills the app UI; the detached script and status file are the only continuity. Batch 2 must prove the next-launch recovery on the device.
- The batch 1 `root_child` KernelSU probe logs a not-ready result for a session-only flow; batch 2 replaces it with the `session_root` frontend. The gate records this deviation explicitly.

## Progress

- [x] B0: contracts, wire, `image_text_base`, Kotlin mirrors, schema, tests
  (host route_catalog/profile_binary/profile/component_catalog/backend_contract/
  route_policy/address_space ok; NDK 28.2 build ok; `cmp_disasm` LAYOUT-SHIFT only;
  profile-core tests ok; app 101 tests with the 3 pre-existing golden failures)
- [x] B1: slide module, `sigreturn_stack` middleware, `cve_2026_43499_sigreturn` backend,
  profile asset, host tests (NDK 28.2 zero warnings; host suite ok; `cmp_disasm` PASS with
  `run_main_route_threads` 413 instructions after the own-race entry)
- [x] B1 gate: cold-boot root child + session status + Enforcing
  (`docs/analysis/device-gates/oneplus-7-pro-4.14-B1-PASS.md`; two runs, exit 0,
  no panic, `getenforce` Enforcing)
- [x] B2: app/Shizuku entry (`minSdk 30`), detached session script, status file,
  app relaunch; gate `docs/analysis/device-gates/oneplus-7-pro-4.14-B2-B3-PASS.md`
- [x] B3: Magisk/Zygisk/LSPosed bootstrap from the installed Magisk APK, gate,
  docs, supported-device entry
