# Temporary Magisk userspace handoff (Moto G32 / 4.19)

The 4.19 backend uses `CONFIG_MODULE_SIG_FORCE=y`-safe userspace root instead of
an unsigned kernel module. After `r1` (SELinux permissive) and `r2`
(`current->cred = &init_cred`) it runs `/data/local/tmp/setup_magisk_devon.sh`
as root if that file exists.

## Staging (temporary, reboot clears)

1. Extract the arm64 `magisk` binary and boot assets from Magisk v31.1 into
   `/data/local/tmp/.magisk-w/` on the device. The minimum is
   `.magisk-w/magisk`; the manager app also expects the boot assets
   (`magiskpolicy`, `magiskinit`, `magiskboot`, `busybox`, `util_functions.sh`,
   `boot_patch.sh`, `app_functions.sh`, `addon.d.sh`,
   `module_installer.sh`, `uninstaller.sh`).
2. Push this setup script:

   ```sh
   adb push tools/magisk/setup_magisk_devon.sh /data/local/tmp/setup_magisk_devon.sh
   ```

3. Run the LSPrivilege 4.19 profile via Shizuku. The backend forks/execs the
   script as root and logs `Magisk userspace handoff started pid=...`.

After the run:

```sh
adb shell "getenforce; /debug_ramdisk/magisk su -c id"
```

Expected: `Permissive` and `uid=0(root) ... context=u:r:shell:s0`.

## Notes

- The script starts `magiskd` in `u:r:shell:s0` via `runcon` so `su` children
  can reach binder services (the manager app needs this).
- Policy rows for shell (2000) and system (1000) are inserted after the daemon
  socket exists.
- SELinux state is corrupted, not cleanly disabled; reboot is the only clean
  reset. Detached `magiskd` survives adb disconnects but not a reboot.
- The setup script is functional but assumes the Magisk binary/assets were
  extracted from the official Magisk APK; the extraction helper is not shipped
  here.
