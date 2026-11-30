package cc.hyoban.moments.ui.viewer

import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import cc.hyoban.moments.AppContainer
import cc.hyoban.moments.data.spec.MomentMedia
import cc.hyoban.moments.data.trips.tripOf
import cc.hyoban.moments.plugins.nas
import cc.hyoban.moments.res.*
import cc.hyoban.moments.ui.LocalDevice
import cc.hyoban.moments.ui.design.AppIcons
import cc.hyoban.moments.ui.format.shareText
import cc.hyoban.moments.ui.rememberShowMessage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.stringResource

/**
 * A Moment's media in the viewer ([MediaViewerFrame]): pinch or double-tap to zoom, a live photo's
 * motion in the bar over it and a video's controls under it, with when and where, which opens
 * the day, and sharing. What else there is about it is on the Moment's page under the viewer.
 */
@Composable
fun MediaViewer(
    container: AppContainer,
    uid: String,
    index: Int,
    onBack: () -> Unit,
    onDay: (String) -> Unit = {},
) {
    val moments by container.shownMoments.collectAsStateWithLifecycle()
    val places by container.repository.places.collectAsStateWithLifecycle()
    val trips by container.shownTrips.collectAsStateWithLifecycle()
    val moment = remember(moments, uid) { moments.firstOrNull { it.uid == uid } } ?: return
    val trip = remember(moment, trips) { tripOf(moment, trips) }
    val media = moment.media
    if (media.isEmpty()) return
    MomentMediaViewer(
        container,
        media,
        index,
        onBack,
        caption = {
            // When and where, tapped for the rest of its day.
            ViewerCaption(
                moment.occurredAt,
                moment.places.map { places[it]?.name ?: it },
                Modifier.testTag("info_day"),
                onClickLabel = stringResource(Res.string.label_whole_day),
            ) { onDay(moment.dateKey) }
        },
        actions = { shown -> ShareShown(container, shown, shareText(moment, moment.places.firstOrNull()?.let { places[it]?.name }, trip?.title)) },
        nasOriginals = true,
        occurredAt = moment.occurredAt,
    )
}

/**
 * [media] in the viewer ([MediaViewerFrame]), from [index]: a Moment's, or those picked for one being
 * written, each drawn as the Moment will show it ([MomentViewed]), a live photo's clip played from the
 * bar or held down and a video with its controls. [caption] and [actions] fill the bar under it, [top]
 * the bar over it beside a live photo's button, for the one shown; [over] lies on each photo, at its
 * size, zooming and panning with it. With [nasOriginals], a photo linked to the NAS is looked at as
 * the NAS keeps it, live if the NAS's is.
 */
@Composable
fun MomentMediaViewer(
    container: AppContainer,
    media: List<MomentMedia>,
    index: Int,
    onBack: () -> Unit,
    caption: @Composable RowScope.(MomentMedia) -> Unit,
    actions: @Composable RowScope.(MomentMedia) -> Unit = {},
    top: @Composable RowScope.(MomentMedia) -> Unit = {},
    over: @Composable (MomentMedia) -> Unit = {},
    modifier: Modifier = Modifier,
    /** Where each one's motion is read: what is published or saved, or a motion photo picked and not yet saved. */
    motionSource: (MomentMedia) -> MotionSource? = { container.mediaUrls.motion(it)?.let(::MotionSource) },
    nasOriginals: Boolean = false,
    /** Its Moment's time, for a photo that doesn't say its own. */
    occurredAt: String? = null,
) {
    if (media.isEmpty()) return
    val pager = rememberPagerState(initialPage = index.coerceIn(0, media.lastIndex)) { media.size }
    // The NAS a photo linked to it is looked at from, once it is set up.
    val nas = container.nas.takeIf { nasOriginals && it.configured }
    val motion by rememberUpdatedState(motionSource)
    val items = remember(media, nas) { media.map { MomentViewed(it, container, nas, { item -> motion(item) }, occurredAt) } }
    MediaViewerFrame(
        container,
        items,
        pager,
        onClose = onBack,
        modifier = modifier,
        caption = { caption((it as MomentViewed).media) },
        actions = { actions((it as MomentViewed).media) },
        top = { top((it as MomentViewed).media) },
        over = { over((it as MomentViewed).media) },
    )
}

/**
 * The one shown with its Moment's words, fetched first when it's the site's: the viewer stays,
 * a ring filling in the button's place meanwhile, tapped to stop.
 */
@Composable
private fun ShareShown(container: AppContainer, shown: MomentMedia, text: String) {
    val device = LocalDevice.current
    val show = rememberShowMessage()
    val scope = rememberCoroutineScope()
    var sharing by remember { mutableStateOf<Job?>(null) }
    var fraction by remember { mutableStateOf<Float?>(null) }
    ViewerActionButton(
        AppIcons.Share,
        stringResource(Res.string.action_share),
        busy = sharing != null,
        progress = fraction,
        onClick = {
            sharing?.let { it.cancel(); return@ViewerActionButton }
            fraction = null
            sharing = scope.launch {
                try {
                    device.shareMedia(shown, container.mediaUrls, text) { fraction = it }
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    show(textOf(Res.string.error_share))
                } finally {
                    sharing = null
                }
            }
        },
        modifier = Modifier.testTag("share"),
    )
}
