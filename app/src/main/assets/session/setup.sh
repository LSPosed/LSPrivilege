#!/system/bin/sh
# Session-scoped Magisk bootstrap. The exploit already made this process root
# and permissive; the session script runs from the rooted child's setsid worker,
# so it survives the zygote restart below. No boot image change.
HOME_DIR=${LSPRIVILEGE_HOME:-/data/local/tmp/lsprivilege}
LOG=${LSPRIVILEGE_KSU_LOG:-$HOME_DIR/session.log}
M=/debug_ramdisk/magisk
cd "$HOME_DIR" || exit 1
echo "==> magisk: start uid=$(id -u) enforce=$(getenforce)" >>"$LOG"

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

# A previous session in the same boot may still own the socket.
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

"$M" --sqlite "INSERT OR REPLACE INTO settings (key,value) VALUES ('bootloop',0);" 2>/dev/null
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
# Run the Zygisk stages in the magisk domain: the shell domain cannot read
# /data/adb/modules or restart zygote under Enforcing.
"$M" su -c "LSPRIVILEGE_HOME='$HOME_DIR' LSPRIVILEGE_KSU_LOG='$LOG' FORCE_Z=${FORCE_Z:-0} FORCE_LSP=${FORCE_LSP:-0} sh '$HOME_DIR/magisk-zygisk.sh'" >>"$LOG" 2>&1
echo "==> session: done enforce=$(getenforce)" >>"$LOG"
# lspd may attach a moment after --service; poll briefly for the status file.
LSPD=$("$M" su -c 'pidof lspd' 2>/dev/null)
i=0
while [ -z "$LSPD" ] && [ "$i" -lt 10 ]; do
    sleep 1
    LSPD=$("$M" su -c 'pidof lspd' 2>/dev/null)
    i=$((i + 1))
done
{
    echo "state=done"
    echo "magisk=$MV"
    echo "enforce=$(getenforce)"
    echo "lspd=$(echo "$LSPD" | tr ' ' ',')"
} >"$HOME_DIR/session.status" 2>/dev/null
chmod 644 "$HOME_DIR/session.status" 2>/dev/null
