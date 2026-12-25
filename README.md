# iCatchTek Action Camera (`ActionCam_395568`) Research Notes

Reverse-engineering notes and verified protocol documentation for an iCatchTek-based Wi-Fi action camera controlled by **iSmart DV2** (`com.icatchtek.app.ismartdv2`, `V1.2.4`).

## Target Summary

| Item | Value |
| --- | --- |
| Camera Wi-Fi SSID | `ActionCam_395568` |
| Camera Model / Firmware | `GA420` / `V3.1.0.4-B` (`G:\SPHOST.BRN`) |
| Camera IP / Gateway | `192.168.1.1` (`/24`, client assigned `192.168.1.10`) |
| Open TCP Ports | `554` (RTSP), `15740` (PTP/IP) |
| Companion Android App | `com.icatchtek.app.ismartdv2` (`V1.2.4`, `versionCode=37`) |
| Camera SDK Stack | iCatchTek (`libcontrol.so`, `libreliant.so`, `libpanorama_vr.so`) |

## Quick Start: Live Feed Window

No PTP/IP handshake is required to view the RTSP live stream:

```bash
mpv --profile=low-latency --untimed --no-cache --hwdec=auto \
  --demuxer-lavf-o=rtsp_transport=tcp --title="ActionCam Live Feed" \
  "rtsp://192.168.1.1:554/H264?W=640&H=360&FPS=30&BR=5000000"
```

Verified stream properties (`ffprobe`): `h264`, `640x360`, `30/1` fps (VAAPI hardware decode works on Linux via `gpu-next`).

## Documentation Index

- [docs/protocol.md](docs/protocol.md) — Network scan, PTP/IP handshake & vendor init, RTSP endpoints, SDP, and playback observations.
- [docs/ga420-properties.md](docs/ga420-properties.md) — Live PTP/IP dump of all 56 properties, 28 opcodes, and 9 events on `GA420` (`V3.1.0.4-B`).
- [docs/apk-analysis.md](docs/apk-analysis.md) — `com.icatchtek.app.ismartdv2` native libraries, permissions, and key DEX classes.
- [docs/open-questions.md](docs/open-questions.md) — Unverified details and next steps to investigate.

## Android App (`android/`)

Open-source Kotlin reimplementation (`com.andrewchqng.actioncam`) with:

- **Dynamic Settings** over PTP/IP (`15740/TCP`, Wi-Fi network-bound) — loads every property descriptor and allowed option (`Enum`, `Range`, `String`, `RO`/`RW`) live from the camera, verifies writes via readback (warning on firmware clamping), and locks firmware path properties (`0xD801`/`0xD83E`) for safety.
- **Auto Clock Sync** — automatically syncs `0x5011` (`CAMERA_DATE`) from the phone's local clock on connect (toggleable) plus a manual **Sync** button.
- **Live Preview** — pure-Kotlin RTSP-over-TCP + RFC 6184 H.264 player feeding Android `MediaCodec` hardware decoding into an inline `SurfaceView` (`640x368 @ ~30 fps` verified on hardware, zero extra dependencies).
- **Files Browser** — lists camera SD card files (`GetObjectHandles`/`GetObjectInfo`), lazily loads and caches thumbnails (`GetThumb`), streams downloads directly to `MediaStore` (`DCIM/ActionCam` or `Downloads/ActionCam`) with progress bar, supports Save & Open (`ACTION_VIEW`) and confirmed delete (`DeleteObject`).

Build & install:

```bash
cd android
./gradlew assembleDebug
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

## Credits & Disclaimer

Documentation and analysis were assisted by **Antigravity** (Google DeepMind) through live network probing (`socket` scans, RTSP `OPTIONS`/`DESCRIBE`, `ffprobe`, `mpv`, read-only PTP/IP `Init_Command_Request`) and static inspection (`unzip`, `strings`, `nm`, `readelf`, `dexdump`) of the installed `com.icatchtek.app.ismartdv2` APK.

> **Disclaimer:** These notes are experimental reverse-engineering documentation generated with AI assistance. Findings reflect observed behavior on the specific camera/app build listed above and may differ across firmware or app versions. Use against your own hardware at your own risk.
