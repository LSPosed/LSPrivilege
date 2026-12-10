[English](oneplus-414-app-integration-plan.md) | [简体中文](oneplus-414-app-integration-plan_ZH.md)

# OnePlus 4.14 app integration: manager selection and session post-processing (2026-12-07)

Status: implemented with the OnePlus 4.14 branch (`feat/oneplus-414-43499`).
Level: L (app control plane, AIDL cross-layer contract, shell assets; no wire/profile change, no attack-path change).

## Session routing

```mermaid
flowchart LR
  K[kernel release] -->|below 5.10| M[Magisk route: zygote pseudo reboot]
  K -->|5.10 and newer| G[GKI route: manager soft reboot]
  S[session.status] --> P{Zygisk provider enabled?}
  P -->|no| C[prompt only]
  P -->|yes| A{needs post-process?}
  A -->|yes| T[10 s interruptible countdown]
  A -->|no| N[no card]
```

## Motivation

The first app/Shizuku pass proved the exploit and the Magisk/Zygisk/LSPosed
session, but exposed integration gaps:

- The root-manager picker listed KernelSU-family managers on a non-GKI kernel
  and did not offer Magisk, even though this session bootstraps Magisk.
- Session log lines were tagged `[ksu]` because the tag came from ksud
  resolution only.
- Zygisk/LSPosed state was implicit in the shell script; the app could not tell
  a first-time user that a zygote restart was still needed.
- A forced post-processing path and an interruptible countdown were missing.

## Decisions

### Non-GKI marker

The profile's kernel version is the marker. A kernel is treated as non-GKI when
its `major.minor` is below `5.10` (the first GKI branch). This covers
`4.14.190-perf+` (OnePlus 7 Pro) and future 4.x/5.4 profiles without adding a
wire field. GKI kernels (5.10+) keep the KernelSU/APatch manager flow and hide
Magisk.

### Root managers

`ManagerScanner` gains a `Kind` (`KERNELSU`, `APATCH`, `MAGISK`, `OTHER`), the
Magisk package constant and a pure `isNonGki(release)` helper.

Picker rules:

| Profile | Before “show all” | After “show all” |
|---|---|---|
| non-GKI | Magisk only | Magisk + KernelSU-family + other apps |
| GKI | KernelSU-family/other (no Magisk) | same (Magisk never shown) |

Auto (`null`) resolves to Magisk on non-GKI and to the existing ksud/APatch
resolution on GKI. Downstream KernelSU forks already enumerated by
`ManagerScanner.BUILTIN` stay compatible.

The Magisk session bootstrap runs only when Magisk is selected or auto is
non-GKI; a KernelSU/APatch selection keeps the existing native handoff and
does not install `session.sh`.

### Log tags

The app log prefix follows the actual manager: `[mag]`, `[ksu]`, `[apd]`.
The tag is resolved in one place (`ManagerScanner.managerTag`) and used by both
the direct and Shizuku transports.

### Zygisk/LSPosed detection and post-processing

The shell scripts are the single authority for root-side state:

- `zygisk-detect.sh` sets `builtin`, `modules`, `lsp`, `lsp_running` from the
  Magisk sqlite `settings.zygisk` value and `/data/adb/modules` (skip `disable`
  and `remove` markers; a provider needs `bin/zygiskd` or `id=zygisksu`,
  while a Zygisk module such as LSPosed's `zygisk/` payload is not a provider).
- `magisk-zygisk.sh` reuses that detection.
- `post-process.sh` writes `session.status`, then either skips or applies:
  - Magisk/non-GKI: `magisk-zygisk.sh` (zygote restart, service stage, LSPosed
    bridge retry) — a **pseudo reboot**.
  - GKI: the loaded manager's soft-reboot CLI (`ksud`/`apd`, selected from
    `/proc/modules`) — a **soft reboot**.
  - `FORCE=1` bypasses detection; `APPLY=0` only detects/writes status.
- `session.sh` calls `post-process.sh` through `magisk su` so module reads and
  the zygote restart run in the magisk domain.

The app reads `session.status` after the native exits and falls back to a
detect-only post-process call when the session did not write it (GKI path).

