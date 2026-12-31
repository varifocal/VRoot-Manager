# KSU Installer + RootHide

KernelSU installer for Samsung devices with a vulnerable kernel (CVE-2026-99491) that runs through **Shizuku** as `shell` (uid 2000), paired with the **`roothide`** KernelSU module for hiding root artifacts from unprivileged apps.

> For your own devices and research purposes only. Using a kernel exploit can cause system instability.

## Features

- Installs KernelSU without unlocking the bootloader or connecting a PC
- Runs in a `shell` process via a Shizuku `UserService`
- Late-loads `kernelsu-patched.ko` via `ksud` without rebooting
- Single-page Jetpack Compose UI built with Material 3 Expressive, Google Sans Flex typography, and AOSP motion/bounce modules
- Live root status check and copyable output log
- Includes the `roothide` module to restrict `/data/local/tmp`, `/data/adb`, and installer APKs in `/sdcard/Download`

## How it works

```text
KSUInstaller.apk
      │  Shizuku.bindUserService()
      ▼
UserService (shell, uid 2000)
      │  /data/local/tmp/cred_slot_ksu (CVE-2026-99491)
      ▼
uid 0 -> /data/local/tmp/ksud late-load
      ▼
kernelsu-patched.ko -> /data/adb/ksu, su (u:r:ksu:s0)
```

1. The app requests Shizuku permission and binds a `UserService` running as `shell`.
2. Payloads from `app/src/main/assets/` are staged to `/data/local/tmp`.
3. `cred_slot_ksu` elevates to uid 0 and `ksud` late-loads `kernelsu-patched.ko`.

> Root lasts until reboot because the kernel module is loaded manually. After rebooting, start Shizuku again via Wireless Debugging and run **Install root**.

## Requirements

- Samsung SM-X216B (tested on Android 16, kernel `6.1.172-android14-11-32532371-abX216BXXSEEZK3`)
- Shizuku 11+ running via Wireless Debugging or ADB
- `shell` access to `/dev/uhid`

The bundled exploit binary and `kernelsu-patched.ko` are specific to that kernel build. Other devices or kernels require rebuilding `.ko` and adapting the payload.

## Building

Requires JDK 17 and Android SDK Platform 36.

```bash
./gradlew :app:assembleDebug
```

Output APK: `app/build/outputs/apk/debug/app-debug.apk`

## Usage

1. Start Shizuku (Wireless Debugging).
2. Install and open **KSU Installer**.
3. Grant Shizuku permission and tap **Install root**.
4. Wait for `MODULE_LOADED` in the output log.
5. Tap **Check root status** or run `su -c id` to verify.
