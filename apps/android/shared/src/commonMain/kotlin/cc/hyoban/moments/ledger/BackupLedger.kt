package cc.hyoban.moments.ledger

import androidx.sqlite.SQLiteConnection
import cc.hyoban.moments.backup.BackupPart
import cc.hyoban.moments.backup.BackupReader
import cc.hyoban.moments.backup.PhoneBackup
import cc.hyoban.moments.backup.longOrNull
import cc.hyoban.moments.backup.textOrNull
import java.time.LocalDate
import java.util.TreeMap
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** The ledger as a device without one reads it from the phone's backup. */
val LEDGER_BACKUP = BackupReader(LEDGER_DATABASE, ::BackupLedger)

/** The phone's ledger as its backup holds it, which pages here only show. */
class BackupLedger(private val backup: PhoneBackup) : LedgerSource, BackupPart {
    private val _ledger = MutableStateFlow(Ledger())
    override val ledger: StateFlow<Ledger> = _ledger.asStateFlow()

    override fun reload() {
        _ledger.value = backup.read(LEDGER_DATABASE, Ledger()) { readLedger() }
    }

    // Choosing a book only changes what is shown here; the backup stays as it is.
    override suspend fun setCurrentBook(id: String) {
        _ledger.value = _ledger.value.copy(currentBook = id, allBooks = false)
    }

    override suspend fun showAllBooks() {
        _ledger.value = _ledger.value.copy(allBooks = true)
    }
}

/** The ledger in [this] database, as the phone's store reads its own. */
fun SQLiteConnection.readLedger(): Ledger {
    // A backup from before a book could be public from a day on has no such column.
    val from = prepare("SELECT COUNT(*) FROM pragma_table_info('books') WHERE name = 'public_from'").use { it.step(); it.getLong(0) > 0 }
    val books = prepare("SELECT id, name, currency, position, archived, visibility, ${if (from) "public_from" else "NULL"} FROM books ORDER BY position, rowid").use { c ->
        buildList { while (c.step()) add(Book(c.getText(0), c.getText(1), c.getText(2), c.getLong(3).toInt(), c.getLong(4) != 0L, c.getText(5), c.textOrNull(6))) }
    }
    val accounts = prepare("SELECT id, name, kind, currency, opening, counted, archived, note, position FROM accounts ORDER BY position, rowid").use { c ->
        buildList {
            while (c.step()) add(
                Account(c.getText(0), c.getText(1), AccountKind.of(c.getText(2)), c.getText(3), c.getLong(4), c.getLong(5) != 0L, c.getLong(6) != 0L, c.getText(7), c.getLong(8).toInt()),
            )
        }
    }
    val categories = prepare("SELECT id, book, type, name, parent, position FROM categories ORDER BY position, rowid").use { c ->
        buildList { while (c.step()) add(Category(c.getText(0), c.getText(1), CategoryType.of(c.getText(2)), c.getText(3), c.textOrNull(4), c.getLong(5).toInt())) }
    }
    val columns = TXN_COLUMNS.split(",").map { it.trim() }
    // A backup from before bills could end has no end_time.
    val ends = prepare("SELECT COUNT(*) FROM pragma_table_info('txns') WHERE name = 'end_time'").use { it.step(); it.getLong(0) > 0 }
    val selected = if (ends) TXN_COLUMNS else TXN_COLUMNS.replace("end_time", "NULL AS end_time")
    val txns = prepare("SELECT $selected FROM txns ORDER BY ${if (ends) "COALESCE(end_time, time)" else "time"} DESC, created DESC").use { c ->
        buildList {
            while (c.step()) add(txnOf({ c.textOrNull(columns.indexOf(it)) }, { c.longOrNull(columns.indexOf(it)) }))
        }
    }
    val rates = prepare("SELECT currency, day, per_cny FROM rates").use { c ->
        val out = mutableMapOf<String, TreeMap<LocalDate, Double>>()
        while (c.step()) out.getOrPut(c.getText(0)) { TreeMap() }[LocalDate.parse(c.getText(1))] = c.getDouble(2)
        Rates(out)
    }
    val current = prepare("SELECT value FROM meta WHERE key='book'").use { if (it.step()) it.getText(0) else null }
    return Ledger(books, accounts, categories, txns, rates, current, true)
}
