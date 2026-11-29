package cc.hyoban.moments.ledger

import kotlin.math.abs

// 自动记账: the page in front of WeChat Pay or Alipay, read when the side key asks, and what the
// owner's model made of it (`data/ai/BillAssistant`), offered as a bill to write.

/** The apps whose pages the side key's 记账 reads. */
enum class PaymentApp(val packageName: String) {
    WECHAT("com.tencent.mm"),
    ALIPAY("com.eg.android.AlipayGphone");

    companion object {
        fun of(packageName: String?) = entries.firstOrNull { it.packageName == packageName }
    }
}

/**
 * A payment as the model read it off its page: how much, the bill's note, and when, where it says;
 * the account and category are ids of the ledger's own, or null when none was plainly it.
 */
data class Payment(
    val app: PaymentApp,
    val amount: Long,
    val note: String? = null,
    /** Epoch milliseconds; null when the page doesn't say, and the time it is read is taken. */
    val time: Long? = null,
    val account: String? = null,
    val category: String? = null,
)

/** Whether the ledger already has this expense: of the amount, within ten minutes of [time]. */
fun Ledger.hasPayment(payment: Payment, time: Long): Boolean = txns.any {
    it.kind == TxnKind.EXPENSE && it.amount == payment.amount && it.currency == "CNY" && abs(it.time - time) <= 10 * 60_000
}
