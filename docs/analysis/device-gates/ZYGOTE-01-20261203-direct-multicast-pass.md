# ZYGOTE-01 device gate: direct zygote handoff (multicast_waiter), PASS

Commit `3d0ee1e` (`docs: add zygote handoff design and verification plan`)

## Device and entry point

- Xiaomi MIX Fold 3 (`serial redacted`), Android 16.
- Kernel `5.15.194-android13-8-00019-gf4321180a397-ab15212794`.
- Final-tested APK `org.lsposed.lsprivilege` version `1.2`
  (`versionCode=611`), SHA-256
  `4dbf2e49bf569bbbd5bb903bb22b70b0de5fb7ddff7a5e99739112f25cf25b83`.
- Entry point: direct App process, `uid=10334`, SELinux context
  `u:r:untrusted_app:s0:c78,c257,c512,c768`.
- Startup limits: `Seccomp=2`, `Seccomp_filters=1`.
- CPU pair: `main=3`, `consumer=4`.
- Route: `multicast_waiter`.
- KernelSU was not loaded before the run.

## Result

The final build required three attempts on a clean boot. Attempt 1 reached
`W1a` and failed after `prepare_kernel_page` rejected all four candidate
pages. Attempt 2 triggered a device reboot during `W1a`. Attempt 3 completed
with uptime `boot_ms=61953`.

The successful final run recorded:

- Four `route_done status=0 clean=1/1 step=0 errno=0 calls=1 success=1`.
- `child is root!`.
- `zygote handoff selected; skipping W3`.
- `handoff: zygote helper path=.../lib/arm64/libzygote_exec.so`.
- `zygote child=18337 exec submitted`.
- `KernelSU ready`.
- `W3` stages remained `not_start`.

The root-script log reports `uid=0`, `Seccomp: 0`,
`Seccomp_filters: 0`, `late-load exit=0`, and `KernelSU module loaded`.
The device remained online after the successful run. `/sys/fs/pstore` was empty.

The earlier versionCode 605 candidate completed two direct runs before the
final upstream base was applied. Those logs remain below as supporting
evidence and are not the final-build gate.

## Logs

- [Run 1 native log](ZYGOTE-01-20261203-direct-run1.native.log)
- [Run 1 root-script log](ZYGOTE-01-20261203-direct-run1.ksu.log)
- [Run 1 run state](ZYGOTE-01-20261203-direct-run1.state.json)
- [Run 2 cold-boot native log](ZYGOTE-01-20261203-direct-run2-cold.native.log)
- [Run 2 cold-boot root-script log](ZYGOTE-01-20261203-direct-run2-cold.ksu.log)
- [Run 2 cold-boot run state](ZYGOTE-01-20261203-direct-run2-cold.state.json)
- [Run 3 final-build native log](ZYGOTE-01-20261203-direct-run3-final-cold.native.log)
- [Run 3 final-build root-script log](ZYGOTE-01-20261203-direct-run3-final-cold.ksu.log)
- [Run 3 final-build run state](ZYGOTE-01-20261203-direct-run3-final-cold.state.json)

The failed attempts did not produce a retained native log because the next
attempt cleared the app-owned log. Attempt 2 disconnected ADB during the reboot.
The successful attempt is the final gate evidence.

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
