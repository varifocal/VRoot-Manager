#!/system/bin/sh

BACKUP=/data/adb/roothide_backup
KSUD=/data/adb/ksud
[ -x "$KSUD" ] || KSUD=/data/local/tmp/ksud

# Enable built-in KernelSU-Next hiding features immediately and persist them.
if [ -x "$KSUD" ]; then
    "$KSUD" feature set selinux_hide 1 >/dev/null 2>&1 || true
    "$KSUD" feature set kernel_umount 1 >/dev/null 2>&1 || true
    "$KSUD" feature set avc_spoof 1 >/dev/null 2>&1 || true
    "$KSUD" feature set sulog 0 >/dev/null 2>&1 || true
    "$KSUD" feature set adb_root 0 >/dev/null 2>&1 || true
    "$KSUD" feature save >/dev/null 2>&1 || true
    # Ensure every unconfigured app gets a clean mount namespace.
    printf '%s\n' '{"key":"$","allow_su":false,"non_root":{"use_default":false,"umount_modules":true}}' \
        | "$KSUD" profile set - >/dev/null 2>&1 || true
fi

mkdir -p "$BACKUP" 2>/dev/null
chmod 0700 "$BACKUP" 2>/dev/null

# Hide staging files and disable app access to root artifacts.
chmod 0770 /data/local/tmp 2>/dev/null
for f in /data/local/tmp/* /data/local/tmp/.[!.]* /data/local/tmp/..?*; do
    [ -e "$f" ] || continue
    base=${f##*/}
    case "$base" in
        ksu-installer-loader|kernelsu-patched.ko|stage2.log|ksu-installer-exploit|roothide.zip|vroot_mgr.apk|ksud)
            rm -rf "$f" 2>/dev/null
            ;;
        *)
            chmod o-rwx,g-rwx "$f" 2>/dev/null
            ;;
    esac
done

# Move root/manager artifacts out of shared Download storage.
for dir in /sdcard/Download /data/media/0/Download; do
    [ -d "$dir" ] || continue
    for f in "$dir"/*; do
        [ -e "$f" ] || continue
        base=${f##*/}
        case "$base" in
            KSUInstaller*|KernelSU*|kernelsu*|VRootManager*|vroot*|gta9p-kernelsu*|*[Kk][Ss][Uu]*.apk)
                mv "$f" "$BACKUP"/ 2>/dev/null || true
                ;;
        esac
    done
done
chmod 0600 "$BACKUP"/* 2>/dev/null

chmod 0700 /data/adb 2>/dev/null
rmdir /debug_ramdisk 2>/dev/null

exit 0
