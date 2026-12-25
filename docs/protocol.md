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
