[English](nothing-phone3-6.6.127-reviewfix-SKIP-PASS.md) | [简体中文](nothing-phone3-6.6.127-reviewfix-SKIP-PASS_ZH.md)

# NOTHING3-6.6.127-REVFIX-SKIP device gate: Nothing Phone 3 GKI skip smoke, PASS

Commits `2991dec75d`..`a3790b89b5` on top of `5bb0a5d8`; app `versionCode=671`.
Date 2026-12-12.

## Device and entry point

- Nothing Phone 3 `A024` (Metroid), Android 17, `uname -r`
  `6.6.127-android15-8-gf0987337fa35-ab15756704-4k`, serial
  `00020159N000284`; warm device (`uptime` 5 h 42 min), SELinux `Enforcing`.
- Root manager: `com.sukisu.nova`; `kernelsu` module loaded; `su -c 'id -u'`
  returns `0`. CPU pair shown by the app: `2,3 · 3.01 GHz`.
- Shizuku 13.x server restarted through the Shizuku app's ADB starter
  (`libshizuku.so`), pid 17650; the app reports `Shizuku 已就绪`.

## Result

- App 671 installs and launches; it resolves the built-in 6.6.127 profile and
  the sukiSU Nova manager without error.
- The run stops at the already-rooted guard:
  `[-] KernelSU already has root; skipping exploit (cold boot for a clean run,
  or enable the forced test)`; the app logs
  `post-process: skipped because the exploit did not run`, exits 0, and shows
  no post-process card.
- No exploit, no zygote restart, no reboot; `getenforce` remains `Enforcing`.

## Logs

- Host evidence (untracked): `build/review/ui-nothing3.xml` (ready state),
  `build/review/ui-nothing4.xml` (skip log sheet).
- Device: the app run produced no new debug-log directory (the native exited at
  the guard); the previous `Download/lsprivilege-debug-log/` entries are
  untouched.

## Scope

This is a skip-path smoke, not an attack gate: the GKI native attack path is
unchanged by this batch (the shared setup stage and the 98260/43499 pipelines
are byte-identical; only the app post-process decision and status invalidation
changed, and those are exercised on the OnePlus 4.14 gate). The check confirms
install/launch, profile and manager resolution, and the generic skip branch on
a GKI device.