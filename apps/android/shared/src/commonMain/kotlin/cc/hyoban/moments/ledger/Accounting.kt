package cc.hyoban.moments.ledger

import java.time.LocalDate

/** The category a transfer's fee is summed under, as an expense. */
const val FEE_CATEGORY = "@fee"

/** The category a transfer's discount is summed under, as an income. */
const val DISCOUNT_CATEGORY = "@discount"

/** What picks the expenses without a category, among the categories a list of bills is of. */
const val UNCATEGORIZED_EXPENSE = "@uncategorized_expense"

/** What picks the incomes without a category. */
const val UNCATEGORIZED_INCOME = "@uncategorized_income"

/** What picks the expenses spread over days. */
const val SPREAD_EXPENSES = "@spread"

enum class Flow { EXPENSE, INCOME }

/**
 * What one bill adds to the books' sums, in its own currency, on [date]: a refund takes from its
 * expense's category on the expense's day up to what was spent, and what it brings back beyond
 * that is earned on its own day. With [spread], it falls on those days instead, evenly, as the
 * statistics count it ([spreadEntries]).
 */
data class Entry(val txn: Txn, val flow: Flow, val category: String?, val amount: Long, val date: LocalDate = txn.date, val spread: Spread? = null) {
    /** The expense this adds to or takes from: a refund's, or the bill itself. */
    val expenseId: String get() = txn.related?.takeIf { txn.kind == TxnKind.REFUND } ?: txn.id
}

fun entriesOf(ledger: Ledger): List<Entry> {
    val out = mutableListOf<Entry>()
    // How much of each expense is still there to be refunded, as its refunds come in order.
    val left = mutableMapOf<String, Long>()
    for (txn in ledger.txns.asReversed()) {
        if (txn.excluded) continue
        when (txn.kind) {
            TxnKind.EXPENSE -> when (txn.reimburse) {
                Reimburse.NONE -> out += Entry(txn, Flow.EXPENSE, txn.category, txn.amount)
                // Not one's own spending until it is known how much comes back.
                Reimburse.PENDING -> Unit
                Reimburse.DONE -> {
                    val back = ledger.returns[txn.id].orEmpty().filter { it.kind == TxnKind.REIMBURSEMENT }.sumOf { it.amount }
                    val net = txn.amount - back
                    if (net > 0) out += Entry(txn, Flow.EXPENSE, txn.category, net)
                    if (net < 0) out += Entry(txn, Flow.INCOME, txn.category, -net)
                }
            }
            TxnKind.INCOME -> out += Entry(txn, Flow.INCOME, txn.category, txn.amount)
            TxnKind.REFUND -> {
                val expense = txn.related?.let(ledger.txnsById::get)
                if (expense == null) {
                    out += Entry(txn, Flow.EXPENSE, txn.category, -txn.amount)
                } else {
                    val room = left.getOrPut(expense.id) { expense.amount }
                    val back = minOf(room, txn.amount)
                    left[expense.id] = room - back
                    if (back > 0) out += Entry(txn, Flow.EXPENSE, expense.category, -back, expense.date)
                    if (txn.amount > back) out += Entry(txn, Flow.INCOME, expense.category, txn.amount - back)
                }
            }
            // Summed with its expense; one for no expense is earned.
            TxnKind.REIMBURSEMENT -> if (txn.related == null || ledger.txnsById[txn.related] == null) out += Entry(txn, Flow.INCOME, txn.category, txn.amount)
            TxnKind.TRANSFER -> {
                if (txn.fee > 0) out += Entry(txn, Flow.EXPENSE, FEE_CATEGORY, txn.fee)
                if (txn.discount > 0) out += Entry(txn, Flow.INCOME, DISCOUNT_CATEGORY, txn.discount)
            }
        }
    }
    return out
}

/** The days [txn] is spread over: an expense's own, or for a refund its expense's. */
fun Ledger.spreadOf(txn: Txn, today: LocalDate = LocalDate.now()): Spread? =
    (txn.related?.takeIf { txn.kind == TxnKind.REFUND }?.let(txnsById::get) ?: txn).spreadOn(today)

