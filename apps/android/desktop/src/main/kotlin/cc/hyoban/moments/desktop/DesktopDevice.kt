package cc.hyoban.moments.desktop

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.foundation.clickable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import java.io.File
import cc.hyoban.moments.res.Res
import cc.hyoban.moments.res.desktop_photos_saved
import kotlinx.coroutines.launch
import cc.hyoban.moments.data.local.Fix
import cc.hyoban.moments.data.local.PhotoRef
import cc.hyoban.moments.data.local.toPhotoRef
import cc.hyoban.moments.ui.LocationAsk
import java.awt.FileDialog
import java.awt.Frame
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Dp
import cc.hyoban.moments.AppContainer
import cc.hyoban.moments.data.media.MediaUrls
import cc.hyoban.moments.data.media.Outgoing
import cc.hyoban.moments.data.spec.MomentRecord
import cc.hyoban.moments.data.spec.Place
import cc.hyoban.moments.data.trips.RouteSegment
import cc.hyoban.moments.data.trips.Stop
import cc.hyoban.moments.ui.DayMark
import cc.hyoban.moments.ui.Device
import cc.hyoban.moments.ui.trips.PlaybackController
import java.awt.Desktop
import java.awt.Toolkit
import java.awt.datatransfer.StringSelection
import java.net.URI
import androidx.compose.foundation.layout.Box
import androidx.compose.ui.Alignment
import androidx.compose.ui.semantics.Role
import cc.hyoban.moments.data.spec.MediaType
import cc.hyoban.moments.data.spec.Module
import cc.hyoban.moments.data.spec.MomentMedia
import cc.hyoban.moments.core.logWarning
import cc.hyoban.moments.ui.components.PlayBadge
import cc.hyoban.moments.ui.map.MapTarget
import cc.hyoban.moments.ui.map.SharedDayTrackMap
import cc.hyoban.moments.ui.map.SharedPickerMap
import cc.hyoban.moments.ui.map.SharedPlaceMap
import cc.hyoban.moments.ui.map.SharedPlaybackMap
import cc.hyoban.moments.ui.map.SharedTripMap
import cc.hyoban.moments.ui.moment.DesktopShareDialog
import cc.hyoban.moments.ui.rememberShowMessage
import cc.hyoban.moments.ui.viewer.MotionSource
import cc.hyoban.moments.ui.viewer.ViewerMotion
import java.net.URLEncoder
import java.nio.file.Files
import org.jetbrains.compose.resources.getString

/**
 * The Mac's way with what the pages ask of their device: the shared MapLibre maps, drawn with Metal
 * into the window's host (`Main.kt`). A Moment's menu and sharing are still to come here: what
 * would open closes again at once.
 */
object DesktopDevice : Device {
    @Composable
    override fun TripMap(stops: List<Stop>, segments: List<RouteSegment>, modifier: Modifier) =
        SharedTripMap(stops, segments, modifier)

    @Composable
    override fun PlaceMap(place: Place, modifier: Modifier, topInset: Dp) = SharedPlaceMap(place, modifier, topInset)

    @Composable
    override fun DayTrackMap(stretches: List<List<Pair<Double, Double>>>, marks: List<DayMark>, modifier: Modifier, topInset: Dp) =
        SharedDayTrackMap(stretches, marks, modifier, topInset)

    @Composable
    override fun PlaybackMap(controller: PlaybackController, clear: List<Dp>, modifier: Modifier, credit: IntArray?) =
        SharedPlaybackMap(controller, clear, modifier, credit)

    @Composable
    override fun PickerMap(
        places: Map<String, Place>,
        chosen: String?,
        target: MapTarget?,
        onCenter: (latitude: Double, longitude: Double, byUser: Boolean) -> Unit,
        onPlace: (String) -> Unit,
        modifier: Modifier,
        onDrag: (Boolean) -> Unit,
    ) = SharedPickerMap(places, chosen, target, onCenter, onPlace, modifier, onDrag)

    // The system's own file dialog, for pictures; what was chosen comes back at once.
    @Composable
    override fun PhotoPicker(container: AppContainer, limit: Int, onDismiss: () -> Unit, onPicked: (List<PhotoRef>) -> Unit) {
        LaunchedEffect(Unit) {
            val files = withContext(Dispatchers.IO) {
                val dialog = FileDialog(null as Frame?, "", FileDialog.LOAD).apply {
                    isMultipleMode = true
                    setFilenameFilter { _, name -> name.substringAfterLast('.', "").lowercase() in Outgoing.PICTURES }
                    isVisible = true
                }
                dialog.files.orEmpty().toList()
            }
            if (files.isEmpty()) onDismiss() else onPicked(files.take(limit).map { it.toPhotoRef() })
        }
    }

    @Composable
    override fun rememberLocationAsk(onResult: (Boolean) -> Unit): LocationAsk = remember { LocationAsk({ true }, { onResult(false) }) }

    // A computer isn't asked where it is: a place is searched for, or taken from a photo.
    override val hasLocation: Boolean = false

    override fun canLocate(): Boolean = false

    override suspend fun currentFix(): Fix? = null

    override fun openAppSettings() {
    }

    override val hasCamera: Boolean = false

    override fun openCamera(): Boolean = false

    override fun toast(text: String) {
    }

    @Composable
    override fun ShareMoment(moment: MomentRecord, urls: MediaUrls, place: String?, trip: String?, onDismiss: () -> Unit) {
        val scope = rememberCoroutineScope()
        val show = rememberShowMessage()
        DesktopShareDialog(
            moment, urls, place, trip, onDismiss,
            savePhotos = { photos ->
                scope.launch {
                    val folder = chooseFolder() ?: return@launch
                    val count = withContext(Dispatchers.IO) { savePhotos(photos, urls, folder, moment.dateKey) }
                    if (count > 0) show(getString(Res.string.desktop_photos_saved, count))
                    onDismiss()
                }
            },
        )
    }

