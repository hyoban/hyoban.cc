package cc.hyoban.moments

import cc.hyoban.moments.plugins.PhonePlugins
import cc.hyoban.moments.plugins.PhonePoints
import cc.hyoban.moments.plugins.Plugins
import cc.hyoban.moments.ui.BarGeometry
import cc.hyoban.moments.ui.GlassBar
import cc.hyoban.moments.ui.LedgerHome
import cc.hyoban.moments.ui.Occasions
import cc.hyoban.moments.ui.Rides
import cc.hyoban.moments.ui.Things
import cc.hyoban.moments.ui.flungTo
import cc.hyoban.moments.ui.jellyTarget
import cc.hyoban.moments.ui.overdragged
import cc.hyoban.moments.ui.rubberBand
import cc.hyoban.moments.ui.rowsOpacity
import cc.hyoban.moments.ui.tabsOpacity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GlassTabBarTest {
    private val bar = BarGeometry(4, vertical = false, density = 1f)

    @Test fun `four slots overlap along a bar of 288`() {
        assertEquals(288f, bar.length, 0.01f)
        assertEquals(42f, bar.center(0), 0.01f)
        assertEquals(246f, bar.center(3), 0.01f)
    }

    @Test fun `with less room the slots overlap more, then narrow`() {
        val tight = BarGeometry(4, vertical = false, density = 1f, maxLength = 280f)
        assertEquals(280f, tight.length, 0.01f)
        assertEquals(76f, tight.item, 0.01f)
        assertEquals((280f - 8f - 76f) / 3f, tight.stride, 0.01f)
        val tighter = BarGeometry(4, vertical = false, density = 1f, maxLength = 200f)
        assertEquals(200f, tighter.length, 0.01f)
        assertTrue(tighter.item < 76f)
        assertEquals(tighter.item * 0.8f, tighter.stride, 0.01f)
        assertEquals(200f - 4f - tighter.item / 2f, tighter.center(3), 0.01f)
    }

    @Test fun `a finger picks the nearest slot and the last slot reaches past the bar's end`() {
        assertEquals(0, bar.slotAt(-20f))
        assertEquals(1, bar.slotAt(bar.center(1) + 20f))
        assertEquals(3, bar.slotAt(400f))
        assertFalse(bar.onLast(bar.center(2)))
        assertTrue(bar.onLast(bar.center(3) - bar.stride / 2f))
        assertTrue(bar.onLast(400f))
    }

    @Test fun `past either end the lens is held back by a rubber band`() {
        assertEquals(2f, overdragged(2f, 3), 0f)
        val past = overdragged(5f, 3)
        assertTrue(past > 3f && past < 3f + GlassBar.OVERDRAG)
        assertTrue(overdragged(-10f, 3) > -GlassBar.OVERDRAG)
        assertEquals(0f, rubberBand(0f, 10f), 0f)
        assertTrue(rubberBand(1000f, 10f) < 10f)
    }

    @Test fun `a flick carries the lens on at most one tab past the finger's`() {
        assertEquals(1, flungTo(1f, 0f, 1, 3))
        assertEquals(2, flungTo(1.3f, 4f, 1, 3))
        assertEquals(2, flungTo(1f, 100f, 1, 3))
        assertEquals(0, flungTo(1f, -100f, 1, 3))
        assertEquals(3, flungTo(3f, 100f, 3, 3))
    }

    @Test fun `the lens stretches as it speeds and squashes as it brakes`() {
        assertEquals(0f, jellyTarget(0f, 0f), 0f)
        assertTrue(jellyTarget(3f, 0f) > 0f)
        assertTrue(jellyTarget(3f, 0f) < GlassBar.JELLY_STRETCH)
        assertTrue(jellyTarget(0.1f, -200f) < 0f)
    }

    @Test fun `the glass is never empty while it grows into the menu`() {
        for (step in 0..100) {
            val t = step / 100f
            assertTrue("at $t", tabsOpacity(t) + rowsOpacity(t) > 0.2f)
        }
        assertEquals(1f, tabsOpacity(0f), 0f)
        assertEquals(0f, rowsOpacity(0f), 0f)
        assertEquals(1f, rowsOpacity(1f), 0f)
        assertEquals(0f, tabsOpacity(1f), 0f)
    }

    @Test fun `the menu lists the ledger, things, occasions and rides in plugin order`() {
        Plugins.install(PhonePlugins.all)
        assertEquals(
            listOf(LedgerHome::class, Things::class, Occasions::class, Rides::class),
            Plugins.registry.all(PhonePoints.menuTabs).map { it.type },
        )
    }

    /** A phone keeps the page last chosen by these: renaming one sends it back to 我. */
    @Test fun `the menu's pages keep the keys they are remembered by`() {
        Plugins.install(PhonePlugins.all)
        assertEquals(
            listOf("ledger", "things", "occasions", "transit"),
            Plugins.registry.all(PhonePoints.menuTabs).map { it.key },
        )
    }
}
