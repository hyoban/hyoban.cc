package cc.hyoban.moments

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
import cc.hyoban.moments.ledger.PaymentApp
import cc.hyoban.moments.ledger.Txn
import cc.hyoban.moments.ledger.TxnKind
import cc.hyoban.moments.ledger.hasPayment
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZonedDateTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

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
        val body = BillAssistant.request("model-x", PaymentApp.WECHAT, listOf(" 支付成功 ", "", "¥9.90"), ledger, "备注写商户名", now)
        assertEquals("model-x", body["model"]!!.jsonPrimitive.content)
        val messages = body["messages"]!!.jsonArray
        val system = messages[0].jsonObject["content"]!!.jsonPrimitive.content
        assertTrue(system.startsWith(BillAssistant.INSTRUCTIONS.trimIndent()))
        assertTrue(system.endsWith("备注写商户名"))
        val user = messages[1].jsonObject["content"]!!.jsonPrimitive.content
        val page = Json.parseToJsonElement(user).jsonObject
        assertEquals(listOf("支付成功", "¥9.90"), page["texts"]!!.jsonArray.map { it.jsonPrimitive.content })
        assertEquals("Asia/Shanghai", page["zone"]!!.jsonPrimitive.content)
        // Expense categories of open books, with their parents; open accounts by name and kind.
        assertEquals(listOf("food", "drink"), page["categories"]!!.jsonArray.map { it.jsonObject["id"]!!.jsonPrimitive.content })
        assertEquals("餐饮 / 饮料", page["categories"]!!.jsonArray[1].jsonObject["name"]!!.jsonPrimitive.content)
        assertEquals(listOf("w", "c"), page["accounts"]!!.jsonArray.map { it.jsonObject["id"]!!.jsonPrimitive.content })
        // No balances or past bills leave the phone.
        assertFalse(user.contains("12345") || user.contains("opening") || user.contains("过去的账单"))
        // Without notes, the app's instructions alone.
        val bare = BillAssistant.request("m", PaymentApp.ALIPAY, listOf("交易成功"), ledger, "  ", now)
        assertEquals(BillAssistant.INSTRUCTIONS.trimIndent(), bare["messages"]!!.jsonArray[0].jsonObject["content"]!!.jsonPrimitive.content)
    }

    @Test
    fun readsThePaymentTheModelFound() {
        val content = """好的：
            {"paid": true, "amount": "1,280.50", "time": "2026-01-02T12:30:05", "note": "某某商店 咖啡", "category": "drink", "account": "c"}"""
        val time = LocalDateTime.of(2026, 1, 2, 12, 30, 5).atZone(zone).toInstant().toEpochMilli()
        assertEquals(
            BillReading.Paid(Payment(PaymentApp.WECHAT, 128050, "某某商店 咖啡", time, account = "c", category = "drink")),
            BillAssistant.answer(PaymentApp.WECHAT, content, ledger, zone),
        )
    }

    @Test
    fun keepsOnlyIdsTheLedgerHas() {
        val content = """{"paid": true, "amount": "9.9", "time": null, "note": null, "category": "salary", "account": "x"}"""
        assertEquals(
            BillReading.Paid(Payment(PaymentApp.ALIPAY, 990)),
            BillAssistant.answer(PaymentApp.ALIPAY, content, ledger, zone),
        )
        val unknown = """{"paid": true, "amount": "9.9", "category": "nope", "account": "nope"}"""
        assertEquals(BillReading.Paid(Payment(PaymentApp.ALIPAY, 990)), BillAssistant.answer(PaymentApp.ALIPAY, unknown, ledger, zone))
    }

    @Test
    fun takesNoPaymentFromAPageThatIsNotOne() {
        assertEquals(BillReading.NotPaid, BillAssistant.answer(PaymentApp.WECHAT, """{"paid": false}""", ledger, zone))
        assertEquals(BillReading.NotPaid, BillAssistant.answer(PaymentApp.WECHAT, """{"paid": true, "amount": "0"}""", ledger, zone))
        assertEquals(BillReading.NotPaid, BillAssistant.answer(PaymentApp.WECHAT, """{"paid": true}""", ledger, zone))
    }

    @Test(expected = BillAnswerException::class)
    fun failsOnAnAnswerWithoutJson() {
        BillAssistant.answer(PaymentApp.WECHAT, "我看不出来", ledger, zone)
    }

    @Test
    fun knowsAPaymentAlreadyKept() {
        val at = 1_800_000_000_000
        val ledger = Ledger(txns = listOf(Txn("t", "b", TxnKind.EXPENSE, at, 480, 990, "CNY")))
        assertTrue(ledger.hasPayment(Payment(PaymentApp.WECHAT, 990), at + 5 * 60_000))
        assertFalse(ledger.hasPayment(Payment(PaymentApp.WECHAT, 990), at + 30 * 60_000))
        assertFalse(ledger.hasPayment(Payment(PaymentApp.WECHAT, 1000), at))
    }
}
