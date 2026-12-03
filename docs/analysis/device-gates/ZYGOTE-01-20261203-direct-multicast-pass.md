# ZYGOTE-01 device gate: direct zygote handoff (multicast_waiter), PASS

Commit `f3805ab` (`docs: add zygote handoff design and verification plan`)

## Device and entry point

- Xiaomi MIX Fold 3 (`serial redacted`), Android 16.
- Kernel `5.15.194-android13-8-00019-gf4321180a397-ab15212794`.
- Installed APK `org.lsposed.lsprivilege` version `1.2` (`versionCode=605`),
  SHA-256 `49d1012f0022a3176bfbc2861541318052bf9d1dd515705ecb73f7697e63134b`.
- Entry point: direct App process, `uid=10334`, SELinux context
  `u:r:untrusted_app:s0:c78,c257,c512,c768`.
- Startup limits: `Seccomp=2`, `Seccomp_filters=1`.
- CPU pair: `main=3`, `consumer=4`.
- Route: `multicast_waiter`.
- KernelSU was not loaded before the run.

## Result

Two direct runs completed. Run 1 used uptime `boot_ms=992699`. Run 2 was a
clean boot with `boot_ms=110448`. Both runs recorded:

- Four `route_done status=0 clean=1/1 step=0 errno=0 calls=1 success=1`.
- `child is root!`.
- `zygote handoff selected; skipping W3`.
- `handoff: zygote helper path=.../lib/arm64/libzygote_exec.so`.
- `zygote child=10709 exec submitted` for run 1 and
  `zygote child=26953 exec submitted` for run 2.
- `KernelSU ready`.
- `W3` stages remained `not_start`.

Both root-script logs report `uid=0`, `Seccomp: 0`,
`Seccomp_filters: 0`, `late-load exit=0`, and `KernelSU module loaded`.
The device remained online after both runs. `/sys/fs/pstore` was empty.

## Logs

- [Run 1 native log](ZYGOTE-01-20261203-direct-run1.native.log)
- [Run 1 root-script log](ZYGOTE-01-20261203-direct-run1.ksu.log)
- [Run 1 run state](ZYGOTE-01-20261203-direct-run1.state.json)
- [Run 2 cold-boot native log](ZYGOTE-01-20261203-direct-run2-cold.native.log)
- [Run 2 cold-boot root-script log](ZYGOTE-01-20261203-direct-run2-cold.ksu.log)
- [Run 2 cold-boot run state](ZYGOTE-01-20261203-direct-run2-cold.state.json)

## Change description

The App writes the current `zygote_enabled` value into the existing PRIV1 v2
meta section. After W1, a direct process with a remaining seccomp filter skips
W3 when the packaged helper is executable. After W2 obtains root, the victim
child re-evaluates the same predicate and executes
`libzygote_exec.so 0 /system/bin/sh <root-script>`.

The helper attaches to `zygote64`, injects `clone(SIGCHLD)`, injects `execve`
into the new child, restores the interrupted zygote frame, and detaches. Attack
function shapes remain unchanged or differ only by reviewed address
relocations. `tools/cmp_disasm.py` reports `RESULT: PASS`.
