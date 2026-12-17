package cc.hyoban.moments.ui.viewer

import coil3.disk.DiskCache
import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Path.Companion.toOkioPath

class MotionDataSourceTest {
    private fun rangeServerClient(payload: ByteArray, failFirstAt: Long = -1L): Pair<OkHttpClient, MutableList<String>> {
        val seenRanges = mutableListOf<String>()
        var injectedFailure = false
        val client = OkHttpClient.Builder()
            .addInterceptor(
                Interceptor { chain ->
                    val req = chain.request()
                    val range = req.header("Range") ?: "bytes=0-"
                    synchronized(seenRanges) { seenRanges += range }
                    val parsed = Regex("""bytes=(\d+)-(\d*)""").matchEntire(range)!!
                    val start = parsed.groupValues[1].toLong()
                    val end = parsed.groupValues[2].toLongOrNull()?.coerceAtMost(payload.size - 1L) ?: (payload.size - 1L)
                    if (failFirstAt >= 0L && start == failFirstAt && !injectedFailure) {
                        injectedFailure = true
                        throw java.io.IOException("simulated transient proxy reset")
                    }
                    val slice = payload.copyOfRange(start.toInt(), end.toInt() + 1)
                    Response.Builder()
                        .request(req)
                        .protocol(Protocol.HTTP_1_1)
                        .code(206)
                        .message("Partial Content")
                        .header("Content-Range", "bytes $start-$end/${payload.size}")
                        .body(slice.toResponseBody("video/mp4".toMediaType()))
                        .build()
                },
            )
            .build()
        return client to seenRanges
    }

    @Test
    fun jumpsToTrailingMoovFillsGapAndCommitsWholeClipToDiskCache() {
        val root = Files.createTempDirectory("motion-ds-test").toFile()
        try {
            val payload = ByteArray(600_000) { idx -> ((idx * 31 + 7) and 0xff).toByte() }
            val prefixOffset = 100_000L // Motion photo JPEG prefix before MP4 clip
            val expectedClip = payload.copyOfRange(prefixOffset.toInt(), payload.size)
            val (client, _) = rangeServerClient(payload, failFirstAt = prefixOffset + 450_000L)
            val disk = DiskCache.Builder()
                .directory(File(root, "cache").toOkioPath())
                .maxSizeBytes(10L * 1024 * 1024)
                .build()
            val cacheKey = MotionCache.keyOf("test-clip", prefixOffset)

            val ds = ChunkedHttpMediaDataSource(
                client = client,
                url = "https://media.example.com/motion.jpg",
                headers = mapOf("X-Test" to "1"),
                startOffset = prefixOffset,
                tempDir = File(root, "active"),
                cache = disk,
                hashedCacheKey = cacheKey,
            )
            ds.use {
                assertEquals(expectedClip.size.toLong(), ds.size)

                // Read 16 KiB header at 0 (readAt may return partial chunks for low latency)
                val head = ByteArray(16_384)
                var headGot = 0
                while (headGot < head.size) {
                    val n = ds.readAt(headGot.toLong(), head, headGot, head.size - headGot)
                    check(n > 0)
                    headGot += n
                }
                assertContentEquals(expectedClip.copyOfRange(0, 16_384), head)

                // Jump to trailing 50 KiB (simulating NuPlayer reading trailing moov atom + transient retry)
                val tailOffset = 450_000L
                val tail = ByteArray(50_000)
                var got = 0
                while (got < tail.size) {
                    val n = ds.readAt(tailOffset + got, tail, got, tail.size - got)
                    check(n > 0)
                    got += n
                }
                assertContentEquals(expectedClip.copyOfRange(450_000, 500_000), tail)

                // Jump back to 16_384 and stream body until completion
                val middle = ByteArray(450_000 - 16_384)
                var midGot = 0
                while (midGot < middle.size) {
                    val n = ds.readAt(16_384L + midGot, middle, midGot, minOf(32_768, middle.size - midGot))
                    check(n > 0)
                    midGot += n
                }
                assertContentEquals(expectedClip.copyOfRange(16_384, 450_000), middle)
                assertEquals(-1, ds.readAt(expectedClip.size.toLong(), ByteArray(8), 0, 8))
            }

            // Ensure background commit completed before asserting snapshot
            ds.awaitCacheCommit()
            val snap = disk.openSnapshot(cacheKey)
            assertNotNull(snap, "Expected completed clip to be committed into MotionCache DiskCache")
            snap.use {
                assertContentEquals(expectedClip, it.data.toFile().readBytes())
            }
            disk.shutdown()
        } finally {
            root.deleteRecursively()
        }
    }
}
