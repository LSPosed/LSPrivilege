#!/system/bin/sh
# Single authority for root-side Zygisk/LSPosed state. Callers set
# MAGISK_BIN (default /debug_ramdisk/magisk) and call detect_zygisk_state.
detect_zygisk_state() {
    builtin=0
    modules=0
    lsp=0
    lsp_running=0
    active=0
    MB=${MAGISK_BIN:-/debug_ramdisk/magisk}
    if [ -x "$MB" ]; then
        zygisk_sql=$("$MB" --sqlite "SELECT value FROM settings WHERE key='zygisk';" 2>/dev/null)
        case "$zygisk_sql" in
            *value=1*) builtin=1 ;;
        esac
    fi
    if [ "$builtin" = 1 ]; then active=1; fi
    # KernelSU/SukiSU built-in Zygisk is the manager authority when present.
    KSUD=/data/adb/ksud
    [ -x "$KSUD" ] || KSUD=$(command -v ksud 2>/dev/null)
    if [ -n "$KSUD" ] && [ -x "$KSUD" ]; then
        case "$("$KSUD" zygisk info 2>/dev/null)" in
            *'"state":"running"'*) active=1 ;;
        esac
        ksu_zygisk_status=$("$KSUD" zygisk status 2>/dev/null)
        case "$ksu_zygisk_status" in
            *'"enabled":true'*) builtin=1 ;;
        esac
        case "$ksu_zygisk_status" in
            *'"fully_active":true'*|*'"zygote_injected":true'*) active=1 ;;
        esac
    fi
    for d in /data/adb/modules/*; do
        [ -d "$d" ] || continue
        [ -f "$d/disable" ] && continue
        [ -f "$d/remove" ] && continue
        # Provider modules ship a zygiskd daemon. A normal Zygisk module
        # (e.g. LSPosed's zygisk/ payload) must not be counted as a provider.
        if [ -x "$d/bin/zygiskd" ] || [ -x "$d/zygiskd" ] || grep -q '^id=zygisksu' "$d/module.prop" 2>/dev/null; then
            modules=1
        fi
        case "$d" in
            *lsposed*) lsp=1 ;;
        esac
    done
    # Zygisk Next and the built-in monitors use these process names.
    if ps -A -o NAME 2>/dev/null | grep -qE '^(zn-daemon|zn-zygisk|zn-companion|zygiskd|zygisk-ptrace)'; then
        active=1
    fi
    if pidof lspd >/dev/null 2>&1; then
        lsp_running=1
    fi
}
