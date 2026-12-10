#!/system/bin/sh
# Session post-processing shared by the detached session and the app.
#   MODE=magisk|gki  APPLY=0|1  FORCE=0|1
#   GKI only: MANAGER=apatch|kernelsu and optional SOFT_REBOOT=<cli>
# Detection is the single source (zygisk-detect.sh); this script only writes
# session.status and restarts zygote when needed. Must run as root; the
# Magisk path is expected to run inside the magisk domain.
HOME_DIR=${LSPRIVILEGE_HOME:-/data/local/tmp/lsprivilege}
LOG=${LSPRIVILEGE_KSU_LOG:-$HOME_DIR/session.log}
MODE=${MODE:-magisk}
APPLY=${APPLY:-1}
FORCE=${FORCE:-0}
MANAGER=${MANAGER:-}
SOFT_REBOOT=${SOFT_REBOOT:-}
if [ "$MODE" = gki ] && [ -z "$SOFT_REBOOT" ]; then
    case "$MANAGER" in
        apatch) SOFT_REBOOT=/data/adb/apd ;;
        kernelsu|ksu) SOFT_REBOOT=/data/adb/ksud ;;
    esac
fi
# The selected app preference can lag the loaded manager. The kernel module is
# the authority for the soft-reboot CLI.
if [ "$MODE" = gki ]; then
    if grep -q '^kernelsu ' /proc/modules 2>/dev/null; then
        SOFT_REBOOT=/data/adb/ksud
    elif grep -q '^kernelpatch ' /proc/modules 2>/dev/null; then
        SOFT_REBOOT=/data/adb/apd
    fi
fi
M=/debug_ramdisk/magisk
MAGISK_BIN=$M
. "$HOME_DIR/zygisk-detect.sh"
detect_zygisk_state

# Magisk's secure mode writes mode-000 disable markers when it trips bootloop
# protection. Remove those (never a readable user disable) and force one
# recovery restart; the daemon restart resets the counter.
recovery=0
for d in /data/adb/modules/*; do
    [ -f "$d/disable" ] || continue
    mode=$(stat -c %a "$d/disable" 2>/dev/null)
    if [ ! -s "$d/disable" ] && [ "$mode" = "000" ]; then
        rm -f "$d/disable"
        recovery=1
    fi
done
if [ "$recovery" = 1 ]; then
    detect_zygisk_state
fi

provider=0
if [ "$builtin" = 1 ] || [ "$active" = 1 ]; then
    provider=1
fi
services=0
for d in /data/adb/modules/*; do
    [ -d "$d" ] || continue
    [ -f "$d/disable" ] && continue
    [ -f "$d/remove" ] && continue
    [ -f "$d/service.sh" ] && services=1
done
need=0
if [ "$FORCE" = 1 ] || [ "$recovery" = 1 ]; then
    need=1
elif [ "$lsp_running" != 1 ] && { [ "$provider" = 1 ] || [ "$lsp" = 1 ]; }; then
    # A live lspd already proves the current zygote was injected; re-running the
    # heavy stage would only churn magiskd/zygote.
    need=1
fi

write_status() {
    {
        echo "state=done"
        echo "mode=$MODE"
        echo "magisk=$("$M" -v 2>/dev/null)"
        echo "zygisk_builtin=$builtin"
        echo "zygisk_modules=$modules"
        echo "zygisk_active=$active"
        echo "lsp_module=$lsp"
        echo "lsp_running=$lsp_running"
        echo "enforce=$(getenforce)"
    } >"$HOME_DIR/session.status" 2>/dev/null
    chmod 644 "$HOME_DIR/session.status" 2>/dev/null
}

echo "==> post-process: runner uid=$(id -u) ctx=$(cat /proc/self/attr/current 2>/dev/null)" >>"$LOG"
echo "==> post-process: mode=$MODE builtin=$builtin modules=$modules active=$active lsp=$lsp lsp_running=$lsp_running services=$services force=$FORCE apply=$APPLY need=$need" >>"$LOG"
if [ "$APPLY" != 1 ] || [ "$need" != 1 ]; then
    if [ "$APPLY" = 1 ] && [ "$services" = 1 ] && [ -x "$M" ]; then
        "$M" --service >>"$LOG" 2>&1
    fi
    write_status
    exit 0
fi

if [ "$MODE" = gki ]; then
    write_status
    if [ -n "$SOFT_REBOOT" ] && [ -x "$SOFT_REBOOT" ]; then
        echo "==> post-process: manager soft reboot ($SOFT_REBOOT)" >>"$LOG"
        # ksud's soft-reboot daemon cannot switch to init's process group when
        # the caller is a Shizuku/root shell without manager credentials
        # (ksuctl: Operation not permitted). Start it in a new session so the
        # daemon survives the UserService teardown, like the manager's shell.
        if command -v setsid >/dev/null 2>&1; then
            setsid "$SOFT_REBOOT" soft-reboot >>"$LOG" 2>&1
        else
            "$SOFT_REBOOT" soft-reboot >>"$LOG" 2>&1
        fi
    else
        echo "==> post-process: generic soft reboot" >>"$LOG"
        /system/bin/setprop ctl.restart zygote
    fi
elif [ -x "$M" ]; then
    if [ "$provider" = 1 ] || [ "$FORCE" = 1 ]; then
        FORCE_Z=1
    else
        FORCE_Z=0
    fi
    if [ "$lsp" = 1 ] || [ "$FORCE" = 1 ]; then
        FORCE_LSP=1
    else
        FORCE_LSP=0
    fi
    LSPRIVILEGE_HOME="$HOME_DIR" FORCE_Z=$FORCE_Z FORCE_LSP=$FORCE_LSP sh "$HOME_DIR/magisk-zygisk.sh" >>"$LOG" 2>&1
fi

i=0
while [ "$i" -lt 20 ]; do
    pidof lspd >/dev/null 2>&1 && break
    sleep 1
    i=$((i + 1))
done
detect_zygisk_state
write_status
