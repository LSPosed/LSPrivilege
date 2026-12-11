[English](nothing-phone3-6.6.127-D5-PASS.md) | [简体中文](nothing-phone3-6.6.127-D5-PASS_ZH.md)

# NOTHING3-6.6.127-D5 device gate: Nothing Phone 3, PASS (frontend + enabled-module postprocess)

Commit `58337bd7` (`fix(native): keep the 98260 ptimer W2 uid protocol`); app
`LSPrivilege 1.2+649` (the D4 APK); branch `feat/oneplus-414-43499`. Date
2026-12-08. This is a frontend/postprocess gate, not another attack gate: the
device already had root, so native correctly skipped the exploit. The D4
attack and D5 postprocess are separate runs.

## Device and entry point

- Nothing Phone 3, product `Metroid`, model `A024`, Android 17,
  `uname -r` `6.6.127-android15-8-gf0987337fa35-ab15756704-4k`; serial
  `00020159N000284`.
- Root manager selected `com.sukisu.nova` (SukiSU Nova); CPU pair 2/3;
  Shizuku `已就绪`.
- Device modules present and enabled: `hybrid_mount`,
  `im.angry.openeuicc`, `zygisk_lsposed`, `zygisksu`; `lspd` live; SELinux
  `Enforcing`. The app safe-mode switch was left at its default (off).
- The app's `force_post_process` preference was enabled for this run; the
  native was expected to skip because the manager already owns root.

## Manager frontend

Installed Magisk `com.topjohnwu.magisk` from the OnePlus APK to observe the
GKI picker:

- The picker showed `自动（推荐）`, `APatch`, `KernelSU`, `SukiSU Nova`;
  Magisk was absent in this app build. D6 later changed the GKI show-all
  list to display Magisk as explicitly unsupported and unselectable.
- `显示全部应用` expanded to arbitrary installed apps with the “no
  libksud.so/libapd.so” note; Magisk did not appear. The automatic manager
  remained SukiSU Nova.
- Selecting APatch (`me.bmax.apatch`) persisted no root-manager switch:
  the app log said `manager: apatch` and resolved
  `/data/app/.../libapd.so`, but the device APatch state was inactive
  (`/data/adb/apatch` absent, `/system/bin/kp` absent). Native then logged
  `APatch already has root; skipping exploit`; the actual root provider was
  SukiSU. The skip is correct, the selected-manager label is the finding.
  APatch `kp` was therefore **not** exercised.
- With SukiSU selected, the next run logged `KernelSU already has root;
  skipping exploit` and native exit 0.

This is recorded as a frontend finding: the picker lists an installed but
inactive APatch, and the native “already has root” label follows the selected
package rather than the effective provider. A fix needs provider detection
or an inactive-manager guard; it was not made in this test batch.

## D5 result

The forced postprocess ran after the skipped run. The saved session log shows:

```
==> post-process: mode=gki builtin=0 modules=1 lsp=1 lsp_running=1 services=1 force=1 apply=1 need=1
==> post-process: soft reboot
```

`session.status`:

```
state=done
mode=gki
zygisk_builtin=0
zygisk_modules=1
lsp_module=1
lsp_running=1
enforce=Enforcing
```

The GKI soft-reboot path executed `setprop ctl.restart zygote`; the app
process ended as expected, the device stayed usable, `getenforce` remained
`Enforcing`, and there was no panic. The saved debug log
`20261208-184936/lsprivilege-shizuku-0.log.txt` carries the content the app
panel showed before the reboot; the panel itself was not re-dumped because the
app process ended at the soft reboot. The saved `session.log` and
`session.status` were read.

## Logs

- `Download/lsprivilege-debug-log/20261208-184936/lsprivilege-shizuku-0.log.txt`
  (66 lines; `KernelSU already has root; skipping exploit`; native exit 0)
- `/data/local/tmp/lsprivilege/session.log` (post-process force=1, soft reboot)
- `/data/local/tmp/lsprivilege/session.status` (modules/lsp/enforce block above)
- APatch frontend run: `Download/lsprivilege-debug-log/20261208-182337`
  (`manager: apatch`, `apd resolved`, `APatch already has root`)

## Boundaries

The enabled-module postprocess is verified for the 6.6.127 device with
SukiSU/Zygisk Next/LSPosed present. APatch `kp`, the 32-bit ashmem compat
path, and the 43499 route remain outside this gate. The D4 attack gate
remains separate; D5 did not re-run the exploit because the manager already
owned root.
## Follow-up: effective manager label (app 1.2+663)

The selected-manager finding is fixed in the session label, not by hiding
APatch from the picker (selecting APatch is how an inactive APatch is
activated). `RuntimeConfig::manager_name()` now scans `/proc/modules` and
reports `kernelpatch` as APatch and `kernelsu` as KernelSU before falling back
to the selected daemon.

Verification on the same device with SukiSU root and APatch
(`me.bmax.apatch`) selected but inactive: the native log is

```
[-] KernelSU already has root; skipping exploit
```

instead of `APatch already has root`. The selected package is still shown in
the picker/log as the preference; the effective-provider line and the
`ready`/`already has root` labels use the loaded module. App `1.2+663` and
native build `28.2.13676358`, `lint-tidy` clean.

`cmp_disasm` against the pre-label build `bf27fcfa`: PASS; `owner_thread`
IDENTICAL and the other five targets are `LAYOUT-SHIFT` with annotated
address operands only. Host tests were not run on this Windows host: the
MinGW `c++` lacks the POSIX headers (`sys/mman.h`); this is an explicit
host-test gate gap for the label-only change.
