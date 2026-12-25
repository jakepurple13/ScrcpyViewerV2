package com.programmersbox.scrcpyviewer.emulator

/** A device to emulate. The values are what Google's `avdmanager` writes for the same [id]. */
data class DeviceProfile(
    val id: String,
    val name: String,
    val kind: AvdKind,
    val inches: String,
    val width: Int,
    val height: Int,
    val density: Int,
    val manufacturer: String,
    val heapMb: Int,
    val round: Boolean = false,
)

val deviceProfiles: List<DeviceProfile> = listOf(
    DeviceProfile("pixel_9", "Pixel 9", AvdKind.Phone, "6.3", 1080, 2424, 420, "Google", 228),
    DeviceProfile("pixel_9_pro", "Pixel 9 Pro", AvdKind.Phone, "6.3", 1280, 2856, 480, "Google", 256),
    DeviceProfile("pixel_9_pro_fold", "Pixel 9 Pro Fold", AvdKind.Phone, "8.0", 2076, 2152, 390, "Google", 288),
    DeviceProfile("pixel_8a", "Pixel 8a", AvdKind.Phone, "6.1", 1080, 2400, 420, "Google", 228),
    DeviceProfile("medium_phone", "Medium phone", AvdKind.Phone, "6.4", 1080, 2400, 420, "Generic", 228),
    DeviceProfile("small_phone", "Small phone", AvdKind.Phone, "4.7", 720, 1280, 320, "Generic", 80),
    DeviceProfile("pixel_tablet", "Pixel Tablet", AvdKind.Tablet, "11.0", 2560, 1600, 320, "Google", 192),
    DeviceProfile("medium_tablet", "Medium tablet", AvdKind.Tablet, "10.1", 2560, 1600, 320, "Generic", 192),
    DeviceProfile("wearos_large_round", "Large round watch", AvdKind.Watch, "1.4", 454, 454, 320, "Google", 48, round = true),
    DeviceProfile("wearos_small_round", "Small round watch", AvdKind.Watch, "1.2", 384, 384, 320, "Google", 48, round = true),
    DeviceProfile("tv_1080p", "TV 1080p", AvdKind.Tv, "55", 1920, 1080, 320, "Google", 128),
    DeviceProfile("tv_4k", "TV 4K", AvdKind.Tv, "55", 3840, 2160, 640, "Google", 512),
)
