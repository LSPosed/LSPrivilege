# Experimental Linux 4.19 support — Motorola Moto G32 (devon, XT2235-2)

Status: **experimental**. The profile is not registered in `index.conf` and is
not part of the supported-device list. Device verification of the **standalone
adapted payload** succeeded on 2026-12-26 (see "Device verification result"
below); the LSPrivilege app's native 4.19 route itself has not been run on the
device. This document records
the source, binary and extractor evidence behind the candidate profile
[`4.19.157-perf+.conf`](4.19.157-perf+.conf) and the changes made to LSPrivilege.

## Target firmware

| Item | Value |
|---|---|
| Firmware package | `XT2235-2_DEVON_TELEU_RS_13_T2SNS33.73-22-3-19_subsidy-DEFAULT_regulatory-DEFAULT_cid50_CFC.xml.zip` |
| Mirror | `mirrors-obs-1.lolinet.com/firmware/lenomola/2022/devon/official/TELEU/` |
| Build fingerprint | `motorola/devon_gen/devon:13/T2SNS33.73-22-3-19/565799-307aa:user/release-keys` |
| Vendor fingerprint | `motorola/devon_g/devon:11/T2SNS33.73-22-3-19/565799:user/release-keys` |
| `uname -r` | `4.19.157-perf+` |
| Kernel banner | `Linux version 4.19.157-perf+ (nobody@android-build) (clang version 10.0.7 for Android NDK, GNU ld (binutils-2.27-bd24d23f) 2.27.0.20170315) #1 SMP PREEMPT Wed Aug 6 07:26:44 CDT 2025 aarch64` |
| `boot.img` sha256 | `a7e36bf19bc71b649a7e2546fd0d6d3de50a816f64f19ae4095f444946d5754c` |
| gzip kernel sha256 | `7e2edf7140e7cfb6af72fd47027ba15ffdcba0ef57d76fcabab1dd25d0bf8e2f` |
| decompressed `Image` sha256 | `ea5816a7a3daf70578ae4ab655b4fc46cc6a38221bbba8d80a5d868875b71561` |
| decompressed `Image` size | `0x20fa000` (33,184,256 bytes) |
| embedded config sha256 | `4223e1c90d677b2cfbe3c6ba517de8d4d35a6f334eb41ccb8137da5ca65695fd` |

The banner in the decompressed `Image` matches the running device banner byte for
byte. The embedded `/proc/config.gz` image was extracted from the `Image` at
file offset `0x11cb7f8` (gzip, 152,140 bytes uncompressed text).

## Motorola kernel source audit

Source: `https://github.com/MotorolaMobilityLLC/kernel-msm`, branch
`MMI-T2SNS33.73-22-3-19` (commit `a0f3708c2ad9c996670f6ffbd91015753d8491a9`,
2025-07-09), `Makefile` VERSION=4 PATCHLEVEL=19 SUBLEVEL=157.

`kernel/locking/rtmutex.c` still has the vulnerable `remove_waiter()`:

```c
raw_spin_lock(&current->pi_lock);
rt_mutex_dequeue(lock, waiter);
current->pi_blocked_on = NULL;
raw_spin_unlock(&current->pi_lock);
```

The fix (operate on `waiter->task` instead of `current`) is absent. 4.19 is EOL
and never received the backport.

### Embedded kernel configuration (from the firmware image)

`CONFIG_IKHEADERS=y`, `CONFIG_FUTEX_PI=y`, `CONFIG_KALLSYMS=y`,
`CONFIG_KALLSYMS_ALL=y`, `CONFIG_KALLSYMS_BASE_RELATIVE=y`,
`CONFIG_PERF_EVENTS=y`, `CONFIG_MODULES=y`, `CONFIG_MODULE_SIG=y`,
`CONFIG_MODULE_SIG_ALL=y`, `CONFIG_MODULE_SIG_FORCE=y`,
`CONFIG_RANDOMIZE_BASE=y` (CONFIG_RANDOMIZE_MEMORY absent),
`CONFIG_ARM64_VA_BITS=39`, `CONFIG_VMAP_STACK=y`, `CONFIG_SLUB=y`,
`CONFIG_PREEMPT=y`, `CONFIG_SMP=y`, `CONFIG_STRICT_KERNEL_RWX=y`,
`CONFIG_STATIC_USERMODEHELPER=y`, `CONFIG_KPROBES` **not set**,
`CONFIG_TLS` **not set**, `CONFIG_DEBUG_LIST=y`, `CONFIG_HARDENED_USERCOPY=y`,
`CONFIG_REFCOUNT_FULL=y`, `CONFIG_PANIC_ON_REFCOUNT_ERROR=y`,
`CONFIG_ARM64_MODULE_PLTS=y`, `CONFIG_RANDOMIZE_MODULE_REGION_FULL=y`,
`CONFIG_SECURITY_SELINUX_DEVELOP=y`, `CONFIG_KEYS=y`, `CONFIG_SECURITY=y`,
no `CONFIG_RANDSTRUCT`, no `CONFIG_DEBUG_CREDENTIALS`, no `CONFIG_PANIC_ON_OOPS`.

