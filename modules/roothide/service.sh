#!/system/bin/sh

BACKUP=/data/adb/roothide_backup
mkdir -p "$BACKUP" 2>/dev/null
chmod 0700 "$BACKUP" 2>/dev/null

chmod 0770 /data/local/tmp 2>/dev/null

for f in /data/local/tmp/* /data/local/tmp/.[!.]* /data/local/tmp/..?*; do
    [ -f "$f" ] || continue
    chmod o-rwx,g-rwx "$f" 2>/dev/null
done

for f in /sdcard/Download/KSUInstaller.apk /sdcard/Download/kernelsu*.apk /sdcard/Download/*[Kk][Ss][Uu]*.apk; do
    [ -f "$f" ] || continue
    mv "$f" "$BACKUP"/ 2>/dev/null
done

chmod 0600 "$BACKUP"/* 2>/dev/null
chmod 0700 /data/adb 2>/dev/null

rmdir /debug_ramdisk 2>/dev/null

exit 0
