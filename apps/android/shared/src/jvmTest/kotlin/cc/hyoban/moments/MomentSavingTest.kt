package cc.hyoban.moments

import cc.hyoban.moments.ui.compose.SaveTap
import cc.hyoban.moments.ui.compose.losesOnLeave
import cc.hyoban.moments.ui.compose.saveTap
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class MomentSavingTest {
    @Test
    fun emptyMomentAsksForWords() {
        assertEquals(SaveTap.EMPTY, saveTap(withMoment = true, written = false, keptAlone = false, spentAtPlace = false, editing = false, changed = false))
    }

    @Test
    fun placeAloneIsKept() {
        assertEquals(SaveTap.SAVE, saveTap(withMoment = true, written = false, keptAlone = true, spentAtPlace = false, editing = false, changed = true))
    }

    @Test
    fun mealAtAPlaceNeedsNoWords() {
        assertEquals(SaveTap.SAVE, saveTap(withMoment = true, written = false, keptAlone = false, spentAtPlace = true, editing = false, changed = true))
        assertEquals(SaveTap.SAVE, saveTap(withMoment = true, written = false, keptAlone = false, spentAtPlace = true, editing = true, changed = true))
    }

    @Test
    fun billAloneNeedsNoWords() {
        assertEquals(SaveTap.SAVE, saveTap(withMoment = false, written = false, keptAlone = false, spentAtPlace = false, editing = false, changed = true))
    }

    @Test
    fun unchangedEditCloses() {
        assertEquals(SaveTap.LEAVE, saveTap(withMoment = true, written = true, keptAlone = false, spentAtPlace = false, editing = true, changed = false))
        assertEquals(SaveTap.SAVE, saveTap(withMoment = true, written = true, keptAlone = false, spentAtPlace = false, editing = true, changed = true))
    }

    @Test
    fun newMomentLosesWhatIsWritten() {
        assertFalse(losesOnLeave(editing = false, withMoment = true, written = false, partsHold = false, partsWritten = false, momentChanged = true, kindChanged = false))
        assertTrue(losesOnLeave(editing = false, withMoment = true, written = true, partsHold = false, partsWritten = false, momentChanged = true, kindChanged = false))
        // A part holding something counts only with a Moment; a part written alone counts either way.
        assertFalse(losesOnLeave(editing = false, withMoment = false, written = false, partsHold = true, partsWritten = false, momentChanged = true, kindChanged = false))
        assertTrue(losesOnLeave(editing = false, withMoment = false, written = false, partsHold = false, partsWritten = true, momentChanged = true, kindChanged = false))
    }

    @Test
    fun editLosesItsChanges() {
        assertFalse(losesOnLeave(editing = true, withMoment = true, written = true, partsHold = true, partsWritten = true, momentChanged = false, kindChanged = false))
        assertTrue(losesOnLeave(editing = true, withMoment = true, written = true, partsHold = false, partsWritten = false, momentChanged = false, kindChanged = true))
    }
}
