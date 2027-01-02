# roothide

KernelSU-Next late-load / hot-install module for hardening root hiding immediately
without a reboot.

## What it does

`late_load.sh` runs on install (via `customize.sh` hot install), on every KernelSU-Next
late-load stage, and at normal boot/service stages:

- Enables and persists KernelSU-Next `selinux_hide`, `kernel_umount`, and `avc_spoof`,
  and disables `sulog`.
- Removes loader/module staging files from `/data/local/tmp` and restricts remaining
  files to root.
- Moves root/manager APKs and bundles from `/sdcard/Download` to
  `/data/adb/roothide_backup` (`0600`, root-only).
- Restricts `/data/adb` to `0700` and removes `/debug_ramdisk`.

## Revert

Restore files from `/data/adb/roothide_backup/`, disable the features from KernelSU-Next
Manager settings, and delete `/data/adb/modules/roothide`.
