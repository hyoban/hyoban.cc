package cc.hyoban.moments

import cc.hyoban.moments.data.store.onlyMoves
import cc.hyoban.moments.data.store.categoryLabel
import cc.hyoban.moments.data.store.entry
import cc.hyoban.moments.data.store.isPublic
import cc.hyoban.moments.data.store.pendingBills
import cc.hyoban.moments.data.store.publicPart
import cc.hyoban.moments.data.store.readoptions
import cc.hyoban.moments.data.store.reverted
import cc.hyoban.moments.data.store.writtenSincePublished
import cc.hyoban.moments.data.store.SiteBill
import cc.hyoban.moments.data.store.SiteSpot
import cc.hyoban.moments.data.store.Outside
import cc.hyoban.moments.data.store.asKept
import cc.hyoban.moments.data.store.samePart
import cc.hyoban.moments.data.store.undo
import cc.hyoban.moments.data.spec.Entries
import cc.hyoban.moments.plugins.after
import cc.hyoban.moments.ui.ledger.timeText
import cc.hyoban.moments.plugins.before
import cc.hyoban.moments.plugins.group
import cc.hyoban.moments.ledger.Book
import cc.hyoban.moments.ledger.Category
import cc.hyoban.moments.ledger.CategoryType
import cc.hyoban.moments.ledger.Ledger
import cc.hyoban.moments.ledger.Txn
import cc.hyoban.moments.ledger.TxnKind
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import cc.hyoban.moments.data.spec.MomentCost
import cc.hyoban.moments.data.spec.MomentRecord
import cc.hyoban.moments.data.spec.TripRecord
import cc.hyoban.moments.ledger.Account
import cc.hyoban.moments.ledger.LedgerBackup
import cc.hyoban.moments.ledger.Payment
import cc.hyoban.moments.ledger.spendingOf
import cc.hyoban.moments.ledger.txnsOfTrip
import cc.hyoban.moments.plugins.BillGroup
import cc.hyoban.moments.ui.ledger.QuickBillState
import cc.hyoban.moments.ui.ledger.costsSpent
import cc.hyoban.moments.ui.ledger.startAccount
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.OffsetDateTime
import java.time.ZoneOffset
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/** What of the ledger and the footprints goes public: a bill by its book's say or its own, a span simplified. */
class OutsideTest {
    private val book = Book("B", "日常")
    private val food = Category("F", "B", CategoryType.EXPENSE, "餐饮")
    private val snack = Category("S", "B", CategoryType.EXPENSE, "零食", parent = "F")
    private val time = 1_790_000_000_000
    private val txn = Txn(
        id = "01K7TYA270CFFQRXN6M58XARSB", book = "B", kind = TxnKind.EXPENSE, time = time, offsetMinutes = 480,
        amount = 1250, currency = "CNY", category = "S", account = "wallet", note = "奶茶",
    )

    private fun ledger(vararg txns: Txn, public: Boolean = false) =
        Ledger(books = listOf(book.copy(visibility = if (public) "public" else "private")), categories = listOf(food, snack), txns = txns.toList())

    @Test
    fun `a published bill whose note alone changed waits to publish`() {
        val published = txn.copy(published = ledger(txn, public = true).publicPart(txn).toString())
        assertTrue(ledger(published, public = true).pendingBills().isEmpty())
        val renoted = published.copy(note = "奶茶 少冰")
        assertEquals(listOf(renoted.id), ledger(renoted, public = true).pendingBills().map { it.txn.id })
        // A bill a Moment still carries waits to go out of it, nothing else changed, and can't be taken back.
        val carried = published.copy(carrier = "m-1")
        val moving = ledger(carried, public = true).pendingBills().single()
        assertTrue(moving.onlyMoves)
        assertEquals(false, ledger(carried.copy(note = "奶茶 少冰"), public = true).pendingBills().single().onlyMoves)
        // Its note taken away, likewise.
        assertEquals(1, ledger(published.copy(note = ""), public = true).pendingBills().size)
    }

