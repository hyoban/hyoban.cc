package cc.hyoban.moments

import cc.hyoban.moments.steps.StepsStore

import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import androidx.sqlite.SQLiteConnection
import androidx.sqlite.execSQL
import cc.hyoban.moments.ledger.readLedger
import cc.hyoban.moments.ledger.LEDGER_VERSION
import cc.hyoban.moments.ledger.Spread
import cc.hyoban.moments.ledger.TXNS_TABLE
import cc.hyoban.moments.ledger.TXNS_UPGRADES
import java.io.File
import java.nio.file.Files
import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * The bills' table brought up from the store's fifth version, on a throwaway SQLite database as
 * the phone's would be, and read back the way a desktop reads the phone's backup.
 */
class LedgerMigrationTest {
    private fun database(upgrade: Boolean, rows: SQLiteConnection.() -> Unit = {}): SQLiteConnection {
        val file = File(Files.createTempDirectory("ledger").toFile(), "ledger.sqlite")
        return BundledSQLiteDriver().open(file.path).apply {
            execSQL("CREATE TABLE meta (key TEXT PRIMARY KEY, value TEXT)")
            execSQL("CREATE TABLE books (id TEXT PRIMARY KEY, name TEXT NOT NULL, currency TEXT NOT NULL, position INTEGER NOT NULL, archived INTEGER NOT NULL, visibility TEXT NOT NULL DEFAULT 'private', public_from TEXT)")
            execSQL("CREATE TABLE accounts (id TEXT PRIMARY KEY, name TEXT NOT NULL, kind TEXT NOT NULL, currency TEXT NOT NULL, opening INTEGER NOT NULL, counted INTEGER NOT NULL, archived INTEGER NOT NULL, note TEXT NOT NULL, position INTEGER NOT NULL)")
            execSQL("CREATE TABLE categories (id TEXT PRIMARY KEY, book TEXT NOT NULL, type TEXT NOT NULL, name TEXT NOT NULL, parent TEXT, position INTEGER NOT NULL)")
            execSQL(TXNS_TABLE)
            execSQL("CREATE TABLE rates (currency TEXT NOT NULL, day TEXT NOT NULL, per_cny REAL NOT NULL, PRIMARY KEY (currency, day))")
            // A bill written at the fifth version, before bills could end.
            execSQL(
                "INSERT INTO txns (id, book, kind, transfer, time, offset, amount, currency, fee, discount, note, tags, reimburse, excluded, created, updated) " +
                    "VALUES ('old', 'b', 'expense', 'transfer', 1000, 480, 990, 'CNY', 0, 0, '', '', 'none', 0, 1000, 1000)",
            )
            if (upgrade) TXNS_UPGRADES.forEach { (version, sql) -> if (5 < version) execSQL(sql) }
            rows()
        }
    }

    @Test
    fun theUpgradeAddsAnEndEachBillMayHave() {
        assertEquals(8, LEDGER_VERSION)
        val db = database(upgrade = true) {
            execSQL(
                "INSERT INTO txns (id, book, kind, transfer, time, offset, amount, currency, fee, discount, note, tags, reimburse, excluded, created, updated, end_time) " +
                    // It started before the old one, and ended long after.
                    "VALUES ('parked', 'b', 'expense', 'transfer', 500, 480, 1500, 'CNY', 0, 0, '', '', 'none', 0, 500, 500, 7_200_000)".replace("_", ""),
            )
        }
        // Newest first by when each is shown: the one ending last leads.
        assertEquals(listOf("parked", "old"), db.readLedger().txns.map { it.id })
        val txns = db.readLedger().txns.associateBy { it.id }
        // What was there keeps no end; a bill written after ends when it says.
        assertNull(txns.getValue("old").end)
        assertEquals(7_200_000L, txns.getValue("parked").end)
        // Nor is an old bill spread; one written since is over the days it says.
        assertNull(txns.getValue("old").spreadOn())
        db.execSQL("UPDATE txns SET spread_from = '2026-03-10', spread_to = '2027-03-09' WHERE id = 'parked'")
        assertEquals(Spread(LocalDate.of(2026, 3, 10), LocalDate.of(2027, 3, 9)), db.readLedger().txnsById.getValue("parked").spreadOn())
        // Version 7 indexes are present after upgrading from v5.
        val indexes = db.prepare("SELECT name FROM sqlite_master WHERE type = 'index'").use { c ->
            buildSet { while (c.step()) add(c.getText(0)) }
        }
        assertEquals(true, "txns_shown" in indexes)
        assertEquals(true, "txns_related" in indexes)
        assertEquals(true, "txns_category" in indexes)
        db.close()
    }

    @Test
    fun stepsUpgradeAddsSpansEndIndex() {
        val file = File(Files.createTempDirectory("steps").toFile(), "steps.sqlite")
        BundledSQLiteDriver().open(file.path).use { db ->
            db.execSQL("CREATE TABLE days (day TEXT PRIMARY KEY, steps INTEGER NOT NULL)")
            db.execSQL("CREATE TABLE spans (start INTEGER PRIMARY KEY, end INTEGER NOT NULL, steps INTEGER NOT NULL)")
            db.execSQL("INSERT INTO spans VALUES (1000, 2000, 50)")
            db.execSQL(StepsStore.SPANS_END_INDEX)
            val indexes = db.prepare("SELECT name FROM sqlite_master WHERE type = 'index'").use { c ->
                buildSet { while (c.step()) add(c.getText(0)) }
            }
            assertEquals(true, "spans_end" in indexes)
            val found = db.prepare("SELECT start, end, steps FROM spans WHERE end > 1500 AND start < 2500").use { c ->
                c.step() && c.getLong(2) == 50L
            }
            assertEquals(true, found)
        }
    }

    @Test
    fun aBackupFromBeforeBillsCouldEndStillReads() {
        val db = database(upgrade = false)
        val old = db.readLedger().txns.single()
        assertEquals("old", old.id)
        assertNull(old.end)
        db.close()
    }
}
