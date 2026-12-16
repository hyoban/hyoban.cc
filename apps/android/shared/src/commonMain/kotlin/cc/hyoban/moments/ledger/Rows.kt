package cc.hyoban.moments.ledger

// The ledger's rows as its SQLite database keeps them, read the same way wherever it is read:
// by the phone's store, and from the phone's backup on a desktop or a tablet.

/** The columns of `txns` a bill is read from. */
const val TXN_COLUMNS = "id, book, kind, transfer, time, offset, amount, currency, category, account, account_amount, splits, " +
    "to_account, to_amount, fee, fee_account, discount, discount_account, note, related, reimburse, excluded, moment, place, " +
    "created, updated, visibility, published, end_time, spread_from, spread_to"

/** The bills' table as it was made at the store's fifth version; [TXNS_UPGRADES] bring it up to now. */
const val TXNS_TABLE = "CREATE TABLE txns (id TEXT PRIMARY KEY, book TEXT NOT NULL, kind TEXT NOT NULL, transfer TEXT NOT NULL, time INTEGER NOT NULL, offset INTEGER NOT NULL, " +
    "amount INTEGER NOT NULL, currency TEXT NOT NULL, category TEXT, account TEXT, account_amount INTEGER, splits TEXT, to_account TEXT, to_amount INTEGER, " +
    "fee INTEGER NOT NULL, fee_account TEXT, discount INTEGER NOT NULL, discount_account TEXT, note TEXT NOT NULL, tags TEXT NOT NULL, related TEXT, " +
    "reimburse TEXT NOT NULL, excluded INTEGER NOT NULL, moment TEXT, place TEXT, trip TEXT, created INTEGER NOT NULL, updated INTEGER NOT NULL, " +
    "visibility TEXT, published TEXT)"

/** What each version after the fifth adds to [TXNS_TABLE], by the version it brings: a new database runs them all after making it. */
val TXNS_UPGRADES: List<Pair<Int, String>> = listOf(
    // A bill can end, as an entry does: a parking, a stay, a ride.
    6 to "ALTER TABLE txns ADD COLUMN end_time INTEGER",
    // Indexes for the default newest-first read and category/refund updates.
    7 to "CREATE INDEX IF NOT EXISTS txns_shown ON txns(COALESCE(end_time, time) DESC, created DESC)",
    7 to "CREATE INDEX IF NOT EXISTS txns_related ON txns(related) WHERE related IS NOT NULL",
    7 to "CREATE INDEX IF NOT EXISTS txns_category ON txns(category) WHERE category IS NOT NULL",
    // An expense can be spread over the days it is for: a year's insurance, a car.
    8 to "ALTER TABLE txns ADD COLUMN spread_from TEXT",
    8 to "ALTER TABLE txns ADD COLUMN spread_to TEXT",
)

/** The store's version: the fifth, or the highest version in [TXNS_UPGRADES]. */
val LEDGER_VERSION: Int get() = TXNS_UPGRADES.maxOfOrNull { it.first } ?: 5

/** A bill from its row selected in [TXN_COLUMNS] order, reading by position without column-name lookups. */
fun txnFromColumns(s: (Int) -> String?, l: (Int) -> Long?): Txn = Txn(
    id = s(0)!!,
    book = s(1)!!,
    kind = TxnKind.of(s(2)),
    transfer = TransferType.of(s(3)),
    time = l(4)!!,
    offsetMinutes = l(5)!!.toInt(),
    amount = l(6)!!,
    currency = s(7)!!,
    category = s(8),
    account = s(9),
    accountAmount = l(10),
    splits = decodeSplits(s(11)),
    toAccount = s(12),
    toAmount = l(13),
    fee = l(14) ?: 0,
    feeAccount = s(15),
    discount = l(16) ?: 0,
    discountAccount = s(17),
    note = s(18).orEmpty(),
    related = s(19),
    reimburse = Reimburse.of(s(20)),
    excluded = l(21) == 1L,
    carrier = s(22),
    place = s(23),
    createdAt = l(24)!!,
    updatedAt = l(25)!!,
    visibility = s(26),
    published = s(27),
    end = l(28),
    spreadFrom = s(29),
    spreadTo = s(30),
)

/** A bill from its row, each column read by name as text ([s]) or a whole number ([l]). */
fun txnOf(s: (String) -> String?, l: (String) -> Long?): Txn = Txn(
    id = s("id")!!,
    book = s("book")!!,
    kind = TxnKind.of(s("kind")),
    transfer = TransferType.of(s("transfer")),
    time = l("time")!!,
    offsetMinutes = l("offset")!!.toInt(),
    amount = l("amount")!!,
    currency = s("currency")!!,
    category = s("category"),
    account = s("account"),
    accountAmount = l("account_amount"),
    splits = decodeSplits(s("splits")),
    toAccount = s("to_account"),
    toAmount = l("to_amount"),
    fee = l("fee") ?: 0,
    feeAccount = s("fee_account"),
    discount = l("discount") ?: 0,
    discountAccount = s("discount_account"),
    note = s("note").orEmpty(),
    related = s("related"),
    reimburse = Reimburse.of(s("reimburse")),
    excluded = l("excluded") == 1L,
    carrier = s("moment"),
    place = s("place"),
    createdAt = l("created")!!,
    updatedAt = l("updated")!!,
    visibility = s("visibility"),
    published = s("published"),
    end = l("end_time"),
    spreadFrom = s("spread_from"),
    spreadTo = s("spread_to"),
)

/** Splits as `account\tcents` lines. */
fun encodeSplits(splits: List<Split>): String? = splits.takeIf { it.isNotEmpty() }?.joinToString("\n") { "${it.account}\t${it.amount}" }

fun decodeSplits(text: String?): List<Split> = text.orEmpty().lines().mapNotNull { line ->
    val parts = line.split('\t')
    if (parts.size == 2) parts[1].toLongOrNull()?.let { Split(parts[0], it) } else null
}

/** Whether a bill moves money in or out of [account] in any way. */
fun Txn.uses(account: String): Boolean =
    this.account == account || toAccount == account || feeAccount == account || discountAccount == account || splits.any { it.account == account }
