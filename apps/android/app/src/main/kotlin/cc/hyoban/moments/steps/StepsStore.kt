package cc.hyoban.moments.steps

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import androidx.core.database.sqlite.transaction
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.io.File

/**
 * Each day's steps as the phone read them from Health Connect, kept here so a day stays once
 * Health Connect has let it go, and the steps as they were written, a span at a time. Both are
 * only added or counted again, never removed. Every call
 * is made on IO.
 */
class StepsStore(context: Context) : SQLiteOpenHelper(
    context, File(context.noBackupFilesDir, STEPS_DATABASE).absolutePath, null, STEPS_VERSION,
), Steps {
    private val _days = MutableStateFlow<Map<String, Long>>(emptyMap())
    override val days = _days.asStateFlow()
    private val _loaded = MutableStateFlow(false)
    override val loaded = _loaded.asStateFlow()

    override fun onConfigure(db: SQLiteDatabase) {
        super.onConfigure(db)
        db.enableWriteAheadLogging()
        db.execSQL("PRAGMA synchronous = NORMAL")
        db.execSQL("PRAGMA cache_size = -4000")
        db.execSQL("PRAGMA temp_store = MEMORY")
    }

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE days (day TEXT PRIMARY KEY, steps INTEGER NOT NULL)")
        createSpans(db)
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        if (oldVersion < 2) createSpans(db)
        if (oldVersion < 3) db.execSQL(SPANS_END_INDEX)
    }

    /** The steps as they were written, a span at a time, for telling a walk in the footprints. */
    private fun createSpans(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE spans (start INTEGER PRIMARY KEY, end INTEGER NOT NULL, steps INTEGER NOT NULL)")
        db.execSQL(SPANS_END_INDEX)
    }

    private var maxSpanDuration: Long? = null

    private fun maxDuration(): Long = maxSpanDuration ?: readableDatabase.rawQuery(
        "SELECT COALESCE(MAX(end - start), 0) FROM spans", null,
    ).use { cursor -> (if (cursor.moveToFirst()) cursor.getLong(0).coerceAtLeast(0L) else 0L).also { maxSpanDuration = it } }

    @Synchronized override fun spans(from: Long, to: Long): List<StepSpan> {
        val maxDur = maxDuration()
        val lower = if (from > Long.MIN_VALUE + maxDur) from - maxDur else Long.MIN_VALUE
        return readableDatabase.rawQuery(
            "SELECT start, end, steps FROM spans WHERE start >= ? AND start < ? AND end > ? ORDER BY start",
            arrayOf(lower.toString(), to.toString(), from.toString()),
        ).use { cursor -> buildList { while (cursor.moveToNext()) add(StepSpan(cursor.getLong(0), cursor.getLong(1), cursor.getLong(2))) } }
    }

    /** Whether any of the steps as they were written are kept. */
    @Synchronized fun hasSpans(): Boolean = readableDatabase.rawQuery("SELECT 1 FROM spans LIMIT 1", null).use { it.moveToFirst() }

    /** Keeps [read], each span in place of the one that started when it did. */
    @Synchronized fun saveSpans(read: List<StepSpan>) {
        if (read.isEmpty()) return
        writableDatabase.transaction {
            read.forEach { span ->
                insertWithOnConflict("spans", null, ContentValues().apply { put("start", span.start); put("end", span.end); put("steps", span.steps) }, SQLiteDatabase.CONFLICT_REPLACE)
            }
        }
        val current = maxSpanDuration
        if (current != null) {
            var updated: Long = current
            for (span in read) {
                val dur = span.end - span.start
                if (dur > updated) updated = dur
            }
            maxSpanDuration = updated
        }
    }

    /** Reads what is kept, once, as the store is made. */
    @Synchronized fun load() {
        _days.value = readableDatabase.rawQuery("SELECT day, steps FROM days", null).use { cursor ->
            buildMap { while (cursor.moveToNext()) put(cursor.getString(0), cursor.getLong(1)) }
        }
        _loaded.value = true
    }

    /** Keeps [read], each day's count in place of what it had. */
    @Synchronized fun save(read: Map<String, Long>) {
        if (read.isEmpty()) return
        writableDatabase.transaction {
            read.forEach { (day, steps) ->
                insertWithOnConflict("days", null, ContentValues().apply { put("day", day); put("steps", steps) }, SQLiteDatabase.CONFLICT_REPLACE)
            }
        }
        _days.update { it + read }
    }

    companion object {
        internal const val STEPS_VERSION = 3
        internal const val SPANS_END_INDEX = "CREATE INDEX IF NOT EXISTS spans_end ON spans(end)"
    }
}
