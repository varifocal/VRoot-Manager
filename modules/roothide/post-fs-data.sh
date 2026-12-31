#!/system/bin/sh
MODDIR=${0%/*}
[ -x "$MODDIR/late_load.sh" ] && "$MODDIR/late_load.sh"
exit 0
