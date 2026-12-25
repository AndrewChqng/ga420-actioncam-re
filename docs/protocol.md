# Protocol Findings

## Network & Port Scan

When connected to AP `ActionCam_395568`, the camera acts as gateway `192.168.1.1`.

Scanning TCP ports `1–1024` plus common streaming/camera ports (`1900`, `2000`, `3000`, `3333`, `4000`, `5000`, `5001`, `5555`, `6000`, `6666`, `6667`, `7000`, `7777`, `7878`, `8000–8001`, `8080–8082`, `8088`, `8090`, `8192`, `8554`, `8888`, `9000–9001`, `9999–10001`, `12345`, `15740–15742`, `16000`, `20000`, `30000`, `32000`, `40000`, `49152`, `50000`, `55555`, `60000`) found only:

- **TCP `554`** — RTSP live preview server
- **TCP `15740`** — PTP/IP control, events, and file operations

Port `21` (FTP) is **not** open on this camera.

---

## 1. PTP/IP Control & Events (TCP `192.168.1.1:15740`)

### Handshake (Confirmed Live)

Standard PTP/IP two-socket model (command + event channels), implemented in `libcontrol.so` (`Libptp2Client` / `libptp2`):

1. **Command channel (`Init_Command_Request`, type `1`)**:
   - Client sends `uint32 len`, `uint32 type=1`, 16-byte client GUID, UTF-16LE friendly name (null-terminated), `uint32 proto_ver=0x00010000`.
   - Camera responded (`36` bytes) with **`Init_Command_Ack` (type `2`)**:
     - `conn_num = 0`
     - `camera_guid = 0c0102030405060708090a0b0c0d0e0f`
     - `friendly_name = ""`
     - `proto_ver = 0x00010000`
2. **Event channel (`Init_Event_Request`, type `3`)**:
   - Second TCP socket to port `15740` carrying `conn_num` to receive asynchronous events (capture done, SD card state, battery, recording status, stream errors, etc.).

### Session State Caveat

A second rapid connection attempt (after closing the first command socket without cleanly closing the session or opening the event socket) returned:

- `Init_Fail` (type `5`), `reason = 3` on both command and event attempts.

Cleanly tearing down sessions (or waiting for camera session timeout) is required before reconnecting.

### `GetDeviceInfo` (`0x1001`) & `OpenSession` (`0x1002`) — Confirmed Live

Clean two-socket session (`Init_Command_Request` + `Init_Event_Request`) succeeded with `OpenSession` = `0x2001` and `CloseSession` = `0x2001`:

- `StandardVersion`: `100`
- `VendorExtensionID`: `0x00000000` (`ver=0`, `desc=""`)
- `Manufacturer`, `Model`, `Firmware`, `Serial`: all empty (`""`, UTF-16LE null length `1`)
- **Supported Operations (28):**
  - Standard/MTP: `0x1001` (`GetDeviceInfo`), `0x1002` (`OpenSession`), `0x1003` (`CloseSession`), `0x1004` (`GetStorageIDs`), `0x1005` (`GetStorageInfo`), `0x1006` (`GetNumObjects`), `0x1007` (`GetObjectHandles`), `0x1008` (`GetObjectInfo`), `0x1009` (`GetObject`), `0x100a` (`GetThumb`), `0x100b` (`DeleteObject`), `0x100c` (`SendObjectInfo`), `0x100d` (`SendObject`), `0x100e` (`InitiateCapture`), `0x100f` (`FormatStore`), `0x1012` (`ResetDevice`), `0x1014` (`GetDevicePropDesc`), `0x1015` (`GetDevicePropValue`), `0x1016` (`SetDevicePropValue`), `0x101b` (`GetPartialObject`), `0x9801`, `0x9802`, `0x9803`, `0x9805`, `0x9812`
  - Vendor: `0x9601`, `0x9602`, `0x9614` (strings in `libcontrol.so` link `0x9614` with `get device all prop desc` / `Enc verify`)
- **Supported Events (9):** `0x4002`, `0x4003`, `0x4004`, `0x4005`, `0x4006`, `0x4008`, `0x4009`, `0x400d`, `0xc601`
- **Supported Capture Formats (1):** `0x3801`
- **Supported Image Formats (9):** `0x3000`, `0x3001`, `0x3006`, `0x3008`, `0x300a`, `0x300d`, `0x3801`, `0xb802`, `0xb982`
- **Supported Device Properties (56):** `0xd407`, `0xd406`, `0x5001`, `0x5004`, `0x5015`, `0xd606`, `0xd607`, `0xd609`, `0xd615`, `0xd616`, `0x5005`, `0x5007`, `0x500a`, `0x500b`, `0x500c`, `0x500e`, `0x500f`, `0x5010`, `0x5013`, `0x5018`, `0x501a`, `0xd603`, `0xd604`, `0xd613`, `0x500d`, `0x5012`, `0x501b`, `0xd610`, `0x501e`, `0x501f`, `0xd700`, `0xd704`, `0xd720`, `0xd723`, `0xd724`, `0xd725`, `0xd726`, `0xd727`, `0xd75f`, `0xd7ab`, `0xd7ac`, `0xd7ad`, `0xd7ae`, `0xd7f0`, `0xd7fc`, `0xd7fd`, `0xd7fe`, `0xd7ff`, `0xd801`, `0xd83e`, `0xd83f`, `0xd303`, `0xd220`, `0x5003`, `0xd605`, `0x5011`

### Sample Live Property Values (`GetDevicePropValue` / `0x1015`)