    @Test
    fun `a bill the sheet updates with a new note waits to publish`() {
        val published = txn.copy(published = ledger(txn, public = true).publicPart(txn).toString())
        val ledger = ledger(published, public = true)
        val state = QuickBillState(ledger, published.time)
        state.fill(ledger, Payment(published.amount, "奶茶 少冰", published.time, "wallet", "S"), published)
        val at = OffsetDateTime.parse(state.draft.time)
        val written = state.draft.toTxn(ledger, at, published, null, null) { error(it.key) }!!
        val updated = cc.hyoban.moments.ui.ledger.updated(published, written)
        assertEquals("奶茶 少冰", updated.note)
        assertEquals(published.published, updated.published)
        assertEquals(1, ledger(updated, public = true).pendingBills().size)
    }

    @Test
    fun `clearing a public bill's change gives back what the site has of it`() {
        val published = txn.copy(published = ledger(txn, public = true).publicPart(txn).toString())
        val changed = published.copy(note = "奶茶 少冰", amount = 1300, category = "F")
        val here = ledger(changed, public = true)
        val back = here.reverted(here.pendingBills().single(), now = 7)!!
        assertEquals("奶茶", back.note)
        assertEquals(1250, back.amount)
        assertEquals("S", back.category)
        assertEquals(7, back.updatedAt)
        // Taken back, nothing waits.
        assertTrue(ledger(back, public = true).pendingBills().isEmpty())
    }

    @Test
    fun `clearing gives back a deleted bill, and a moved one its time and place`() {
        val published = txn.copy(published = ledger(txn, public = true).publicPart(txn).toString())
        val gone = Ledger(books = listOf(book.copy(visibility = "public")), categories = listOf(food, snack), gone = listOf(published))
        val change = gone.pendingBills().single()
        assertTrue(change.deleted)
        assertEquals(published.id, gone.reverted(change)!!.id)
        val moved = published.copy(time = time + 3_600_000)
        val site = mapOf(published.id to SiteSpot(Instant.ofEpochMilli(time).atOffset(ZoneOffset.ofHours(8)).toString(), "p-1"))
        val here = ledger(moved, public = true)
        val back = here.reverted(here.pendingBills(site).single())!!
        assertEquals(time, back.time)
        assertEquals("p-1", back.place)
    }

    @Test
    fun `a bill that ended publishes its end, and a changed end waits`() {
        val ended = txn.copy(end = time + 2 * 3_600_000)
        val change = ledger(ended, public = true).pendingBills().single()
        val entry = change.entry()
        assertEquals(ended.endAt, entry["end"]!!.jsonPrimitive.content)
        assertEquals(ended.at, entry["at"]!!.jsonPrimitive.content)
        assertNull(ledger(txn, public = true).pendingBills().single().entry()["end"])
        // The site has it ending then; here it ends later, or not at all.
        val published = ended.copy(published = ledger(ended, public = true).publicPart(ended).toString())
        val site = mapOf(published.id to SiteSpot(ended.at, null, ended.endAt))
        assertTrue(ledger(published, public = true).pendingBills(site).isEmpty())
        val later = published.copy(end = time + 3 * 3_600_000)
        val here = ledger(later, public = true)
        val moved = here.pendingBills(site).single()
        assertEquals(ended.end, here.reverted(moved)!!.end)
        assertEquals(1, ledger(published.copy(end = null), public = true).pendingBills(site).size)
    }

    @Test
    fun `a bill's end must come after its start`() {
        val ledger = ledger(txn, public = true).copy(accounts = listOf(Account("wallet", "钱包")))
        val state = QuickBillState(ledger, time)
        state.draft.amount = "12.5"
        state.draft.account = "wallet"
        val at = OffsetDateTime.parse(state.draft.time)
        state.draft.end = at.minusMinutes(5).toString()
        var said: String? = null
        assertNull(state.draft.toTxn(ledger, at, null, null, null) { said = it.key })
        assertEquals("ledger_error_end", said)
        state.draft.end = at.plusMinutes(90).toString()
        assertEquals(time + 90 * 60_000, state.draft.toTxn(ledger, at, null, null, null) { error(it.key) }!!.end)
    }

