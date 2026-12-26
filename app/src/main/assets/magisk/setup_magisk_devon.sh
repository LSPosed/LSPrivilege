#!/system/bin/sh
# Temporary MagiskSU (magiskd) userspace handoff for Moto G32 (devon, 4.19).
#
# Must run as root; the 4.19 legacy backend runs this script after r2 if it is
# present at /data/local/tmp/setup_magisk_devon.sh.
#
# Prerequisites staged by the user (see tools/magisk/README.md):
#   /data/local/tmp/.magisk-w/magisk        (from the Magisk v31.1 APK)
#   /data/local/tmp/.magisk-w/<boot assets> (optional, for the manager app)
#
# Nothing writes to a disk partition: binaries live under /data/local/tmp,
# /debug_ramdisk is a tmpfs, and /system/xbin gets an overlay whose upper layer
# is a tmpfs (native files stay visible; only su is added). A reboot removes
# everything. /data/adb/magisk is a plain data directory overwritten on the
# next setup run.
set -e

WORK=/data/local/tmp/.magisk-w
# get_magisk_tmp() probes /debug_ramdisk/.magisk first, then /sbin/.magisk.
# On this device /sbin does not exist and / is read-only, but /debug_ramdisk
# exists (empty, read-only) and accepts a tmpfs mounted over it.
MTMP=/debug_ramdisk
MAG=$MTMP/magisk
INTL=$MTMP/.magisk
DB=/data/adb/magisk.db
XBIN=/system/xbin
[ -d /system/xbin ] || XBIN=/system/bin

if [ "$(id -u)" != "0" ]; then
    echo "not root (uid=$(id -u)); run through a root channel"
    exit 1
fi

# ---------------------------------------------------------------- 1. binary
# pre-extracted on the PC and pushed here (the device has no unzip)
if [ ! -x $WORK/magisk ]; then
    echo "magisk is not installed (missing $WORK/magisk)"
    echo "auto-install it on the PC, then re-run this:"
    echo "  pwsh -File exploit\\prep_magisk.ps1 -Setup"
    exit 1
fi
$WORK/magisk -c || true
echo "[*] magisk binary ready"

# ------------------------------------------------- 2. magisk tmpfs layout
# get_magisk_tmp() needs $MTMP/.magisk to exist.  /debug_ramdisk is a read-only
# rootfs dir, so mount a tmpfs over it.  Mount propagation carries it into the
# zygote namespaces, which is what makes $MAG and the socket visible to apps.
# Not checking /proc/mounts: this runs in the init namespace and the check would
# compare against whatever namespace this shell happens to be in.
if ! [ -d $INTL ]; then
    mount -t tmpfs -o mode=0755,uid=0,gid=0 tmpfs $MTMP || {
        echo "cannot mount tmpfs on $MTMP"
        exit 1
    }
fi
mkdir -p $INTL/device
chmod 0755 $MTMP $INTL $INTL/device

# stop an older daemon BEFORE touching the binary: cp over a running magiskd
# fails with "Text file busy".  magiskd blocks all catchable signals at startup
# (SigSet::all() in daemon_entry), so SIGTERM is ignored: only SIGKILL works.
# Do NOT use pkill -f: it matches full cmdlines and would kill this script's
# own shell through the rootcmd channel.
for P in $(pidof magiskd 2>/dev/null); do
    [ "$P" != "$$" ] && kill -9 "$P" 2>/dev/null || true
done
sleep 1

# the binary goes at $MAGISKTMP/magisk - that exact path is what the manager app
# runs, and what magisk --path reports as the home of the applets
cp $WORK/magisk $MAG
chmod 0755 $MAG
chown 0:0 $MAG
echo "[*] layout: $MAG + $INTL/device"

# ---------------------------------------------------------------- 3. daemon
cd $MTMP
# The daemon's SELinux domain decides the domain of every process `su` spawns:
# su.cpp only sets a context when the caller passes an explicit `-Z`, so without
# one the root process inherits magiskd's own context.  Started from this root
# shell the daemon would be u:r:kernel:s0, and that domain cannot see a single
# binder service (service list -> 0, service check package -> not found), so the
# Magisk app's libsu root server fails to obtain IPackageManager and the app
# hangs on its splash screen.  u:r:shell:s0 can reach servicemanager, so start
# the daemon there and let the su'd processes inherit a working domain.
# Pure memory: runcon only relabels this process; nothing on a disk partition is
# written and the label is gone after a reboot.
DAEMON_CON=u:r:shell:s0
RUNC=$(command -v runcon 2>/dev/null || true)
if [ -z "$RUNC" ] && [ -x /system/bin/runcon ]; then
    RUNC=/system/bin/runcon