| Property | Raw / Decoded Value | Notes |
| --- | --- | --- |
| `0x5001` | `0xff` | Battery level (unreported / USB-powered?) |
| `0x5011` | `"20261225T212511.0"` | Camera clock (UTC+1 at capture time) |
| `0xd406` | `0x010000` | MTP Session Initiator / state |
| `0xd407` | `0x00000001` | Perceived device type |
| `0xd605` | `"1920x1080 60"` | Configured video resolution/FPS string |
| `0xd700` | `7` (`0x00000007`) | Camera mode |
| `0xd7ae` | `30` (`0x0000001e`) | Streaming FPS / HEVC capability |
| `0xd801` | `"G:\\SPHOST.BRN"` | Firmware burn image path (Sunplus/iCatchTek `SPHOST.BRN`) |
| `0xd83e` | `"G:\\SPHOST.BRN"` | Same `SPHOST.BRN` firmware update path |

`GetStorageIDs` (`0x1004`) returned `00000000` (no SD card mounted during test).

### Firmware Extraction / Update Capability

- **No firmware read/dump/backup command** is exposed over Wi-Fi (neither via the 28 PTP/IP ops nor RTSP).
- `libcontrol.so` only exposes **one-way** update APIs (`updateFw`, `notifyUpdateFw`) plus `getCameraFWVersion`.
- Properties `0xd801`/`0xd83e` (`G:\SPHOST.BRN`) identify the camera as using the **Sunplus / iCatchTek `SPHOST.BRN`** firmware update image convention.
- To obtain the actual firmware image without exploiting the device, either source the vendor's `SPHOST.BRN` update package or read the internal SPI flash chip directly with a hardware programmer.

### iCatch Vendor Initialization & Properties

Observed in `libcontrol.so` strings/symbols (not yet exercised live):

- `Ptp2CameraControl::ptpip_iCatch_device_verify()`
  - Sets property `0xD617` (`0xD617 set begin.` / `iCatch Device Verify Failed at 0xd617 set.`)
  - Runs encrypted verification (`iCatch Device Verify Failed at Enc vierfy!` / `Device -> APP verify OK`)
  - Sets camera date/time (`iCatch Device Vierfy Failed at timeDate set.` / `timeDate: %s`)
- Known vendor device property IDs:
  - `0xD700` — camera mode (`get camera mode from 0xD700`)
  - `0xD7AE` — FPS / HEVC capability (`FW cannot support 0xD7AE(get fps/hevc)`)
- Known file download symbol: `Ptp2CameraControl::ptpip_download_to_file_handle(unsigned int, int, const char*)`
- Unused FTP fallback code exists in `libcontrol.so` (`ftplib`, `__connect_to_icatch_cam_using_ftp`, `__ftp_get_file`).

---

## 2. RTSP Live Preview (TCP `192.168.1.1:554`)

Handled by an embedded RTSP client (`com::icatch::live::RTSPClient`) in `libpanorama_vr.so`.

### `OPTIONS` Response (Live)

Request: `OPTIONS rtsp://192.168.1.1:554/ RTSP/1.0`

```text
RTSP/1.0 200 OK
CSeq: 1
Date: 2012/1/1
Public: OPTIONS, DESCRIBE, SETUP, TEARDOWN, PLAY, PAUSE, GET_PARAMETER, SET_PARAMETER
```

### URL Patterns (from APK)

Constructed by `ICatchH264StreamParam.getCmdLineParam()` and `ICatchJPEGStreamParam.getCmdLineParam()`:

- `rtsp://192.168.1.1:554/H264?W=<width>&H=<height>&FPS=<fps>&BR=<bitRate>`
- `rtsp://192.168.1.1:554/MJPG?W=<width>&H=<height>&FPS=<fps>&BR=<bitRate>`
- Hardcoded string also present in `classes*.dex`: `MJPG?W=640&H=360&Q=50&BR=5000000`

### `DESCRIBE` Response (Live)

Request: `DESCRIBE rtsp://192.168.1.1:554/MJPG?W=640&H=480&Q=50 RTSP/1.0`

```text
RTSP/1.0 200 OK
CSeq: 2
Date: 2012/1/1
Content-Base: rtsp://192.168.1.1/MJPG?W=640&H=480&Q=50/
Content-Type: application/sdp
Content-Length: 461

v=0
o=- 558253819 1 IN IP4 192.168.1.1
s=H.264 Video. Streamed by iCatchTek.
i=H264
t=0 0
a=tool:iCatchTek
a=type:broadcast
a=control:*
a=range:npt=0-
a=x-qt-text-nam:H.264 Video. Streamed by iCatchTek.
a=x-qt-text-inf:H264
m=video 0 RTP/AVP 96
c=IN IP4 0.0.0.0
b=AS:98304
a=rtpmap:96 H264/90000
a=fmtp:96 packetization-mode=1;profile-level-id=640028;sprop-parameter-sets=Z2QAKKy0BQF/ywgAAH0AAB1MBCA=,aO44sA==
a=framerate:30.0
a=control:track1
```

### Live Stream Behavior

- Works **without** initiating a PTP/IP session first.
- Requesting `/MJPG?W=640&H=480&Q=50`, `/H264?W=640&H=360&FPS=30&BR=5000000`, and `/H264?W=1280&H=720&FPS=30&BR=5000000` all return `h264`, `640x360`, `30/1` fps via `ffprobe -rtsp_transport tcp`.
- `mpv` playback observations:
  - Decodes smoothly with VAAPI (`VO: [gpu-next] 640x360 vaapi[nv12]`).
  - Logs `No video PTS! Making something up. Using 30.000000 FPS.` and `Invalid video timestamp: 0.033000 -> 0.033000` (harmless; `--profile=low-latency --untimed` handles it cleanly).
