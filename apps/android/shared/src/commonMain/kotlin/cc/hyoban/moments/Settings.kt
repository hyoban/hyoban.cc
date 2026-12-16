package cc.hyoban.moments

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import cc.hyoban.moments.core.Prefs
import cc.hyoban.moments.core.Setting
import cc.hyoban.moments.core.Token
import cc.hyoban.moments.core.boolean
import cc.hyoban.moments.core.string
import cc.hyoban.moments.core.stringSet
import cc.hyoban.moments.data.spec.Module
import java.io.File

const val CHINA_PLACES_AMAP = "amap"
const val CHINA_PLACES_TENCENT = "tencent"

/** 我, as [Settings.lastMenuTab] keeps it; the modules' pages are kept by their own keys. */
const val MENU_TAB_ME = "me"

/** Every book at once, among the ledger's choices kept by book. */
private const val ALL_BOOKS = "all"

/**
 * Where the app reads from, kept on the device: the small settings in [prefs], and what must not
 * leave it (the token, the keys) each in a file of its own under [secrets], which backups leave out.
 */
class Settings(private val prefs: Prefs, secrets: File) {

    /** The API the records and the routes come from; none until set, the app then the phone's alone. */
    val apiUrl = Setting(prefs, "api_url", "")

    /** The owner's token, with which the app publishes, changes and deletes the site's Moments. */
    val apiToken = Token(File(secrets, "api-token"))

    /** The origin the published photos and videos are served from, as the API last said it; none until it has. */
    val assetOrigin = Setting(prefs, "asset_origin", "")

    /** Whether the app reads from and publishes to an API: it has one, and the token every request needs. */
    val connected get() = apiUrl.isSet && apiToken.isSet

    /** The owner's own Tencent Location Service key, with which the place picker asks Tencent what is around in China; none, it asks Photon. */
    val tencentMapKey = Token(File(secrets, "tencent-map-key"))

    /** The owner's own AMap Web Service key, with which the place picker asks AMap what is around in China. */
    val amapKey = Token(File(secrets, "amap-key"))

    /** The OpenAI-compatible API a plan is talked over with, its base (`…/v1`); none until set. */
    val aiUrl = Setting(prefs, "ai_url", "")

    /** The owner's own key for [aiUrl], beside the API token. */
    val aiKey = Token(File(secrets, "ai-key"))

    /** The model asked at [aiUrl], by the name that service gives it. */
    val aiModel = Setting(prefs, "ai_model", "")

    /** What the owner adds for the model about themselves and how they travel, after the app's own instructions. */
    val aiNotes = Setting(prefs, "ai_notes", "")

    /** The model that reads a page for 自动记账, at [aiUrl]; empty, the same as [aiModel]. One that doesn't think answers sooner. */
    val billModel = Setting(prefs, "ai_bill_model", "")

    /** 记账说明: what the owner tells the model reading a payment page, after the app's own instructions. */
    val billNotes = Setting(prefs, "ai_bill_notes", "")

    /** 识图模型: the model that reads screenshots for 从截图识别, at [aiUrl]; empty, the same as [aiModel]. It must take pictures. */
    val visionModel = Setting(prefs, "ai_vision_model", "")

    /** Whether a plan can be talked over:the address, the key and the model are all set. */
    val aiReady get() = aiUrl.isSet && aiKey.isSet && aiModel.isSet

    /** Which of the two the place picker asks first in China when both keys are set, `amap` or `tencent`; the other answers when it can't. */
    val chinaPlaces = Setting(prefs, "china_places", CHINA_PLACES_AMAP)

    /**
     * Whether 初次打开 has been through, or wasn't needed: a phone already reading an API never
     * sees it, and it shows once, the first time the app opens with nothing set up.
     */
    var onboarded: Boolean
        get() = prefs.getBoolean("onboarded", false) || connected
        set(value) = prefs.edit { putBoolean("onboarded", value) }

