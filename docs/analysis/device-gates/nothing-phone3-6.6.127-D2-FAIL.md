[English](nothing-phone3-6.6.127-D2-FAIL.md) | [简体中文](nothing-phone3-6.6.127-D2-FAIL_ZH.md)

# NOTHING3-6.6.127-D2/D3 device gate: Nothing Phone 3, FAIL (W2 protocol), resolved by D4

Commit `ec00a658` (app `1.2+648`/`1.2+649`); native before `58337bd7`;
branch `feat/oneplus-414-43499` (current LSPrivilege branch, not
`other/Nothing3_6.6.127_Jailbreak/`). Date 2026-12-08. These two failures
record the W2 protocol mismatch found by the Nothing smoke; they are kept as
history. The D4 pass is in `nothing-phone3-6.6.127-D4-PASS.md`.

## Device and entry point

- Nothing Phone 3, product `Metroid`, model `A024`, Android 17,
  `uname -r` `6.6.127-android15-8-gf0987337fa35-ab15756704-4k`; serial
  `00020159N000284`.
- Cold boot; `sys.boot_completed=1`, `Enforcing`; no `ksud`/`apd` process.
- App identified the 6.6.127 profile as supported; root manager
  `com.sukisu.nova`; CPU pair `2,3`; Shizuku `已就绪`; modules user-disabled.

## D2 (app 648) result

The shared full-credential `victim::verify_w2_stage` reads a 40-byte
`W2Probe`, but the 98260 ptimer child (`route/posix_timer/posix_timer_cred.c`)
still wrote only the four-byte uid. The log
`20261208-155639/lsprivilege-shizuku-0.log.txt` (354 lines) shows:

- `W1: SELinux byte fix`, `SELinux permissive`;
- `W2: fake cred` and `W2: fake uid` attempts;
- `child credential read timed out (3s); child silent` repeated through
  W2 attempt 15/15;
- no `child is root`, no handoff, no `native exited`;
- `getenforce=Permissive` during the hang.

The operator rebooted to clear the permissive state. Boot reason `reboot`
(not `kernel_panic`); `/sys/fs/pstore` returned `Permission denied`, so no
pstore evidence was available either way. No panic line appears in the app
log.

## D3 (app 649) result

The intermediate attempt upgraded the ptimer child to send the 40-byte
`W2Probe`. The shared full verifier then logged the real planted credential:

```
child ids=0/0/988636640 0/0/4294967179 securebits=0 caps=0000000000000000
```

The suid and sgid fields did not become zero; the probe reported
`cap_effective=0`. The credential template plants `caps_value=-1`, so the
zero caps reading is a probe/repair caveat, not proof that the route has no
capabilities. The full verifier rejected every attempt; no root, no handoff.
Log `20261208-163729`; the device was rebooted to restore `Enforcing`.

The 98260 W2 request is a fake uid write; a uid-only verifier is its
contract. Applying the complete-credential verifier to this route was wrong.
The complete verifier remains for the 4.14 sigreturn and 43499 children,
which send the 40-byte probe. Open item: if the 98260 route ever needs full
credential parity, widen the repair beyond the 8-byte uid/gid and fix the
capability readback; that is outside this gate.

## Resolution

D4 (`nothing-phone3-6.6.127-D4-PASS.md`, app `1.2+649`, native `58337bd7`)
keeps a uid-only verifier for the ptimer child and restores the four-byte
`'C'` response. The complete W2 verifier remains for the 4.14 sigreturn and
43499 children, which send the 40-byte probe. The Nothing D4 smoke then
logged `child uid = 0`, `child is root!`, `native exited code=0`, and
`KernelSU ready` with `Enforcing`.

## Logs

- `Download/lsprivilege-debug-log/20261208-155639` (D2; 354 lines)
- `Download/lsprivilege-debug-log/20261208-163729` (D3)
- `Download/lsprivilege-debug-log/20261208-165253` (D4 pass)

## Boundaries

This record does not validate APatch `kp`, modules enabled, or the 32-bit
ashmem compat path. The 4.14 D2 gate remains the separate OnePlus result.