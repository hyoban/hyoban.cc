package cc.hyoban.moments.footprints

import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import androidx.core.database.sqlite.transaction
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.File
import java.io.Writer
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.UUID
import java.util.concurrent.locks.ReentrantReadWriteLock
import kotlin.concurrent.read
import kotlin.concurrent.write

/**
 * All calls are made on IO. A read-write lock with WAL lets concurrent readers run in parallel
 * while serializing service writes, UI edits and deletions.
 * The points table is the original sample ledger; the displayed route is a bounded streaming view.
 */
class FootprintStore(context: Context) : SQLiteOpenHelper(
    context, File(context.noBackupFilesDir, "footprints.sqlite").absolutePath, null, 6,
), Footprints {
    private val lock = ReentrantReadWriteLock()
    private val _revision = MutableStateFlow(0L)
    override val revision = _revision.asStateFlow()
    @Volatile private var cachedDays: List<String>? = null

    override fun onConfigure(db: SQLiteDatabase) {
        super.onConfigure(db)
        db.enableWriteAheadLogging()
        db.execSQL("PRAGMA synchronous = NORMAL")
        db.execSQL("PRAGMA cache_size = -8000")
        db.execSQL("PRAGMA temp_store = MEMORY")
    }

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE recording (id INTEGER PRIMARY KEY CHECK(id=1), daily INTEGER NOT NULL, session TEXT, paused INTEGER NOT NULL, segment TEXT NOT NULL)")
        db.execSQL("INSERT INTO recording VALUES (1, 0, NULL, 0, '')")
        db.execSQL("CREATE TABLE sessions (id TEXT PRIMARY KEY, started INTEGER NOT NULL, ended INTEGER)")
        db.execSQL("CREATE TABLE points (id INTEGER PRIMARY KEY, time INTEGER NOT NULL, day TEXT NOT NULL, lat REAL NOT NULL, lon REAL NOT NULL, accuracy REAL NOT NULL, altitude REAL, segment TEXT NOT NULL, session TEXT, speed REAL, speed_accuracy REAL)")
        db.execSQL("CREATE INDEX points_day ON points(day, time)")
        db.execSQL("CREATE INDEX points_session ON points(session, time)")
        db.execSQL("CREATE INDEX points_time ON points(time)")
        createPlaceNames(db)
        addContext(db)
    }

    /**
     * What a fix said beyond the line, the activities Play services saw, and why recording
     * started, stopped, rested or woke: kept as long as the samples, for reading them later.
     */
    private fun addContext(db: SQLiteDatabase) {
        for (column in listOf("bearing REAL", "bearing_accuracy REAL", "vertical_accuracy REAL", "msl_altitude REAL",
            "provider TEXT", "sats_used INTEGER", "sats_visible INTEGER", "cn0 REAL")) db.execSQL("ALTER TABLE points ADD COLUMN $column")
        db.execSQL("CREATE TABLE activities (time INTEGER NOT NULL, activity INTEGER NOT NULL, entering INTEGER NOT NULL, PRIMARY KEY (time, activity, entering))")
        db.execSQL("CREATE TABLE events (id INTEGER PRIMARY KEY, time INTEGER NOT NULL, kind TEXT NOT NULL, detail TEXT)")
        db.execSQL("CREATE INDEX events_time ON events(time)")
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        if (oldVersion < 2) {
            // Version 1 retained only accepted points. Preserve those originals; missing fixes cannot be recovered.
            db.execSQL("ALTER TABLE points ADD COLUMN speed REAL")
            db.execSQL("ALTER TABLE points ADD COLUMN speed_accuracy REAL")
        }
        if (oldVersion < 4) createPlaceNames(db)
        if (oldVersion < 5) addContext(db)
        // Versions 3 to 5 kept the spans made public; the footprints never leave the phone now.
        if (oldVersion < 6) db.execSQL("DROP TABLE IF EXISTS track_shares")
    }

    /** What Photon calls the spots bills were paid at (`BillPlaces`), by a cell of about ten metres; empty where nothing is named. */
    private fun createPlaceNames(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE place_names (cell TEXT PRIMARY KEY, name TEXT NOT NULL)")
    }

    fun placeName(cell: String): String? = lock.read {
        readableDatabase.rawQuery("SELECT name FROM place_names WHERE cell=?", arrayOf(cell)).use { if (it.moveToFirst()) it.getString(0) else null }
    }

    fun savePlaceName(cell: String, name: String): Unit = lock.write {
        writableDatabase.insertWithOnConflict("place_names", null, ContentValues().apply { put("cell", cell); put("name", name) }, SQLiteDatabase.CONFLICT_REPLACE)
    }

    /** The sample nearest [time], no more than [within] ms either side of it, of those good to [accuracy] metres. */
    fun pointNear(time: Long, within: Long, accuracy: Double): TrackPoint? = lock.read {
        readableDatabase.rawQuery(
            "SELECT time,lat,lon,accuracy,altitude,segment,speed,speed_accuracy,bearing,bearing_accuracy,vertical_accuracy,msl_altitude,provider,sats_used,sats_visible,cn0 FROM points WHERE time BETWEEN ? AND ? AND accuracy<=? ORDER BY abs(time-?) LIMIT 1",
            arrayOf((time - within).toString(), (time + within).toString(), accuracy.toString(), time.toString()),
        ).use { if (it.moveToFirst()) it.point() else null }
    }

    override fun state(): RecordingState = lock.read {
        readableDatabase.rawQuery("SELECT daily, session, paused FROM recording WHERE id=1", null).use {
            it.moveToFirst()
            RecordingState(it.getInt(0) != 0, it.getString(1), it.getInt(2) != 0)
        }
    }

    /** [source] says who asked (you, the notification, a Wi-Fi or Bluetooth rule), and is kept with the change. */
    fun command(action: String, now: Long = System.currentTimeMillis(), source: String? = null): Unit = lock.write {
        val db = writableDatabase
        db.transaction {
            val before = state()
            var after = before
            when (action) {
                "daily_on" -> after = before.copy(daily = true, paused = false)
                "daily_off" -> after = before.copy(daily = false)
                "start_trip" -> if (before.session == null) {
                    val id = UUID.randomUUID().toString()
                    db.execSQL("INSERT INTO sessions VALUES (?, ?, NULL)", arrayOf<Any?>(id, now))
                    after = before.copy(session = id, paused = false)
                }
                "end_trip" -> {
                    db.execSQL("UPDATE sessions SET ended=? WHERE id=?", arrayOf<Any?>(now, before.session))
                    after = before.copy(session = null)
                }
                "pause" -> after = before.copy(paused = true)
                "resume" -> after = before.copy(paused = false)
            }
            if (!after.requested) after = after.copy(paused = false)
            db.execSQL("UPDATE recording SET daily=?, session=?, paused=?, segment=? WHERE id=1",
                arrayOf<Any?>(if (after.daily) 1 else 0, after.session, if (after.paused) 1 else 0, UUID.randomUUID().toString()))
            if (action != "break") insertEvent(db, now, action, source)
        }
        _revision.value++
    }

    /** Who gave the latest recording command ([command]'s source), or null. */
    fun lastCommandSource(): String? = lock.read {
        readableDatabase.rawQuery(
            "SELECT detail FROM events WHERE kind IN ('daily_on','daily_off','start_trip','end_trip','pause','resume') ORDER BY time DESC, id DESC LIMIT 1",
            null,
        ).use { if (it.moveToFirst() && !it.isNull(0)) it.getString(0) else null }
    }

    /** A settled connection event must not overwrite a newer manual recording choice. */
    fun commandIfUnchanged(action: String, expected: RecordingState, source: String? = null): Boolean = lock.write {
        if (state() != expected) return false
        command(action, source = source)
        true
    }

    fun breakSegment(): String = lock.write {
        command("break")
        readableDatabase.rawQuery("SELECT segment FROM recording WHERE id=1", null).use { it.moveToFirst(); it.getString(0) }
    }

    fun append(point: TrackPoint, now: Long = System.currentTimeMillis()): FixDecision =
        appendBatch(listOf(point), now).single()

    /** One transaction and one UI invalidation per delivery, including hardware-batched fixes. */
    fun appendBatch(points: List<TrackPoint>, now: Long = System.currentTimeMillis(), expectedSegment: String? = null): List<FixDecision> = lock.write {
        if (points.isEmpty()) return emptyList()
        val state = state()
        if (!state.recording) return points.map { FixDecision.NOT_RECORDING }
        val db = writableDatabase
        val decisions = mutableListOf<FixDecision>()
        val zone = ZoneId.systemDefault()
        var dayChanged = false
        val knownFirst = cachedDays?.firstOrNull()
        db.transaction {
            val segment = db.rawQuery("SELECT segment FROM recording WHERE id=1", null).use { it.moveToFirst(); it.getString(0) }
            if (expectedSegment != null && expectedSegment != segment) return points.map { FixDecision.NOT_RECORDING }
            // The latest by time: an import adds older samples after the newest ones.
            var previous = db.rawQuery("SELECT time,lat,lon,accuracy,altitude,segment,speed,speed_accuracy,bearing,bearing_accuracy,vertical_accuracy,msl_altitude,provider,sats_used,sats_visible,cn0 FROM points ORDER BY time DESC, id DESC LIMIT 1", null).use {
                if (it.moveToFirst()) it.point() else null
            }
            for (point in points) {
                val decision = if (previous != null && point.time <= previous.time) FixDecision.OUT_OF_ORDER
                    else evaluateRawFix(point, now)
                decisions += decision
                if (decision != FixDecision.ACCEPT) continue
                val day = insertPoint(db, point.copy(segment = segment), state.session, zone)
                if (day != knownFirst) dayChanged = true
                previous = point.copy(segment = segment)
            }
        }
        if (FixDecision.ACCEPT in decisions) {
            if (dayChanged) cachedDays = null
            _revision.value++
        }
        decisions
    }

    private fun insertPoint(db: SQLiteDatabase, point: TrackPoint, session: String?, zone: ZoneId = ZoneId.systemDefault()): String {
        val day = Instant.ofEpochMilli(point.time).atZone(zone).toLocalDate().toString()
        db.insertOrThrow("points", null, ContentValues().apply {
            put("time", point.time); put("day", day); put("lat", point.latitude); put("lon", point.longitude)
            put("accuracy", point.accuracy); put("altitude", point.altitude); put("segment", point.segment); put("session", session)
            put("speed", point.speed?.takeIf { it.isFinite() && it >= 0 })
            put("speed_accuracy", point.speedAccuracy?.takeIf { it.isFinite() && it >= 0 })
            with(point.extras) {
                put("bearing", bearing?.takeIf { it.isFinite() }); put("bearing_accuracy", bearingAccuracy?.takeIf { it.isFinite() })
                put("vertical_accuracy", verticalAccuracy?.takeIf { it.isFinite() }); put("msl_altitude", seaLevelAltitude?.takeIf { it.isFinite() })
                put("provider", provider); put("sats_used", satellitesUsed); put("sats_visible", satellitesVisible); put("cn0", signal?.takeIf { it.isFinite() })
            }
        })
        return day
    }

    /**
     * Adds samples read from a file ([readGpx]) to no trip. Where the phone already has samples
     * within [TRACK_GAP_MS], its own are kept and the file's left out, so importing a file twice adds nothing.
     */
    fun import(points: List<TrackPoint>, now: Long = System.currentTimeMillis()): TrackImportResult = lock.write {
        var added = 0
        var overlapping = 0
        var invalid = 0
        var firstDay: String? = null
        val zone = ZoneId.systemDefault()
        val candidates = ArrayList<TrackPoint>(points.size)
        var last: Long? = null
        for (point in points.sortedBy { it.time }) {
            if (!importable(point, now) || point.time == last) {
                invalid++
                continue
            }
            last = point.time
            candidates += point
        }
        val db = writableDatabase
        db.transaction {
            // Coverage is the phone's own: fetch existing timestamps in range once instead of N queries.
            val existing = if (candidates.isEmpty()) LongArray(0) else {
                val from = candidates.first().time - TRACK_GAP_MS
                val to = candidates.last().time + TRACK_GAP_MS
                db.rawQuery("SELECT time FROM points WHERE time BETWEEN ? AND ? ORDER BY time", arrayOf(from.toString(), to.toString())).use { c ->
                    val times = LongArray(c.count)
                    var idx = 0
                    while (c.moveToNext()) times[idx++] = c.getLong(0)
                    times
                }
            }
            val kept = ArrayList<TrackPoint>(candidates.size)
            var ei = 0
            for (point in candidates) {
                val minT = point.time - TRACK_GAP_MS
                val maxT = point.time + TRACK_GAP_MS
                while (ei < existing.size && existing[ei] < minT) ei++
                val covered = ei < existing.size && existing[ei] <= maxT
                if (covered) overlapping++ else kept += point
            }
            kept.forEach { insertPoint(db, it, null, zone) }
            added = kept.size
            firstDay = kept.firstOrNull()?.let { Instant.ofEpochMilli(it.time).atZone(zone).toLocalDate().toString() }
        }
        if (added > 0) {
            cachedDays = null
            _revision.value++
        }
        TrackImportResult(added, overlapping, invalid, firstDay)
    }

    private fun insertEvent(db: SQLiteDatabase, time: Long, kind: String, detail: String?) {
        db.insertOrThrow("events", null, ContentValues().apply { put("time", time); put("kind", kind); put("detail", detail) })
    }

    /** Why recording rested, woke or lost the sky, for reading a gap later. */
    fun event(kind: String, detail: String? = null, time: Long = System.currentTimeMillis()): Unit = lock.write {
        insertEvent(writableDatabase, time, kind, detail)
    }

    fun events(from: Long, to: Long): List<TrackEvent> = lock.read {
        readableDatabase.rawQuery(
            "SELECT time,kind,detail FROM events WHERE time BETWEEN ? AND ? ORDER BY time,id", arrayOf(from.toString(), to.toString()),
        ).use { c -> buildList { while (c.moveToNext()) add(TrackEvent(c.getLong(0), c.getString(1), if (c.isNull(2)) null else c.getString(2))) } }
    }

    /** Play services' activity transitions as they arrive; a repeated delivery is kept once. */
    fun saveActivities(activities: List<ActivityChange>): Unit = lock.write {
        val db = writableDatabase
        var inserted = false
        db.transaction {
            for (change in activities) {
                val rowId = db.insertWithOnConflict("activities", null, ContentValues().apply {
                    put("time", change.time); put("activity", change.activity); put("entering", if (change.entering) 1 else 0)
                }, SQLiteDatabase.CONFLICT_IGNORE)
                if (rowId != -1L) inserted = true
            }
        }
        if (inserted) _revision.value++
    }

    override fun activities(from: Long, to: Long): List<ActivityChange> = lock.read {
        readableDatabase.rawQuery(
            "SELECT time,activity,entering FROM activities WHERE time BETWEEN ? AND ? ORDER BY time", arrayOf(from.toString(), to.toString()),
        ).use { c -> buildList { while (c.moveToNext()) add(ActivityChange(c.getLong(0), c.getInt(1), c.getInt(2) != 0)) } }
    }

    /** The days with any footprints, newest first. */
    override fun days(): List<String> = cachedDays ?: lock.read {
        cachedDays ?: readableDatabase.rawQuery("SELECT DISTINCT day FROM points ORDER BY day DESC", null).use { c ->
            buildList { while (c.moveToNext()) add(c.getString(0)) }
        }.also { cachedDays = it }
    }

    override fun history(): FootprintHistory = lock.read {
        val days = days()
        val sessions = readableDatabase.rawQuery("SELECT id,started,ended FROM sessions ORDER BY started DESC", null).use { c ->
            buildList { while (c.moveToNext()) add(TrackSession(c.getString(0), c.getLong(1), if (c.isNull(2)) null else c.getLong(2))) }
        }
        FootprintHistory(days, sessions)
    }

    private fun where(selection: TrackSelection): Pair<String, Array<String>> {
        val session = selection.session
        val day = selection.day
        return when {
            session != null -> "session=?" to arrayOf(session)
            day != null -> "day=?" to arrayOf(day)
            selection.from != null && selection.to != null -> "time BETWEEN ? AND ?" to arrayOf(selection.from.toString(), selection.to.toString())
            else -> "1=1" to emptyArray()
        }
    }

    private fun cursor(selection: TrackSelection): Cursor {
        val (where, args) = where(selection)
        return readableDatabase.rawQuery("SELECT time,lat,lon,accuracy,altitude,segment,speed,speed_accuracy,bearing,bearing_accuracy,vertical_accuracy,msl_altitude,provider,sats_used,sats_visible,cn0 FROM points WHERE $where ORDER BY time,id", args)
    }

    override fun points(selection: TrackSelection): List<TrackPoint> = lock.read {
        cursor(selection).use { c ->
            refinedTrack(sequence { while (c.moveToNext()) yield(c.point()) }).toList()
        }
    }

    /** [points] and the unconfirmed end after them, for the map while recording. */
    override fun pointsWithTail(selection: TrackSelection): Pair<List<TrackPoint>, List<TrackPoint>> = lock.read {
        cursor(selection).use { c ->
            refinedTrackWithTail(sequence { while (c.moveToNext()) yield(c.point()) })
        }
    }

    fun export(selection: TrackSelection, writer: Writer, raw: Boolean = false) = lock.read {
        cursor(selection).use { c ->
            val samples = sequence { while (c.moveToNext()) yield(c.point()) }
            writeGpx(writer, if (raw) samples else refinedTrack(samples), raw = raw)
        }
    }

    /** A stable latest-day snapshot, even when recording continues during the export. */
    fun exportReplayDiagnostics(writer: Writer) = lock.read {
        val day = readableDatabase.rawQuery("SELECT day FROM points ORDER BY time DESC LIMIT 1", null).use {
            if (it.moveToFirst()) it.getString(0) else null
        }
        if (day == null) {
            writeTrackReplayDiagnostics(writer, emptySequence(), null)
        } else cursor(TrackSelection(day = day)).use { c ->
            writeTrackReplayDiagnostics(writer, sequence { while (c.moveToNext()) yield(c.point()) }, day)
        }
    }

    /**
     * While recording, only what recording no longer writes to may go: no sample of [today]
     * and none of the running trip, nor the running trip itself.
     */
    fun deletable(selection: TrackSelection, today: String = LocalDate.now().toString()): Boolean = lock.read {
        val state = state()
        if (!state.requested) return true
        if (selection.session != null && selection.session == state.session) return false
        val (where, args) = where(selection)
        val (written, writtenArgs) = state.session?.let { "(day=? OR session=?)" to arrayOf(today, it) } ?: ("day=?" to arrayOf(today))
        readableDatabase.rawQuery(
            "SELECT EXISTS(SELECT 1 FROM points WHERE ($where) AND $written)", args + writtenArgs,
        ).use { it.moveToFirst(); it.getInt(0) == 0 }
    }

    /** Samples are shared: deletion of a day or trip also removes those samples from other views. */
    fun delete(selection: TrackSelection): Unit = lock.write {
        check(deletable(selection)) { "Recording still writes to these tracks" }
        val running = state().session
        val (where, args) = where(selection)
        val db = writableDatabase
        db.transaction {
            // What was kept beside the samples goes with them, over the span they covered.
            db.rawQuery("SELECT min(time), max(time) FROM points WHERE $where", args).use {
                if (it.moveToFirst() && !it.isNull(0)) {
                    val span = arrayOf(it.getLong(0).toString(), it.getLong(1).toString())
                    db.delete("activities", "time BETWEEN ? AND ?", span)
                    db.delete("events", "time BETWEEN ? AND ?", span)
                }
            }
            db.delete("points", where, args)
            if (selection.session != null) db.delete("sessions", "id=?", arrayOf(selection.session))
            // A running trip may have no sample yet; it stays.
            db.execSQL("DELETE FROM sessions WHERE id<>? AND id NOT IN (SELECT session FROM points WHERE session IS NOT NULL)", arrayOf<Any>(running ?: ""))
        }
        cachedDays = null
        _revision.value++
    }
}

private fun Cursor.double(index: Int) = if (isNull(index)) null else getDouble(index)
private fun Cursor.int(index: Int) = if (isNull(index)) null else getInt(index)

private fun Cursor.point() = TrackPoint(getLong(0), getDouble(1), getDouble(2), getDouble(3), double(4), getString(5), double(6), double(7),
    FixExtras(double(8), double(9), double(10), double(11), if (isNull(12)) null else getString(12), int(13), int(14), double(15)))
