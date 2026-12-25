# LanLink — 100% Offline LAN-Only Android Messenger & Calling App

**LanLink** is a fully offline Android (Kotlin + Jetpack Compose) communication app designed to work strictly inside a local Wi-Fi router or local hotspot — **zero internet, zero cloud servers, zero accounts/OTP, and zero STUN/TURN servers**.

## Core Architecture
- **On-Device Cryptographic Identity & Trust**: Generates an Ed25519 identity keypair once on-device (wrapped via Android Keystore AES-256-GCM), derives a deterministic short Device ID (`LN-XXXX-XXXX`), pins peer public keys (TOFU), and enforces `NEW` / `TRUSTED` / `BLOCKED` local policies.
- **Automatic LAN Discovery**: Dual-layer Android `NsdManager` (`_lanlink._tcp.` mDNS TXT records) + 3-second UDP multicast/broadcast heartbeat with 10-second TTL peer eviction, Stealth Mode toggle, Wi-Fi/Hotspot `NetworkCallback` monitoring, and safe `WifiManager.MulticastLock` lifecycle handling.
- **Encrypted Control Channel & Store-and-Forward**: Dynamic-port TCP server with mutual-authenticated X25519 ECDH + Ed25519 handshake and AES-256-GCM framing. Offline messages persist in Room as `QUEUED`, deduplicate by UUID, and auto-flush when peers return online.
- **High-Speed Chunked File Transfers**: Separate encrypted TCP stream (128 KB chunks, original quality), live MB/s progress `StateFlow`, SHA-256 verification, byte-offset resume, Cancel/Retry, and Android 14+ Scoped Storage.
- **Voice Notes & Circular 1:1 Video Notes**: Local AAC/M4A voice recording with 32-bar waveform extraction, plus CameraX 1:1 square MP4 video note capture and radial progress playback.
- **Host-Only WebRTC Voice & Video Calls**: `iceServers = emptyList()` plus strict RFC 1918 / link-local `typ host` ICE candidate filtering, dynamic audio-to-video upgrade, Mute, Speaker/Bluetooth audio routing, Camera flip/off, PiP, and Room Call Log persistence.

## Download & Install APK on Wired + Wireless Android Devices

1. Download **`LanLink-debug.apk`** from the [Releases](https://github.com/Masa010pro/LanLink/releases/latest) page (or sideload directly onto your phones).
2. Connect your wired (USB) and/or wireless (`adb pair` + `adb connect`) devices to your computer, then install onto **all connected devices at once**:

### macOS / Linux
```bash
./install-all-devices.sh LanLink-debug.apk
```

### Windows (PowerShell)
```powershell
.\install-all-devices.ps1 -ApkPath .\LanLink-debug.apk
```

## Build from Source
```bash
gradle assembleDebug testDebugUnitTest
```
