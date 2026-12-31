#!/system/bin/sh
# Make this module apply immediately on install during late-load (no reboot).
MODULE_HOT_INSTALL_REQUEST=true
MODULE_HOT_RUN_SCRIPT="late_load.sh"