    @Test
    fun `a changed bill without an account stays without one`() {
        val imported = txn.copy(id = "imported", account = null)
        val ledger = ledger(txn, public = true).let { it.copy(accounts = listOf(Account("wallet", "钱包")), txns = it.txns + imported) }
        // A new bill starts with the account last paid from; a changed one keeps its own, even none.
        assertEquals("wallet", startAccount(ledger, TxnKind.EXPENSE, null, null, null))
        assertNull(startAccount(ledger, TxnKind.EXPENSE, imported, null, null))
        val state = QuickBillState(ledger, time)
        state.draft.amount = "12.5"
        state.draft.account = null
        val at = OffsetDateTime.parse(state.draft.time)
        assertNull(state.draft.toTxn(ledger, at, imported, null, null) { error(it.key) }!!.account)
        var said: String? = null
        assertNull(state.draft.toTxn(ledger, at, null, null, null) { said = it.key })
        assertEquals("ledger_error_account", said)
    }

    @Test
    fun `a bill that ended is shown and counted at its end, published from its start`() {
        // From 23:00 to 01:30 the next day, at +08:00.
        val start = OffsetDateTime.parse("2026-11-28T23:00:00+08:00")
        val overnight = txn.copy(time = start.toInstant().toEpochMilli(), end = start.plusMinutes(150).toInstant().toEpochMilli())
        assertEquals(overnight.end, overnight.shownTime)
        assertEquals("2026-11-29", overnight.dateKey)
        assertEquals(LocalTime.of(1, 30), overnight.local.toLocalTime())
        assertEquals("2026-11-28T23:00:00+08:00", overnight.at)
        assertEquals("2026-11-29T01:30:00+08:00", overnight.endAt)
        // Without an end, its start, as before.
        assertEquals(txn.time, txn.shownTime)
        // Rows show both: the start, and the end after it.
        val sameDay = txn.copy(time = start.minusHours(3).toInstant().toEpochMilli(), end = start.minusMinutes(80).toInstant().toEpochMilli())
        assertEquals("20:00–21:40", sameDay.timeText())
        assertEquals("20:00", sameDay.copy(end = null).timeText())
    }

    @Test
    fun `clearing deletes a bill written since the last publish, and makes one only made public private`() {
        val published = 1_790_000_100_000
        val written = txn.copy(createdAt = published + 60_000)
        val old = txn.copy(id = "01K7TYA270CFFQRXN6M58XAOLD", createdAt = published - 60_000)
        val here = ledger(written, old, public = true).copy(publishedAt = published)
        val changes = here.pendingBills().associateBy { it.txn.id }
        assertTrue(here.writtenSincePublished(changes.getValue(written.id)))
        assertNull(here.reverted(changes.getValue(written.id)))
        assertFalse(here.writtenSincePublished(changes.getValue(old.id)))
        assertEquals("private", here.reverted(changes.getValue(old.id))!!.visibility)
        // Before any publish noted its time, nothing is taken for new.
        val unknown = ledger(written, public = true)
        assertFalse(unknown.writtenSincePublished(unknown.pendingBills().single()))
        assertEquals("private", unknown.reverted(unknown.pendingBills().single())!!.visibility)
    }

    @Test
    fun `a bill is private unless its book or itself says public`() {
        assertFalse(ledger(txn).isPublic(txn))
        assertTrue(ledger(txn, public = true).isPublic(txn))
        assertFalse(ledger(txn, public = true).isPublic(txn.copy(visibility = "private")))
        assertTrue(ledger(txn).isPublic(txn.copy(visibility = "public")))
        assertTrue(ledger(txn).pendingBills().isEmpty())
    }

    @Test
    fun `a book public from a day makes only bills of that day on public`() {
        val day = txn.date
        val from = { start: LocalDate -> Ledger(books = listOf(book.copy(visibility = "public", publicFrom = start.toString())), txns = listOf(txn)) }
        assertTrue(from(day).isPublic(txn))
        assertTrue(from(day.minusDays(1)).isPublic(txn))
        assertFalse(from(day.plusDays(1)).isPublic(txn))
        assertTrue(from(day.plusDays(1)).isPublic(txn.copy(visibility = "public")))
        assertFalse(from(day).isPublic(txn.copy(visibility = "private")))
    }

    @Test
    fun `a bill waiting is new, changed or going off, the site's part read back`() {
        val public = ledger(txn, public = true)
        val new = public.pendingBills().single()
        assertEquals(BillGroup.NEW, new.group)
        val published = txn.copy(published = new.part.toString(), amount = 1300)
        val changed = ledger(published, public = true).pendingBills().single()
        assertEquals(BillGroup.CHANGED, changed.group)
        assertEquals(1250L, changed.before?.cents)
        assertEquals(1300L, changed.after?.cents)
        assertEquals("餐饮 › 零食", changed.before?.category)
        assertEquals(BillGroup.OFF, ledger(published).pendingBills().single().group)
    }

