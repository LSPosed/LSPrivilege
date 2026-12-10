#!/system/bin/sh
# Session-scoped Magisk policies. The global root_access setting is user
# configuration and is never rewritten; the per-uid policies below cover the
# only callers this session needs (adb/shell, the Magisk app, and this app).
M=/debug_ramdisk/magisk
$M --sqlite "INSERT OR REPLACE INTO policies (uid,policy,until,logging,notification) VALUES (2000,2,0,1,1);" 2>/dev/null
APP=$(pm list packages -U 2>/dev/null | sed -n 's/^package:com\.topjohnwu\.magisk uid:\([0-9][0-9]*\).*/\1/p')
if [ -n "$APP" ]; then
    $M --sqlite "INSERT OR REPLACE INTO policies (uid,policy,until,logging,notification) VALUES ($APP,2,0,1,1);" 2>/dev/null
fi
SELF=$(pm list packages -U 2>/dev/null | sed -n 's/^package:org\.lsposed\.lsprivilege uid:\([0-9][0-9]*\).*/\1/p')
if [ -n "$SELF" ]; then
    $M --sqlite "INSERT OR REPLACE INTO policies (uid,policy,until,logging,notification) VALUES ($SELF,2,0,1,1);" 2>/dev/null
fi
$M --sqlite "INSERT OR REPLACE INTO settings (key,value) VALUES ('bootloop',0);" 2>/dev/null