## Binary confirmation (compiled `Image`)

* Kallsyms was recovered from the raw `Image` with the 4.19 layout
  (256-byte aligned labels, 8-byte `kallsyms_num_syms` and `kallsyms_markers`,
  u8 name lengths, 32-bit offsets relative to `_text`): 107,825 symbol names,
  `names@0x16d0300`, 442 marker blocks, `num_syms=112916`, `_text` image offset 0.
* `remove_waiter` is at image offset `0xc9d58` (size 0x1d0 to the next symbol).
  Disassembly at `0xc9d88`: `mrs x20, sp_el0` (current); `0xc9dbc`:
  `str xzr, [x20, #0x8b0]` (clears `current->pi_blocked_on`, not
  `waiter->task->pi_blocked_on`). `rt_mutex_dequeue(lock, waiter)` follows.
  **Source-level and binary-level vulnerable confirmation for this exact image.**
* Extractor run: `lsprivilege-extract kernel.Image --analysis` reports
  `primitive remove_waiter@0xc9d58 unpatched`; the extractor's own
  `remove_waiter_uses_current()` gate passes.

### Symbol offsets (relative to `_text`, image offsets)

| Field | Value | Evidence |
|---|---|---|
| `init_task` | `0x1dbba80` | kallsyms |
| `init_cred` | `0x1dcb0d0` | kallsyms |
| `root_task_group` | `0x1faccc0` | kallsyms |
| `selinux_state` | `0x20f2000` | kallsyms |
| `selinux_state.enforcing` | `0x20f2001` | 4.19 `struct selinux_state` has `bool disabled; bool enforcing;`; `selinux_state+1` |
| `security_hook_heads` | `0x1a1ef78` | kallsyms |
| `empty_zero_page` | `0x1fa6000` | kallsyms |
| `nfulnl_logger` | `0x1db1e48` | kallsyms |
| `loggers` | `0x1db1d70` | kallsyms; `loggers[0][NF_LOG_TYPE_ULOG]` = `+0x10` = `0x1db1d80` |
| `sysctl_bootid` | `0x1ff89ac` | kallsyms |
| `root_user` | `0x1dca2d0` | kallsyms |
| `init_user_ns` | `0x1dca0e0` | kallsyms |
| `init_groups` | `0x1dcb0c8` | kallsyms |

`selinux_blob_sizes` is absent in 4.19. `tcp_zerocopy_receive` is absent (TCP
zerocopy route is not available); `ip_mc_source`/multicast path and
`core_sys_select`/`futex_wait` are present.

### `task_struct` offsets (disassembly evidence)

| Field | Offset | Evidence |
|---|---|---|
| `prio` | `0xac` | `task_blocks_on_rt_mutex` `ldr w8,[x20,#0xac]; str w8,[x21,#0x40]`; `task_prio` `ldr w8,[x0,#0xac]` |
| `static_prio` | `0xb0` | `set_user_nice`, `__sched_setscheduler` |
| `normal_prio` | `0xb4` | `rt_mutex_setprio` `ldr w27,[x0,#0xb4]`; `__sched_setscheduler` |
| `sched_task_group` | `0x3c0` | `sched_move_task` `str x23,[x20,#0x3c0]` (source line 7605) |
| `real_cred` | `0x7c0` | `commit_creds` `ldr x19,[x20,#0x7c0]` |
| `cred` | `0x7c8` | `commit_creds` `ldr x8,[x20,#0x7c8]`; `__arm64_sys_getuid/geteuid` |
| `comm` | `0x7d0` | `__set_task_comm` `add x0,x20,#0x7d0; mov w2,#0x10` |
| `seccomp` | `0x868` | `__secure_computing` `ldr w9,[x8,#0x868]` |
| `pi_lock` | `0x88c` | `task_blocks_on_rt_mutex` `add x24,x2,#0x88c`; `remove_waiter`, `rt_mutex_adjust_prio_chain` |
| `pi_waiters` | `0x898` | `rb_root_cached` accesses at `0x898`/`0x8a0` in `task_blocks_on_rt_mutex`, `remove_waiter`, `rt_mutex_adjust_prio_chain` |
| `pi_top_task` | `0x8a8` | `rt_mutex_setprio` `ldr/str [x20,#0x8a8]`; `__sched_setscheduler` |
| `pi_blocked_on` | `0x8b0` | `remove_waiter` `str xzr,[x20,#0x8b0]`; `rt_mutex_adjust_prio_chain` |

