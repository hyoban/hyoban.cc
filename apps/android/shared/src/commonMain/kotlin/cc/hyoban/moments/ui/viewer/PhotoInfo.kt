package cc.hyoban.moments.ui.viewer

import androidx.compose.foundation.layout.heightIn
import cc.hyoban.moments.core.runSuspendCatching
import cc.hyoban.moments.data.await
import org.jetbrains.compose.resources.StringResource
import androidx.compose.runtime.rememberUpdatedState
import kotlinx.coroutines.withTimeoutOrNull
import cc.hyoban.moments.res.*
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.ZeroCornerSize
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import org.jetbrains.compose.resources.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import cc.hyoban.moments.AppContainer
import cc.hyoban.moments.data.Http
import cc.hyoban.moments.data.local.Fix
import cc.hyoban.moments.data.media.HeifExif
import cc.hyoban.moments.ui.design.AppIcons
import cc.hyoban.moments.ui.design.AppTheme
import cc.hyoban.moments.ui.design.Icon
import cc.hyoban.moments.ui.design.SheetHandle
import cc.hyoban.moments.ui.design.Text
import cc.hyoban.moments.ui.design.sheetSurface
import cc.hyoban.moments.ui.theme.DarkTokens
import cc.hyoban.moments.ui.theme.LocalDarkTheme
import cc.hyoban.moments.ui.theme.LocalTokens
import cc.hyoban.moments.ui.theme.Space
import cc.hyoban.moments.ui.theme.tokens
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Request
import java.io.ByteArrayInputStream
import java.io.InputStream
import java.time.OffsetDateTime
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.util.Locale
import kotlin.math.roundToInt
import cc.hyoban.moments.data.local.MotionPhotos
import kotlin.math.abs

/**
 * What a photo says of itself, for the info panel (PhotoInfo): when, with what, where, and
 * the file. Each is null when the photo doesn't say, and the panel leaves its row out.
 */
