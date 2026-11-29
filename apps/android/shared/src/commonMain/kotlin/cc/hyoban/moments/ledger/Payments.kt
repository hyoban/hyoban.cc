package cc.hyoban.moments.ledger

import kotlin.math.abs

// 自动记账: the page in front of any app, read when the side key asks, and what the owner's
// model made of it (`data/ai/BillAssistant`), offered as a bill to write.

/**
 * A payment as the model read it off its page: how much, the bill's note, and when, where it says;
 * the account and category are ids of the ledger's own, or null when none was plainly it.
 */
data class Payment(
    val amount: Long,
    val note: String? = null,
    /** Epoch milliseconds; null when the page doesn't say, and the time it is read is taken. */
    val time: Long? = null,
    val account: String? = null,
    val category: String? = null,
)

/** The expense the ledger may already have for this payment: of the amount, the nearest within ten minutes of [time]. */
fun Ledger.paymentLike(payment: Payment, time: Long): Txn? = txns
    .filter { it.kind == TxnKind.EXPENSE && it.amount == payment.amount && it.currency == "CNY" && abs(it.time - time) <= 10 * 60_000 }
    .minByOrNull { abs(it.time - time) }

/** Whether the ledger already has this expense, as [paymentLike] finds it. */
fun Ledger.hasPayment(payment: Payment, time: Long): Boolean = paymentLike(payment, time) != null