### `struct cred` layout (4.19 source + `init_cred` image; no RANDSTRUCT)

`usage@0`, `uid..fsgid@0x4..0x20`, `securebits@0x24`, five `kernel_cap_t` at
`0x28..0x50`, `jit_keyring@0x50`, keyring pointers `0x58..0x70`,
`security@0x78`, `user@0x80`, `user_ns@0x88`, `group_info@0x90`, `rcu@0x98`,
size `0xa8`. `init_cred` dump: usage=4, caps at `0x30/0x38/0x40` =
`0x3fffffffff`. Profile refs: `user`→`root_user`, `user_ns`→`init_user_ns`,
`group_info`→`init_groups` (3 refs; `security` is dynamically allocated and is
not restored by the template). `commit_creds` confirms `non_rcu@0x98` and
`user_ns@0x88`.

### 4.19 `rt_mutex_waiter` (source + disassembly)

`tree_entry@0x00` (rb_node), `pi_tree_entry@0x18` (rb_node), `task@0x30`,
`lock@0x38`, `prio@0x40` (int), `deadline@0x48`; no `wake_state`/`ww_ctx`.
Confirmed by `task_blocks_on_rt_mutex` (`stp x20,x19,[x21,#0x30]`,
`str w8,[x21,#0x40]`, `str x11,[x21,#0x48]`) and `remove_waiter`
(`ldr w10,[x0,#0x40]`, `ldr x13,[x9,#0x30]`).

### Stack geometry (static derivation from this image)

* setsockopt chain: `__arm64_sys_setsockopt` (0x50) →
  `sock_common_setsockopt` (0x10) → `udp_setsockopt` (0x10) →
  `ip_setsockopt` (0x30) → `do_ip_setsockopt` (0x190). MCAST_BLOCK_SOURCE
  copies 0x108 bytes to `sp+0x20` (`0xf7c758: mov w2,#0x108; add x0,sp,#0x20;
  bl __arch_copy_from_user`); families checked at `sp+0x28` and `sp+0xa8`
  (`buf+8`, `buf+0x88`) must equal `AF_INET`.
  setsockopt depth = `0x50+0x10+0x10+0x30+0x190-0x20 = 0x210`.
* futex chain: `__arm64_sys_futex` (0x70) → `do_futex` (stp 0x60 + sub 0x1c0 =
  0x220); `futex_wait_requeue_pi` is inlined into `do_futex`; waiter local is
  `x29-0xc8` (`0x10bc78/0x10bdc8: sub x0,x29,#0xc8; bl rt_mutex_init_waiter`),
  so waiter is at `sp+0xf8` relative to `do_futex`'s frame.
  waiter depth = `0x70+0x220-0xf8 = 0x198`.
* `waiter_off = 0x210 - 0x198 = 0x78 = 120`. Buffer size 264, task_offset 48,
  lock_offset 56.

The read-only hardware stack probe on the G32 measured `do_futex` sp depth
`0x420` (x29 depth `0x260`, waiter `0x260+0xc8=0x328`), `futex_lock_pi` `0x5b0`
and `do_ip_setsockopt` `0x3c0` (copy buffer at `0x3c0-0x20=0x3a0`), giving
`0x3a0-0x328 = 0x78`, identical to alioth/thyme. `waiter_off` was corrected from
the earlier `0x68` static result after the probe showed the missing
`sock_common_setsockopt` frame.

## LSPrivilege changes for 4.19