    // A live photo shows its still; a video is handed to the Mac to play.
    override fun viewerMotion(type: MediaType, inDialog: Boolean): ViewerMotion? =
        if (type == MediaType.VIDEO) SystemVideo() else null

    /** A video played by whatever the Mac opens it with: its play badge over the poster opens it. */
    private class SystemVideo : ViewerMotion {
        private var url: String? = null

        @Composable
        override fun Over(source: MotionSource, active: Boolean, modifier: Modifier) {
            if (active) this.url = source.url
            Box(modifier, contentAlignment = Alignment.Center) {
                PlayBadge(
                    Modifier.clickable(onClickLabel = null, role = Role.Button) { open(source.url) },
                )
            }
        }

        override fun toggle() {
            url?.let(::open)
        }

        private fun open(url: String) {
            runCatching { if (url.startsWith("http")) Desktop.getDesktop().browse(URI(url)) else Desktop.getDesktop().open(File(URI(url).path)) }
        }
    }

    // The one shown kept in a folder, as sharing a Moment keeps its photos.
    override suspend fun shareMedia(media: MomentMedia, urls: MediaUrls, text: String, progress: (Float) -> Unit) {
        if (media.published == null && media.local == null) return
        val folder = chooseFolder() ?: return
        withContext(Dispatchers.IO) { savePhotos(listOf(media), urls, folder, media.takenAt?.take(10) ?: media.uid) }
    }

    // The system's file dialog, offering files by their names' endings.
    @Composable
    override fun rememberFilePicker(types: List<String>, onPicked: (String) -> Unit): () -> Unit {
        val scope = rememberCoroutineScope()
        val endings = types.filter { '/' !in it }.toSet()
        return {
            scope.launch {
                val file = withContext(Dispatchers.IO) {
                    val dialog = FileDialog(null as Frame?, "", FileDialog.LOAD).apply {
                        if (endings.isNotEmpty()) setFilenameFilter { _, name -> name.substringAfterLast('.', "").lowercase() in endings }
                        isVisible = true
                    }
                    dialog.file?.let { File(dialog.directory, it) }
                }
                file?.let { onPicked(it.toURI().toString()) }
            }
        }
    }

    /** A folder chosen in the system's dialog, or null when it was left. */
    private suspend fun chooseFolder(): File? = withContext(Dispatchers.IO) {
        System.setProperty("apple.awt.fileDialogForDirectories", "true")
        try {
            val dialog = FileDialog(null as Frame?, "", FileDialog.LOAD).apply { isVisible = true }
            dialog.file?.let { File(dialog.directory, it) }
        } finally {
            System.setProperty("apple.awt.fileDialogForDirectories", "false")
        }
    }

    /**
     * Keeps each of [media] in [folder], numbered in order after [day], as [Outgoing] has it leave:
     * a photo, a video's file, a live photo's still and its clip under the same name, the computer's
     * own copy while it is there, else the published original, never with where it was taken; how
     * many arrived whole.
     */
    private fun savePhotos(media: List<MomentMedia>, urls: MediaUrls, folder: File, day: String): Int {
        val originals = Files.createTempDirectory("here-originals-").toFile()
        try {
            return media.withIndex().count { (index, item) ->
                Outgoing.parts(item, withClip = true).map { part ->
                    runCatching { Outgoing.fetch(part, urls, ComputerFiles, folder, originals, "$day-${index + 1}") }
                        .onFailure { logWarning("Moments", "not saved: ${item.uid}", it) }
                        .isSuccess
                }.all { it }
            }
        } finally {
            originals.deleteRecursively()
        }
    }

    /** The computer's files, by their `file:` addresses or paths, their types as their names' endings say. */
    private object ComputerFiles : Outgoing.Files {
        private val TYPES = mapOf(
            "jpg" to "image/jpeg", "jpeg" to "image/jpeg", "png" to "image/png", "webp" to "image/webp",
            "heic" to "image/heic", "heif" to "image/heif", "gif" to "image/gif", "avif" to "image/avif",
            "mp4" to "video/mp4", "mov" to "video/quicktime", "webm" to "video/webm",
        )

        private fun file(address: String) = File(URI(address).takeIf { address.startsWith("file:") }?.path ?: address)

        override fun open(address: String) = runCatching { file(address).inputStream() }.getOrNull()

        override fun type(address: String) = TYPES[file(address).extension.lowercase()]

        override fun extension(type: String) = TYPES.entries.firstOrNull { it.value == type }?.key ?: type.substringAfter('/')
    }

    @Composable
    override fun EditPlace(container: AppContainer, id: String, onDismiss: () -> Unit) = cc.hyoban.moments.ui.compose.EditPlace(container, id, onDismiss)

    @Composable
    override fun beforePublishing(publish: () -> Unit): () -> Unit = publish

    @Composable
    override fun TimelineReady(ready: Boolean) {
    }

    override suspend fun moduleChanged(module: Module) {
    }

    override fun copyText(text: String) {
        Toolkit.getDefaultToolkit().systemClipboard.setContents(StringSelection(text), null)
    }

    // Apple's Maps, by the link it takes: the way to the point, named.
    override fun navigateTo(place: Place): Boolean = runCatching {
        val name = URLEncoder.encode(place.name, "UTF-8")
        Desktop.getDesktop().browse(URI("https://maps.apple.com/?daddr=${place.latitude},${place.longitude}&q=$name"))
    }.isSuccess
}
