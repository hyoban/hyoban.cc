package cc.hyoban.moments.footprints

import android.Manifest
import cc.hyoban.moments.res.*
import cc.hyoban.moments.ui.components.openAppSettings
import cc.hyoban.moments.ui.design.AppIcons
import cc.hyoban.moments.plugins.PhoneNeed

private fun notificationPermissions(): List<String> = listOf(Manifest.permission.POST_NOTIFICATIONS)

/** What recording footprints needs, in the order its 需要 group lists what is missing. */
object FootprintNeeds {
    /** Precise location, asked with notifications as recording first starts. */
    val location = PhoneNeed(
        "footprints_needs_precise", AppIcons.Locate, Res.string.footprints_needs_location, Res.string.footprints_permission_needed,
        listed = false,
        asked = { listOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION) },
        check = { RecordingService.hasPreciseLocation(it) },
        opens = { it.openAppSettings() },
    )
    val notifications = PhoneNeed(
        "footprints_needs_notifications", AppIcons.Bell, Res.string.onboarding_notifications, Res.string.footprints_needs_notifications,
        asked = ::notificationPermissions,
        check = { BackgroundAllowances.notifications(it) },
        opens = { BackgroundAllowances.openNotifications(it) },
    )
    val live = PhoneNeed(
        "footprints_needs_live", AppIcons.Stream, Res.string.footprints_needs_live, Res.string.footprints_needs_live_note,
        check = { BackgroundAllowances.liveUpdates(it) },
        opens = { BackgroundAllowances.openLiveUpdates(it) },
    )
    val battery = PhoneNeed(
        "footprints_needs_battery", AppIcons.BatteryCharging, Res.string.footprints_needs_battery, Res.string.footprints_needs_battery_note,
        check = { BackgroundAllowances.unrestrictedBattery(it) },
        opens = { BackgroundAllowances.requestUnrestrictedBattery(it) },
    )
    /** 始终允许, only the system's settings give; needed once precise location is. */
    val background = PhoneNeed(
        "footprints_needs_location", AppIcons.Locate, Res.string.footprints_needs_location, Res.string.footprints_needs_location_note,
        asked = { listOf(Manifest.permission.ACCESS_BACKGROUND_LOCATION) },
        needed = { RecordingService.hasPreciseLocation(it) },
        check = { it.granted(Manifest.permission.ACCESS_BACKGROUND_LOCATION) },
        opens = { it.openAppSettings() },
    )
    /** Body activity, for 活动识别增强 while it is on. */
    val activity = PhoneNeed(
        "footprints_needs_activity", AppIcons.Walk, Res.string.footprints_needs_activity, Res.string.footprints_needs_activity_note,
        asked = { listOf(Manifest.permission.ACTIVITY_RECOGNITION) },
        needed = { ActivityTransitions.enabled(it) },
        check = { ActivityTransitions.permitted(it) },
        opens = { it.openAppSettings() },
    )

    val all = listOf(location, notifications, live, battery, background, activity)
}