### UI flow

- After a successful run, if Zygisk/LSPosed is missing or `lspd` is not
  running, the main screen shows a post-processing card with install/enable
  guidance and one button: **Pseudo reboot** on non-GKI, **Soft reboot** on
  GKI.
- The button starts a 10-second countdown dialog; cancel interrupts without
  executing. At zero the root-side script runs; the device UI restarts.
- Advanced gains **Force post-processing**: after every successful run the same
  countdown/apply flow runs even when detection found nothing.

### Transport reuse

- AIDL gains one method on the existing `ILSPrivilegeUserService`:
  `runPostProcess(force, apply, softReboot, callback)`.
- The Shizuku runner reuses its existing bind/callback pattern through a
  shared connection helper rather than a second binder implementation.
- The direct path falls back to `su -c` from the app process; Shizuku remains
  the supported path for this device.
- `RunArtifacts` continues to own the work directory and keeps the session
  assets across the zygote restart.

## Verification

- `ManagerScannerTest`/`ManagerScannerScanTest`: non-GKI classification,
  Magisk kind, tag selection; existing scan ordering.
- `:app:testDebugUnitTest` (known 3 golden failures only) and
  `:app:assembleDebug`.
- Device: manager picker on 4.14 shows Magisk only before “show all”; session
  logs show `[mag]`; post-process card appears when LSPosed is not running;
  10s countdown is cancellable; forced post-processing restarts zygote/soft
  reboots as appropriate; `getenforce` returns to Enforcing.
- No native attack code change; `cmp_disasm` remains the previous PASS.

## Verification (device, 2026-12-06)

- 4.14 manager picker: before “show all” it listed only **Magisk**; after
  “show all” it added **KernelSU-Next** (`com.rifsxd.ksunext`, detected by its
  ksud library) and the remaining user apps. The saved auto selection stays
  Magisk.
- Session log: `[mag]` on every Magisk session line (`manager: magisk`); the
  native skip line now reads `Magisk already has root; skipping exploit`.
- First-use card: with `lspd` stopped and no status, the app wrote a
  detect-only status (`lsp_running=0`), showed “会话后处理” above the
  activation card and offered **伪重启（重启 zygote）**.
- Countdown: the 10 s dialog appeared; cancel left the zygote pid unchanged and
  did not run the script.
- Card apply: a second run let the countdown finish; the script restored
  `zn-daemon`/`lspd`, `zygisk_modules=1`, `lsp_module=1`, `lsp_running=1`,
  `bootloop=0` and `Enforcing`.
- Regression found during device work: repeated daemon restarts tripped Magisk's
  bootloop protection (bootloop=3, mode-000 `disable` markers, modules hidden).
  The final design: skip post-processing when `lspd` is already live, reset
  `bootloop=0` before the one needed daemon restart, and remove only mode-000
  secure-mode markers during recovery. A card apply after the fix restored the
  session and left bootloop=0.

## Integration audit

Reused rather than duplicated:

- `ManagerScanner` remains the single authority for packages, `Kind`,
  non-GKI classification, picker visibility and log tags.
- `SessionPayloads` owns the contract with the work directory; common scripts
  are copied for every manager, Magisk-only assets only for a Magisk session.
- `RunArtifacts` keeps the detached session files; no second work-dir owner.
- `ILSPrivilegeUserService` gained one method; the Shizuku runner shares its
  bind/callback helper between exploit and post-process instead of a second
  binder implementation.
- `zygisk-detect.sh` is sourced by both `magisk-zygisk.sh` and
  `post-process.sh`; status is written in one place.
- Advanced switches reuse the existing preference and `SwitchPreference`
  patterns; the countdown dialog reuses `OverlayDialog`.

Remaining boundaries: the GKI soft-reboot path is implemented (manager CLI,
selected from `/proc/modules`); direct
app-UID execution still cannot pass the 4.14 `perf_event_open` policy gate, so
Shizuku remains the supported path for this profile. Selecting a KernelSU
manager after “show all” on a non-GKI profile keeps the native handoff but is
outside the Magisk session path; the profile recommends Shizuku/Magisk.
