package cc.hyoban.moments.data.store

import cc.hyoban.moments.data.HttpException
import cc.hyoban.moments.data.api.MomentsWriter
import cc.hyoban.moments.data.api.NoTokenException
import cc.hyoban.moments.data.api.UploadPart
import cc.hyoban.moments.data.media.Location
import cc.hyoban.moments.data.media.mediaTypeOf
import cc.hyoban.moments.data.spec.MomentMedia
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.net.URI
import java.security.MessageDigest

/** How many photos go up at once: enough to fill the connection, few enough to keep memory and the radio calm. */
private const val UPLOADS_AT_ONCE = 3

/** The temporary folder's folder for the copies a publish sends, without where they were taken. */
private const val OUTGOING = "publishing"

private const val UPLOAD_TRIES = 3
/** The wait before an upload's second try, doubled before each after. */
private const val RETRY_WAIT_MS = 2_000L

/**
 * A publish's originals going up before its change set: each a copy without where it was taken,
 * a few at a time, none the API already has, a dropped link tried again; on [io].
 */
internal class Uploads(private val io: CoroutineDispatcher) {
    /** The copies being sent by a publish under way in this run of the app, which no other clears. */
    private val sending = mutableSetOf<File>()

    /**
     * Deletes the copies in [outgoing] no publish is sending, and those older versions left loose in
     * the temporary folder (`public-…`), once they are a few minutes old.
     */
    private fun clearLeftCopies(outgoing: File) {
        val busy = synchronized(sending) { sending.toSet() }
        outgoing.listFiles()?.filter { it !in busy }?.forEach { it.delete() }
        val old = System.currentTimeMillis() - 10 * 60 * 1000L
        outgoing.parentFile?.listFiles { f -> f.isFile && f.name.startsWith("public-") && f.lastModified() < old }?.forEach { it.delete() }
    }

    /**
     * Sends [originals] (a Moment's uid, its photo or video, which part) through [writer], telling
     * [onProgress] of [total] steps, the uploads the first of them, as bytes go.
     */
    suspend fun send(
        writer: MomentsWriter,
        originals: List<Triple<String, MomentMedia, UploadPart>>,
        total: Int,
        onProgress: (PublishProgress) -> Unit,
    ) = withContext(io) {
        val sources = originals.map { (uid, media, part) ->
            val uri = if (part == UploadPart.VIDEO) media.local?.videoUri else media.local?.uri
            val file = uri?.let { runCatching { File(URI(it)) }.getOrNull() }?.takeIf(File::isFile)
                ?: error("The ${part.path} of ${media.uid} isn't on the phone")
            Triple(uid to part, media, file)
        }
        // What goes is a copy without where it was taken (Location), gone once it is sent;
        // the phone's own keeps it, for the photo's details. The copies are made in a folder of
        // their own, where any a publish cut short (the app stopped mid-upload) left are cleared first.
        val outgoing = File(System.getProperty("java.io.tmpdir"), OUTGOING).apply { mkdirs() }
        clearLeftCopies(outgoing)
        val files = mutableListOf<Triple<Pair<String, UploadPart>, MomentMedia, File>>()
        try {
            for ((key, media, file) in sources) {
                val copy = Location.stripped(file, video = key.second == UploadPart.VIDEO, directory = outgoing)
                if (copy != file) synchronized(sending) { sending += copy }
                files += Triple(key, media, copy)
            }
            val size = files.sumOf { (_, _, file) -> file.length() }
            var done = 0
            var sent = 0L
            val progress = Any()
            // Said as each stretch of bytes goes, so a big photo shows it is on its way.
            fun report(steps: Int = 0, bytes: Long = 0) = synchronized(progress) {
                done += steps
                sent = minOf(size, sent + bytes)
                onProgress(PublishProgress(done, total, sent, size))
            }
            report()
            val uploading = Semaphore(UPLOADS_AT_ONCE)
            coroutineScope {
                files.map { (key, media, file) ->
                    val (uid, part) = key
                    async {
                        var counted = 0L
                        uploading.withPermit {
                            // A link that drops now and then, as a proxy's does, gets a few tries
                            // before the whole publish gives up; what the API answers doesn't.
                            for (attempt in 1..UPLOAD_TRIES) {
                                try {
                                    if (writer.uploaded(uid, media.uid, part) != md5(file)) {
                                        writer.upload(uid, media.uid, part, file, contentTypeOf(file)) { bytes ->
                                            counted += bytes
                                            report(bytes = bytes)
                                        }
                                    }
                                    break
                                } catch (error: IOException) {
                                    if (error is HttpException || error is NoTokenException || attempt == UPLOAD_TRIES) throw error
                                    report(bytes = -counted)
                                    counted = 0
                                    delay(RETRY_WAIT_MS shl (attempt - 1))
                                }
                            }
                        }
                        // One the API had already, or a retry that sent it again, counts as all of it once.
                        report(steps = 1, bytes = file.length() - counted)
                    }
                }.awaitAll()
            }
        } finally {
            files.forEachIndexed { index, (_, _, file) ->
                if (file != sources[index].third) {
                    file.delete()
                    synchronized(sending) { sending -= file }
                }
            }
        }
    }

    /** The file's MD5, as R2 gives an object put in one piece for its ETag. */
    private fun md5(file: File): String {
        val digest = MessageDigest.getInstance("MD5")
        file.inputStream().use { input ->
            val buffer = ByteArray(64 * 1024)
            while (true) {
                val read = input.read(buffer)
                if (read < 0) break
                digest.update(buffer, 0, read)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    /** The type the API takes a photo as, from the extension it was copied in with. */
    private fun contentTypeOf(file: File): String = mediaTypeOf(file.extension) ?: error("The API doesn't take .${file.extension} files")
}
