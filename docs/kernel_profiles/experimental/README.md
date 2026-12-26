# Experimental profiles

This directory holds candidate profiles that are **not** registered in
`app/src/main/assets/kernel_profiles/index.conf` and are not supported devices.
Import them manually via the app's **Import offsets.conf** action only for
experiments on owned hardware.

- [Moto G32 (devon) Linux 4.19.157-perf+](MOTO_G32_4.19.md) — experimental;
  extractor/profile and native 4.19 backend verified on-device via Shizuku
  (`r1-verified`, `r2-verified`, temporary Magisk userspace handoff);
  `CONFIG_MODULE_SIG_FORCE=y` blocks unsigned root-manager modules. One
  exploit run per boot; see the report for the timing caveats.


> **Moto G32 4.19 caveat:** the exploit's r1 stage plants `&init_stack` over
> the first 8 bytes of `selinux_state`. Permissive is therefore a structurally
> corrupted SELinux state that happens to read as `enforce == 0` (checkreqprot,
> initialized and policycap[] are garbage). Re-enabling Enforcing in place is
> not a clean restore; reboot is the only clean reset. Detached root daemons
> survive adb disconnects but do not make the dirty kernel state persistent.
