#!/system/bin/sh
# Magisk-domain Zygisk activation for this session. It does not toggle
# Magisk's Zygisk switch and does not install or remove modules; it only
# replays the boot-time stages when a provider/module is already present.
# The detection lives in zygisk-detect.sh so post-process.sh shares it.
HOME_DIR=${LSPRIVILEGE_HOME:-/data/local/tmp/lsprivilege}
M=/debug_ramdisk/magisk
MP=/data/adb/magisk/magiskpolicy
[ -x "$MP" ] || MP=/data/magisk/magiskpolicy
MAGISK_BIN=$M
FORCE_Z=${FORCE_Z:-0}
FORCE_LSP=${FORCE_LSP:-0}
. "$HOME_DIR/zygisk-detect.sh"
detect_zygisk_state

echo "==> zygisk: builtin=$builtin modules=$modules lsp=$lsp force_z=$FORCE_Z force_lsp=$FORCE_LSP"
if [ "$FORCE_Z" != 1 ] && [ "$builtin" != 1 ] && [ "$modules" != 1 ]; then
    echo "==> zygisk: no provider/module; skip"
    exit 0
fi

for rule in /data/adb/modules/*/sepolicy.rule; do
    [ -f "$rule" ] || continue
    d=${rule%/sepolicy.rule}
    [ -f "$d/disable" ] && continue
    [ -f "$d/remove" ] && continue
    "$MP" --live --apply "$rule" 2>/dev/null
done
for p in $(ps -A -o PID,NAME 2>/dev/null | awk '$2 ~ /^zn-/ {print $1}'); do
    kill -9 "$p" 2>/dev/null
done
# Zygisk Next installs its module services through a daemon restart after the
# module files are mounted. Keep that restart, but reset the bootloop counter
# first; post-process.sh calls this stage only when the session needs it, and
# the setup cold-starts magiskd only once per boot.
"$M" --sqlite "INSERT OR REPLACE INTO settings (key,value) VALUES ('bootloop',0);" 2>/dev/null
kill -9 $(pidof magiskd) 2>/dev/null
sleep 1
setsid "$M" --daemon >"$HOME_DIR/magiskd.log" 2>&1 </dev/null &
i=0
while [ "$i" -lt 30 ]; do
    "$M" -v >/dev/null 2>&1 && break
    sleep 1
    i=$((i + 1))
done
if ! "$M" -v >/dev/null 2>&1; then
    echo "==> zygisk: daemon startup timed out" >>"$LOG"
    exit 1
fi
"$M" --post-fs-data
sleep 2
"$M" --zygote-restart
sleep 1
old_ss=$(pidof system_server)
kill -9 $(pidof zygote) 2>/dev/null
i=0
while [ "$i" -lt 60 ]; do
    new_ss=$(pidof system_server)
    if [ -n "$new_ss" ] && [ "$new_ss" != "$old_ss" ]; then
        break
    fi
    sleep 1
    i=$((i + 1))
done
sleep 8
"$M" --service
if [ "$FORCE_LSP" = 1 ] || [ "$lsp" = 1 ]; then
    sleep 8
    logf=$(ls -t /data/adb/lspd/log/verbose_*.log 2>/dev/null | head -1)
    if [ -z "$logf" ] || ! grep -aq "sent service to bridge" "$logf"; then
        kill -9 $(pidof zygote) 2>/dev/null
        sleep 10
    fi
fi
