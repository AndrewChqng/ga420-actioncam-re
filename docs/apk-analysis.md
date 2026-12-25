# APK Static Analysis (`com.icatchtek.app.ismartdv2`)

- **Package:** `com.icatchtek.app.ismartdv2`
- **Version:** `V1.2.4` (`versionCode=37`)
- **SDK Levels:** `minSdk=27`, `targetSdk=34`
- **Format:** Single `base.apk` (`75,791,129` bytes, 4 DEX files: `classes.dex`–`classes4.dex`)

## Relevant Permissions

- `INTERNET`
- `ACCESS_NETWORK_STATE`, `CHANGE_NETWORK_STATE`
- `ACCESS_WIFI_STATE`, `CHANGE_WIFI_STATE`, `CHANGE_WIFI_MULTICAST_STATE`
- `ACCESS_LOCAL_NETWORK` (granted)
- `ACCESS_FINE_LOCATION`, `ACCESS_COARSE_LOCATION` (granted)
- `BLUETOOTH_SCAN`, `BLUETOOTH_CONNECT` (denied / unused for Wi-Fi connection)

## Native Libraries (`lib/arm64-v8a/` & `lib/armeabi-v7a/`)

| Library | Role |
| --- | --- |
| `libcontrol.so` | iCatchTek camera control SDK: `ICatchCameraSession_net`, `Libptp2Client`, `Ptp2CameraControl`, PTP/IP client, event dispatching, FTP fallback (`ftplib`) |
| `libreliant.so` | Shared types/helpers (`ICatchFile`, logging, transport interfaces) |
| `libpanorama_vr.so` | Live streaming & rendering; embeds `com::icatch::live::RTSPClient` (live555-style), H.264/HEVC/JPEG decoders, RTMP push |
| `libdepth_net_transport.so` | Separate `DepthNetTransport` / `ToFSingleStream` transport (not used for standard Wi-Fi action cam) |
| `libusb_transport.so` | USB/UVC/SCSI transports (`ICatchUVCBulkTransport`, `ICatchUVCIsoTransport`, `ICatchUsbScsiTransport`) |
| `libc++_shared.so`, `libBugly*.so` | C++ runtime and crash reporting |

## Key Java / DEX Classes

- `com.icatch.mobilecam.MyCamera.CommandSession`
  - `prepareSession(ICatchITransport)`: calls `ICatchCameraSession.getCameraConfig(transport).enablePTPIP()`, creates session via `ICatchCameraSession.createSession()`, configures connection check params, then calls `session.prepareSession(transport)`.
  - `checkWifiConnection()`: calls `session.checkConnection()`.
- `com.icatchtek.reliant.customer.transport.ICatchINETTransport` — IP transport wrapper passed into `prepareSession`.
- `com.icatchtek.reliant.customer.type.ICatchH264StreamParam` — builds `H264?W=<w>&H=<h>&FPS=<fps>&BR=<br>`.
- `com.icatchtek.reliant.customer.type.ICatchJPEGStreamParam` — builds `MJPG?W=<w>&H=<h>&FPS=<fps>&BR=<br>`.
- `com.icatch.mobilecam.Function.SDKEvent` — listeners for battery, SD card, capture start/done, file added/download, video on/off, stream status/error, firmware update, time-lapse stop.
- `com.icatch.mobilecam.SdkApi.*` — `CameraAction`, `CameraProperties`, `CameraState`, `CameraFixedInfo`, `FileOperation`, `StreamProvider`, `StreamStablization`.

## Native Symbols of Interest (`libcontrol.so`)

- `Java_com_icatchtek_control_core_jni_JCameraConfig_enablePTPIP` / `disablePTPIP`
- `Java_com_icatchtek_control_core_jni_JCameraConfig_enableSocketIO` / `disableSocketIO`
- `Java_com_icatchtek_control_core_jni_JCameraSession_prepareSessionNET`
- `ICatchCameraSession_net::setupPTPIPConnection()`
- `Ptp2CameraControl::ptpip_get_device_info(_ObjDeviceInfo*)`
- `Ptp2CameraControl::ptpip_get_storage_info(unsigned int, _PTPStorageInfo*)`
- `Ptp2CameraControl::ptpip_iCatch_device_verify()`
- `Ptp2CameraControl::ptpip_download_to_file_handle(unsigned int, int, const char*)`
- `ptp_icatch_set_customer_operation`
