# KernelSnitch A301SO device gate — NOT_RUN

- Time: `2026-12-20 14:29:43 -0500`
- Source baseline: `9a15abc14af717e8bea59fcf75d087ea94122bbd` plus the uncommitted P-TOOL-NATIVE-001 implementation in its isolated worktree
- Device: Sony A301SO, fingerprint `Sony/A301SO/A301SO:15/67.2.A.3.178/067002A003017800602211349:user/release-keys`
- Kernel: `5.15.189-android13-8-00016-g51bba4309aac-ab14546557`, aarch64
- CPU possible/online: `0-7` / `0-7`

## Result

`NOT_RUN` for exact-size native lookup, stepped size probe and deadline cleanup behavior.

The connected APP_UID shell could not read:

- `/sys/kernel/slab/mm_struct/slab_size` (`Permission denied`)
- `/sys/kernel/slab/mm_struct/order` (`Permission denied`)
- `/proc/iomem` (`Permission denied`)

The device has no accessible `su`. Therefore this run could not establish an exact SLUB stride/order or a trustworthy direct-map interval. Starting the timing scan with guessed parameters would mix multiple variables and could not satisfy the device causality gate, so no KernelSnitch invocation, APK install, profile update or support claim was made.

## Software evidence available before the device check

- `:bundled-plugins:kernel-snitch:test`: PASS
- `:bundled-plugins:kernel-snitch:verifyAndroidArm64GlPluginPackage`: PASS
- root `nativeTestHost`: PASS, 5/5
- `:androidApp:testDebugUnitTest`: PASS, 52/52

These results prove host contracts, ARM64 compilation/package structure and bundled-host regression only. They do not prove that this device can obtain an `mm_struct`, discover its stride, terminate a real timing scan by deadline, or safely support later attack stages.
