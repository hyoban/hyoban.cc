package cc.hyoban.moments.camera

import android.Manifest
import cc.hyoban.moments.footprints.BackgroundAllowances
import cc.hyoban.moments.res.*
import cc.hyoban.moments.ui.components.openAppSettings
import cc.hyoban.moments.ui.design.AppIcons
import cc.hyoban.moments.plugins.PhoneNeed

/** What the paired camera needs: reaching it to pair and take photos, and sending it the location. */
object CameraNeeds {
    val bluetooth = PhoneNeed(
        "camera_need_bluetooth", AppIcons.Bluetooth, Res.string.camera_need_bluetooth, Res.string.camera_need_bluetooth_off, Res.string.camera_allowed,
        asked = { listOf(Manifest.permission.BLUETOOTH_CONNECT) },
        check = { CameraLink.bluetoothAllowed(it) },
        opens = { it.openAppSettings() },
    )
    /** Joining the camera's Wi‑Fi and, from Android 17, reaching it on that network. */
    val wifi = PhoneNeed(
        "camera_need_wifi", AppIcons.Wifi, Res.string.permission_camera_wifi,
        listed = false,
        asked = { CameraLink.wifiPermissions.toList() },
        check = { CameraLink.wifiAllowed(it) },
        opens = { it.openAppSettings() },
    )
    /** Location, asked as it is paired. */
    val location = PhoneNeed(
        "camera_need_precise", AppIcons.Pin, Res.string.permission_camera_location,
        listed = false,
        asked = { listOf(Manifest.permission.ACCESS_FINE_LOCATION) },
        check = { CameraLink.locationAllowed(it) },
        opens = { it.openAppSettings() },
    )
    val backgroundLocation = PhoneNeed(
        "camera_need_location", AppIcons.Pin, Res.string.camera_need_location, Res.string.camera_need_location_off, Res.string.camera_allowed,
        asked = { listOf(Manifest.permission.ACCESS_BACKGROUND_LOCATION) },
        check = { CameraLink.backgroundLocationAllowed(it) },
        opens = { it.openAppSettings() },
    )
    val battery = PhoneNeed(
        "camera_need_battery", AppIcons.Refresh, Res.string.camera_need_battery, Res.string.camera_need_battery_off, Res.string.camera_allowed,
        check = { BackgroundAllowances.unrestrictedBattery(it) },
        opens = { BackgroundAllowances.requestUnrestrictedBattery(it) },
    )

    val all = listOf(bluetooth, wifi, location, backgroundLocation, battery)
}