    /** Whether 时间线 reads down from the newest, opening at its top, rather than from the first day down to today. */
    var timelineNewestFirst: Boolean by prefs.boolean("timeline_newest_first", true)

    /** The page the tab bar's last slot shows, the one last chosen from its menu, by its key. */
    var lastMenuTab: String by prefs.string("last_menu_tab", MENU_TAB_ME)

    /** Whether the map is under its fog of war, every city not been to veiled. */
    var mapFog: Boolean by prefs.boolean("map_fog", false)

    /** Whether every trip's route is on the map, or only the one lifted. */
    var mapRoutes: Boolean by prefs.boolean("map_routes", true)

    /** Whether the maps draw the places' pins; off, only an open place's stays. */
    var mapPlaces: Boolean by prefs.boolean("map_places", true)

    /** Whether the maps draw a place with a Moment's photo as that photo; off, every place is a balloon, as a check-in's. */
    var mapPlacePhotos: Boolean by prefs.boolean("map_place_photos", true)

    /** Whether 地图's trips card on a phone on its side is shrunk to its round button (H09). */
    var mapTripsFolded: Boolean by prefs.boolean("map_trips_folded", false)

    /** Whether 地图 counts the check-ins' places among its places, while 签到 is on. */
    var mapCheckins: Boolean by prefs.boolean("map_checkins", true)

    /** Whether 地图 draws today's footprints, while 足迹 is on; off, only those its panel is looking at. */
    var mapFootprints: Boolean by prefs.boolean("map_footprints", true)

    /**
     * The maps' times (09 地图的时间), each as `MapTime` encodes it, by layer, `all` for every
     * layer's; one not kept is every time, or for a layer, following `all`.
     */
    private var mapTimes: Map<String, String> by mutableStateOf(
        prefs.getString("map_times", null).orEmpty().split(';').mapNotNull { pair ->
            pair.split('=', limit = 2).takeIf { it.size == 2 }?.let { it[0] to it[1] }
        }.toMap(),
    )

    fun mapTime(key: String): String? = mapTimes[key]

    fun changeMapTime(key: String, value: String?) {
        mapTimes = if (value == null) mapTimes - key else mapTimes + (key to value)
        prefs.edit { putString("map_times", mapTimes.entries.joinToString(";") { "${it.key}=${it.value}" }) }
    }

    /** Whether 地图 shows the photos of 相册 that know where they were taken (09 地图的照片); off at first. */
    var mapPhotos: Boolean by prefs.boolean("map_photos", false)

    /** How close 选照片's grid is: 0 the largest photos, 2 the smallest, by month. */
    var pickerDensity: Int by mutableStateOf(prefs.getInt("picker_density", 1).coerceIn(0, 2))
        private set

    fun changePickerDensity(density: Int) {
        pickerDensity = density.coerceIn(0, 2)
        prefs.edit { putInt("picker_density", pickerDensity) }
    }

    /** 相册's and 选照片's filter, kept on the phone as the picker writes it (`ui/picker/PhotoFilter`); empty for none. */
    var photoFilter: String by prefs.string("photo_filter")

    /** What 相册 and 选照片 list when opened, by the title menu's tag (`ui/picker/Choice`) last picked; empty for the first. */
    var photoSource: String by prefs.string("photo_source")

    /**
     * The gallery's albums hidden from 相册, 选照片 and 地图's photos, by the gallery's id: those
     * hidden here, and the app's own (its Here album and 准备图文's Here Share ones) unless
     * shown in [shownAlbums].
     */
    var hiddenAlbums: Set<String> by mutableStateOf(prefs.getStringSet("hidden_albums", null).orEmpty().toSet())
        private set

    /** The app's own albums shown all the same, by the gallery's id. */
    var shownAlbums: Set<String> by mutableStateOf(prefs.getStringSet("shown_albums", null).orEmpty().toSet())
        private set

    /** Whether the album [id] is hidden, [own] when it is the app's own. */
    fun isAlbumHidden(id: String, own: Boolean): Boolean = if (own) id !in shownAlbums else id in hiddenAlbums

