# Open Questions & Next Steps

- [x] Run PTP/IP `OpenSession` + `GetDeviceInfo` (`0x1001`) cleanly — confirmed empty string fields, 28 ops, 9 events, 56 props, and `G:\SPHOST.BRN` firmware path (`0xd801`/`0xd83e`).
- [ ] Reverse-engineer `Ptp2CameraControl::ptpip_iCatch_device_verify()` in `libcontrol.so` (property `0xD617`, `0x9614` / `Enc verify` handshake, `timeDate` format).
- [ ] Identify exact meaning of remaining vendor ops (`0x9601`, `0x9602`) and props (`0xd603`–`0xd83f`).
- [ ] Document how `ICatchCameraProperty.setStreamingInfo` / vendor properties change RTSP stream resolution, FPS, or codec (e.g., whether `1280x720` or `H.265`/`HEVC` can be activated via PTP/IP).
- [ ] Test UDP vs TCP transport on RTSP `554`, and check whether audio track exists during active recording or other modes.
- [ ] Map PTP/IP vendor opcodes & properties for shutter capture, video recording start/stop, mode switching (`0xD700`), battery level, and SD card status.
- [ ] Document file listing (`GetObjectHandles` / `GetObjectInfo`), thumbnails (`GetThumb`), and full file download (`ptpip_download_to_file_handle` / `GetObject` / `GetPartialObject`).
- [ ] Capture traffic (or Frida/logcat from phone) during a real iSmart DV2 session to confirm exact packet sequence.
- [ ] Confirm whether UDP discovery/multicast (`CoreMulticast` / `startDeviceScan`) is used by the app before connecting to `192.168.1.1`.
