package cc.hyoban.moments

import cc.hyoban.moments.data.HttpException
import cc.hyoban.moments.data.ai.BillAnswerException
import cc.hyoban.moments.data.ai.BillAssistant
import cc.hyoban.moments.data.ai.BillReading
import cc.hyoban.moments.ledger.Account
import cc.hyoban.moments.ledger.AccountKind
import cc.hyoban.moments.ledger.Book
import cc.hyoban.moments.ledger.Category
import cc.hyoban.moments.ledger.CategoryType
import cc.hyoban.moments.ledger.Ledger
import cc.hyoban.moments.ledger.Payment
import cc.hyoban.moments.ledger.Txn
import cc.hyoban.moments.ledger.TxnKind
import cc.hyoban.moments.ledger.hasPayment
import cc.hyoban.moments.ledger.paymentLike
import cc.hyoban.moments.res.*
import cc.hyoban.moments.ui.format.billFailure
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.io.IOException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZonedDateTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import cc.hyoban.moments.data.ai.BillUsage

class PaymentsTest {
    private val zone = ZoneId.of("Asia/Shanghai")
    private val ledger = Ledger(
        books = listOf(Book("b", "日常"), Book("old", "旧账本", archived = true)),
        categories = listOf(
            Category("food", "b", CategoryType.EXPENSE, "餐饮"),
            Category("drink", "b", CategoryType.EXPENSE, "饮料", parent = "food"),
            Category("salary", "b", CategoryType.INCOME, "工资"),
            Category("gone", "old", CategoryType.EXPENSE, "旧分类"),
        ),
        accounts = listOf(
            Account("w", "微信零钱", AccountKind.WALLET),
            Account("c", "某某信用卡", AccountKind.CREDIT, opening = 123_45),
            Account("x", "停用的卡", archived = true),
        ),
        txns = listOf(Txn("t", "b", TxnKind.EXPENSE, 1_800_000_000_000, 480, 990, "CNY", note = "过去的账单")),
    )

    @Test
    fun sendsThePageWithTheLedgersNamesAndTheOwnersNotes() {
        val now = ZonedDateTime.of(2026, 1, 2, 12, 30, 0, 0, zone)
        val body = BillAssistant.request("model-x", "某某商城", listOf(" 支付成功 ", "", "¥9.90"), ledger, "备注写商户名", now)
        assertEquals("model-x", body["model"]!!.jsonPrimitive.content)
        val messages = body["messages"]!!.jsonArray
        val system = messages[0].jsonObject["content"]!!.jsonPrimitive.content
        assertTrue(system.startsWith(BillAssistant.INSTRUCTIONS.trimIndent()))
        assertTrue(system.endsWith(BillAssistant.NOTES_HEADING + "\n备注写商户名"))
        val user = messages[1].jsonObject["content"]!!.jsonPrimitive.content
        val page = Json.parseToJsonElement(user).jsonObject
        assertEquals(listOf("支付成功", "¥9.90"), page["texts"]!!.jsonArray.map { it.jsonPrimitive.content })
        assertEquals("Asia/Shanghai", page["zone"]!!.jsonPrimitive.content)
        assertEquals("某某商城", page["app"]!!.jsonPrimitive.content)
        // Expense categories of open books under their book, by short id, with their parents;
        // open accounts by short id, name and kind. No ledger id leaves the phone.
        val books = page["books"]!!.jsonArray.map { it.jsonObject }
        assertEquals(listOf("日常"), books.map { it["name"]!!.jsonPrimitive.content })
        // Whether a bill is public is the owner's to say: the model isn't told what is.
        assertFalse(books[0].containsKey("public"))
        assertEquals(mapOf("c1" to "餐饮", "c2" to "餐饮/饮料"), books[0]["categories"]!!.jsonObject.mapValues { it.value.jsonPrimitive.content })
        assertEquals(mapOf("a1" to "微信零钱 (wallet)", "a2" to "某某信用卡 (credit)"), page["accounts"]!!.jsonObject.mapValues { it.value.jsonPrimitive.content })
        assertFalse(user.contains("\"drink\"") || user.contains("\"food\""))
        // No balances or past bills leave the phone.
        assertFalse(user.contains("12345") || user.contains("opening") || user.contains("过去的账单"))
        // Without notes, the app's instructions alone.
        val bare = BillAssistant.request("m", "某某打车", listOf("交易成功"), ledger, "  ", now)
        assertEquals(BillAssistant.INSTRUCTIONS.trimIndent(), bare["messages"]!!.jsonArray[0].jsonObject["content"]!!.jsonPrimitive.content)
    }