    fun changeAlbumHidden(id: String, own: Boolean, hidden: Boolean) {
        if (own) {
            shownAlbums = if (hidden) shownAlbums - id else shownAlbums + id
            prefs.edit { putStringSet("shown_albums", shownAlbums) }
        } else {
            hiddenAlbums = if (hidden) hiddenAlbums + id else hiddenAlbums - id
            prefs.edit { putStringSet("hidden_albums", hiddenAlbums) }
        }
    }

    /** The map's 可能的旅程 dismissed, by their keys, so they don't come back. */
    var dismissedTrips: Set<String> by mutableStateOf(prefs.getStringSet("dismissed_trips", null).orEmpty().toSet())
        private set

    fun dismissTrip(key: String) {
        dismissedTrips = dismissedTrips + key
        prefs.edit { putStringSet("dismissed_trips", dismissedTrips) }
    }

    /**
     * 家: the saved places, by id, that count as home. A check-in at one leaving and another
     * coming back mark out the map's 可能的旅程.
     */
    var homes: Set<String> by prefs.stringSet("home_places")

    /** The books, or `all` for every book at once, whose statistics count open spreads other than as they start. */
    private var openSpreadFlipped: Set<String> by prefs.stringSet("ledger_open_spread_flipped")

    /**
     * Whether the statistics of [book], or of every book (null), count the expenses spread up to
     * today (a car): one book's do until told not to, every book's together only once told to.
     */
    fun countsOpenSpread(book: String?): Boolean = (book != null) != ((book ?: ALL_BOOKS) in openSpreadFlipped)

    fun changeOpenSpread(book: String?, on: Boolean) {
        val key = book ?: ALL_BOOKS
        openSpreadFlipped = if (on == (book != null)) openSpreadFlipped - key else openSpreadFlipped + key
    }

    /**
     * Demo mode, for opening the app with others looking on: the ledger's amounts, its accounts'
     * names and balances, and private Moments and trips are hidden, the widgets included. On
     * for whoever had the ledger's amounts hidden before it took their place.
     */
    var demo: Boolean by mutableStateOf(prefs.getBoolean("demo", prefs.getBoolean("ledger_hidden", false)))
        private set

    fun changeDemo(on: Boolean) {
        demo = on
        prefs.edit { putBoolean("demo", on).remove("ledger_hidden") }
    }

    /** Where a desktop's window opens: `timeline`, `map`, or `last`, the section it was left on. */
    var startPage: String by prefs.string("start_page", "timeline")

    /** The section a desktop's window was last left on, for [startPage] `last`. */
    var lastSection: String
        get() = prefs.getString("last_section", "") ?: ""
        set(value) = prefs.edit { putString("last_section", value) }

    /**
     * The modules turned off in 记录项, by the spec's keys: every module is on until turned
     * off, one the app gains later too. Off, a module's rows, pages and records are put away and
     * its background work stops (the footprints' recording, 自动记账, the side key's payment
     * action); its data stays on the phone, and turning it on brings everything back.
     */
    var modulesOff: Set<String> by mutableStateOf(prefs.getStringSet("modules_off", null).orEmpty().toSet())
        private set

    fun isOn(module: Module): Boolean = module.key !in modulesOff

    fun changeModule(module: Module, on: Boolean) {
        modulesOff = if (on) modulesOff - module.key else modulesOff + module.key
        prefs.edit { putStringSet("modules_off", modulesOff) }
    }

    /** The plugins no module holds turned off on this device by their own switch (a source not in 相册), by their key. */
    var pluginsOff: Set<String> by mutableStateOf(prefs.getStringSet("plugins_off", null).orEmpty().toSet())
        private set

    fun isPluginOn(key: String): Boolean = key !in pluginsOff

    fun changePlugin(key: String, on: Boolean) {
        pluginsOff = if (on) pluginsOff - key else pluginsOff + key
        prefs.edit { putStringSet("plugins_off", pluginsOff) }
    }
}
