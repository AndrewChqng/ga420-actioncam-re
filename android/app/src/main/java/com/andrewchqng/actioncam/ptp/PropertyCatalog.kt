package com.andrewchqng.actioncam.ptp

enum class PropCategory(val title: String) {
    DEVICE("Device Info"),
    VIDEO("Video & Audio"),
    PHOTO("Photo & Exposure"),
    SYSTEM("System"),
    OTHER("Other / Vendor"),
}

data class PropMeta(
    val name: String,
    val category: PropCategory,
    val lockedForSafety: Boolean = false,
    val description: String? = null,
)

object PropertyCatalog {
    const val PROP_BATTERY_LEVEL = 0x5001
    const val PROP_CAMERA_DATE = 0x5011
    const val PROP_PRODUCT_NAME = 0x501E
    const val PROP_FW_VERSION = 0x501F
    const val PROP_VIDEO_SIZE = 0xD605
    const val PROP_FW_PATH_RW = 0xD83E

    private val entries: Map<Int, PropMeta> = mapOf(
        // Device Info
        0x501E to PropMeta("Product Name", PropCategory.DEVICE),
        0x501F to PropMeta("Firmware Version", PropCategory.DEVICE),
        0x5001 to PropMeta("Battery Level", PropCategory.DEVICE),
        0x5011 to PropMeta("Camera Date / Time", PropCategory.DEVICE, description = "Format: yyyyMMdd'T'HHmmss.0"),
        0xD700 to PropMeta("Camera Mode", PropCategory.DEVICE),
        0xD801 to PropMeta("Firmware Path (RO)", PropCategory.DEVICE, lockedForSafety = true),
        0xD83E to PropMeta(
            "Firmware Path (Locked)",
            PropCategory.DEVICE,
            lockedForSafety = true,
            description = "Writable on camera; locked to avoid bricking",
        ),

        // Video & Audio
        0xD605 to PropMeta("Video Size", PropCategory.VIDEO),
        0xD724 to PropMeta("Image Stabilization (EIS)", PropCategory.VIDEO),
        0xD615 to PropMeta("Slow Motion", PropCategory.VIDEO),
        0xD726 to PropMeta("Fast Motion Movie", PropCategory.VIDEO),
        0xD725 to PropMeta("Loop / File Length", PropCategory.VIDEO),
        0xD727 to PropMeta("Wind Noise Reduction", PropCategory.VIDEO),
        0xD606 to PropMeta("Light Frequency (Anti-Flicker)", PropCategory.VIDEO),
        0xD607 to PropMeta("Date Stamp", PropCategory.VIDEO),
        0xD7FC to PropMeta("Video Size Flow", PropCategory.VIDEO),
        0xD7FD to PropMeta("Video Recording Time", PropCategory.VIDEO),
        0xD7FF to PropMeta("Support Preview", PropCategory.VIDEO),
        0xD7AB to PropMeta("Stream Profile (packed)", PropCategory.VIDEO),
        0xD7AC to PropMeta("Stream Param A", PropCategory.VIDEO),
        0xD7AD to PropMeta("Stream Param B", PropCategory.VIDEO),
        0xD7AE to PropMeta("Stream FPS / HEVC", PropCategory.VIDEO),

        // Photo & Exposure
        0x5003 to PropMeta("Photo Size", PropCategory.PHOTO),
        0x5004 to PropMeta("Compression / JPEG Quality", PropCategory.PHOTO),
        0x5005 to PropMeta("White Balance", PropCategory.PHOTO),
        0x5007 to PropMeta("Focal Length (FOV Step)", PropCategory.PHOTO),
        0x500A to PropMeta("Focus Mode", PropCategory.PHOTO),
        0x500B to PropMeta("Exposure Metering Mode", PropCategory.PHOTO),
        0x500C to PropMeta("Flash Mode", PropCategory.PHOTO),
        0x500D to PropMeta("Exposure Time", PropCategory.PHOTO),
        0x500E to PropMeta("Exposure Program Mode", PropCategory.PHOTO),
        0x500F to PropMeta("ISO (Exposure Index)", PropCategory.PHOTO),
        0x5010 to PropMeta("Exposure Bias (EV)", PropCategory.PHOTO),
        0xD723 to PropMeta("Exposure Compensation (EV)", PropCategory.PHOTO),
        0x5012 to PropMeta("Self-Timer (Capture Delay)", PropCategory.PHOTO),
        0x5013 to PropMeta("Still Capture Mode", PropCategory.PHOTO),
        0x5015 to PropMeta("Effect Mode", PropCategory.PHOTO),
        0x5018 to PropMeta("Burst Number", PropCategory.PHOTO),
        0x501B to PropMeta("Time-Lapse Interval", PropCategory.PHOTO),
        0x501A to PropMeta("Time-Lapse Duration", PropCategory.PHOTO),

        // System
        0xD720 to PropMeta(
            "Screen Saver",
            PropCategory.SYSTEM,
            description = "GA420 firmware enforces enum values (clamps others to Off)",
        ),
        0xD721 to PropMeta("Auto Power Off", PropCategory.SYSTEM),
        0xD722 to PropMeta("Power-On Auto Record", PropCategory.SYSTEM),
        0xD614 to PropMeta("Upside Down / Flip", PropCategory.SYSTEM),
        0xD604 to PropMeta("Mode Select (ICatchCamMode)", PropCategory.SYSTEM),
        0xD406 to PropMeta("MTP Session Initiator Info", PropCategory.SYSTEM),
        0xD407 to PropMeta("MTP Perceived Device Type", PropCategory.SYSTEM),
    )