* **Rust extractor** (`tools/extract_rs`):
  * `kallsyms_finder.rs`: new `recover_legacy_419()` for the 4.19 kallsyms layout
    (256-byte labels, u64 `num_syms`/`markers`, u8 names, 32-bit `_text`-relative
    offsets), selected by the 4.19 banner before the modern scanner; unit tests
    build a synthetic 4.19 image.
  * `derive.rs`: `multicast_waiter_off_419()` and `multicast_geometry_419()`
    derive the 4.19 stack geometry from disassembly (chain frames, inlined
    `do_futex` waiter local, `do_ip_setsockopt` copy window).
  * `analysis.rs`: suggests `multicast_waiter` for 4.19 as a low-confidence
    experimental candidate.
  * `main.rs`: `--format conf` accepts major 4, emits `selinux_state+1` as
    `selinux_enforcing`, leaves the credential template null (the extractor does
    not yet derive cred fields from 4.19 disassembly) and emits the derived
    multicast geometry.
* **Kotlin** (`app/profile-core`, `app`): `kernel_major = 4` is accepted by the
  merger; `AndroidProfileConfigController` restricts 4.19 profiles to
  `multicast_waiter`, requires `kernel_phys_load`/`kernel_phys_offset`,
  `cred.ref_count = 3` and `compact_waiter = 1`. Kernel majors 5/6 checks are
  unchanged; 4.19 has its own explicit branch.
* **Native C++**:
  * `memory/address_space.*`: `kernel_major == 4` selects the 39-bit 4.19
    `PAGE_OFFSET` (`0xffffffc000000000`) for image→direct-map aliases without
    changing `ExploitSession` layout (flag stored in existing padding).
  * `attack/ops.*`: 4.19 direct-map bounds (`0xffffffc000000000`..
    `0xffffffc100000000`).
  * `memory/skb_payload_builder.cpp`: explicit 4.19 `rt_mutex_waiter` fake-page
    layout (`pi_tree_entry@0x18`, `task@0x30`, `lock@0x38`, `prio@0x40`,
    `deadline@0x48`, no wake_state/ww_ctx) and profile-driven fake-task offsets.
  * `route/multicast_waiter_route.cpp`: 4.19 stamps both `AF_INET` families
    required by `do_ip_setsockopt`.
  * `session/backend/cve_2026_43499_backend.cpp`: refuses an incomplete 4.19
    profile before any kernel write; warns that the path is experimental.
* **Profile**: `app/src/main/assets/kernel_profiles/experimental/4.19.157-perf+.conf`
  (not registered in `index.conf`).

## Testing performed

* `cargo test --manifest-path tools/extract_rs/Cargo.toml` on the VM: **47 passed**,
  including the new 4.19 kallsyms, route-suggestion and geometry tests.
* `lsprivilege-extract firmware/kernel.Image --analysis`: recovered 4.19
  kallsyms, confirmed `remove_waiter@0xc9d58` unpatched, suggested
  `multicast_waiter (low)`.
* `lsprivilege-extract firmware/kernel.Image --phys 0x80080000 --iomem ... --format conf`:
  emitted `kernel_major = 4`, `kernel_phys_load = 2148007936`,
  `kernel_phys_offset = 2147483648`, `waiter_off = 120`,
  `selinux_enforcing = 34545665`; credential fields left null as documented.
* `make -C userspace native-host-tests` on the VM: all host tests passed,
  including the new 4.19 `address_space_test` and `profile_test` assertions.
* `make -C userspace host-attack-dataflow-test`: `backend_dataflow_test: ok`.
* Kotlin tests (`Legacy419ProfileCoreTest.kt`) were added but **not run** here
  (no JDK/Gradle on the build host). They must be run before opening a PR.

## Module-signature restriction (important)

The firmware kernel has `CONFIG_MODULE_SIG=y`, `CONFIG_MODULE_SIG_ALL=y` and
`CONFIG_MODULE_SIG_FORCE=y`. With `MODULE_SIG_FORCE`, `init_module`/`finit_module`
reject every module without a signature from a key built into the kernel
(`CONFIG_MODULE_SIG_KEY`). Therefore:

* UID 0 alone does **not** allow loading SukiSU/KernelSU/APatch-style unsigned
  `.ko` modules; `ksud late-load` / `apd` will fail with `ENOKEY`/`EKEYREJECTED`.
* The existing root-manager handoff script also derives an Android GKI KMI from
  `uname -r` (`androidNN-X.Y`); `4.19.157-perf+` has no such tag, so the script
  exits early even before loading.
* Temporary UID 0 + SELinux permissive via the exploit remains a separate
  milestone. A usable root-manager handoff would need either a vendor-signed
  module or an in-kernel patch path (not provided here). No unsigned-module
  loading is claimed.

