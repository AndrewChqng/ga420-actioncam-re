# GA420 Live PTP/IP Device Dump

Captured live over `192.168.1.1:15740` using a read-only PTP/IP session (`Init_Command_Request` → `Init_Event_Request` → `GetDeviceInfo` → `OpenSession` → `GetStorageIDs` → `GetDevicePropDesc` → `CloseSession`). No `ptpip_iCatch_device_verify` handshake was required for reads.

## Device Identity

| Field | Value |
| --- | --- |
| Product Name (`0x501e`) | `GA420` |
| Firmware Version (`0x501f`) | `V3.1.0.4-B` |
| Firmware Image Path (`0xd801`, `0xd83e`) | `G:\SPHOST.BRN` (Sunplus/iCatch) |
| Camera Clock (`0x5011`) | `20261225T213326.0` (matches phone local UTC+1 time, ~4s drift observed before auto-sync) |
| Storage IDs (`0x1004`) | Empty (`0` — no SD card detected during probe) |
| `GetDeviceInfo` strings | Manufacturer/Model/Firmware/Serial all empty; `VendorExtId=0x00000000` |

## Supported Opcodes (28)

Standard PTP: `0x1001`–`0x100f`, `0x1012`, `0x1014`, `0x1015`, `0x1016`, `0x101b`

Vendor / MTP: `0x9601`, `0x9602`, `0x9614`, `0x9801`, `0x9802`, `0x9803`, `0x9805`, `0x9812`

## Supported Events (9)

`0x4002`, `0x4003`, `0x4004`, `0x4005`, `0x4006`, `0x4008`, `0x4009`, `0x400d`, `0xc601`

## Supported Properties (56)

Mappings come from `com.icatch.mobilecam.data.PropertyId.PropertyId`, `ICatchCamProperty`, `ICatchCam*` enums, and standard PTP 1.0 where noted. Unmapped vendor IDs are marked `—`.