    fun metaFor(code: Int): PropMeta =
        entries[code] ?: PropMeta(name = "Property 0x%04X".format(code), category = PropCategory.OTHER)

    fun isSafetyLocked(code: Int): Boolean = entries[code]?.lockedForSafety == true

    fun formatValue(code: Int, value: PtpValue?): String {
        if (value == null) return "—"
        if (value !is PtpValue.IntVal) return value.rawDisplay()
        val v = value.value
        return when (code) {
            0x5001 -> if (v == 255L) "Charging / External (255)" else "$v%"
            0x5005 -> when (v.toInt()) {
                1 -> "Auto (1)"
                2 -> "Daylight (2)"
                3 -> "Cloudy (3)"
                4 -> "Fluorescent (4)"
                5 -> "Tungsten (5)"
                else -> v.toString()
            }
            0x500F -> if (v == 0L) "Auto (0)" else v.toString()
            0x5010 -> {
                val ev = v / 1000.0
                if (ev > 0) "+%.1f EV (%d)".format(ev, v) else "%.1f EV (%d)".format(ev, v)
            }
            0xD723 -> when (v) {
                0x80000002L -> "-2 EV (0x80000002)"
                0x80000001L -> "-1 EV (0x80000001)"
                0L -> "0 EV"
                1L -> "+1 EV (1)"
                2L -> "+2 EV (2)"
                else -> "0x%x".format(v)
            }
            0x5012 -> if (v == 0L) "Off (0)" else "${v / 1000}s ($v)"
            0x5018 -> when (v.toInt()) {
                0 -> "High Speed (0)"
                1 -> "Off (1)"
                2 -> "3 shots (2)"
                3 -> "5 shots (3)"
                4 -> "10 shots (4)"
                5 -> "7 shots (5)"
                6 -> "15 shots (6)"
                7 -> "30 shots (7)"
                else -> v.toString()
            }
            0x501A -> if (v == 65535L) "Unlimited (65535)" else if (v == 0L) "Off (0)" else "${v} min"
            0x501B -> if (v == 0L) "Off (0)" else "${v}s"
            0xD604 -> when (v.toInt()) {
                1 -> "VIDEO_OFF (1)"
                2 -> "SHARED (2)"
                3 -> "CAMERA (3)"
                4 -> "IDLE (4)"
                7 -> "TIMELAPSE_STILL (7)"
                8 -> "TIMELAPSE_VIDEO (8)"
                9 -> "TIMELAPSE_STILL_OFF (9)"
                10 -> "TIMELAPSE_VIDEO_OFF (10)"
                17 -> "VIDEO_ON (17)"
                else -> v.toString()
            }
            0xD606 -> when (v.toInt()) {
                0 -> "50 Hz (0)"
                1 -> "60 Hz (1)"
                2 -> "Auto (2)"
                else -> v.toString()
            }
            0xD607 -> when (v.toInt()) {
                1 -> "Off (1)"
                2 -> "Date (2)"
                3 -> "Date + Time (3)"
                else -> v.toString()
            }
            0xD615, 0xD724, 0xD727, 0xD7FC, 0xD7FF -> if (v == 0L) "Off (0)" else if (v == 1L) "On (1)" else v.toString()
            0xD720, 0xD725 -> if (v == 0L) "Off (0)" else if (v % 60L == 0L) "${v / 60} min ($v s)" else "${v}s"
            0xD726 -> if (v == 0L) "Off (0)" else "${v}x"
            0xD7AB -> "%d (0x%08x)".format(v, v)
            else -> v.toString()
        }
    }
}
