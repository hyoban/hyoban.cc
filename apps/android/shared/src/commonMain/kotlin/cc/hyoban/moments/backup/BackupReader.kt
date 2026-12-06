package cc.hyoban.moments.backup

import androidx.sqlite.SQLiteStatement
import cc.hyoban.moments.AppContainer
import cc.hyoban.moments.plugins.Contributions
import cc.hyoban.moments.plugins.Points
import cc.hyoban.moments.plugins.Service

/**
 * What a plugin reads of the phone's backup on a device that has none of its own: the [database]
 * it wants out of the archive, and [open], which makes the part reading it. Only the databases
 * some plugin names are unpacked.
 */
class BackupReader<T : BackupPart>(val database: String, val open: (PhoneBackup) -> T)

/** One module's part of the phone's backup, read through [PhoneBackup.read]. */
interface BackupPart {
    /** Reads the backup again, after a newer one took its place. */
    fun reload()
}

internal fun SQLiteStatement.textOrNull(index: Int): String? = if (isNull(index)) null else getText(index)
internal fun SQLiteStatement.longOrNull(index: Int): Long? = if (isNull(index)) null else getLong(index)
internal fun SQLiteStatement.doubleOrNull(index: Int): Double? = if (isNull(index)) null else getDouble(index)

/**
 * Gives [service] as [reader] reads it from the phone's backup, [backup] being the device's, and
 * has the backup unpack the database it reads.
 */
fun <T : BackupPart> Contributions.fromBackup(service: Service<in T>, reader: BackupReader<T>, backup: (AppContainer) -> PhoneBackup) {
    add(Points.backupReaders, reader)
    // The part is the service's kind, by the bound above.
    @Suppress("UNCHECKED_CAST")
    provide(service as Service<T>) { backup(it).part(reader) }
}
