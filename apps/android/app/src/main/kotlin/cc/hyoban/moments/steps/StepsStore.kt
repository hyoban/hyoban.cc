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
    context, File(context.noBackupFilesDir, STEPS_DATABASE).absolutePath, null, 2,
), Steps {
    private val _days = MutableStateFlow<Map<String, Long>>(emptyMap())
    override val days = _days.asStateFlow()

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE days (day TEXT PRIMARY KEY, steps INTEGER NOT NULL)")
        createSpans(db)
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        if (oldVersion < 2) createSpans(db)
    }

    /** The steps as they were written, a span at a time, for telling a walk in the footprints. */
    private fun createSpans(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE spans (start INTEGER PRIMARY KEY, end INTEGER NOT NULL, steps INTEGER NOT NULL)")
    }

    @Synchronized override fun spans(from: Long, to: Long): List<StepSpan> = readableDatabase.rawQuery(
        "SELECT start, end, steps FROM spans WHERE end > ? AND start < ? ORDER BY start", arrayOf(from.toString(), to.toString()),
    ).use { cursor -> buildList { while (cursor.moveToNext()) add(StepSpan(cursor.getLong(0), cursor.getLong(1), cursor.getLong(2))) } }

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
    }

    /** Reads what is kept, once, as the store is made. */
    @Synchronized fun load() {
        _days.value = readableDatabase.rawQuery("SELECT day, steps FROM days", null).use { cursor ->
            buildMap { while (cursor.moveToNext()) put(cursor.getString(0), cursor.getLong(1)) }
        }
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
}
