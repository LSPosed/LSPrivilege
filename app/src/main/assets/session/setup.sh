#!/system/bin/sh
# Session-scoped Magisk bootstrap. The exploit already made this process root
# and permissive; the session script runs from the rooted child's setsid worker,
# so it survives the zygote restart below. No boot image change.
HOME_DIR=${LSPRIVILEGE_HOME:-/data/local/tmp/lsprivilege}
LOG=${LSPRIVILEGE_KSU_LOG:-$HOME_DIR/session.log}
M=/debug_ramdisk/magisk
# Every early return happens after the exploit made SELinux permissive; restore
# it even when setup fails before the normal tail.
trap 'setenforce 1 2>/dev/null' EXIT
cd "$HOME_DIR" || exit 1
echo "==> magisk: start uid=$(id -u) enforce=$(getenforce)" >>"$LOG"

cold=1
if [ -x "$M" ] && "$M" -v >/dev/null 2>&1; then
    cold=0
fi
if [ "$cold" = 1 ]; then
    mount -t tmpfs magisk /debug_ramdisk 2>/dev/null || true
    mkdir -p /debug_ramdisk/.magisk/device || exit 1
    cp -f magisk-libs/libmagisk.so "$M" || exit 1
    chmod 755 "$M"

    rm -rf /data/magisk
    mkdir -p /data/magisk || exit 1
    cp magisk-libs/libmagisk.so /data/magisk/magisk
    cp magisk-libs/libbusybox.so /data/magisk/busybox
    cp magisk-libs/libmagiskboot.so /data/magisk/magiskboot
    cp magisk-libs/libmagiskinit.so /data/magisk/magiskinit
    cp magisk-libs/libmagiskpolicy.so /data/magisk/magiskpolicy
    cp magisk-assets/util_functions.sh /data/magisk/util_functions.sh
    cp magisk-assets/boot_patch.sh /data/magisk/boot_patch.sh
    cp magisk-assets/addon.d.sh /data/magisk/addon.d.sh
    chmod 755 /data/magisk/*

    # Load the Magisk policy before the daemon so it enters u:r:magisk:s0.
    /data/magisk/magiskpolicy --live --magisk 2>/dev/null

    # A cold session starts the daemon once. A live daemon must not be
    # restarted: Magisk counts restarts and disables modules after a few.
    "$M" --sqlite "INSERT OR REPLACE INTO settings (key,value) VALUES ('bootloop',0);" 2>/dev/null
    kill -9 $(pidof magiskd) 2>/dev/null
    sleep 1
    rm -f /debug_ramdisk/.magisk/device/socket
    setsid "$M" --daemon >"$HOME_DIR/magiskd.log" 2>&1 </dev/null &
    i=0
    while [ "$i" -lt 50 ]; do
        "$M" -v >/dev/null 2>&1 && break
        sleep 1
        i=$((i + 1))
    done
    if ! "$M" -v >/dev/null 2>&1; then
        echo "==> magisk: daemon startup timed out" >>"$LOG"
        exit 1
    fi
fi

"$M" --post-fs-data
sleep 2

if [ ! -b /debug_ramdisk/.magisk/device/preinit ]; then
    U=/dev/block/by-name/userdata
    if [ -e "$U" ]; then
        set -- $(ls -lL "$U" | awk '{print $5, $6}')
        maj=${1%,}
        min=$2
        mknod /debug_ramdisk/.magisk/device/preinit b "$maj" "$min" 2>/dev/null
    fi
fi

sh "$HOME_DIR/magisk-seed.sh" >>"$LOG" 2>&1
setenforce 1 2>/dev/null
MV=$("$M" -v 2>/dev/null)
echo "==> magisk: ready version=$MV enforce=$(getenforce)" >>"$LOG"
# Detect-only: record session.status for the app's confirmation dialog. The
# app executes the applied post-process after the user confirms; this script
# must not restart zygote on its own.
PP_RC=0
"$M" su -c "LSPRIVILEGE_HOME='$HOME_DIR' LSPRIVILEGE_KSU_LOG='$LOG' MODE=magisk FORCE=${FORCE:-0} APPLY=0 sh '$HOME_DIR/post-process.sh'" >>"$LOG" 2>&1 || PP_RC=$?
if [ "$PP_RC" -eq 0 ]; then
    echo "==> session: done enforce=$(getenforce)" >>"$LOG"
else
    echo "==> session: failed rc=$PP_RC enforce=$(getenforce)" >>"$LOG"
fi
exit "$PP_RC"
