package cc.hyoban.moments

import cc.hyoban.moments.res.Res
import cc.hyoban.moments.res.albums_count
import cc.hyoban.moments.res.footprints_title
import cc.hyoban.moments.res.ledger_error_end
import cc.hyoban.moments.res.lunar_days
import cc.hyoban.moments.res.lunar_months
import cc.hyoban.moments.res.map_time_clear
import cc.hyoban.moments.res.notification_channel_publishing
import cc.hyoban.moments.res.pluralTextOf
import cc.hyoban.moments.res.textOf
import java.util.Locale
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking
import org.jetbrains.compose.resources.getStringArray

class ComposeResourcesTest {
    @Test
    fun compactedCvrDecodesStringsPluralsAndArraysInBothLanguages() {
        val original = Locale.getDefault()
        try {
            Locale.setDefault(Locale.SIMPLIFIED_CHINESE)
            assertEquals("足迹", textOf(Res.string.footprints_title))
            assertEquals("不再单独设时间", textOf(Res.string.map_time_clear))
            assertTrue(pluralTextOf(Res.plurals.albums_count, 3, 3).contains("3"))
            val days = runBlocking { getStringArray(Res.array.lunar_days) }
            val months = runBlocking { getStringArray(Res.array.lunar_months) }
            assertEquals(30, days.size)
            assertEquals("初一", days.first())
            assertEquals(12, months.size)
            assertEquals("正月", months.first())

            Locale.setDefault(Locale.ENGLISH)
            assertEquals("Footprints", textOf(Res.string.footprints_title))
            assertEquals("Stop its own time", textOf(Res.string.map_time_clear))
            assertTrue(pluralTextOf(Res.plurals.albums_count, 1, 1).contains("1"))
            assertTrue(pluralTextOf(Res.plurals.albums_count, 3, 3).contains("3"))

            assertEquals("footprints_title", Res.string.footprints_title.key)
            assertEquals("ledger_error_end", Res.string.ledger_error_end.key)
            assertEquals("notification_channel_publishing", Res.string.notification_channel_publishing.key)
        } finally {
            Locale.setDefault(original)
        }
    }
}
