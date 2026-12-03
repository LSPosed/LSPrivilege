# ZYGOTE-02 device gate: Shizuku compatibility (multicast_waiter), PASS

Commit `f3805ab` (`docs: add zygote handoff design and verification plan`)

## Device and entry point

- Xiaomi MIX Fold 3 (`serial redacted`), Android 16.
- Kernel `5.15.194-android13-8-00019-gf4321180a397-ab15212794`.
- Installed APK `org.lsposed.lsprivilege` version `1.2` (`versionCode=605`),
  SHA-256 `49d1012f0022a3176bfbc2861541318052bf9d1dd515705ecb73f7697e63134b`.
- Entry point: Shizuku UserService, `uid=2000`, SELinux context `u:r:shell:s0`.
- Startup limits: `Seccomp=0`, `Seccomp_filters=0`.
- CPU pair: `main=3`, `consumer=4`.
- Route: `multicast_waiter`.
- Clean-boot prerequisite: `boot_ms=172142`, KernelSU not loaded before the run.

## Result

The existing Shizuku path retained its behavior after the zygote feature was
enabled:

- Four `route_done status=0 clean=1/1 step=0 errno=0 calls=1 success=1`.
- `child is root!`.
- `no app seccomp filter (adb/shell flow); skipping W3`.
- `handoff: root shell worker pid=5890`.
- No `zygote handoff selected` log.
- No zygote helper path and no zygote child creation.
- `KernelSU ready`.

The root-script log reports `uid=0`, `Seccomp: 0`,
`Seccomp_filters: 0`, `late-load exit=0`, and `KernelSU module loaded`.
The device remained online after the run. `/sys/fs/pstore` was empty.

## Logs

- [Shizuku cold-boot native log](ZYGOTE-02-20261203-shizuku-cold.native.log)
- [Shizuku root-script log](ZYGOTE-02-20261203-shizuku-cold.ksu.log)
- [Shizuku run state](ZYGOTE-02-20261203-shizuku-cold.state.json)

## Change description

This gate verifies that enabling the Zygote switch does not alter the existing
Shizuku entry. A shell-uid process already has no seccomp filter, so the
existing no-seccomp branch skips W3 and keeps the direct root-script handoff.
