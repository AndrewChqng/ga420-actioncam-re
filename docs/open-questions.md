# Open Questions & Next Steps

- [x] Run PTP/IP `OpenSession` + `GetDeviceInfo` (`0x1001`) cleanly (proper event socket + `CloseSession` on exit) to capture exact identity and supported ops/events/properties (see [ga420-properties.md](ga420-properties.md)).
- [x] Test whether `SetDevicePropValue` (`0x1016`) works without `ptpip_iCatch_device_verify()` (`0xD617`) — confirmed working on `0xd720` (`SCREEN_SAVER`), see [ga420-properties.md](ga420-properties.md).
- [ ] Reverse-engineer `Ptp2CameraControl::ptpip_iCatch_device_verify()` in `libcontrol.so` (property `0xD617`, `Enc verify` handshake, `timeDate` format).
- [ ] Document how `ICatchCameraProperty.setStreamingInfo` / `0xd7ab`–`0xd7ae` change RTSP stream resolution, FPS, or codec (e.g., whether `1280x720` or `H.265`/`HEVC` can be activated via PTP/IP).
- [ ] Test UDP vs TCP transport on RTSP `554`, and check whether audio track exists during active recording or other modes.
- [ ] Map PTP/IP vendor opcodes & properties for shutter capture, video recording start/stop, mode switching (`0xD700`), battery level, and SD card status.
- [ ] Document file listing (`GetObjectHandles` / `GetObjectInfo`), thumbnails (`GetThumb`), and full file download (`ptpip_download_to_file_handle` / `GetObject` / `GetPartialObject`).
- [ ] Capture traffic (or Frida/logcat from phone) during a real iSmart DV2 session to confirm exact packet sequence.
- [ ] Confirm whether UDP discovery/multicast (`CoreMulticast` / `startDeviceScan`) is used by the app before connecting to `192.168.1.1`.
