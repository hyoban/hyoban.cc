package cc.hyoban.moments.ledger

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/** The ledger as the pages read it; the phone's store keeps it, and a device with none has an empty one. */
interface LedgerSource {
    /** Whether the device keeps a ledger at all: where it doesn't, nothing offers to write a bill. */
    val kept: Boolean get() = true

    /** What writes bills, books and accounts here; none where the ledger is a copy read from the phone's backup, or none is kept. */
    val editor: LedgerEditor? get() = null

    /** Whether bills, books and accounts are written here. */
    val writable: Boolean get() = editor != null

    val ledger: StateFlow<Ledger>

    /** Whether it has been read since the app started; until then an empty ledger isn't yet known to be empty. */
    val loaded: StateFlow<Boolean> get() = ALWAYS_LOADED

    /** Shows the book [id] alone, a new bill going to it. */
    suspend fun setCurrentBook(id: String) {}

    /** Shows every book at once. */
    suspend fun showAllBooks() {}
}

/** Writes the ledger kept on this device. */
interface LedgerEditor {
    /** Keeps [book] as changed: its name, or who sees its new bills. */
    suspend fun saveBook(book: Book)
    suspend fun saveTxn(txn: Txn)
    suspend fun saveCategory(category: Category)
    suspend fun saveAccount(account: Account)

    /** Makes the first book, named [defaultName] with the usual categories, when there is none yet. */
    suspend fun ensureBook(defaultName: String, chinese: Boolean)

    /** Deletes bills, and the refunds and reimbursements of any of them with them. */
    suspend fun deleteTxns(ids: Collection<String>)

    /** Deletes an account no bill uses. */
    suspend fun deleteAccount(id: String)
}

private val ALWAYS_LOADED: StateFlow<Boolean> = MutableStateFlow(true)

/** No ledger: a device that keeps none. */
object NoLedger : LedgerSource {
    override val kept: Boolean get() = false
    override val ledger: StateFlow<Ledger> = MutableStateFlow(Ledger())
}
