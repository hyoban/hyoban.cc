package cc.hyoban.moments.footprints

import androidx.sqlite.SQLiteStatement
import cc.hyoban.moments.backup.BackupPart
import cc.hyoban.moments.backup.BackupReader
import cc.hyoban.moments.backup.PhoneBackup
import cc.hyoban.moments.backup.doubleOrNull
import cc.hyoban.moments.backup.longOrNull
import cc.hyoban.moments.backup.textOrNull
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** The footprints as a device that records none reads them from the phone's backup. */
val FOOTPRINTS_BACKUP = BackupReader(FOOTPRINTS_DATABASE, ::BackupFootprints)

/** The phone's footprints as its backup holds them, shown here and never recorded. */
class BackupFootprints(private val backup: PhoneBackup) : Footprints, BackupPart {
    private val _revision = MutableStateFlow(0L)
    override val revision: StateFlow<Long> = _revision.asStateFlow()

    override fun reload() {
        _revision.value++
    }

    override fun state() = RecordingState()

    override fun days(): List<String> = backup.read(FOOTPRINTS_DATABASE, emptyList()) {
        prepare("SELECT DISTINCT day FROM points ORDER BY day DESC").use { buildList { while (it.step()) add(it.getText(0)) } }
    }

    override fun history(): FootprintHistory = FootprintHistory(
        days(),
        backup.read(FOOTPRINTS_DATABASE, emptyList()) {
            prepare("SELECT id, started, ended FROM sessions ORDER BY started DESC").use {
                buildList { while (it.step()) add(TrackSession(it.getText(0), it.getLong(1), it.longOrNull(2))) }
            }
        },
    )

    override fun points(selection: TrackSelection): List<TrackPoint> = backup.read(FOOTPRINTS_DATABASE, emptyList()) {
        val (where, args) = when {
            selection.session != null -> "session=?" to listOf(selection.session)
            selection.day != null -> "day=?" to listOf(selection.day)
            selection.from != null && selection.to != null -> "time BETWEEN ? AND ?" to listOf(selection.from.toString(), selection.to.toString())
            else -> "1=1" to emptyList()
        }
        prepare(
            "SELECT time,lat,lon,accuracy,altitude,segment,speed,speed_accuracy,bearing,bearing_accuracy,vertical_accuracy,msl_altitude," +
                "provider,sats_used,sats_visible,cn0 FROM points WHERE $where ORDER BY time,id",
        ).use { statement ->
            args.forEachIndexed { index, value -> statement.bindText(index + 1, value) }
            refinedTrack(sequence { while (statement.step()) yield(statement.point()) }).toList()
        }
    }
}

private fun SQLiteStatement.point() = TrackPoint(
    getLong(0), getDouble(1), getDouble(2), getDouble(3), doubleOrNull(4), getText(5), doubleOrNull(6), doubleOrNull(7),
    FixExtras(doubleOrNull(8), doubleOrNull(9), doubleOrNull(10), doubleOrNull(11), textOrNull(12), longOrNull(13)?.toInt(), longOrNull(14)?.toInt(), doubleOrNull(15)),
)