data class PhotoDetails(
    val takenAt: OffsetDateTime? = null,
    /** The offset the photo was taken at, as EXIF writes it (+08:00). */
    val offset: String? = null,
    val make: String? = null,
    val model: String? = null,
    val lens: String? = null,
    /** In millimetres, and as on a full frame. */
    val focal: Double? = null,
    val focal35: Int? = null,
    val aperture: Double? = null,
    /** The shutter, in seconds. */
    val exposure: Double? = null,
    val iso: Int? = null,
    val bias: Double? = null,
    val fix: Fix? = null,
    val name: String? = null,
    /** JPEG, HEIF, PNG, RAW… */
    val format: String? = null,
    val width: Int? = null,
    val height: Int? = null,
    val bytes: Long? = null,
    val album: String? = null,
    /** It carries an HDR gain map (Ultra HDR, Apple's or ISO 21496-1's), so it is brighter than SDR on an HDR screen. */
    val hdr: Boolean = false,
    /** A motion photo: its clip is in the file after the still. */
    val live: Boolean = false,
    /** Display P3, Adobe RGB, sRGB… as its colour profile or EXIF says. */
    val colorSpace: String? = null,
    /** EXIF's exposure program, metering mode and white balance, as numbered there. */
    val program: Int? = null,
    val metering: Int? = null,
    val whiteBalance: Int? = null,
    /** Whether the flash fired; null when the photo doesn't say. */
    val flash: Boolean? = null,
    val digitalZoom: Double? = null,
    /** What made or last saved the file. */
    val software: String? = null,
) {
    companion object {
        /** The format to show for a [mime] type. */
        fun format(mime: String?, name: String? = null): String? = when {
            name != null && Regex("\\.(arw|dng|cr3|nef|raf)$", RegexOption.IGNORE_CASE).containsMatchIn(name) -> "RAW"
            mime == null -> null
            mime == "image/jpeg" -> "JPEG"
            mime == "image/heic" || mime == "image/heif" -> "HEIF"
            mime == "video/quicktime" -> "MOV"
            else -> mime.substringAfter('/').uppercase()
        }

        /** [base] with what the EXIF read from [open] says, and its first bytes; [base] alone when it can't be read. */
        suspend fun read(base: PhotoDetails, open: () -> InputStream?): PhotoDetails = withContext(Dispatchers.IO) {
            runCatching {
                open()?.use { raw ->
                    val input = raw.buffered(HEAD_BYTES)
                    input.mark(HEAD_BYTES)
                    val head = ByteArray(HEAD_BYTES)
                    var read = 0
                    while (read < HEAD_BYTES) {
                        val n = input.read(head, read, HEAD_BYTES - read)
                        if (n < 0) break
                        read += n
                    }
                    input.reset()
                    base.withExif(input).withHead(String(head, 0, read, Charsets.ISO_8859_1))
                }
            }.getOrNull() ?: base
        }

        /** What a photo's first bytes say of it beyond the EXIF: its gain map, its clip, its colour profile. */
        internal fun PhotoDetails.withHead(head: String): PhotoDetails = copy(
            hdr = hdr || HDR_MARKS.any { it in head },
            live = live || MotionPhotos.videoLength(head) != null,
            colorSpace = PROFILES.firstOrNull { it in head } ?: colorSpace,
        )

        private val HDR_MARKS = listOf("hdrgm:Version", "urn:com:apple:photo:2020:aux:hdrgainmap", "urn:iso:std:iso:ts:21496:-1", "HDRGainMap")
        private val PROFILES = listOf("Display P3", "Adobe RGB", "ProPhoto RGB", "Rec. 2020")

        /** How much of a published original is fetched for its EXIF: it is at the start of the file. */
        private const val HEAD_BYTES = 256 * 1024

        /** The most of a file read for its EXIF, when a HEIF's runs past [HEAD_BYTES]. */
        private const val MAX_HEAD_BYTES = 4L * 1024 * 1024

        /** The start of the file at [url], enough for its EXIF, or null. */
        suspend fun head(url: String): ByteArray? {
            val start = range(url, 0, HEAD_BYTES.toLong()) ?: return null
            // A HEIF's EXIF is read as one block, and a phone's can run past the start.
            val end = HeifExif.end(start)?.takeIf { it > start.size && it <= MAX_HEAD_BYTES } ?: return start
            return range(url, start.size.toLong(), end)?.let { start + it } ?: start
        }

        /** The bytes of the file at [url] from [from] up to [until], or null. */
        private suspend fun range(url: String, from: Long, until: Long): ByteArray? = withContext(Dispatchers.IO) {
            runCatching {
                val request = Request.Builder().url(url).header("Range", "bytes=$from-${until - 1}").build()
                Http.client.newCall(request).await().use { response ->
                    if (!response.isSuccessful) return@use null
                    // A server that ignores the range sends it all from the start: only usable from 0.
                    if (from > 0 && response.code != 206) return@use null
                    response.body?.byteStream()?.use { input -> input.readNBytes((until - from).toInt()) }
                }
            }.getOrNull()
        }

        /** [base] with what the start of the file at [url] says. */
        suspend fun readRemote(base: PhotoDetails, url: String): PhotoDetails =
            head(url)?.let { bytes -> read(base) { ByteArrayInputStream(bytes) } } ?: base
    }
}

/**
 * The photo's info under it in a viewer (PhotoInfo): a dark surface whatever the theme, as the
 * viewer is black, with its time and zone, the camera's settings, where it was taken, and the
 * file; a row the photo has nothing for is left out. [note] says what isn't known yet.
 * Until [details] are whole it keeps showing the last ones, so the rows never blank or fill in by halves.
 */
