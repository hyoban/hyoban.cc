package cc.hyoban.moments.steps

import cc.hyoban.moments.backup.BackupPart
import cc.hyoban.moments.backup.BackupReader
import cc.hyoban.moments.backup.PhoneBackup
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** The steps as a device without its own reads them from the phone's backup. */
val STEPS_BACKUP = BackupReader(STEPS_DATABASE, ::BackupSteps)

/** The phone's steps as its backup holds them, each day's count. */
class BackupSteps(private val backup: PhoneBackup) : Steps, BackupPart {
    private val _days = MutableStateFlow<Map<String, Long>>(emptyMap())
    override val days: StateFlow<Map<String, Long>> = _days.asStateFlow()

    override fun reload() {
        _days.value = backup.read(STEPS_DATABASE, emptyMap()) {
            prepare("SELECT day, steps FROM days").use { buildMap { while (it.step()) put(it.getText(0), it.getLong(1)) } }
        }
    }

    // A backup from before the spans were kept has no such table: none then.
    override fun spans(from: Long, to: Long): List<StepSpan> = backup.read(STEPS_DATABASE, emptyList()) {
        prepare("SELECT start, end, steps FROM spans WHERE end > ? AND start < ? ORDER BY start").use { statement ->
            statement.bindLong(1, from)
            statement.bindLong(2, to)
            buildList { while (statement.step()) add(StepSpan(statement.getLong(0), statement.getLong(1), statement.getLong(2))) }
        }
    }
}
