# Temporary Magisk userspace handoff (Moto G32 / 4.19)

The 4.19 backend uses `CONFIG_MODULE_SIG_FORCE=y`-safe userspace root instead of
an unsigned kernel module. After `r1` (SELinux permissive) and `r2`
(`current->cred = &init_cred`) it runs `/data/local/tmp/setup_magisk_devon.sh`
as root when both the script and `/data/local/tmp/.magisk-w/magisk` exist.

## Automatic staging (normal path)

The APK bundles `setup_magisk_devon.sh` and the Shizuku UserService stages it to
`/data/local/tmp/setup_magisk_devon.sh` before starting the native exploit.

For the Magisk payload, the UserService extracts:

- the installed Magisk app APK (`com.topjohnwu.magisk`) if present, or
- the newest `Magisk*.apk` found in `/sdcard/Download`,
  `/storage/emulated/0/Download`, `/sdcard/Downloads` or `/data/local/tmp`.

It extracts `magisk`, `magiskpolicy`, `magiskinit`, `magiskboot`, `busybox`
and the boot assets into `/data/local/tmp/.magisk-w/`. To enable the handoff,
download `Magisk-v31.1.apk` and put it in Downloads (or install the Magisk app).
No PC-side extraction or `adb push` is required.

If no Magisk APK is found and `.magisk-w/magisk` is absent, the exploit still
completes but logs `temporary root only`; there is no `su`/`magiskd`.

## Manual staging (optional)

1. Extract the arm64 `magisk` binary and boot assets from Magisk v31.1 into
   `/data/local/tmp/.magisk-w/` on the device. The minimum is
   `.magisk-w/magisk`; the manager app also expects the boot assets
   (`magiskpolicy`, `magiskinit`, `magiskboot`, `busybox`, `util_functions.sh`,
   `boot_patch.sh`, `app_functions.sh`, `addon.d.sh`,
   `module_installer.sh`, `uninstaller.sh`).
2. Push this setup script if you want to override the bundled one:

   ```sh
   adb push tools/magisk/setup_magisk_devon.sh /data/local/tmp/setup_magisk_devon.sh
   ```

3. Run the LSPrivilege 4.19 profile via Shizuku. The backend forks/execs the
   script as root and logs `Magisk userspace handoff started pid=...`.

After the run:

```sh
adb shell "getenforce; /debug_ramdisk/magisk su -c id"
```

Expected with Magisk staged: `Permissive` and
`uid=0(root) ... context=u:r:shell:s0`.

Expected without Magisk staged: `Permissive` but no `/debug_ramdisk/magisk`;
the app log ends with `temporary root only`.

## Warning: do not write the boot image from Magisk

This is a temporary userspace `magiskd`, not a boot-patched Magisk. **Do not use
the Magisk app's Install, Direct Install, or Select and Patch a File actions**
while this temporary root is active. They can write the boot/recovery image and
break Android Verified Boot / OS verification, requiring a stock firmware
restore through official recovery/fastboot channels. The Magisk manager app is
intentionally **not** pre-granted root by `setup_magisk_devon.sh` to prevent
accidental boot-image writes; LSPrivilege itself is pre-granted only for its
post-run root check.

## Notes

- The script starts `magiskd` in `u:r:shell:s0` via `runcon` so `su` children
  can reach binder services (the manager app needs this).
- Policy rows for shell (2000), system (1000) and LSPrivilege itself are
  inserted after the daemon socket exists. The LSPrivilege uid lets the app
  verify `su -c 'id -u'` for its post-run root status card without prompting.
- The Magisk manager app is optional for `su` and is not auto-granted. Grant
  other app uids manually with `magisk --sqlite` if needed:
  `/debug_ramdisk/magisk --sqlite "INSERT OR REPLACE INTO policies (uid, policy, until, logging, notification) VALUES (<uid>, 2, 0, 1, 1);"`
- Never use Magisk app boot-image install/patcher actions on this temporary
  setup. If OS verification fails after a boot-image write, flash the stock
  firmware via official Motorola recovery/fastboot channels.
- SELinux state is corrupted, not cleanly disabled; reboot is the only clean
  reset. Detached `magiskd` survives adb disconnects but not a reboot.
