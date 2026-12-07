# OnePlus 4.14: CPU-pair fallback, core offlining and the A/B result

Status: C shipped — A/B/C completed (A 3/3 pass, B rejected 3/3 panic, C 3/3 pass at 4/5, no KSU); native now hard-fails an unavailable pair.
Date: 2026-12-06; branch `feat/oneplus-414-43499`.

## Symptom

After the app data was lost during testing, runs that showed “4,5 · 2.42 GHz”
in the UI executed on **0,1**. The 4.14 chain is validated only for the 4,5
big-core pair; runs on 0,1 either failed with a `sched_setaffinity` EINVAL or
panicked. This was initially suspected as a kernel-build regression and
motivated a cold-boot A/B of the “skip the KernelSU probe for Magisk” change.

## Evidence

- A1 native log: `main thread running on cpu=4`, `consumer ... cpu=5`.
- C1/C2 logs: `[-] profile cores 4/5 not in allowed cpuset`, then
  `selected_cpus.main=0`, `consumer=1` — the native's `RuntimeConfig` silently
  fell back because the UserService process's cpuset excluded the big cores.
- D run: preflight logged `allowed_cpus=0,1,2,3,4,5,6,7` and pinned cpu=4, then
  the consumer pin to cpu=5 failed with
  `SYSCHK(sched_setaffinity(...)): Invalid argument` — a core went offline
  between the preflight and the pin. The `75000` readings are the LMH DCVS
  **thresholds**, not measured temperature: on the cooled check the CPU zones
  read ~33 °C and the battery 26 °C.
- Sidecar `profile.conf` was identical (recommended 0/1 + selected 4/5) across
  A1/B1/C1/C2; the picker/profile fold itself was not the bug.

## A/B matrix (cold boot, modules disabled)

| Build | Entry | Pair | Result |
|---|---|---|---|
| A (KSU probe) | app 14:49 | 4,5 | PASS |
| A | app A1 | 4,5 | PASS |
| A | CLI CA1 | 4,5 | PASS |
| B (skip KSU) | app 14:57 (forced test) | 4,5 | PANIC (W1) |
| B | app 15:02 | unknown | PANIC (0-byte log) |
| B | app B1 | 4,5 | PANIC (W1) |
| B | CLI CB1 (cooled) | 4,5 | native EXIT 0, device PANIC after handoff |
| C | app cold 12:21 / 12:26 / 12:32 | 4,5 | PASS ×3; `main=4 consumer=5`, `handoff: Magisk session settled; KernelSU probe skipped`, no KSU |
| C (A native + log rewrite) | C1 | 0,1 fallback | PANIC (W1) |
| C | C2 | 0,1 fallback | PANIC (W1) |
| D (A native + preflight + rewrite) | D | 4,5 allowed | exit 255 at consumer affinity (hotplug), no panic |

Conclusion: B now panics **3/3 on the validated 4/5 pair**, including a cooled
CLI run that exited 0 and then rebooted with `kernel_panic,fatal_exception`.
The early-exit "skip the KernelSU probe" changes the handoff timing; it is
**unsafe and not shipped**. C keeps the wait but replaces the probe: for a
Magisk session it polls the per-run session log for `session: done` **and**
`enforce=Enforcing`, holds the full post-dispatch budget, then Done; a marker
timeout falls back to the original probe (worst case = A). C passed 3/3 cold
app runs. The C1/C2 0/1 fallback is separately blocked: native `apply_profile`
now hard-fails when the selected pair is not in the native cpuset.

## Fixes (app-side only)

- `CpuAffinity`: reads `/proc/self/status` `Cpus_allowed_list`; both the
  Shizuku UserService and the direct path log it and **refuse to run** the
  selected pair when it is outside the allowed cpuset, instead of letting the
  native silently fall back to 0,1.
- `4.14.190-perf+.conf` now carries
  `execution { recommended_cpus { main = 4; consumer = 5 } }`, so a fresh
  install / data wipe defaults to the validated pair.
- `SessionLog`: for a Magisk session, the user-facing
  `[-] temporary root ready; KernelSU module load pending` line is rewritten to
  `[mag] temporary root ready; Magisk session handed off`. This is a display
  fix only; the native probe/timing is unchanged (removing it was the B change
  that must wait for a clean A/B).

Tests: app unit tests 110 run, only the 3 pre-existing golden failures;
`CpuAffinityTest` and `SessionLogTest` pass.

## Known issues / open items

- **Mid-run offlining**: the preflight can pass and a pinned core can still go
  offline (EINVAL / W1 failure). Avoid back-to-back runs; a native hard abort
  for a disappearing core is a follow-up. The `lmh-dcvs` 75 readings are
  thresholds, not a temperature measurement.
- **Native silent fallback** remains in `RuntimeConfig::apply_profile`; the app
  preflight prevents the common path, but a native hard failure is preferable
  long term (requires a settled-device native A/B).
- **B skip (non-GKI never probes KernelSU)** is rejected: 3/3 panic on 4/5,
  including a cooled CLI run. The shipped **C** build keeps the settle but does
  not probe KSU: it waits for the Magisk session marker, holds the full budget,
  and falls back to A's probe if the marker never appears. The app log no
  longer shows the misleading KSU line.
- The OnePlus session is runtime-only; after today's panics the device is back
  to a stock boot, Enforcing, modules still user-disabled.
