# Experimental profiles

This directory holds candidate profiles that are **not** registered in
`app/src/main/assets/kernel_profiles/index.conf` and are not supported devices.
Import them manually via the app's **Import offsets.conf** action only for
experiments on owned hardware.

- [Moto G32 (devon) Linux 4.19.157-perf+](MOTO_G32_4.19.md) — experimental;
  extractor/profile groundwork; native route not yet device-verified;
  `CONFIG_MODULE_SIG_FORCE=y` blocks unsigned root-manager modules.
