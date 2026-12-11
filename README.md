# Remote Omarchy for Android

Native Android remote desktop client for [Omarchy](https://omarchy.org) / Hyprland, powered by the [gliff](https://github.com/omacom/gliff) wire protocol. Connects to any unmodified machine running `gliff-server` over Tailscale SSH (or direct TCP) with low-latency hardware H.264 decoding and full 4:4:4 (`Dual420` / AVC444) sharp text rendering.

## Features

- **Tailscale-ready transports**
  - **SSH (`gliff-server --stdio`)**: works out of the box against any Omarchy machine running `gliff-server` over Tailscale. Supports Tailscale SSH (`none` auth), in-app generated/imported OpenSSH Ed25519 keys, password auth, hardware ARMv8 AES-GCM cipher preference, and TOFU host key verification.
  - **Direct TCP (`tcp://host:port`)**: connects directly to `gliff-server --listen <addr> --allow-remote` over Tailscale or `adb reverse` for local/emulator development.
- **Sharp 4:4:4 text at up to 60 fps on Android GPU**
  - Dual asynchronous `FEATURE_LowLatency` hardware `MediaCodec` H.264 decoders (`main` + `aux`) with zero-deinterleave native `NV12`/`NV21` (`GL_RG8` + `GL_UNPACK_ROW_LENGTH`) GPU upload and an OpenGL ES 3.0 AVC444 BT.709 recombine shader, plus `Single420` fallback.
  - Exact texel fetch at 1:1 / zoomed-in and 4-tap RGSS box supersampling when downscaling a desktop onto a phone screen.
- **Display modes & foldables**
  - **Headless (`--headless`)**: dedicated virtual Hyprland output sized and quarter-step scaled (`1.0x–2.0x`) for phones, foldables, and tablets, with live HUD scale cycling and debounced hinge/orientation resize.
  - **Mirror (`--output auto` or `--output <name>`)**: mirrors the focused or a specific remote monitor.
- **Touch, mouse/stylus, and Omarchy keyboard**
  - **Trackpad mode** (default): DP-normalized relative cursor with velocity acceleration, 1-tap left / 2-tap right / 3-tap middle click, haptic hold-drag, 2-finger smooth scroll, and focal-point pinch-to-zoom.
  - **Direct Touch mode** and full **external Bluetooth/USB mouse & stylus** support.
  - **Bluetooth & on-screen keyboard**: full Linux `evdev` mapping, viewport auto-scaling above the soft keyboard, right-pinned `ENTER ↵` & `SUPER` keys, and a 4-squares Omarchy hotkeys drawer (`Super+Space`, `Super+Enter`, `Super+W`, workspaces `1–10`, `F1–F12`, and clipboard).
- **Live Omarchy theme sync**
  - Ships all 24 official Omarchy dark & light themes and automatically syncs the active theme from your remote Omarchy machine over SSH.
- **Bidirectional clipboard**
  - Implements gliff's lazy chunked clipboard protocol (`256 KiB` chunks, 4-chunk window, loop guard) bridged to Android's `ClipboardManager`.

## Build & Test

Requires JDK 17+ (tested with JDK 21) and the Android SDK.

```bash
export ANDROID_HOME=~/Android/Sdk
./gradlew testDebugUnitTest assembleDebug
```

The debug APK is written to `app/build/outputs/apk/debug/app-debug.apk`.

### Signed Release Builds

Provide a local signing properties file via `GLIFF_SIGNING_PROPS` (or `~/.config/gliff-android/signing.properties`, ignored by git):

```properties
storeFile=/path/to/release.jks
storePassword=...
keyAlias=...
keyPassword=...
```

Then run:

```bash
./gradlew testDebugUnitTest assembleRelease
```

### Local Emulator Quick Test

```bash
adb reverse tcp:9123 tcp:9123
gliff-server --listen 127.0.0.1:9123 --headless
```

Install `app-debug.apk` and connect to `tcp://127.0.0.1:9123` (or launch directly with `adb shell am start -n com.omarchy.gliff/.MainActivity --es connect tcp://127.0.0.1:9123`).

## License & Attributions

Licensed under the [MIT License](LICENSE). See [THIRD_PARTY_LICENSES.md](THIRD_PARTY_LICENSES.md) for attributions to [omacom/gliff](https://github.com/omacom/gliff), [Omarchy](https://omarchy.org), JSch, Bouncy Castle, AndroidX, and Kotlin.