@Composable
fun PhotoInfoPanel(container: AppContainer, details: PhotoDetails?, modifier: Modifier = Modifier, note: (PhotoDetails) -> StringResource? = { null }) {
    // The rows come up once, whole: the place's name is looked up before they show, so nothing
    // is filled in or pushed down under the reader. A name not found in time stays unsaid.
    val noteOf by rememberUpdatedState(note)
    val shown by produceState(details?.let { d -> d.fix?.let { f -> PlaceNames.cached(f)?.let { Shown(d, it, note(d)) } } ?: Shown(d, null, note(d)).takeIf { d.fix == null } }, details) {
        val d = details ?: return@produceState
        if (value?.details == d) return@produceState
        val name = d.fix?.let { fix ->
            PlaceNames.cached(fix) ?: withTimeoutOrNull(PLACE_WAIT_MS) { runSuspendCatching { container.placeSearch.around(fix).name }.getOrNull() }
                ?.also { PlaceNames.keep(fix, it) }
        }
        value = Shown(d, name, noteOf(d))
    }
    CompositionLocalProvider(LocalTokens provides DarkTokens, LocalDarkTheme provides true) {
        Column(
            modifier.fillMaxWidth().sheetSurface(tokens.surface, AppTheme.shapes.large.copy(bottomStart = ZeroCornerSize, bottomEnd = ZeroCornerSize))
                .verticalScroll(rememberScrollState())
                .navigationBarsPadding()
                .padding(start = Space.gutter, end = Space.gutter, bottom = Space.s)
                .testTag("photo_info"),
        ) {
            SheetHandle(Modifier.align(Alignment.CenterHorizontally))
            val (details, place, noteRes) = shown ?: return@Column
            val note = noteRes?.let { stringResource(it) }
            details.takenAt?.let { at ->
                InfoRow(AppIcons.Clock, at.format(DateTimeFormatter.ofLocalizedDateTime(FormatStyle.MEDIUM, FormatStyle.SHORT).withLocale(Locale.getDefault())),
                    null, trailing = details.offset?.let { "GMT$it" })
            }
            val camera = listOfNotNull(details.make, details.model).joinToString(" ").ifEmpty { null }
            // A phone's lens often starts with the phone's own name again: say only the rest.
            val lens = details.lens?.let { l -> camera?.let { l.removePrefix(it).trim() } ?: l }?.ifEmpty { null }
            val specs = specs(details).joinToString("  ·  ").ifEmpty { null }
            val modes = modes(details).joinToString("  ·  ").ifEmpty { null }
            if (camera != null || lens != null || specs != null || modes != null) {
                val title = camera ?: lens ?: specs ?: modes!!
                InfoRow(AppIcons.Aperture, title, listOfNotNull(lens, specs, modes).filter { it != title }.joinToString("\n").ifEmpty { null })
            }
            details.fix?.let { fix ->
                InfoRow(AppIcons.Pin, place ?: stringResource(Res.string.photo_info_place), "%.4f, %.4f".format(Locale.ROOT, fix.latitude, fix.longitude))
            }
            val file = listOfNotNull(
                details.format,
                "HDR".takeIf { details.hdr },
                stringResource(Res.string.photo_info_live).takeIf { details.live },
                details.colorSpace,
                if (details.width != null && details.height != null) "${details.width} × ${details.height}" else null,
                details.bytes?.let(::fileSize),
                details.album,
            ).joinToString(" · ").ifEmpty { null }
            if (details.name != null || file != null) {
                InfoRow(AppIcons.File, details.name ?: file!!, listOfNotNull(file.takeIf { details.name != null }, details.software).joinToString("\n").ifEmpty { null })
            }
            note?.let { Text(it, style = AppTheme.typography.caption, color = tokens.tx2, modifier = Modifier.padding(start = 36.dp)) }
        }
    }
}

/** What the panel shows: a photo's whole details, its place's name, and what isn't known of it. */
private data class Shown(val details: PhotoDetails, val place: String?, val note: StringResource?)

/** How long the panel waits for a place's name before showing its rows without it. */
private const val PLACE_WAIT_MS = 2_000L

/** Places' names already looked up while the app runs, so turning back to a photo shows its name at once. */
private object PlaceNames {
    private val kept = object : LinkedHashMap<String, String>(64, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, String>) = size > 300
    }
    private fun key(fix: Fix) = "%.4f,%.4f".format(Locale.ROOT, fix.latitude, fix.longitude)
    fun cached(fix: Fix): String? = synchronized(kept) { kept[key(fix)] }
    fun keep(fix: Fix, name: String) = synchronized(kept) { kept[key(fix)] = name }
}

/** These, with what the EXIF in [input] says filled in where it says it: the phone's reader, or the computer's. */
expect fun PhotoDetails.withExif(input: InputStream): PhotoDetails