| ID | Access | Name / Source | Current | Default | Allowed Values / Range |
| --- | --- | --- | --- | --- | --- |
| `0x5001` | RO | Battery Level (`ICH_CAM_CAP_BATTERY_LEVEL`) | `255` | `100` | `[0, 33, 33, 66, 100, 255]` (`255` = external/full) |
| `0x5003` | RW | Photo Size (`IMAGE_SIZE`) | `5664x4248` | `5664x4248` | `5664x4248`, `5120x3840`, `4640x3480`, `4320x3240`, `3648x2736`, `3264x2448`, `2592x1944`, `1600x1200` |
| `0x5004` | RW | Compression / Quality (PTP) | `5` | `5` | `[5, 8, 12]` |
| `0x5005` | RW | White Balance (`WHITE_BALANCE`) | `1` (Auto) | `1` | `1=Auto, 2=Daylight, 3=Cloudy, 4=Fluorescent, 5=Tungsten` |
| `0x5007` | RW | Focal Length (PTP) | `280` | `280` | `[280, 560]` |
| `0x500a` | — | Focus Mode (PTP) | `rc=0x2002` | — | — |
| `0x500b` | RW | Exposure Metering Mode (PTP) | `1` | `1` | `[1, 2, 3]` |
| `0x500c` | — | Flash Mode (PTP) | `rc=0x2002` | — | — |
| `0x500d` | RO | Exposure Time (PTP) | `10000` | `40` | `range=[1..65535 step 10000]` |
| `0x500e` | RO | Exposure Program Mode (PTP) | `2` | `2` | `[1, 2, 4, 7, 49153, 49154, 49155]` |
| `0x500f` | RW | Exposure Index / ISO (PTP) | `0` (Auto) | `0` | `[0, 100, 200, 400, 800, 1600, 3200]` |
| `0x5010` | RW | Exposure Bias / EV (PTP) | `0` | `0` | `[-2000, -1000, 0, 1000, 2000]` (-2.0 to +2.0 EV) |
| `0x5011` | RW | Camera Date/Time (`CAMERA_DATE`) | `20261225T213326.0` | same | String |
| `0x5012` | RW | Self-Timer (`CAPTURE_DELAY`) | `0` | `0` | `0=Off, 2000=2s, 5000=5s, 10000=10s` |
| `0x5013` | RW | Still Capture Mode (PTP) | `1` | `1` | `[1, 2]` |
| `0x5015` | RW | Effect Mode (PTP) | `2` | `1` | `[1, 2, 3]` |
| `0x5018` | RW | Burst Number (`BURST_NUMBER`) | `1` (Off) | `1` | `1=Off, 2=3, 5=7, 6=15, 7=30` |
| `0x501a` | RW | Still Time-Lapse Duration | `65535` (Unlmt) | `0` | `[65535, 5, 10, 15, 20, 30, 60]` |
| `0x501b` | RW | Still Time-Lapse Interval (`ICH_CAM_CAP_TIMELAPSE_STILL`) | `0` | `0` | `[0, 1, 3, 5, 10, 30, 60]` |
| `0x501e` | RO | Product Name (`ICH_CAM_CAP_PRODUCT_NAME`) | `GA420` | `GA420` | String |
| `0x501f` | RO | Firmware Version (`ICH_CAM_CAP_FW_VERSION`) | `V3.1.0.4-B` | `V3.1.0.4-B` | String |
| `0xd220` | RO | — | `0` | `0` | `range=[0..1 step 0]` |
| `0xd303` | RO | — | `1` | `1` | — |
| `0xd406` | RW | — (MTP Session Initiator Info) | `""` | `""` | String |
| `0xd407` | RO | — (MTP Perceived Device Type) | `1` | `1` | — |
| `0xd603` | RW | — | `1` | `1` | `[1, 2, 3, 4, 5]` |
| `0xd604` | RW | — (matches `ICatchCamMode` values) | `1` | `1` | `[1, 17, 2, 3, 4, 5, 6, 7, 8, 9, 10]` |
| `0xd605` | RW | Video Size (`VIDEO_SIZE`) | `1920x1080 60` | `3840x2160 60` | `3840x2160 60/30`, `2704x1520 60/30`, `1920x1080 120/60/30`, `1280x720 240/120/60` |
| `0xd606` | RW | Light Frequency (`LIGHT_FREQUENCY`) | `0` (50Hz) | `2` | `0=50Hz, 1=60Hz, 2=Auto` |
| `0xd607` | RW | Date Stamp (`DATE_STAMP`) | `1` (Off) | `1` | `1=Off, 2=Date, 3=Date+Time` |
| `0xd609` | RO | — | `4` | `4` | `[1, 2, 3, 4]` |
| `0xd610` | RO | — | `0` | `0` | `range=[1..4294967295 step 1]` |
| `0xd613` | RO | — | `258` | `258` | `range=[0..65535 step 1]` |
| `0xd615` | RW | Slow Motion (`SLOW_MOTION`) | `0` | `0` | `[0, 1]` |
| `0xd616` | RO | — | `40` | `40` | `[40]` |
| `0xd700` | RO | Camera Mode (`get camera mode from 0xD700`) | `7` | `3` | `[1, 3, 7]` |
| `0xd704` | RO | — | `1` | `1` | `[1, 0]` |
| `0xd720` | RW | Screen Saver (`SCREEN_SAVER`) | `60` | `0` | `[0, 60, 180, 300]` s (values outside enum like `5`/`10`/`15`/`30` silently clamp to `0`) |
| `0xd723` | RW | Exposure Compensation (`EXPOSURE_COMPENSATION`) | `0` | `0` | `[0x80000002, 0x80000001, 0, 1, 2]` (sign-bit encoded `-2..+2`) |
| `0xd724` | RW | Image Stabilization / EIS (`IMAGE_STABILIZATION`) | `0` | `0` | `[0, 1]` |
| `0xd725` | RW | Video File Length / Loop (`VIDEO_FILE_LENGTH`) | `0` | `0` | `[0, 60, 180, 300]` s |
| `0xd726` | RW | Fast Motion Movie (`FAST_MOTION_MOVIE`) | `0` | `0` | `[0, 2, 4, 6, 10, 15]` |
| `0xd727` | RW | Wind Noise Reduction (`WIND_NOISE_REDUCTION`) | `0` | `0` | `[0, 1]` |
| `0xd75f` | RW | — | `1` | `1` | `[0, 1]` |
| `0xd7ab` | RW | — (stream profile/codec packed?) | `335636492` (`0x1401680c`) | same | 10-entry enum (matches 10 video sizes) |
| `0xd7ac` | RW | — | `1` | `1` | `range=[0..335636492 step 1]` |
| `0xd7ad` | RW | — | `1` | `1` | `range=[0..335636492 step 1]` |
| `0xd7ae` | RW | Stream FPS / HEVC (`FW cannot support 0xD7AE(get fps/hevc)`) | `30` | `30` | 10-entry enum (all `30`, matches 10 video sizes) |
| `0xd7f0` | RO | — | `1` | `1` | `[1, 0]` |
| `0xd7fc` | RW | Video Size Flow (`VIDEO_SIZE_FLOW`) | `1` | `1` | `[0, 1]` |
| `0xd7fd` | RW | Video Recording Time (`VIDEO_RECORDING_TIME`) | `0` | `0` | `range=[0..30 step 0xffffffff]` |
| `0xd7fe` | RO | — | `204` | `100` | `range=[0..600 step 1]` |
| `0xd7ff` | RW | Support Preview (`SUPPORT_PREVIEW`) | `1` | `1` | `[0, 1]` |
| `0xd801` | RO | Firmware Path | `G:\SPHOST.BRN` | same | String |
| `0xd83e` | RW | Firmware Path (writable — do not touch casually) | `G:\SPHOST.BRN` | same | String |
| `0xd83f` | — | — | `rc=0x2002` | — | — |

## Write Behavior (`SetDevicePropValue`, `0x1016`)

Tested live on `0xd720` (`SCREEN_SAVER`) **without** running `ptpip_iCatch_device_verify()` (`0xD617`):

- Writes **succeed** (`rc=0x2001`) directly after `OpenSession`.
- Firmware strictly enforces the enum `[0, 60, 180, 300]` on `0xd720`:
  - `30`, `15`, `10`, `5` → returns `0x2001`, but readback is `0` (Off)
  - `180` → returns `0x2001`, readback is `180`
  - `60` → restored cleanly (first attempt timed out waiting for `Cmd_Response`, but the write still applied)

## Not Advertised by GA420

Present in `PropertyId.java` but absent from the GA420's live `Props (56)` list:

- `0xd721` (`AUTO_POWER_OFF`)
- `0xd722` (`POWER_ON_AUTO_RECORD`)
- `0xd614` (`UP_SIDE`)
- `0xd834`–`0xd83d` (Wi-Fi SSID / password / STA mode properties)