/**
 * The ledger's entries as the statistics count them: an expense spread over days, with what its
 * refunds took from it, on those days through [today] rather than all on its own.
 */
fun spreadEntries(ledger: Ledger, today: LocalDate): List<Entry> {
    if (ledger.txns.none { it.spreadFrom != null }) return ledger.entries
    return ledger.entries.map { entry ->
        val spread = if (entry.flow == Flow.EXPENSE) ledger.spreadOf(entry.txn, today) else null
        if (spread == null) entry else entry.copy(date = spread.from, spread = spread.copy(until = today))
    }
}

/**
 * What a bill does to each account it touches, in that account's currency: paid from, paid
 * into, or for a transfer, out of one and into the other, its fee out of and its discount
 * into theirs.
 */
fun effectsOf(txn: Txn, accounts: Map<String, Account>, rates: Rates): List<Pair<String, Long>> {
    fun into(account: String, cents: Long, recorded: Long? = null): Pair<String, Long> {
        val currency = accounts[account]?.currency ?: txn.currency
        val value = when {
            currency == txn.currency -> cents
            recorded != null -> recorded
            else -> rates.convert(cents, txn.currency, currency, txn.date) ?: cents
        }
        return account to value
    }
    val single = txn.splits.isEmpty()
    return when (txn.kind) {
        TxnKind.EXPENSE -> txn.payers.map { into(it.account, it.amount, txn.accountAmount.takeIf { single }).let { (a, v) -> a to -v } }
        TxnKind.INCOME, TxnKind.REFUND, TxnKind.REIMBURSEMENT -> txn.payers.map { into(it.account, it.amount, txn.accountAmount.takeIf { single }) }
        TxnKind.TRANSFER -> buildList {
            val from = txn.account
            txn.account?.let { add(into(it, txn.amount, txn.accountAmount).let { (a, v) -> a to -v }) }
            txn.toAccount?.let { add(into(it, txn.amount, txn.toAmount)) }
            if (txn.fee > 0) (txn.feeAccount ?: from)?.let { add(into(it, txn.fee).let { (a, v) -> a to -v }) }
            if (txn.discount > 0) (txn.discountAccount ?: from)?.let { add(into(it, txn.discount)) }
        }
    }
}

fun balancesOf(ledger: Ledger): Map<String, Long> {
    val out = ledger.accounts.associate { it.id to it.opening }.toMutableMap()
    for (txn in ledger.txns) {
        effectsOf(txn, ledger.accountsById, ledger.rates).forEach { (account, cents) -> out[account] = (out[account] ?: 0) + cents }
    }
    return out
}

/**
 * The bills summed under [category] when it is none of the owner's: a transfer's fee or discount,
 * no category at all, as spending or earning, or the spread expenses; null for a category of theirs.
 */
fun billsUnder(ledger: Ledger, category: String?): Set<String>? {
    val counts: (Entry) -> Boolean = when (category) {
        FEE_CATEGORY, DISCOUNT_CATEGORY -> { entry -> entry.category == category }
        SPREAD_EXPENSES -> return ledger.txns.filter { ledger.spreadOf(it) != null }.mapTo(HashSet()) { it.id }
        UNCATEGORIZED_EXPENSE -> { entry -> entry.category == null && entry.flow == Flow.EXPENSE }
        UNCATEGORIZED_INCOME -> { entry -> entry.category == null && entry.flow == Flow.INCOME }
        else -> return null
    }
    return ledger.entries.filter(counts).mapTo(HashSet()) { it.txn.id }
}

/** The sums of one book over a stretch of days, in [currency]. */
data class Summary(
    val expense: Long,
    val income: Long,
    /** By first-level category, largest first. */
    val expenseByCategory: List<Pair<String?, Long>>,
    val incomeByCategory: List<Pair<String?, Long>>,
    /** By day, for the days that had any. */
    val expenseByDay: Map<LocalDate, Long>,
    val incomeByDay: Map<LocalDate, Long>,
    /** How many entries came in a currency with no rate, summed as if it were [currency]. */
    val unconverted: Int,
) {
    val balance get() = income - expense
}