## What remains experimental / needs physical-device verification

1. Running the 4.19 multicast route on the G32 (stack geometry, waiter stamp,
   disarming the dangling waiter; single attempt per boot, expect possible panic).
2. ~~Hardware perf stack probe to corroborate `waiter_off` and KASLR/`current`
   leak availability~~ — **done**: probe measured `waiter_off = 0x78`, KASLR
   `text=0xffffff93c3880000` (1035/1035 in-image), and
   `current=0xfffffffdb6b59d80` (53/65 hits, 34 x25==x20). The `perf_find_task`
   / `in_direct_map` range still needs widening for task pointers like
   `0xfffffffdb6b59d80` (outside `0xffffffc0..0xffffffc1`).
3. KernelSnitch on 4.19: the frozen KernelSnitch identity range
   (`0xffffff8000000000..0xffffff8c00000000`) is for the newer layout; 4.19
   `PAGE_OFFSET` is `0xffffffc000000000`. The heap-spray/leak stage needs a
   dedicated 4.19 range or a backend that uses the perf leak path (as the
   alioth/thyme ports do). Until then the candidate profile is expected to fail
   at the heap-spray stage and is **not** runnable on-device.
4. `cred` template values were derived from source + `init_cred`; the extractor
   does not yet derive them automatically. `mm_struct_sz = 960` is inferred from
   `sizeof(mm_struct)=0x3a0` (`mm_alloc` memset 0x3a0) and SLAB_HWCACHE_ALIGN
   64-byte rounding; not measured on device.
5. Root-manager integration is blocked by `MODULE_SIG_FORCE` as above.

## Attribution and licensing

* LSPrivilege changes in this tree are GPL-3.0-or-later; `tools/extract_rs` and
  the rest follow the repository licence.
* Consulted projects (no code copied): `ccp-p/ghostlock-cve-2026-43499-4.19-k40`
  (Apache-2.0), `Repobor/ghostlock-cve-2026-43499-4.19-thyme` (GPL-2.0),
  `mouyase/ghostlock-cve-2026-43499-4.19-alioth` (GPL-2.0), `NebuSec/CyberMeowfia`
  (Apache-2.0), `SukiSU-Nova/SukiSU-Nova` (GPL-3.0). Their documented 4.19
  pitfalls (EOL/no backport, old waiter layout, per-image stack geometry,
  `MODULE_SIG` differences) informed this audit. No offsets from those devices
  were reused for the Moto G32 profile.

## Live device evidence (2026-12-26, adb shell uid 2000)

Collected read-only from the target (`ZY22G98G5N`, `devon`):

* Fingerprint `motorola/devon_gen/devon:13/T2SNS33.73-22-3-19/565799-307aa:user/release-keys`,
  build `T2SNS33.73-22-3-19`, SDK 33, patch `2025-08-01`, `ro.boot.verifiedbootstate=green`,
  `ro.boot.flash.locked=1`, `ro.boot.veritymode=enforcing`, SoC `SM6225` / `bengal` / `qcom`.
* `uname -a` / `/proc/version` match the firmware banner byte for byte.
* SELinux `Enforcing`; shell process: `Uid=2000`, `CapEff=0`, `NoNewPrivs=0`, `Seccomp=0`.
* `perf_event_paranoid=-1`, `unprivileged_bpf_disabled=0`; `kptr_restrict` and
  `dmesg_restrict` are not readable (SELinux), `dmesg` is denied.
* `/proc/kallsyms`, `/proc/iomem`, `/sys/kernel/kheaders.tar.xz` are Permission denied;
  `/proc/slabinfo` absent; `/proc/modules` readable with addresses zeroed.
* Config matches the embedded image: `CONFIG_IKHEADERS=y`, `FUTEX_PI=y`,
  `KALLSYMS_ALL=y`, `KALLSYMS_BASE_RELATIVE=y`, `PERF_EVENTS=y`, `MODULES=y`,
  `MODULE_SIG=y`/`MODULE_SIG_FORCE=y`/`MODULE_SIG_ALL=y` (SHA512),
  `RANDOMIZE_BASE=y`, `ARM64_VA_BITS=39`, `VMAP_STACK=y`, `SLUB=y` (no `SLUB_DEBUG`),
  `REFCOUNT_FULL=y`, `PANIC_ON_REFCOUNT_ERROR=y`, `HARDENED_USERCOPY=y`,
  `STATIC_USERMODEHELPER=y` with empty path, `KPROBES` not set, `TLS` not set,
  `SECURITY_SELINUX_DEVELOP=y`, `KEYS=y`, `DEBUG_LIST=y`, no `PANIC_ON_OOPS`.