    @Test
    fun leavesWhatIsPublicToTheOwner() {
        assertFalse(BillAssistant.INSTRUCTIONS.contains("public"))
        assertTrue(BillAssistant.INSTRUCTIONS.contains("a second-level one whenever one of the parent's fits"))
    }

    @Test
    fun asksNotToThinkUnlessRefused() {
        val now = ZonedDateTime.of(2026, 1, 2, 12, 30, 0, 0, zone)
        val quiet = BillAssistant.request("m", "某某商城", listOf("支付成功"), ledger, "", now)
        assertEquals("disabled", quiet["thinking"]!!.jsonObject["type"]!!.jsonPrimitive.content)
        assertEquals("false", quiet["enable_thinking"]!!.jsonPrimitive.content)
        assertEquals("0", quiet["temperature"]!!.jsonPrimitive.content)
        val plain = BillAssistant.request("m", "某某商城", listOf("支付成功"), ledger, "", now, quiet = false)
        assertFalse("thinking" in plain || "enable_thinking" in plain || "temperature" in plain)
    }

    @Test
    fun sendsEachTextOnceAndThePageCutToSize() {
        val long = "长".repeat(BillAssistant.TEXT_CHARS + 50)
        val texts = BillAssistant.pageTexts(listOf(" 支付成功 ", "", "¥9.90", "支付成功", long))
        assertEquals(listOf("支付成功", "¥9.90", "长".repeat(BillAssistant.TEXT_CHARS)), texts)
        val many = BillAssistant.pageTexts((1..1000).map { "第 $it 行文字" })
        assertTrue(many.sumOf { it.length } <= BillAssistant.PAGE_CHARS + BillAssistant.TEXT_CHARS)
        assertTrue(many.size < 1000)
    }

    @Test
    fun readsWhatTheServiceSaysItCost() {
        val reply = """{"choices":[{"message":{"content":"{}","reasoning_content":"想一想"}}],"usage":{"prompt_tokens":812,"completion_tokens":40,"completion_tokens_details":{"reasoning_tokens":12}}}"""
        val message = Json.parseToJsonElement(reply).jsonObject["choices"]!!.jsonArray[0].jsonObject["message"]!!.jsonObject
        val usage = BillAssistant.usageOf(reply, message, 900, thinkingOff = true)
        assertEquals(BillUsage(900, 812, 40, 12, 3, true), usage)
        assertEquals(BillUsage(5, null, null, null, 0, false), BillAssistant.usageOf("{}", null, 5, thinkingOff = false))
    }

    @Test
    fun readsThePaymentTheModelFound() {
        val content = """好的：
            {"paid": true, "amount": "1,280.50", "time": "2026-01-02T12:30:05", "note": "某某商店 咖啡", "category": "c2", "account": "a2"}"""
        val time = LocalDateTime.of(2026, 1, 2, 12, 30, 5).atZone(zone).toInstant().toEpochMilli()
        assertEquals(
            BillReading.Paid(Payment(128050, "某某商店 咖啡", time, account = "c", category = "drink")),
            BillAssistant.answer(content, ledger, zone),
        )
    }

    @Test
    fun readsWhenWhatWasPaidForEnded() {
        val content = """{"paid": true, "amount": "15", "time": "2026-01-02T10:00:00", "end": "2026-01-02T12:40:00"}"""
        val start = LocalDateTime.of(2026, 1, 2, 10, 0).atZone(zone).toInstant().toEpochMilli()
        val end = LocalDateTime.of(2026, 1, 2, 12, 40).atZone(zone).toInstant().toEpochMilli()
        assertEquals(BillReading.Paid(Payment(1500, null, start, end = end)), BillAssistant.answer(content, ledger, zone))
        // An end before its start, or with no start, is no end.
        val backwards = """{"paid": true, "amount": "15", "time": "2026-01-02T10:00:00", "end": "2026-01-02T09:00:00"}"""
        assertNull((BillAssistant.answer(backwards, ledger, zone) as BillReading.Paid).payment.end)
        val alone = """{"paid": true, "amount": "15", "end": "2026-01-02T12:40:00"}"""
        assertNull((BillAssistant.answer(alone, ledger, zone) as BillReading.Paid).payment.end)
    }

    @Test
    fun keepsOnlyIdsTheLedgerHas() {
        val content = """{"paid": true, "amount": "9.9", "time": null, "note": null, "category": "c9", "account": "a9"}"""
        assertEquals(
            BillReading.Paid(Payment(990)),
            BillAssistant.answer(content, ledger, zone),
        )
        val unknown = """{"paid": true, "amount": "9.9", "category": "drink", "account": "c"}"""
        assertEquals(BillReading.Paid(Payment(990)), BillAssistant.answer(unknown, ledger, zone))
    }

