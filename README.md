<p align="center">
  <img src="docs/vroot-logo.svg" alt="VRoot Manager logo" width="112" height="112" />
</p>

<h1 align="center">VRoot Manager</h1>

<p align="center">
  Temporary KernelSU late-load installer for Android over Shizuku, with automatic RootHide deployment and official KernelSU Manager installation.
</p>

---

## Overview

VRoot Manager late-loads a device-matched Samsung KDP/RKP/DEFEX KernelSU-Next LKM (built from KernelSU-Next `dev` at `d1b97b83` with the Samsung late-load compatibility patch, for SM-X216B/gta9p `6.1.172`) into the running kernel from `shell` (`uid 2000`) through Shizuku. Root stays active until the next reboot. After a reboot, start Shizuku again and run **Install root**.

This repository is a clean-room UI and pipeline rebuild of [dimashkrutoi88-lab/KSU_installer](https://github.com/dimashkrutoi88-lab/KSU_installer), translated to English, restructured into modular packages, and updated with an adaptive Material 3 Expressive interface.

## Features

- **Shizuku late-load pipeline**: Extracts the bundled KernelSU-Next LKM (`kernelsu-patched.ko`), matching `ksud`, and loader binary to `/data/local/tmp` and runs installation as `uid 2000` without ADB on a host PC.
- **Authoritative target-kernel symbols**: CI validates the original target entries in `cred_slot_ksu` and adds every new undefined symbol required by the built `kernelsu.ko` using `tools/cred_slot_symbols_X216BXXSEEZK5.txt`, recovered from the official `X216BXXSEEZK5` `boot.img` kallsyms. It never substitutes differently laid-out CI `vmlinux` addresses. The loader's table parser is patched to parse bare 16-base addresses and restore the `0xffffffc0` high bits, allowing the table to store 8 hex digits per address and fit all symbols inside the 6908-byte `embedded_syms` object without touching `.eh_frame_hdr`. This avoids `SYMTAB_FAILED` when the late-load exploit falls back to embedded addresses under `kptr_restrict=2`.
- **Automatic RootHide install**: Bundles `modules/roothide/` as `assets/roothide.zip` and runs `ksud module install` right after KernelSU loads.
- **KernelSU-Next Manager download**: Queries the latest release from [KernelSU-Next/KernelSU-Next](https://github.com/KernelSU-Next/KernelSU-Next/releases) (with bundled `v3.4.2` fallback), downloads the APK, and installs it over Shizuku (`pm install -r`).
- **On-device VRoot spoofing (optional)**: Patches the downloaded APK's binary `AndroidManifest.xml` string pool to rename the app label to `VRoot` and package ID to `com.vroot.sys`, then re-signs with APK Signature Scheme v1 and v2 via `com.android.tools.build:apksig`.
- **Responsive landscape and portrait layout**: Uses a 2-pane split on screens `>= 600dp` wide (controls on the left, live output log on the right) and a single scrollable column in portrait.
- **Material 3 Expressive UI**: Dynamic monet palette with warm dark fallback, Google Sans Flex typography, and AOSP spring animations (`AospMotion` and `AospBounceable`).

> **Note on manager spoofing**: The bundled `kernelsu-patched.ko` verifies the KernelSU Manager's APK v2 signing certificate SHA-256 inside `is_manager_apk`. Installing the official signed release from `tiann/KernelSU` (the default) is recognized immediately by the kernel module. Enabling **Spoof manager as VRoot** repacks and re-signs the APK with a freshly generated local key, which hides the app name and package ID from naive package scans but will not match the stock module's hardcoded manager signature unless the LKM is rebuilt for that certificate.

## Repository layout

```text
app/src/main/
├── assets/
│   ├── kernelsu-patched.ko     # Samsung KDP/DEFEX KernelSU-Next LKM
│   ├── ksud                    # KernelSU-Next userspace daemon
│   ├── roothide.zip            # Bundled RootHide module archive
│   └── ...                     # Late-load helper binary
├── kotlin/ab/c/
│   ├── MainActivity.kt         # Activity host and Shizuku lifecycle binding
│   ├── ksu/
│   │   ├── AxmlSpoofer.kt      # Binary AXML string-pool patcher + APK v1/v2 signer
│   │   ├── KsuInstallerEngine.kt   # Asset extraction, late-load, RootHide install
│   │   └── KsuManagerInstaller.kt  # tiann/KernelSU release fetch and pm install
│   ├── shizuku/
│   │   └── ShizukuShellRunner.kt   # Shizuku Binder shell command execution
│   └── ui/
│       ├── VRootScreen.kt      # Responsive 2-pane M3E UI and log terminal
│       └── VdexTheme.kt        # Material 3 Expressive theme and AOSP components
└── res/
    ├── drawable/               # Knockout VRoot vector logo and adaptive icon layers
    └── mipmap-anydpi-v26/      # Adaptive launcher icon definitions
modules/
└── roothide/                   # Source files packaged into assets/roothide.zip
```

## Requirements

- Samsung Galaxy Tab A9+ 5G (SM-X216B / gta9p) on firmware `X216BXXSEEZK5` (`6.1.172-android14-11-32532371-abX216BXXSEEZK5`), matching the LKM built by the `gta9p-kernelsu-next-build` workflow.
- [Shizuku](https://shizuku.rikka.app/) running via Wireless Debugging or ADB.
- Internet access on the device when **Auto-install KernelSU Manager** is enabled.

## Usage

1. Install `VRootManager-debug.apk` from [Releases](../../releases) or the GitHub Actions workflow artifacts.
2. Start Shizuku and open **VRoot Manager**.
3. Grant Shizuku permission when prompted.
4. Confirm your post-root toggles (**Auto-install RootHide**, **Auto-install KernelSU Manager**, and optionally **Spoof manager as VRoot**).
5. Tap **Install root** and follow the live log output.

## Building from source

Requires JDK 17 and Android SDK 36 (`platforms;android-36`, `build-tools;36.0.0`).

```bash
./gradlew :app:assembleDebug --no-daemon
```

The output APK is written to `app/build/outputs/apk/debug/app-debug.apk`. The device-matched payload is produced by `.github/workflows/build-gta9p-kernelsu-next.yml`; `.github/workflows/build-ksunext-apk.yml` then downloads that bundle, runs the symbol-table patch/validation, replaces the assets, and publishes `VRootManager-ksunext-debug`. `.github/workflows/build.yml` still builds a plain APK from the committed assets on pushes to `main`.

## Credits

- [dimashkrutoi88-lab/KSU_installer](https://github.com/dimashkrutoi88-lab/KSU_installer) for the original late-load installer and Samsung KDP/DEFEX LKM payload.
- [tiann/KernelSU](https://github.com/tiann/KernelSU) for KernelSU and the official Manager APK.
- [RikkaApps/Shizuku](https://github.com/RikkaApps/Shizuku) for the privileged Binder shell API.