* CPUs: all 8 online (`0-7`); 0-3 Cortex-A53 (`0x801`), 4-7 Cortex-A73 (`0xd09`).
* `org.lsposed.lsprivilege` installed; no KernelSU/SukiSU/APatch/Magisk package;
  `/data/local/tmp` empty.

This confirms the shell domain can use `perf_event_open` for the KASLR/current leak
path, but `kptr_restrict`/`/proc/kallsyms` do not provide symbol addresses and
unsigned module loading remains blocked by `MODULE_SIG_FORCE`.

### Read-only probe result (executed on the G32)

`probe/g32_probe` (static aarch64, sha256 `fd66da6de15f8e0318c8f74adba2da4d275f15657e319d4a943441d56fa37983`)
uses perf only and performs no kernel writes. Observed output:

```text
[+] kaslr slide=0x13bb800000 text=0xffffff93c3880000 votes=16473 samples=1035 in_image=1035/1035
[+] current=0xfffffffdb6b59d80 (__schedule x25, hits=53/65, x25==x20=34)
[*] stack samples=2866
    do_futex           0x420 x43 0x260 x9 0x200 x4
    futex_lock_pi      0x5b0 x209
    do_ip_setsockopt   0x3c0 x116 0x230 x5
[+] hardware waiter_off = 0x78
```

So the KASLR leak, `current` leak, and stack geometry are all hardware-validated
on this device. Note `current` is at `0xfffffffdb6b59d80`, far above the
`0xffffffc000000000..0xffffffc100000000` range assumed by LSPrivilege's
`in_direct_map()` / `perf_find_task()`; a 4.19 backend must accept task
pointers anywhere in the 39-bit linear map (`0xffffffc000000000..0xffffffffffffffff`).


## Device verification result (2026-12-26)

The standalone payload `g32_gl12` (adapted from the alioth/thyme 4.19 chain;
GPL-2.0-only, kept outside the LSPrivilege tree) was run on the Moto G32 after
the read-only probe. It succeeded on the first attempt after the stage ordering
fix:

* `gl12.log`: `r1-start ... stage-post-trigger`, `cal-ret=-110`, `r1-done`,
  `r1-verified`; then `r2-start ... cal-ret=-110`, `r2-done`, `r2-verified`,
  `fork-pid=16636`, `wait4-done`, `main-exit`.
* `gl12.out`: `[after-r2(geteuid must be 0)] uid=0 euid=0 gid=-978493368 egid=0`
  (gid is the known `init_cred` collateral write; reboot restores it).
* Root command channel (`rootd` mode) returned:
  `uid=0(root) gid=0(root) groups=0(root) context=u:r:kernel:s0`,
  `Permissive`, `CapEff: 0000003fffffffff`, root-owned
  `/data/local/tmp/rootproof`, and readable `/proc/iomem`.

Key fix that made the G32 succeed: reorder `run_stage()` so T2's PI timeout
unwinds while W is still blocked in the futex wait, before the second
`CMP_REQUEUE_PI` wakes W. With W returning first, T2's timeout chain walk
followed W's stale `pi_blocked_on` and rebooted the device (log stopped between
`stage-w-returned` and `stage-t2-done`). With the reorder, both r1 and r2
completed cleanly.

The payload hash used on-device was
`eccd54f0cd7985f612ec18f5bbcd86cb69fb89aded4cc25ebdcacafc5b879c44`.

Root-manager module loading remains blocked by `CONFIG_MODULE_SIG_FORCE=y`;
the LSPrivilege 4.19 backend therefore uses the userspace Magisk handoff
described below. The standalone payload also exhibits an inherent per-run
crash risk (~30-50% on alioth/thyme, worse under load and on repeat runs in the
same boot); the app backend reduces the trigger window as described in the next
section.


## Live symbol cross-check and PHYS_OFFSET correction (2026-12-26)

With the root channel active, `kptr_restrict` was set to 0 and `/proc/kallsyms`
was read live. Runtime base `_text = 0xffffff9ebc080000`; every extracted
offset matched exactly:

| Symbol | Live address | `symbol - _text` | Profile offset |
|---|---|---|---|
| `_text` | `0xffffff9ebc080000` | 0 | — |
| `_stext` | `0xffffff9ebc081000` | `0x1000` | — |
| `init_task` | `0xffffff9ebde3ba80` | `0x1dbba80` | `0x1dbba80` |
| `init_cred` | `0xffffff9ebde4b0d0` | `0x1dcb0d0` | `0x1dcb0d0` |
| `selinux_state` | `0xffffff9ebe172000` | `0x20f2000` | `0x20f2000` |
| `remove_waiter` | `0xffffff9ebc149d58` | `0xc9d58` | `0xc9d58` |

`/proc/iomem` (root) shows System RAM starting at `0x40000000` and extending to
`0x13fffffff`; DRAM is not a single contiguous bank. More importantly, 4.19
arm64 with `CONFIG_RANDOMIZE_BASE=y` randomizes `memstart_addr` at boot
(`arch/arm64/mm/init.c`, `memstart_offset_seed = seed >> 48`). Therefore a fixed
`kernel_phys_offset` is invalid for LSPrivilege's image→direct-map alias
calculation. The profile leaves `kernel_phys_offset = null`; the 4.19 backend
does not require it and writes to runtime image virtual addresses
(`text + offset`), not direct-map aliases.


## LSPrivilege app verification (2026-12-26)

The `cve_2026_43499` backend now dispatches `kernel_major == 4` to
`userspace/core/session/backend/cve_2026_43499_legacy419.cpp`. Verified via the
Shizuku path (`Seccomp=0`) on the exact firmware, with the profile above:

```text
legacy419: cpus W=7 H_B=5
legacy419: text=ffffffaec7680000 current=ffffffcd471c5880 init_task=1dbba80 init_cred=1dcb0d0 selinux=20f2000 task_cred=7c8
legacy419: requeue1=-35 t2_done_at_requeue=0
legacy419: t2 done
legacy419: w returned
legacy419: w stamped ret=-99 pc=ffffffaec9420000 right=ffffffaec9772000 task=ffffffaec943ba80 lock=ffffff801ae78100
legacy419: hb started=1
legacy419: cleanup req=1 done=1 ret=-110
legacy419: r1 attempt=1 staged=1 selinux_off=1
[+] legacy419: r1-verified (SELinux permissive)
... second stage ...
[+] legacy419: r2-verified (euid=0)
[+] legacy419: Magisk userspace handoff started pid=18010
```

Post-run checks:

```text
getenforce -> Permissive
/debug_ramdisk/magisk su -c id -> uid=0(root) gid=0(root) groups=0(root) context=u:r:shell:s0
```

Two non-obvious fixes were required for the app path to work reliably:

1. **T2 timeout ordering.** T2's timed PI wait must unwind while W is still
   blocked in `FUTEX_WAIT_REQUEUE_PI`; if W returns first, T2's timeout chain
   walk follows W's stale `pi_blocked_on` and reboots the device.
2. **Trigger immediately from W.** The stamped `rt_mutex_waiter` sits at depth
   `0x328` in W's 16 KiB kernel stack. On return to user, arm64
   `do_notify_resume()` uses a `0x1b0` stack frame and calls
   `schedule()`/`__schedule()` (another `0x90`) when `TIF_NEED_RESCHED` is set,
   which overwrites the stamped waiter. Waiting even ~30 ms between stamping and
   triggering (the standalone payload does this) makes the exploit
   load-dependent and crash-prone. W now sets `hb_go` itself immediately after
   `setsockopt` returns, H_B is pinned to a separate CPU, and W is pinned to its
   own CPU at `nice -20` (H_B at `nice -10`) so W is not rescheduled in the
   stamp→trigger window.

3. **Retry the `current` leak under load.** The initial 1 µs `nanosleep`
   sampling loop can miss `__schedule` when the timer expires before
   `schedule_hrtimeout_range_clock()` reaches `schedule()`. The backend retries
   up to three times with 50 µs sleeps and logs sample counts on failure.
4. **Clean import of the experimental profile.** `kernel_major = 4` profiles
   may leave `task_struct.pid`/`tgid`/`atomic_flags`/`tasks` null (the legacy
   backend does not consume them), and unset optional fields are no longer
   marked red in the advanced editor. A fresh app install can import
   `4.19.157-perf+.conf` without editing any field.