    @Test
    fun takesNoPaymentFromAPageThatIsNotOne() {
        assertEquals(BillReading.NotPaid, BillAssistant.answer("""{"paid": false}""", ledger, zone))
        assertEquals(BillReading.NotPaid, BillAssistant.answer("""{"paid": true, "amount": "0"}""", ledger, zone))
        assertEquals(BillReading.NotPaid, BillAssistant.answer("""{"paid": true}""", ledger, zone))
    }

    @Test(expected = BillAnswerException::class)
    fun failsOnAnAnswerWithoutJson() {
        BillAssistant.answer("我看不出来", ledger, zone)
    }

    @Test
    fun saysWhyTheModelCouldNotAnswer() {
        fun answered(code: Int) = billFailure(HttpException(code, "answered $code"))
        assertEquals(Res.string.payment_capture_key, answered(401))
        assertEquals(Res.string.payment_capture_credit, answered(402))
        assertEquals(Res.string.payment_capture_address, answered(404))
        assertEquals(Res.string.payment_capture_limited, answered(429))
        assertEquals(Res.string.payment_capture_server, answered(503))
        assertEquals(Res.string.payment_capture_rejected, answered(400))
        assertEquals(Res.string.payment_capture_timeout, billFailure(SocketTimeoutException()))
        assertEquals(Res.string.payment_capture_unreachable, billFailure(UnknownHostException()))
        assertEquals(Res.string.payment_capture_unreachable, billFailure(IOException("unexpected end of stream")))
        assertEquals(Res.string.payment_capture_unreadable, billFailure(BillAnswerException("no JSON")))
        assertEquals(Res.string.payment_capture_failed, billFailure(IllegalStateException()))
    }

    @Test
    fun findsTheNearestBillOfThePayment() {
        val at = 1_800_000_000_000
        val ledger = Ledger(txns = listOf(
            Txn("far", "b", TxnKind.EXPENSE, at - 8 * 60_000, 480, 990, "CNY"),
            Txn("near", "b", TxnKind.EXPENSE, at + 2 * 60_000, 480, 990, "CNY"),
            Txn("income", "b", TxnKind.INCOME, at, 480, 990, "CNY"),
        ))
        assertEquals("near", ledger.paymentLike(Payment(990), at)?.id)
        assertNull(ledger.paymentLike(Payment(990), at + 60 * 60_000))
    }

    @Test
    fun findsTheSameBillByItsStartOrItsEnd() {
        val entered = 1_800_000_000_000
        val left = entered + 2 * 3_600_000
        // Written when paying at the exit, and read off the page with the entry time and the exit.
        val atExit = Ledger(txns = listOf(Txn("exit", "b", TxnKind.EXPENSE, left + 60_000, 480, 1500, "CNY")))
        assertEquals("exit", atExit.paymentLike(Payment(1500, end = left), entered)?.id)
        // Written with both, and read again at the exit alone.
        val both = Ledger(txns = listOf(Txn("span", "b", TxnKind.EXPENSE, entered, 480, 1500, "CNY", end = left)))
        assertEquals("span", both.paymentLike(Payment(1500), left + 3 * 60_000)?.id)
        // Hours from either end, it's another payment.
        assertNull(both.paymentLike(Payment(1500), entered + 3_600_000))
    }

    @Test
    fun updatesOnlyWhatTheSheetShows() {
        val over = Txn(
            "t", "b", TxnKind.EXPENSE, 1_800_000_000_000, 480, 990, "CNY", category = "food", account = "w",
            note = "旧备注", place = "p-1", carrier = "m-1", visibility = "public", createdAt = 1, published = "e1",
        )
        val written = over.copy(category = "drink", account = "c", note = "某某商店 咖啡", place = null, carrier = null, visibility = null, updatedAt = 9)
        val updated = cc.hyoban.moments.ui.ledger.updated(over, written)
        assertEquals("drink", updated.category)
        assertEquals("c", updated.account)
        assertEquals("某某商店 咖啡", updated.note)
        assertEquals("p-1", updated.place)
        assertEquals("m-1", updated.carrier)
        assertEquals("public", updated.visibility)
        assertEquals("t", updated.id)
    }

    @Test
    fun knowsAPaymentAlreadyKept() {
        val at = 1_800_000_000_000
        val ledger = Ledger(txns = listOf(Txn("t", "b", TxnKind.EXPENSE, at, 480, 990, "CNY")))
        assertTrue(ledger.hasPayment(Payment(990), at + 5 * 60_000))
        assertFalse(ledger.hasPayment(Payment(990), at + 30 * 60_000))
        assertFalse(ledger.hasPayment(Payment(1000), at))
    }
}
