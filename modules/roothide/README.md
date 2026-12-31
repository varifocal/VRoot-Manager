# roothide

KernelSU module for hiding root artifacts from unprivileged apps without requiring susfs.

## Installation

```bash
cd modules/roothide
zip -r ../../roothide.zip module.prop post-fs-data.sh service.sh
```

Then install `roothide.zip` in KernelSU Manager (Modules > Install from storage), or extract it to `/data/adb/modules/roothide`.

## What it does

`post-fs-data.sh` and `service.sh` run idempotently on every boot:

- Sets `/data/local/tmp` to `0770` and files inside it to `0700`
- Sets `/data/adb` to `0700`
- Moves `KSUInstaller.apk` / `ksu*.apk` from `/sdcard/Download` to `/data/adb/roothide_backup` (`0600`, root-only)
- Attempts `rmdir /debug_ramdisk` (no-op on read-only rootfs)

## Revert

```bash
su -c 'mv /data/adb/roothide_backup/KSUInstaller.apk /sdcard/Download/'
su -c 'chmod 0771 /data/local/tmp'
```

Or delete `/data/adb/modules/roothide` and reboot.