    @Test
    fun `a bill the site has as it is here waits for nothing, however its figures are written`() {
        val part = ledger(txn, public = true).publicPart(txn)!!
        // As the site writes it back: 12.5 for 12.50, a whole amount without its point.
        val site = part.toString().replace("12.5", "12.50")
        assertTrue(ledger(txn.copy(published = site), public = true).pendingBills().isEmpty())
        val whole = txn.copy(amount = 3000)
        val wholePart = ledger(whole, public = true).publicPart(whole)!!.toString()
        assertTrue(wholePart.contains("30.0"))
        assertTrue(ledger(whole.copy(published = wholePart.replace("30.0", "30")), public = true).pendingBills().isEmpty())
    }

    @Test
    fun `a published bill deleted here is taken off, with no undo`() {
        val change = Ledger(books = listOf(book), gone = listOf(txn.copy(published = "{}"))).pendingBills().single()
        assertTrue(change.deleted)
        assertNull(change.part)
        assertNull(change.undo())
    }

    @Test
    fun `a bill an import gave a new id takes back the site's`() {
        val part = ledger(txn, public = true).publicPart(txn)!!
        val at = Instant.ofEpochMilli(txn.time).atOffset(ZoneOffset.ofHours(8)).toString()
        val site = listOf(
            SiteBill("OLD", at, part, moment = false),
            SiteBill("M1", at, part, moment = true),
            SiteBill("OTHER", at, Entries.billPart("expense", 99.0, "CNY", null, null), moment = false),
        )
        val renamed = txn.copy(id = "NEW", time = txn.time + 60_000)
        assertEquals("OLD", ledger(renamed).readoptions(site)["NEW"]?.uid)
        // One a Moment carries is taken by time and amount as one alone is, once.
        val carried = site.filter { it.uid != "OLD" }
        assertEquals("M1", ledger(renamed).readoptions(carried)["NEW"]?.uid)
        assertTrue(ledger(renamed, txn.copy(id = "KEPT", carrier = "M1")).readoptions(carried).isEmpty())
        assertTrue(ledger(renamed.copy(published = part.toString())).readoptions(site).isEmpty())
        assertTrue(ledger(txn.copy(id = "OLD")).readoptions(site).isEmpty())
        assertTrue(ledger(renamed.copy(time = txn.time + 11 * 60_000)).readoptions(site).isEmpty())
    }

    @Test
    fun `a public bill publishes its amount, category and note, never its account`() {
        val pending = ledger(txn, public = true).pendingBills().single()
        val part = pending.part!!
        assertEquals("12.5", part["amount"]!!.jsonPrimitive.content)
        assertEquals("餐饮 › 零食", part["category"]!!.jsonPrimitive.content)
        assertEquals("奶茶", part["note"]!!.jsonPrimitive.content)
        assertNull(part["account"])
        assertEquals("餐饮 › 零食", ledger(txn).categoryLabel(txn))
        val entry = pending.entry()
        assertEquals(txn.id, entry["uid"]!!.jsonPrimitive.content)
        assertTrue(entry["at"]!!.jsonPrimitive.content.endsWith("+08:00"))
    }

    @Test
    fun `an expense publishes what its refunds brought back, up to what it cost, unless one is private`() {
        val refund = { id: String, amount: Long -> Txn(id = id, book = "B", kind = TxnKind.REFUND, time = time + 1, offsetMinutes = 480, amount = amount, currency = "CNY", related = txn.id) }
        fun part(vararg refunds: Txn) = ledger(txn, *refunds, public = true).publicPart(txn)!!
        assertNull(part()["refunded"])
        assertEquals("12.5", part(refund("R1", 1250))["amount"]!!.jsonPrimitive.content)
        assertEquals("12.5", part(refund("R1", 1250))["refunded"]!!.jsonPrimitive.content)
        assertEquals("5.0", part(refund("R1", 300), refund("R2", 200))["refunded"]!!.jsonPrimitive.content)
        assertEquals("12.5", part(refund("R1", 2000))["refunded"]!!.jsonPrimitive.content)
        assertNull(part(refund("R1", 300).copy(visibility = "private"))["refunded"])
        assertNull(ledger(txn, refund("R1", 300), public = true).publicPart(refund("R1", 300)))
        val published = txn.copy(published = part().toString())
        assertEquals(1, ledger(published, refund("R1", 300), public = true).pendingBills().size)
    }