fi
if [ -n "$RUNC" ] && [ -x "$RUNC" ]; then
    nohup $RUNC $DAEMON_CON $MAG --daemon >/dev/null 2>&1 &
else
    echo "[!] runcon not found; daemon keeps its inherited context (app may hang)"
    nohup $MAG --daemon >/dev/null 2>&1 &
fi
sleep 2

if ! [ -S $INTL/device/socket ]; then
    echo "[!] daemon socket $INTL/device/socket not found; magiskd did not start"
    exit 1
fi
# Seed policies AFTER the daemon/socket exists: --sqlite talks to magiskd and
# fails with "Cannot connect to daemon" if run before the daemon is up.
$MAG --sqlite "INSERT OR REPLACE INTO policies (uid, policy, until, logging, notification) VALUES (2000, 2, 0, 1, 1);" || true
$MAG --sqlite "INSERT OR REPLACE INTO policies (uid, policy, until, logging, notification) VALUES (1000, 2, 0, 1, 1);" || true
echo "[+] magiskd up, socket: $INTL/device/socket"
echo "[*] magiskd context: $(cat /proc/$(pidof magiskd | awk '{print $1}')/attr/current 2>/dev/null)"
$MAG -v || true
$MAG --path

# ------------------------------------------------- 4. verify policy rows
# 2 = ALLOW in SuPolicy.  uid 0 is always allowed (get_su_info short-circuits).
$MAG --sqlite "SELECT uid, policy, until FROM policies;" || true
echo "[+] policies: shell(2000) and system(1000) allowed"

# ----------------------------------- 4b. boot-time assets for the manager app
# The Magisk app's `env_check` (scripts/app_functions.sh) requires the full
# boot-time asset set under $MAGISKBIN (busybox/magiskboot/magiskinit/
# util_functions.sh/...) - without it the app shows "修复运行环境 / Repair the
# environment".  prep_magisk.ps1 extracts them from the APK into .magisk-w;
# copy them to /data/adb/magisk (MAGISKBIN, v31 default) plus the .magisk/device
# mirror the app also probes.  /data/adb is a data dir, not a system partition;
# everything here is removed by a reboot except /data/adb/magisk, which is a
# plain data directory the next setup run overwrites anyway.
if [ -d $WORK ] && [ -x $WORK/magiskpolicy ]; then
    mkdir -p /data/adb/magisk
    for F in magisk magiskpolicy magiskinit magiskboot busybox \
             util_functions.sh boot_patch.sh app_functions.sh addon.d.sh module_installer.sh uninstaller.sh; do
        if [ -f $WORK/$F ]; then cp -f $WORK/$F /data/adb/magisk/$F; fi
    done
    chmod -R 0700 /data/adb/magisk
    chown -R 0:0 /data/adb/magisk
    # env_check also requires a preinit block device for Magisk >= 25210.  A node
    # in the tmpfs is enough - env_check only stats it and nothing opens it, so a
    # major with no driver is used instead of a real partition node.
    [ -b $INTL/device/preinit ] || mknod $INTL/device/preinit b 240 0 2>/dev/null || true
    echo "[+] MAGISKBIN assets -> /data/adb/magisk (env_check should pass)"
    ls /data/adb/magisk
else
    echo "[!] $WORK/magiskpolicy missing - run prep_magisk.ps1 again; app will ask to repair env"
fi

# --------------------------------------------- 5. expose su to app processes
# Every app process has its own mount namespace copied from zygote, so a mount
# made in the global namespace is invisible to apps; it has to be made inside
# each zygote's namespace.
#
# /system/xbin is overlaid rather than replaced: an overlay keeps the native
# entries (miuibooster, mqsasd, shelld, system_perf_init on this build) visible
# and only adds `su` in the upper layer.  The lower layer is addressed through
# /proc/1/root so it always resolves to init's (unmodified) view; addressing it
# as /system/xbin would stack on a tmpfs left by an earlier run and the native
# entries would disappear.  Each zygote gets its own upper/work pair: overlayfs
# wants a work dir it alone owns.
#
# `su` is a symlink to $MAG, never a copy: check-client compares dev+ino of the
# client's /proc/self/exe with the daemon's and a copy would be rejected.
for Z in $(pidof zygote zygote64 2>/dev/null); do
    UP=$INTL/xbin/$Z
    mkdir -p $UP/upper $UP/work
    nsenter -t $Z -m -- sh -c "
        # peel off every mount we put here on earlier runs: one umount only
        # removes the topmost layer, so they would otherwise stack up
        while grep -q \" $XBIN \" /proc/mounts; do umount $XBIN || break; done
        mount -t overlay overlay -o lowerdir=/proc/1/root$XBIN,upperdir=$UP/upper,workdir=$UP/work $XBIN
        # su / magisk / resetprop all point at the same inode (check-client needs
        # that for su; magisk + resetprop must be on PATH because the manager app
        # runs `magisk -v`/`magisk -V` and treats a missing magisk as a foreign su)
        ln -sf $MAG $XBIN/su
        ln -sf $MAG $XBIN/magisk
        ln -sf $MAG $XBIN/resetprop
    " && echo "[+] su/magisk/resetprop -> $MAG in zygote $Z namespace" \
       || echo "[!] nsenter into zygote $Z failed"
