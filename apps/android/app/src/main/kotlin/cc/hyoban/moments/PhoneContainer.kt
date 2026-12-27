package cc.hyoban.moments

import cc.hyoban.moments.core.SharedPrefs
import cc.hyoban.moments.res.*
import android.content.Context
import android.net.Uri
import androidx.compose.runtime.snapshotFlow
import cc.hyoban.moments.data.local.Masking
import cc.hyoban.moments.data.local.PhoneMasking
import cc.hyoban.moments.data.local.Photos
import cc.hyoban.moments.data.local.PlaceSearch
import cc.hyoban.moments.data.local.Ulid
import cc.hyoban.moments.data.spec.Module
import cc.hyoban.moments.data.store.BillChange
import cc.hyoban.moments.data.store.PhoneOutside
import cc.hyoban.moments.data.store.readoptions
import cc.hyoban.moments.data.store.reverted
import cc.hyoban.moments.data.store.writtenSincePublished
import cc.hyoban.moments.plugins.Plugins
import cc.hyoban.moments.plugins.Services
import cc.hyoban.moments.plugins.footprints
import cc.hyoban.moments.plugins.ledger
import cc.hyoban.moments.publish.PublishWorker
import cc.hyoban.moments.ui.viewer.MotionCache
import cc.hyoban.moments.widget.Widgets
import java.io.File
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChangedBy
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.getAndUpdate
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.maplibre.nativeffi.loadNativeLibrary
import android.util.Log
import androidx.sqlite.driver.AndroidSQLiteDriver
import cc.hyoban.moments.backup.Backup
import cc.hyoban.moments.data.local.placeName
import cc.hyoban.moments.data.media.Share
import cc.hyoban.moments.footprints.BillPlaces
import cc.hyoban.moments.footprints.ConnectionRulesStore
import cc.hyoban.moments.footprints.FootprintDiagnostics
import cc.hyoban.moments.ledger.TxnKind
import cc.hyoban.moments.ui.picker.GalleryLocations
import cc.hyoban.moments.update.Updates
import java.io.InputStream

/**
 * The phone's container: what every device shares, and over it what only the phone has, the
 * widgets and the work it leaves running; its ledger and footprints are its plugins' services
 * ([ledger], [footprints]). Built once by the Application.
 */