/**
 * The sums of [entries] from [start] up to but not including [end] (open at either end
 * that is null) in [currency], those of first-level categories by [topOf].
 */
fun summarize(
    entries: List<Entry>,
    rates: Rates,
    currency: String,
    start: LocalDate?,
    end: LocalDate?,
    topOf: (String?) -> String? = { it },
): Summary {
    var expense = 0L
    var income = 0L
    var unconverted = 0
    val expenseBy = mutableMapOf<String?, Long>()
    val incomeBy = mutableMapOf<String?, Long>()
    val expenseDays = mutableMapOf<LocalDate, Long>()
    val incomeDays = mutableMapOf<LocalDate, Long>()
    for (entry in entries) {
        val date = entry.date
        val spread = entry.spread
        if (spread == null) {
            if (start != null && date < start) continue
            if (end != null && date >= end) continue
        } else if (spread.until < date || start != null && spread.to < start || end != null && date >= end) continue
        val whole = rates.convert(entry.amount, entry.txn.currency, currency, entry.txn.date) ?: entry.amount.also { unconverted++ }
        // Converted whole, then shared out, so the days add up to it.
        val value = spread?.share(whole, start, end) ?: whole
        val top = if (entry.category?.startsWith("@") == true) entry.category else topOf(entry.category)
        when (entry.flow) {
            Flow.EXPENSE -> {
                expense += value
                expenseBy[top] = (expenseBy[top] ?: 0) + value
                if (spread == null) expenseDays[date] = (expenseDays[date] ?: 0) + value
                else spread.eachDay(whole, start, end) { day, cents -> expenseDays[day] = (expenseDays[day] ?: 0) + cents }
            }
            Flow.INCOME -> {
                income += value
                incomeBy[top] = (incomeBy[top] ?: 0) + value
                incomeDays[date] = (incomeDays[date] ?: 0) + value
            }
        }
    }
    return Summary(
        expense,
        income,
        expenseBy.entries.filter { it.value != 0L }.sortedByDescending { it.value }.map { it.key to it.value },
        incomeBy.entries.filter { it.value != 0L }.sortedByDescending { it.value }.map { it.key to it.value },
        expenseDays,
        incomeDays,
        unconverted,
    )
}

/**
 * The net of what [txns] spent and earned, in [currency]: what a trip, a place or a day cost; or of
 * [from], the ledger's entries counted another way, from [start] up to [end].
 */
fun spendingOf(
    ledger: Ledger,
    txns: Collection<Txn>,
    currency: String,
    from: List<Entry> = ledger.entries,
    start: LocalDate? = null,
    end: LocalDate? = null,
): Summary {
    val ids = txns.map { it.id }.toSet()
    // A refund counts with its expense, wherever either was written: one of theirs written
    // elsewhere counts here, and one written here for an expense elsewhere counts there.
    val entries = from.filter { entry ->
        val expense = entry.txn.related?.takeIf { entry.txn.kind == TxnKind.REFUND && it in ledger.txnsById }
        (expense ?: entry.txn.id) in ids
    }
    return summarize(entries, ledger.rates, currency, start, end, ledger::topCategory)
}

/** The net assets, what is held and what is owed, in [currency] at the latest rates. */
data class Assets(val net: Long, val held: Long, val owed: Long)

fun assetsOf(ledger: Ledger, currency: String, today: LocalDate = LocalDate.now()): Assets {
    var held = 0L
    var owed = 0L
    for (account in ledger.accounts) {
        if (!account.counted || account.archived) continue
        val balance = ledger.balances[account.id] ?: 0
        val value = ledger.rates.convert(balance, account.currency, currency, today) ?: balance
        if (value >= 0) held += value else owed -= value
    }
    return Assets(held - owed, held, owed)
}
