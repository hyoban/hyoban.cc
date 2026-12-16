package cc.hyoban.moments

import cc.hyoban.moments.data.things.Checkin
import cc.hyoban.moments.ledger.Txn
import cc.hyoban.moments.ledger.TxnKind
import cc.hyoban.moments.plugins.BillRecord
import cc.hyoban.moments.plugins.CheckinAnchor
import cc.hyoban.moments.ledger.Ledger
import cc.hyoban.moments.ui.feed.ChatItem
import cc.hyoban.moments.ui.feed.DayItem
import cc.hyoban.moments.ui.feed.at
import cc.hyoban.moments.ui.feed.chatItems
import cc.hyoban.moments.ui.feed.newestFirst
import kotlin.test.Test
import kotlin.test.assertEquals
import cc.hyoban.moments.data.spec.MomentRecord
import cc.hyoban.moments.ledger.AutoLinks

class ChatItemsTest {
    private fun bill(id: String, minute: Long) = Txn(id, "book", TxnKind.EXPENSE, 1_700_000_000_000L + minute * 60_000L, 480, 100, "CNY")

    private fun bills(vararg txns: Txn) = txns.map { DayItem.Record(BillRecord(it, Ledger())) }

    @Test
    fun `a check-in comes from the right and sets the records around it apart, each run whole`() {
        val stop = Checkin("s", "2023-11-14T23:00:00Z", "Cafe")
        val items = chatItems(
            bills(bill("a", 0), bill("b", 300)) + DayItem.Anchor(CheckinAnchor(stop)) + bills(bill("c", 400)),
        )
        assertEquals(listOf("records-bill-a", "checkin-s", "records-bill-c"), items.map { it.key })
        assertEquals(2, (items[0] as ChatItem.Records).lines.size)
    }

    @Test
    fun `a day read from its latest turns its bubbles and their lines around, each bubble keeping its key as it grows`() {
        val stop = Checkin("s", "2023-11-14T23:00:00Z", "Cafe")
        val day = { last: List<DayItem> -> newestFirst(chatItems(bills(bill("a", 0)) + DayItem.Anchor(CheckinAnchor(stop)) + last)) }
        val items = day(bills(bill("b", 300), bill("c", 400)))
        assertEquals(listOf("records-bill-b", "checkin-s", "records-bill-a"), items.map { it.key })
        assertEquals(listOf("bill-c", "bill-b"), (items[0] as ChatItem.Records).lines.map { it.key })
        assertEquals("records-bill-b", day(bills(bill("b", 300), bill("c", 400), bill("d", 500)))[0].key)
    }

    @Test
    fun `a run of records is parted where a trip begins, and each bubble says when it was`() {
        val begins = 1_700_000_000_000L + 100 * 60_000L
        val items = chatItems(bills(bill("a", 0), bill("b", 100), bill("c", 200)), breakAt = begins)
        assertEquals(listOf("records-bill-a", "records-bill-b"), items.map { it.key })
        assertEquals(listOf(1_700_000_000_000L, begins), items.map { it.at() })
        assertEquals(1, chatItems(bills(bill("a", 0), bill("b", 100))).size, "without a trip, one bubble")
    }

    @Test
    fun `a bill goes with the one Moment or check-in its time overlaps, and with none when several do`() {
        val at = "2023-11-14T22:13:20Z" // 1_700_000_000_000
        val moment = MomentRecord(uid = "m", occurredAt = at, text = "noodles", createdAt = at, updatedAt = at)
        val links = AutoLinks(listOf(moment), listOf(Checkin("t", "2023-11-14T22:14:20Z", "Shop")))
        assertEquals("m", links.of(bill("a", 0)))
        assertEquals("t", links.of(bill("b", 1)))
        assertEquals(null, links.of(bill("c", 2)), "a minute off overlaps nothing")
        val lasting = bill("d", 0).let { it.copy(end = it.time + 60_000) }
        assertEquals(null, links.of(lasting), "over both")
        val same = AutoLinks(listOf(moment), listOf(Checkin("s", at, "Cafe")))
        assertEquals(null, same.of(bill("e", 0)), "a Moment and a check-in at its time")
    }

    @Test
    fun `a bill goes with the stay its time overlaps to the minute, ends included, unless another record's does too`() {
        val mall = Checkin("mall", "2023-11-14T22:00:00Z", "Mall", end = "2023-11-14T23:00:00Z")
        val shop = Checkin("shop", "2023-11-14T22:10:00Z", "Shop", end = "2023-11-14T22:20:00Z")
        val links = AutoLinks(emptyList(), listOf(mall, shop))
        assertEquals(null, links.of(bill("a", 0)), "in the shop, so in the mall too")
        assertEquals("mall", links.of(bill("b", 30)))
        assertEquals(null, links.of(bill("c", 70)), "after the stay")
        assertEquals("mall", links.of(bill("d", 46).let { it.copy(time = it.time + 40_000) }), "at the stay's very end")
        // Told apart to the minute: a bill written at 22:10 is in a stay that began at 22:10:28.
        val late = Checkin("late", "2023-11-14T22:10:28Z", "Noodles", end = "2023-11-14T22:34:00Z")
        val written = Txn("w", "book", TxnKind.EXPENSE, 1_700_000_000_000L - 200_000L, 480, 100, "CNY") // 22:10:00
        assertEquals("late", AutoLinks(emptyList(), listOf(late)).of(written))
        assertEquals(null, AutoLinks(emptyList(), listOf(late)).of(written.copy(time = written.time - 60_000)), "a minute before")
        val plain = Checkin("p", "2023-11-14T22:10:00Z", "Cafe")
        assertEquals(null, AutoLinks(emptyList(), listOf(plain)).of(bill("e", 0)), "a check-in with no end covers only its very minute")
    }
}
