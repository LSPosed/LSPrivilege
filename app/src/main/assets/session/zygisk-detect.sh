#!/system/bin/sh
# Single authority for root-side Zygisk/LSPosed state. Callers set
# MAGISK_BIN (default /debug_ramdisk/magisk) and call detect_zygisk_state.
detect_zygisk_state() {
    builtin=0
    modules=0
    lsp=0
    lsp_running=0
    MB=${MAGISK_BIN:-/debug_ramdisk/magisk}
    if [ -x "$MB" ]; then
        zygisk_sql=$("$MB" --sqlite "SELECT value FROM settings WHERE key='zygisk';" 2>/dev/null)
        case "$zygisk_sql" in
            *value=1*) builtin=1 ;;
        esac
    fi
    for d in /data/adb/modules/*; do
        [ -d "$d" ] || continue
        [ -f "$d/disable" ] && continue
        [ -f "$d/remove" ] && continue
        if [ -d "$d/zygisk" ] || grep -q '^id=zygisksu' "$d/module.prop" 2>/dev/null; then
            modules=1
        fi
        case "$d" in
            *lsposed*) lsp=1 ;;
        esac
    done
    pidof lspd >/dev/null 2>&1 && lsp_running=1
}