done

# ---------------------------------------------------------------- selftest
# absolute path: this shell's PATH may not contain /system/xbin, and it does
# not live in the zygote mount namespaces the PATH entry was installed into
echo "=== selftest ==="
echo "--- su via policy (shell 2000) ---"
$MAG su -c 'id' && echo "[+] MagiskSU works" || echo "[!] su failed"
echo "--- app-path check: uid 2000 exec'ing /system/xbin/su inside zygote's ns ---"
Z=$(pidof zygote64 zygote 2>/dev/null | awk '{print $1}')
if [ -n "$Z" ]; then
    nsenter -t $Z -m -- $MAG su 2000 -c '/system/xbin/su -c id' \
        && echo "[+] app path OK (check-client accepted the symlink)" \
        || echo "[!] app path rejected"
    echo "--- xbin contents (native entries must survive) ---"
    nsenter -t $Z -m -- ls $XBIN
fi
echo "--- what the app will see ---"
$MAG -v
echo "--- grant an app uid (2=ALLOW, 0=deny) ---"
# Magisk v31 has no interactive prompt: su_daemon_handler (su/daemon.rs) rejects
# anything that is not Allow/Restrict outright, and notify only toasts.  So a
# uid must be granted here before an app can get root.  This line exists so the
# app's own uid is pre-allowed: the app never sees a grant dialog because
# policies-table rows are the only authorization channel without a live manager
# install; a denied app just gets "request rejected" in magisk.log.
GRANT=${1:-}
if [ -n "$GRANT" ]; then
    $MAG --sqlite "INSERT OR REPLACE INTO policies (uid, policy, until, logging, notification) VALUES ($GRANT, 2, 0, 1, 1);"
    echo "[+] granted uid $GRANT"
fi
# Pre-grant the Magisk manager app (policy management) and LSPrivilege (post-run
# root check). WARNING: inside the Magisk app, do NOT use Install / Direct
# Install / Select and Patch a File or Magisk's own update/install buttons:
# those write the boot image and break verified boot / OS verification on this
# temporary userspace setup. Normal app updates are fine.
for PKG in com.topjohnwu.magisk org.lsposed.lsprivilege; do
    APPID=$(stat -c %u /data/user_de/0/$PKG 2>/dev/null || stat -c %u /data/data/$PKG 2>/dev/null || true)
    if [ -n "$APPID" ]; then
        $MAG --sqlite "INSERT OR REPLACE INTO policies (uid, policy, until, logging, notification) VALUES ($APPID, 2, 0, 1, 1);"
        echo "[+] granted $PKG (uid $APPID)"
    fi
done
echo "--- socket & db ---"
ls -l $INTL/device/socket 2>/dev/null || true
$MAG --sqlite "SELECT uid, policy FROM policies;" || true
echo "=== done ==="
echo
echo "usage from now on:  adb shell 'su -c \"<cmd>\"'   (apps: plain 'su')"
echo "stop:               for P in \$(pidof magiskd); do kill -9 \$P; done"
echo
echo "app access: grants come from the policies table above.  grant an app uid:"
echo "  pwsh -File exploit\\r.ps1 -FromFile exploit\\setup_magisk.sh    # add the uid as \$1"
echo "  or: $MAG --sqlite \"INSERT OR REPLACE INTO policies (uid, policy, until, logging, notification) VALUES (<appid>, 2, 0, 1, 1);\""
echo "revoke: same INSERT with policy 0 and notification 0, then delete the row:"
echo "  $MAG --sqlite \"DELETE FROM policies WHERE uid=<appid>;\""