    @Test
    fun `an expense publishes the days it is spread over, and clearing the change gives back the site's`() {
        val plain = txn.copy(published = ledger(txn, public = true).publicPart(txn).toString())
        val yearly = plain.copy(spreadFrom = "2026-12-01", spreadTo = "2027-11-30")
        val here = ledger(yearly, public = true)
        val change = here.pendingBills().single()
        assertEquals("2026-12-01", change.part!!["spreadFrom"]!!.jsonPrimitive.content)
        assertEquals("2027-11-30", change.part!!["spreadTo"]!!.jsonPrimitive.content)
        assertNull(change.before!!.spreadFrom)
        assertEquals("2027-11-30", change.after!!.spreadTo)
        assertNull(here.reverted(change)!!.spreadFrom)
        // Up to today, it has no last day to say.
        val open = plain.copy(spreadFrom = "2026-12-01")
        val part = ledger(open, public = true).publicPart(open)!!
        assertEquals("2026-12-01", part["spreadFrom"]!!.jsonPrimitive.content)
        assertNull(part["spreadTo"])
        // Published so, it waits for nothing, and a day changed here comes back.
        val published = yearly.copy(published = change.part.toString())
        assertTrue(ledger(published, public = true).pendingBills().isEmpty())
        val moved = ledger(published.copy(spreadTo = null), public = true)
        assertEquals("2027-11-30", moved.reverted(moved.pendingBills().single())!!.spreadTo)
        val income = txn.copy(kind = TxnKind.INCOME, spreadFrom = "2026-12-01")
        assertNull(ledger(income, public = true).publicPart(income)!!["spreadFrom"])
    }

    @Test
    fun `a trip's or a day's spending counts a refund with its expense, wherever either was written`() {
        val refund = Txn(id = "R1", book = "B", kind = TxnKind.REFUND, time = time + 86_400_000, offsetMinutes = 480, amount = 500, currency = "CNY", related = txn.id)
        val books = ledger(txn, refund)
        assertEquals(750L, spendingOf(books, listOf(txn), "CNY").expense)
        assertEquals(0L, spendingOf(books, listOf(refund), "CNY").expense)
        assertEquals(750L, spendingOf(books, listOf(txn, refund), "CNY").expense)
        val alone = refund.copy(related = null)
        assertEquals(-500L, spendingOf(ledger(txn, alone), listOf(alone), "CNY").expense)
    }

    @Test
    fun `a trip's bills are its public expenses and incomes, a refund counted with its expense`() {
        val day = txn.date.toString()
        val trip = TripRecord("T", "T", day, day, createdAt = day, updatedAt = day)
        val refund = Txn(id = "R1", book = "B", kind = TxnKind.REFUND, time = time + 60_000, offsetMinutes = 480, amount = 500, currency = "CNY", related = txn.id)
        val hidden = txn.copy(id = "P1", time = time + 120_000, visibility = "private")
        val books = ledger(txn, refund, hidden, public = true)
        val bills = txnsOfTrip(books, trip)
        assertEquals(listOf(txn.id), bills.map { it.id })
        assertEquals(750L, spendingOf(books, bills, "CNY").expense)
        assertTrue(txnsOfTrip(ledger(txn, refund), trip).isEmpty())
    }

    @Test
    fun `what a trip's Moments cost is each one's own share`() {
        fun moment(uid: String, cost: MomentCost?) =
            MomentRecord(uid, "2026-11-14T12:00:00+08:00", emptyList(), "", cost = cost, createdAt = "2026-11-14", updatedAt = "2026-11-14")
        val meal = moment("A", MomentCost(amount = 120.0, people = 3, kind = "food"))
        val ticket = moment("B", MomentCost(amount = 45.5))
        val none = moment("C", null)
        assertEquals(8550L, costsSpent(listOf(meal, ticket, none), ledger(), "CNY"))
    }

