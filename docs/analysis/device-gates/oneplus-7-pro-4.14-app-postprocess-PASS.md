[English](oneplus-7-pro-4.14-app-postprocess-PASS.md) | [简体中文](oneplus-7-pro-4.14-app-postprocess-PASS_ZH.md)

# ONEPLUS-414 app post-processing gate: OnePlus 7 Pro 4.14, PASS

> Provenance (2026-12-11 review): the tested commit was not recorded; the app was
> `versionCode=660`. This record was added in `ca1e3219` (`docs(session): record the integration plan, audit and post-process gate`).

> Provenance (2026-12-07 review): the preserved record does not state the effective CPU pair; the validated reproduction pair for this device is 4/5. The later C review-fix gate passed 3/3 at 4/5. This historical PASS predates the review fixes.


Branch `feat/oneplus-414-43499`; date 2026-12-06. Follows the B2/B3 gate
(`oneplus-7-pro-4.14-B2-B3-PASS.md`).

## Device and build

- OnePlus 7 Pro `GM1910`, Android 11, `4.14.190-perf+`, bootloader locked.
- App debug build `LSPrivilege-v1.2(630)`; Shizuku `13.6.0` shell; Magisk 31.1.
- The device was in a live Magisk/Zygisk/LSPosed session (`Enforcing`) for the
  UI pass.

## Manager picker and log tag

- On 4.14, **before** “显示全部应用” the picker showed only “自动（推荐）” and
  **Magisk** (`com.topjohnwu.magisk`).
- After “显示全部应用” it showed Magisk, **KernelSU-Next**
  (`com.rifsxd.ksunext`, recognized by its ksud library; a downstream manager),
  and the remaining user apps.
- Session output is tagged `[mag]` and starts with `manager: magisk`:
  `docs`/device log `Download/lsprivilege-debug-log/20261206-134528/lsprivilege-shizuku-0.log.txt`:
  `[mag] ==> post-process: mode=magisk ...`.
- With an existing Magisk root and force-attack off, the native log now reads
  `[-] Magisk already has root; skipping exploit` (no longer `KernelSU`).

## First-use card and countdown

With `lspd` stopped and `session.status` removed, a skip run (existing Magisk
root) ran the detect-only path and wrote:

```text
state=done
magisk=31.1:MAGISK:R
zygisk_modules=1
lsp_module=1
lsp_running=0
enforce=Enforcing
```

The main screen then showed the post-processing card at the top:

```text
会话后处理
Zygisk/LSPosed 已安装但尚未生效，重启后应用。
伪重启（重启 zygote）
```

The button opened the 10-second dialog (`6 秒后执行后处理` captured). A cancel
left the zygote pid unchanged (`11024 -> 11024`) and did not run the script.

## Apply

A second trigger let the countdown finish. The root-side script ran through
`/debug_ramdisk/magisk su`, restarted zygote once and started the module
services. Result:

```text
zn-daemon, zn-nsdaemon-zygote, zn-zygisk-companion64, lspd, new zygote/system_server
zygisk_modules=1
lsp_module=1
lsp_running=1
bootloop=0
getenforce=Enforcing
```

## Regression found and fixed

Repeated manual/forced daemon restarts during this batch tripped Magisk's
bootloop protection: `bootloop=3`, mode-000 `disable` markers in
`/data/adb/modules/zygisk_lsposed` and `/data/adb/modules/zygisksu`, and no
`zn-daemon`/`lspd`. The final scripts:

- skip the heavy stage when `lspd` is already live;
- reset `bootloop=0` before the one needed daemon restart;
- remove only mode-000 secure-mode disable markers during recovery (readable
  user disables are kept);
- keep the setup cold daemon start conditional, so a live daemon is not
  restarted.

After the fix the card apply restored the live session and left `bootloop=0`.

## Limits

- GKI soft reboot (`setprop ctl.restart zygote`) is implemented but untested:
  no GKI device is attached.
- Direct app-UID execution still fails at `perf_event_open`; this device uses
  Shizuku.
