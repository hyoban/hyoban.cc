package cc.hyoban.moments.ui

import kotlinx.serialization.Serializable

// The app's pages, each as the route the navigation goes to it by, the same on every device.

@Serializable
object Feed

@Serializable
object Atlas

/** 相册 (40): the gallery, the paired camera and the NAS, looked through, and what is chosen written, shared, saved or deleted. */
@Serializable
object Album


@Serializable
data class Moment(val uid: String)

@Serializable
data class Viewer(val uid: String, val index: Int)

@Serializable
data class Trip(val id: String)

/** A trip's name, days and who sees it, to change, or with no [id] to make one, from [start] to [end] and named [title] when they're given. */
@Serializable
data class TripEdit(
    val id: String? = null,
    val start: String? = null,
    val end: String? = null,
    val title: String? = null,
    /** The check-ins a new trip from a 可能的旅程 runs between. */
    val from: String? = null,
    val to: String? = null,
)

/** A trip played back along its route. */
@Serializable
data class TripPlay(val id: String)

/** 和 AI 规划: the plan [id] talked over with the model set in 服务. */
@Serializable
data class TripPlanChat(val id: String)

/**
 * One day's Moments, by its `YYYY-MM-DD`, and the key of the card it grows out of: a calendar
 * day, a day's pill or a Moment's row for it. Opened from elsewhere, a menu, it slides in.
 */
@Serializable
data class Day(val date: String)

@Serializable
data class PlaceMoments(val id: String)

/** The 我 tab: the changes waiting to be published, the ledger's month and the settings, each a page under it. */
@Serializable
object Preferences

/** 站点与同步: the API and its token. */
@Serializable
object SyncSettings

/** 备份: where the phone backs up what is only its own. */
@Serializable
object BackupSettings

/** 服务: the NAS, the map's keys and the model, the other services the app talks to. */
@Serializable
object ServiceSettings

/** 更新: the app's own updates. */
@Serializable
object UpdateSettings

/** 致谢: the open-source projects the app learnt from. */
@Serializable
object Thanks

/** Signing in to Xiaohongshu's website, for planning with AI to search its notes; the phone's alone. */
@Serializable
object NoteSignIn

/** How footprints are recorded, a page under 我. */
@Serializable
object FootprintSettings

/** 步数: reading each day's steps from Health Connect, a page under 我. */
@Serializable
object StepsSettings

/** The physical side key and the action assigned to each gesture. */
@Serializable
object SideKeySettings

/** 相机: the paired a7C II, its location and what it needs. */
@Serializable
object CameraSettings

/** 相簿: the gallery's albums, each shown or hidden from 相册, 选照片 and 地图's photos. */
@Serializable
object GalleryAlbums

/** Who sees what by default: the Moments about tech and the books' new bills; the footprints stay on the phone. */
@Serializable
object Items

/** 家: where the map's 可能的旅程 count as home. */
@Serializable
object Homes

/** 对齐时间: records set to the time their photos or the footprints' stays say. */
@Serializable
object AlignTimes

/** 导入: Swarm, iCost and GPX files brought in, each where it belongs. */
@Serializable
object Imports

/**
 * 东西: the devices, the subscriptions and the car on one page, [kind] the one shown (devices,
 * subscriptions or car; none: the one looked at last), with the sheet of the thing [open] over it.
 */
@Serializable
data class Things(val kind: String? = null, val open: String? = null)

/** 纪念日: the days that matter, with the sheet of the one [open] over the page. */
@Serializable
data class Occasions(val open: String? = null)

/** 出行: every ride taken, as boarding passes. */
@Serializable
data object Rides

/** 出行's editor for a ride: [from] and [to] the records it runs between, none for a new one. */
@Serializable
data class RideEdit(val from: String? = null, val to: String? = null)

/** 从截图识别: rides read off screenshots of a travel app by the owner's model, checked before they are kept. */
@Serializable
data object RideImport

/**
 * A Moment to write, kept on the phone, with its parts or the part [alone] (a plugin's key, a bill) by itself; at a [stay] of the
 * footprints (`StayAt.encoded`), its time and place, kept as that stay's check-in when nothing is written;
 * into the plan of the trip [plan], planned, from its first day.
 */
@Serializable
data class NewMoment(val alone: String? = null, val stay: String? = null, val plan: String? = null)

/**
 * A stay of the footprints, from [start] to [end] in epoch milliseconds, at its middle: carried
 * in a route as one string, as the navigation takes no type of its own.
 */
data class StayAt(val start: Long, val end: Long, val latitude: Double, val longitude: Double) {
    val encoded get() = "$start,$end,$latitude,$longitude"

    companion object {
        fun of(encoded: String?): StayAt? = encoded?.split(',')?.takeIf { it.size == 4 }?.let { (start, end, latitude, longitude) ->
            runCatching { StayAt(start.toLong(), end.toLong(), latitude.toDouble(), longitude.toDouble()) }.getOrNull()
        }
    }
}

/** One of the phone's Moments, to change. */
@Serializable
data class EditMoment(val uid: String)

/**
 * A Moment to write, or one of [uid] to change, opened from the medium breakpoint on: a basic
 * dialog over the page it was opened from, as Material 3 keeps full-screen dialogs for compact
 * windows, where [NewMoment] and [EditMoment] are pages of their own.
 */
@Serializable
data class EditorDialog(val uid: String? = null, val alone: String? = null, val stay: String? = null, val plan: String? = null) : OverPage

/** A route drawn over the page under it, a dialog or a sheet; that page stays the one shown, with its tabs. */
interface OverPage

/** 添加纪念日: a new occasion's sheet. */
@Serializable
data object NewOccasion : OverPage

/** 添加设备: a new device's sheet. */
@Serializable
data object NewDevice : OverPage

/** 添加订阅: a new subscription's sheet. */
@Serializable
data object NewSubscription : OverPage

/** The changes kept on the phone, to look over and publish. */
@Serializable
object Changes

/** Searching the Moments. */
@Serializable
object Search

/** The ledger, opened from 我 on its [tab]: 0 the bills, 1 the sums, 2 the accounts. */
@Serializable
data class LedgerHome(val tab: Int = 0)

/** A bill to write, or one of [edit] to change; what a new one starts with, as [LedgerEntryArgs] has it. */
@Serializable
data class LedgerEntry(
    val edit: String? = null,
    val kind: String? = null,
    val related: String? = null,
    val moment: String? = null,
    val date: String? = null,
    val account: String? = null,
    /** A payment's, read by 自动记账: its cents, epoch milliseconds, note and category. */
    val amount: String? = null,
    val time: String? = null,
    val note: String? = null,
    val category: String? = null,
    /** When what it paid for ended, epoch milliseconds. */
    val end: String? = null,
)

/** One bill of the ledger. */
@Serializable
data class LedgerBill(val id: String)

/** One account of the ledger and its bills. */
@Serializable
data class LedgerAccount(val id: String)

/** An account to add, or one of [id] to change. */
@Serializable
data class LedgerAccountEdit(val id: String? = null)

/** The ledger's settings; with [import], its iCost import's file picker opened at once. */
@Serializable
data class LedgerSettings(val import: Boolean = false)

/** Bills picked as [LedgerFilter] has it. */
@Serializable
data class LedgerList(
    val title: String? = null,
    val book: String? = null,
    val account: String? = null,
    val category: String? = null,
    val categoryName: String? = null,
    val trip: String? = null,
    val place: String? = null,
    val day: String? = null,
    val period: String? = null,
    val search: Boolean = false,
    val spread: Boolean = false,
    val openSpread: Boolean = true,
)