/** [bytes] as a file's size is written: 512 KB, 3.4 MB. */
fun fileSize(bytes: Long): String = when {
    bytes < 1000 -> "$bytes B"
    bytes < 1000 * 1000 -> "${(bytes / 1000.0).let { if (it < 10) "%.1f".format(Locale.ROOT, it) else "%.0f".format(Locale.ROOT, it) }} kB"
    bytes < 1000L * 1000 * 1000 -> "${"%.1f".format(Locale.ROOT, bytes / 1e6).removeSuffix(".0")} MB"
    else -> "${"%.2f".format(Locale.ROOT, bytes / 1e9)} GB"
}

/** How it was exposed beyond the numbers: the program, metering, white balance, flash and digital zoom. */
@Composable
private fun modes(d: PhotoDetails): List<String> = listOfNotNull(
    PROGRAMS[d.program]?.let { stringResource(it) },
    METERINGS[d.metering]?.let { stringResource(it) },
    when (d.whiteBalance) {
        0 -> stringResource(Res.string.photo_info_wb_auto)
        1 -> stringResource(Res.string.photo_info_wb_manual)
        else -> null
    },
    d.flash?.let { stringResource(if (it) Res.string.photo_info_flash_on else Res.string.photo_info_flash_off) },
    d.digitalZoom?.let { stringResource(Res.string.photo_info_zoom, "%.1f".format(Locale.ROOT, it).removeSuffix(".0")) },
)

private val PROGRAMS = mapOf(
    1 to Res.string.photo_info_program_1, 2 to Res.string.photo_info_program_2, 3 to Res.string.photo_info_program_3,
    4 to Res.string.photo_info_program_4, 5 to Res.string.photo_info_program_5, 6 to Res.string.photo_info_program_6,
    7 to Res.string.photo_info_program_7, 8 to Res.string.photo_info_program_8,
)
private val METERINGS = mapOf(
    1 to Res.string.photo_info_metering_1, 2 to Res.string.photo_info_metering_2, 3 to Res.string.photo_info_metering_3,
    4 to Res.string.photo_info_metering_4, 5 to Res.string.photo_info_metering_5, 6 to Res.string.photo_info_metering_6,
)

/** The shooting settings, each one written as a camera does: 35 mm, ƒ/1.8, 1/250 s, ISO 100, +0.3 EV. */
internal fun specs(d: PhotoDetails): List<String> = listOfNotNull(
    d.focal?.let { f ->
        val mm = if (f % 1.0 == 0.0) "${f.toInt()}" else "%.1f".format(Locale.ROOT, f)
        if (d.focal35 != null && d.focal35 != f.roundToInt()) "$mm mm (${d.focal35} mm)" else "$mm mm"
    },
    d.aperture?.let { "ƒ/" + (if (it % 1.0 == 0.0) "${it.toInt()}" else "%.1f".format(Locale.ROOT, it)) },
    d.exposure?.let { s -> if (s >= 1.0) "${"%.1f".format(Locale.ROOT, s).removeSuffix(".0")} s" else "1/${(1 / s).roundToInt()} s" },
    d.iso?.let { "ISO $it" },
    d.bias?.takeIf { it != 0.0 }?.let { (if (it > 0) "+" else "−") + "%.1f".format(Locale.ROOT, abs(it)) + " EV" },
)

@Composable
private fun InfoRow(icon: ImageVector, title: String, caption: String?, trailing: String? = null, extra: @Composable () -> Unit = {}) {
    Row(Modifier.fillMaxWidth().padding(vertical = Space.xs + 2.dp).semantics(mergeDescendants = true) {}, horizontalArrangement = Arrangement.spacedBy(Space.m)) {
        Icon(icon, contentDescription = null, tint = tokens.tx2, modifier = Modifier.size(ICON))
        Column(Modifier.weight(1f)) {
            // The first line stands as tall as the icon and centred on it, whatever follows below.
            Row(Modifier.heightIn(min = ICON), verticalAlignment = Alignment.CenterVertically) {
                Row(horizontalArrangement = Arrangement.spacedBy(Space.s)) {
                    Text(title, style = AppTheme.typography.body, color = tokens.tx, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false).alignByBaseline())
                    trailing?.let { Text(it, style = AppTheme.typography.caption, color = tokens.tx2, maxLines = 1, modifier = Modifier.alignByBaseline()) }
                }
            }
            caption?.let { Text(it, style = AppTheme.typography.caption, color = tokens.tx2) }
            extra()
        }
    }
}

private val ICON = 24.dp
