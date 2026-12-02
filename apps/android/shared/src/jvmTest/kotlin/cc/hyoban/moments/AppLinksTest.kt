package cc.hyoban.moments

import cc.hyoban.moments.plugins.AppLink
import cc.hyoban.moments.ui.Atlas
import cc.hyoban.moments.ui.EditMoment
import cc.hyoban.moments.ui.Moment
import cc.hyoban.moments.ui.NewMoment
import cc.hyoban.moments.ui.TripEdit
import cc.hyoban.moments.ui.routeOf
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class AppLinksTest {
    private fun link(host: String, id: String? = null) = AppLink(host, id) { null }

    @Test
    fun namesTheAppsOwnPages() {
        assertEquals(Atlas, routeOf(link("trips")))
        assertEquals(NewMoment(), routeOf(link("new")))
        assertEquals(Moment("m1"), routeOf(link("moment", "m1")))
        assertEquals(EditMoment("m1"), routeOf(link("edit", "m1")))
        assertEquals(TripEdit("t1"), routeOf(link("trip-edit", "t1")))
    }

    @Test
    fun aRecordLinkNeedsItsId() {
        assertNull(routeOf(link("moment")))
    }
}
