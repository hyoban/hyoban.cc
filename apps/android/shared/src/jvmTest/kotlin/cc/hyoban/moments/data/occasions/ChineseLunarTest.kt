package cc.hyoban.moments.data.occasions

import java.time.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals

/** Days ICU's computed calendar put a day off, as China's published calendar has them. */
class ChineseLunarTest {
    private fun day(y: Int, m: Int, d: Int) = ChineseLunar.of(LocalDate.of(y, m, d))

    @Test fun springFestivals() {
        assertEquals(LunarDay(12, 29, false), day(2027, 2, 5))
        assertEquals(LunarDay(1, 1, false), day(2027, 2, 6))
        assertEquals(LunarDay(12, 30, false), day(2030, 2, 2))
        assertEquals(LunarDay(1, 1, false), day(2030, 2, 3))
    }

    @Test fun monthStarts() {
        assertEquals(LunarDay(7, 1, false), day(2012, 8, 17))
        assertEquals(LunarDay(9, 30, false), day(2018, 11, 7))
        assertEquals(LunarDay(10, 1, false), day(2018, 11, 8))
    }

    @Test fun leapMonths() {
        assertEquals(LunarDay(6, 1, true), day(1987, 7, 26))
        assertEquals(LunarDay(6, 1, true), day(2025, 7, 25))
    }
}