class PhoneContainer private constructor(
    context: Context,
    outside: PhoneOutside,
) : AppContainer(
    settings = Settings(SharedPrefs(context.getSharedPreferences("settings", Context.MODE_PRIVATE)), context.noBackupFilesDir),
    files = context.filesDir,
    private = context.noBackupFilesDir,
    driver = AndroidSQLiteDriver(),
    outside = outside,
    originals = Share.originals(context),
) {
    constructor(context: Context) : this(context, PhoneOutside())

    /** The application's context, which the phone's plugins make their services with. */
    val appContext: Context = context.applicationContext

    init {
        // The public bills publish beside the Moments from the ledger the ledger's plugin gives.
        outside.ledger = { ledger }
    }

    /** Completes once the first timeline frame is released (or immediately for non-timeline launches). */
    private val firstFrame = CompletableDeferred<Unit>()

    /** Completes once the ledger is read and its bills waiting to publish are counted. */
    private val billsNoted = CompletableDeferred<Unit>()

    fun markFirstFrame() {
        firstFrame.complete(Unit)
    }

    /** Waits until the first frame is drawn, bounded so background/widget/headless starts never hang. */
    suspend fun awaitFirstFrame() {
        withTimeoutOrNull(800L) { firstFrame.await() }
    }

    val footprintDiagnostics by lazy {
        FootprintDiagnostics(File(appContext.noBackupFilesDir, "footprint-diagnostics"), scope)
    }
    val connectionRules by lazy { ConnectionRulesStore(appContext) }
    /** The databases backed up to the owner's WebDAV directory, when one is set. */
    val backup by lazy { Backup(appContext) }

    /** Where the gallery's photos were taken, read once each for 地图's photos and kept on the phone. */
    val galleryLocations by lazy { GalleryLocations(appContext) }

    /** The app's own updates, from its GitHub releases. */
    val updates by lazy { Updates(appContext) }

    override fun openSource(source: String): InputStream =
        appContext.contentResolver.openInputStream(Uri.parse(source)) ?: error("Can't read $source")

    override val masking: Masking get() = PhoneMasking

    /** Places by name and around a point, for a new Moment's place. */
    override val placeSearch by lazy {
        PlaceSearch(
            BuildConfig.PLACE_SEARCH_URL,
            tencentKey = { settings.tencentMapKey.value },
            amapKey = { settings.amapKey.value },
            tencentFirst = { settings.chinaPlaces.value == CHINA_PLACES_TENCENT },
            townAt = { placeName(appContext, it) },
        )
    }
    /** Where each bill was paid, by the footprints. */
    val billPlaces by lazy {
        BillPlaces(
            footprints, placeSearch, repository.places, repository.checkins,
            checkinsOn = { settings.isOn(Module.CHECKIN) },
        ) { settings.isOn(Module.FOOTPRINTS) }
    }
    /** Where shared photos wait for a Moment; copied again into its own store when it is saved. */
    private val sharedDirectory = File(context.cacheDir, "shared")

    init {
        scope.launch(Dispatchers.IO) {
            // Beside the records: the timeline opens with the bills among them, so it waits for both.
            ledger.load()
        }
        // Its steps are read as the service is made: made now, they are read beside the rest.
        if (settings.isOn(Module.STEPS)) Plugins.registry.own(Services.steps, this)
        // Bills an import in place of the ledger once gave new ids take the site's back, so what
        // was published isn't published again.
        scope.launch(Dispatchers.IO) {
            repository.loaded.first { it }
            ledger.loaded.first { it }
            val siteBills = repository.siteBills()
            val found = withContext(Dispatchers.Default) { ledger.ledger.value.readoptions(siteBills) }
            if (found.isNotEmpty()) ledger.readopt(found)
        }
        // The widgets show only what the public sees in demo mode, so they are drawn again as it turns.
        scope.launch { snapshotFlow { settings.demo }.drop(1).collect { Widgets.update(appContext) } }
        // A bill going public or private again is a change to publish too (ignore book-switch-only emissions).
        scope.launch(Dispatchers.IO) {
            repository.loaded.first { it }
            ledger.loaded.first { it }
            ledger.ledger
                .distinctUntilChangedBy { Triple(it.txns, it.gone, it.books) }
                .collect {
                    repository.noteOutside()
                    billsNoted.complete(Unit)
                }
        }
        // Defer non-critical disk/JNI warmups until after the first timeline frame is drawn.
        scope.launch(Dispatchers.IO) {
            awaitFirstFrame()
            // Shared photos no draft took within a day are left behind.
            sharedDirectory.listFiles()?.filter { System.currentTimeMillis() - it.lastModified() > DAY_MS }?.forEach(File::delete)
            // Routes were once kept per trip from the site's trip pages, under routes/.
            File(appContext.filesDir, "routes").takeIf { it.isDirectory }?.deleteRecursively()
            MotionCache.of(appContext)
            runCatching { loadNativeLibrary() }
                .onFailure { Log.w("MapLibre", "Could not preload the native library", it) }
        }
    }

    override suspend fun billPointAt(time: Long) = billPlaces.pointAt(time)

    // The bills and steps among the Moments, and the bills waiting to publish, which the row over them counts.
    override suspend fun readBeside() = withContext(Dispatchers.IO) {
        billsNoted.await()
        if (settings.isOn(Module.STEPS)) Plugins.registry.own(Services.steps, this@PhoneContainer).loaded.first { it }
    }

    override suspend fun recordsChanged() = Widgets.update(appContext)

    override fun enqueuePublish() = PublishWorker.enqueue(appContext)

    override fun cancelPublishWork() = PublishWorker.cancel(appContext)

    override fun publishWorkWaiting() = PublishWorker.waiting(appContext)

    override suspend fun revertOutside(bills: List<BillChange>) {
        val ledger = ledger
        val now = ledger.ledger.value
        // Written since the last publish, a bill goes; else it is put back as the site has it.
        val written = bills.filter { now.writtenSincePublished(it) }.map { it.txn.id }.toSet()
        if (written.isNotEmpty()) ledger.deleteTxns(written.toList())
        val restored = bills.mapNotNull { change ->
            if (change.txn.id in written) null else now.reverted(change)
        }
        if (restored.isNotEmpty()) ledger.saveTxns(restored)
    }

    /**
     * Offers [place], a check-in's just kept from a stay, to the bills paid in that stay from
     * [start] to [end] that have no place of their own; nothing is said when
     * there are none or the ledger is off.
     */
    override fun offerPlaceToBills(place: String, start: Long, end: Long) {
        if (!settings.isOn(Module.LEDGER)) return
        scope.launch {
            val bills = ledger.ledger.value.txns.filter {
                it.kind != TxnKind.TRANSFER && it.place == null && it.shownTime in start..end
            }
            if (bills.isEmpty()) return@launch
            _messages.send(
                Message(
                    pluralTextOf(Res.plurals.message_checkin_bills, bills.size, bills.size),
                    action = textOf(Res.string.ledger_use_place),
                    onAction = { scope.launch { ledger.saveTxns(bills.map { it.copy(place = place) }) } },
                ),
            )
        }
    }

    /**
     * Copies photos and videos shared from another app into the app's cache, as they are, EXIF and
     * all, while the sharing still lets them be read; those that can't be read are left out.
     */
    suspend fun receiveSharedPhotos(uris: List<Uri>) {
        val copies = uris.mapNotNull { uri ->
            runCatching { Photos.copy(appContext, uri, sharedDirectory, Ulid.next()).file }.getOrNull()?.let(Uri::fromFile)
        }
        if (copies.size < uris.size) say(textOf(Res.string.error_shared_photos))
        offerPhotos(copies)
    }

    private val _sharedExport = MutableStateFlow<Uri?>(null)

    /** An iCost export shared into the app, as the app's own copy, until the ledger's import takes it. */
    val sharedExport: StateFlow<Uri?> = _sharedExport.asStateFlow()

    /** Copies iCost's export or backup shared from another app while the sharing still lets it be read; says so when it can't. */
    suspend fun receiveSharedExport(uri: Uri) {
        val copy = withContext(Dispatchers.IO) {
            runCatching {
                val file = File(sharedDirectory, "${Ulid.next()}.icost").also { it.parentFile?.mkdirs() }
                appContext.contentResolver.openInputStream(uri)!!.use { input -> file.outputStream().use { input.copyTo(it) } }
                Uri.fromFile(file)
            }.getOrNull()
        }
        if (copy == null) say(textOf(Res.string.ledger_error_import)) else _sharedExport.value = copy
    }

    /** The iCost export shared into the app, taken so it is imported once. */
    fun takeSharedExport(): Uri? = _sharedExport.getAndUpdate { null }

    // Started last, once every property of the phone's container has its value.
    init {
        start()
    }
}

private const val DAY_MS = 24 * 60 * 60 * 1000L