    @Test
    fun `a bill published as it is waits for nothing, one made private again is taken off`() {
        val part = ledger(txn, public = true).pendingBills().single().part.toString()
        val published = txn.copy(published = part)
        assertTrue(ledger(published, public = true).pendingBills().isEmpty())
        val off = ledger(published).pendingBills().single()
        assertNull(off.part)
    }

    @Test
    fun `a backup keeps who sees each book and bill, and what of each was published`() {
        val backup = LedgerBackup(
            books = listOf(book.copy(visibility = "public", publicFrom = "2026-11-15")),
            accounts = emptyList(),
            categories = listOf(food, snack),
            txns = listOf(txn.copy(visibility = "private", published = "{}")),
        )
        val back = LedgerBackup.decode(LedgerBackup.encode(backup))
        assertEquals("public", back.books.single().visibility)
        assertEquals("2026-11-15", back.books.single().publicFrom)
        assertEquals("private", back.txns.single().visibility)
        assertEquals("{}", back.txns.single().published)
    }

    @Test
    fun `a bill the site kept less of stays to publish`() {
        val withRefund = Entries.billPart("expense", 12.5, "CNY", "餐饮 › 零食", "奶茶", refunded = 5.0)
        val withoutRefund = Entries.billPart("expense", 12.5, "CNY", "餐饮 › 零食", "奶茶")
        val sent = ledger(txn, public = true).pendingBills().single().copy(part = withRefund)
        // An older API dropped the refund it didn't know: the site's part is noted, so it waits again.
        val kept = Outside(listOf(sent)).asKept(mapOf(txn.id to withRefund), mapOf(txn.id to withoutRefund)).bills.single()
        assertEquals(withoutRefund, kept.part)
        val noted = txn.copy(published = kept.part.toString())
        assertEquals(1, Ledger(books = listOf(book.copy(visibility = "public")), categories = listOf(food, snack), txns = listOf(noted, refundOf(txn, 500))).pendingBills().size)
        // Kept whole, or the same figures written another way, it is the site's as sent.
        assertEquals(withRefund, Outside(listOf(sent)).asKept(mapOf(txn.id to withRefund), mapOf(txn.id to withRefund)).bills.single().part)
        val rewritten = JsonObject(withRefund + ("amount" to JsonPrimitive(12.50)))
        assertTrue(samePart(withRefund, rewritten))
        assertEquals(withRefund, Outside(listOf(sent)).asKept(mapOf(txn.id to withRefund), mapOf(txn.id to rewritten)).bills.single().part)
    }

    private fun refundOf(expense: Txn, cents: Long) = expense.copy(id = "R", kind = TxnKind.REFUND, amount = cents, related = expense.id, published = null)

    @Test
    fun `a published bill moved to another time or place waits to publish again`() {
        val part = ledger(txn, public = true).publicPart(txn)!!
        val published = txn.copy(published = part.toString())
        val at = Instant.ofEpochMilli(txn.time).atOffset(ZoneOffset.ofHours(8)).toString()
        val earlier = Instant.ofEpochMilli(txn.time - 120_000).atOffset(ZoneOffset.ofHours(8)).toString()
        val public = { bill: Txn -> ledger(bill, public = true) }
        // Where the site has it as it is here, nothing waits.
        assertTrue(public(published).pendingBills(mapOf(txn.id to SiteSpot(at, null))).isEmpty())
        // Two minutes later here than there, it waits, the site's time beside it.
        val moved = public(published).pendingBills(mapOf(txn.id to SiteSpot(earlier, null))).single()
        assertEquals(BillGroup.CHANGED, moved.group)
        assertEquals(earlier, moved.site?.at)
        // So does one at a place the site doesn't have.
        assertEquals(1, public(published.copy(place = "p-shop")).pendingBills(mapOf(txn.id to SiteSpot(at, null))).size)
        // A bill made part way through a second is where the site has it to the second.
        val seconds = published.copy(time = txn.time + 400)
        assertTrue(public(seconds).pendingBills(mapOf(txn.id to SiteSpot(seconds.at, null))).isEmpty())
        // A bill a Moment carries goes out of it at its own time and place, whatever the site has.
        val out = public(published.copy(carrier = "M1")).pendingBills(mapOf(txn.id to SiteSpot(earlier, null))).single()
        assertNull(out.site)
    }
}