5. **Post-run root status and single-run lock.** The setup script pre-grants
   the LSPrivilege app uid so the app can verify `/debug_ramdisk/magisk su -c
   'id -u'` without a prompt (with `su`/`kp` fallbacks for permanent roots).
   After a successful run the status card shows `Root active` with the verified
   detail, or `Reboot required` when no root was detected, and the Run button
   stays disabled until a reboot (the lock is keyed to `boot_id`). This matches
   the native KernelSU/APatch preflight for 5.x/6.x and prevents re-running the
   4.19 chain in the same boot, which would follow dangling `pi_blocked_on`
   state and reboot the device.

Because the exploit leaves dangling `pi_blocked_on` state per stage, run it
once per boot and let post-boot load settle before running.

## MagiskSU / temporary root manager proof (2026-12-26)

Using the same root command channel, Magisk v31.1 was started in userspace
without flashing or patching any partition:

* Magisk manager APK `Magisk-v31.1.apk` installed and reports Magisk installed
  (`31.1:MAGISK:R (31100)`).
* `magiskd` runs from `/debug_ramdisk/magisk` in `u:r:shell:s0` with socket
  `/debug_ramdisk/.magisk/device/socket`; boot assets are in `/data/adb/magisk`.
* Policies seeded for uid 2000 (shell), 1000 (system), the Magisk manager app
  and LSPrivilege itself (see boot-image warning below).
* `adb shell /debug_ramdisk/magisk su -c id` returns
  `uid=0(root) gid=0(root) groups=0(root) context=u:r:shell:s0`;
  `getenforce` returns `Permissive`.
* `/system/xbin` is absent on this build, so the setup script overlays
  `/system/bin` inside the zygote mount namespaces with symlinks
  `su`/`magisk`/`resetprop` -> `/debug_ramdisk/magisk`.
* Note: policy rows must be inserted after `magiskd` is up; inserting before the
  daemon starts fails with "Cannot connect to daemon". The adapted
  `setup_magisk_devon.sh` was fixed accordingly.
* The Shizuku UserService bundles `setup_magisk_devon.sh` and stages it to
  `/data/local/tmp/setup_magisk_devon.sh`. For the Magisk binary/assets it
  extracts the installed Magisk app APK or the newest `Magisk*.apk` found in
  `/sdcard/Download`, `/storage/emulated/0/Download` or `/data/local/tmp` into
  `/data/local/tmp/.magisk-w/`. The 4.19 backend starts the script after r2
  only when both the script and `.magisk-w/magisk` exist; otherwise it logs a
  clear `temporary root only` warning. The script and manual staging notes live
  in `tools/magisk/`.

This is a temporary root manager: reboot removes `/debug_ramdisk` tmpfs mounts,
magiskd, su symlinks and `/data/adb` state is overwritten on the next setup run.

**Inside the Magisk app, do not use Install / Direct Install / Select and
Patch a File or Magisk's own update/install buttons with this temporary root.**
They can write the boot/recovery image and break Android Verified Boot / OS
verification, leaving the device needing a stock firmware restore through
official recovery/fastboot channels. Normal app updates are fine. The Magisk
app is still pre-granted for policy management; other app uids can be added
manually with `magisk --sqlite` when needed. The backend also logs a warning
before starting the userspace handoff.


## SELinux-state corruption caveat (important)

- r1 is **not** a clean "disable SELinux" operation. It plants `&init_stack`
  over the first 8 bytes of `selinux_state`; the observed field values
  (`disabled=0`, `enforcing=0`, `checkreqprot=0xe2`, `initialized=0xbd`,
  `policycap[0..3]=0x9e,0xff,0xff,0xff`) are just the little-endian bytes of
  that stack pointer on MMI-T2SNS33.73-22-3-19. It reads as `enforce == 0`
  because of where `init_stack` happens to live on this build.
- The `enforce == 0` check validates only that one byte. It does not detect
  that `initialized` is non-zero garbage, `checkreqprot` is bogus, or
  `policycap[]` is trashed. Verification is partial by construction.
- **Permissive here means a structurally corrupted `selinux_state` that happens
  to evaluate as permissive.** Re-enabling Enforcing in place does not restore
  a clean state; reboot is the only clean reset. Any weird post-root symptom
  (networking, execmem/mmap behavior from `checkreqprot`) is attributable to
  this corruption, not to a setup bug.
- Detached `rootd`/Magisk daemons survive adb disconnects, but they do **not**
  make the dirty kernel state persistent or clean: both the daemons and the
  corrupted `selinux_state` are per-boot and are lost on reboot.
