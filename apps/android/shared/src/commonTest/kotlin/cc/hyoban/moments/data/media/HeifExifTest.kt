package cc.hyoban.moments.data.media

import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class HeifExifTest {
    private fun bytes(write: DataOutputStream.() -> Unit): ByteArray =
        ByteArrayOutputStream().also { DataOutputStream(it).write() }.toByteArray()

    private fun box(type: String, body: ByteArray, size: Int = 8 + body.size) = bytes {
        writeInt(size)
        writeBytes(type)
        write(body)
    }

    private fun full(type: String, version: Int, body: ByteArray) = box(type, byteArrayOf(version.toByte(), 0, 0, 0) + body)

    private fun infe(id: Int, type: String) = full("infe", 2, bytes {
        writeShort(id)
        writeShort(0)
        writeBytes(type)
        writeByte(0)
    })

    /** A HEIF whose image is item 1 and EXIF item 2, at [exifAt] for [exifLength], built as [method] says. */
    private fun heif(exifAt: Int, exifLength: Int, method: Int = 0): ByteArray {
        val iinf = full("iinf", 0, bytes { writeShort(2) } + infe(1, "hvc1") + infe(2, "Exif"))
        val iloc = full("iloc", 1, bytes {
            writeByte(0x44) // offsets and lengths of 4 bytes
            writeByte(0x00) // no base offset, no index
            writeShort(2)
            listOf(Triple(1, 0, 5_000 to 100_000), Triple(2, method, exifAt to exifLength)).forEach { (id, construction, extent) ->
                writeShort(id)
                writeShort(construction)
                writeShort(0)
                writeShort(1)
                writeInt(extent.first)
                writeInt(extent.second)
            }
        })
        val ftyp = box("ftyp", "heic".toByteArray() + byteArrayOf(0, 0, 0, 0) + "mif1heic".toByteArray())
        val meta = full("meta", 0, iinf + iloc)
        // The media data runs on past what was fetched.
        return ftyp + meta + box("mdat", ByteArray(64), size = 2_000_000)
    }

    @Test
    fun endOfExifPastTheHead() {
        assertEquals(10_000L + 458_424, HeifExif.end(heif(10_000, 458_424)))
    }

    @Test
    fun notAHeif() {
        assertNull(HeifExif.end(byteArrayOf(0xff.toByte(), 0xd8.toByte(), 0xff.toByte(), 0xe1.toByte()) + ByteArray(64)))
    }

    @Test
    fun exifKeptInsideTheMetaIsNotInTheFile() {
        assertNull(HeifExif.end(heif(10, 400, method = 1)))
    }

    @Test
    fun metaCutShort() {
        val file = heif(10_000, 458_424)
        assertNull(HeifExif.end(file.copyOf(60)))
    }
}
