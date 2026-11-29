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
    /** When what it paid for ended, as the page says (left the car park, checked out, the ride or the charge done); after [time]. */
    val end: Long? = null,
)

/**
 * The expense the ledger may already have for this payment: of the amount, the nearest whose start
 * or end is within ten minutes of the payment's [time] or [Payment.end], as one written when paying
 * at a car park's exit is the same as one read with its entry time.
 */
fun Ledger.paymentLike(payment: Payment, time: Long): Txn? {
    val ours = listOfNotNull(time, payment.end)
    fun apart(txn: Txn) = listOfNotNull(txn.time, txn.end).minOf { theirs -> ours.minOf { abs(it - theirs) } }
    return txns
        .filter { it.kind == TxnKind.EXPENSE && it.amount == payment.amount && it.currency == "CNY" && apart(it) <= SAME_PAYMENT_MS }
        .minByOrNull(::apart)
}

/** How far apart a payment and a bill's start or end may be and still be the same. */
private const val SAME_PAYMENT_MS = 10 * 60_000L

/** Whether the ledger already has this expense, as [paymentLike] finds it. */
fun Ledger.hasPayment(payment: Payment, time: Long): Boolean = paymentLike(payment, time) != null
