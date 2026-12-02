package cc.hyoban.moments.ui.picker

import android.content.Context
import android.net.Uri
import android.widget.Toast
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import cc.hyoban.moments.data.media.Share
import cc.hyoban.moments.res.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import cc.hyoban.moments.core.AndroidApp
import cc.hyoban.moments.AppContainer
import cc.hyoban.moments.MomentsApplication
import cc.hyoban.moments.PhoneContainer
import cc.hyoban.moments.core.logWarning

/** 相册 on the phone: the system's share sheet, and its gallery as where photos are kept. */
class PhonePicker(private val context: Context) : PickerDevice {
    override val share: (List<Uri>) -> Unit = { shareMedia(context, it) }

    override val saveWords = Res.string.album_save
}

/** The gallery, one for 相册, 选照片 and 地图's photos alike, listed first. */
object GalleryPhotoSources : PhotoSources {
    override val order = 0
    override val placesPhotos = true

    @Volatile private var made: GallerySource? = null

    private fun gallery(container: AppContainer): GallerySource =
        made ?: synchronized(this) { made ?: GallerySource(AndroidApp.context, container.settings).also { made = it } }

    @Composable
    override fun sources(container: AppContainer, deletion: Deletion, onFallback: () -> Unit, onRefused: () -> Unit): List<PhotoSource> =
        listOf(rememberGallery(gallery(container), deletion, onFallback))

    /** The gallery's photos by where they were taken, read once each and kept (09 地图的照片). */
    @Composable
    override fun places(container: AppContainer, deletion: Deletion, listed: List<PhotoSource>?): List<Places> {
        val gallery = rememberGallery(gallery(container), deletion, onFallback = {})
        val locations = (container as PhoneContainer).galleryLocations
        return listOf(remember(gallery) { GalleryPlaces(gallery, locations) })
    }
}

/** The paired camera's photos, after the gallery and the published ones. */
object CameraPhotoSources : PhotoSources {
    override val order = 10

    @Composable
    override fun sources(container: AppContainer, deletion: Deletion, onFallback: () -> Unit, onRefused: () -> Unit): List<PhotoSource> =
        listOf(rememberCamera(deletion, onRefused))
}

/**
 * Hands [uris] to the system's share sheet as a Moment's photos go ([Share.uris]): each copied
 * without where it was taken, a motion photo's clip kept inside it, a video whole.
 */
internal fun shareMedia(context: Context, uris: List<Uri>) {
    if (uris.isEmpty()) return
    val app = context.applicationContext
    (app as MomentsApplication).container.scope.launch {
        try {
            Share.uris(app, uris)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            logWarning("Moments", "album share failed", e)
            Toast.makeText(app, textOf(Res.string.error_share), Toast.LENGTH_SHORT).show()
        }
    }
}
