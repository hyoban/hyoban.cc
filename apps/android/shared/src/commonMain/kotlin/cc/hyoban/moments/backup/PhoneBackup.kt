package cc.hyoban.moments.backup

import androidx.sqlite.SQLiteConnection
import androidx.sqlite.SQLiteDriver
import cc.hyoban.moments.core.Prefs
import cc.hyoban.moments.core.Setting
import cc.hyoban.moments.core.Token
import cc.hyoban.moments.core.rethrowIfCancellation
import cc.hyoban.moments.data.Http
import cc.hyoban.moments.plugins.Plugins
import cc.hyoban.moments.plugins.Points
import java.io.File
import java.time.LocalDateTime
import java.util.zip.ZipInputStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** The last backup read, when the phone made it; or why it couldn't be read. */
data class BackupRead(val madeAt: LocalDateTime?, val failure: String? = null)

/**
 * The phone's latest backup, read on a desktop or a tablet from the owner's WebDAV directory:
 * what the plugins read of it ([BackupReader]: the ledger, the footprints, the steps), read-only.
 * Nothing is written back, to the backup or the phone; a bill is written, and the footprints
 * recorded, on the phone alone. The databases are kept under [folder] until the next read
 * replaces them.
 */
class PhoneBackup(prefs: Prefs, secrets: File, private val folder: File, private val driver: SQLiteDriver) {
    /** The WebDAV directory the phone backs up to; none until set. */
    val url = Setting(prefs, "phone_backup_url", "")
    val user = Setting(prefs, "phone_backup_user", "")
    val password = Token(File(secrets, "phone-backup-password"))

    val configured get() = url.isSet

    private val _read = MutableStateFlow(readMade())
    /** The backup read last, or why the last read failed; null before any. */
    val read: StateFlow<BackupRead?> = _read.asStateFlow()

    private val _busy = MutableStateFlow(false)
    val busy: StateFlow<Boolean> = _busy.asStateFlow()

    private val lock = Mutex()

    /** Keeps the directory and who signs in; a blank [password] keeps the one there is. */
    fun change(url: String, user: String, password: String) {
        this.url.set(url.trim())
        this.user.set(user.trim())
        if (password.isNotEmpty()) this.password.set(password)
    }

    /** Fetches the newest backup in the directory and has each part read it again. */
    suspend fun refresh() = lock.withLock {
        if (!configured) return@withLock
        _busy.value = true
        try {
            withContext(Dispatchers.IO) {
                val dav = WebDav(Http.client, url.value, user.value, password.value)
                val newest = dav.list().map { it.name }.filter(BackupNames::isBackup).maxOrNull() ?: error("No backup in the directory")
                folder.mkdirs()
                val zip = File(folder, "backup.zip.tmp")
                try {
                    dav.get(newest, zip)
                    unpack(zip)
                } finally {
                    zip.delete()
                }
                File(folder, MADE).writeText(newest)
            }
            _read.value = readMade()
            synchronized(parts) { parts.values.toList() }.forEach { it.reload() }
        } catch (error: Exception) {
            error.rethrowIfCancellation()
            _read.value = BackupRead(_read.value?.madeAt, error.message ?: error::class.simpleName)
        } finally {
            _busy.value = false
        }
    }

    /** Puts the databases of [zip] the plugins read in place of those read before. */
    private fun unpack(zip: File) {
        val wanted = Plugins.registry.all(Points.backupReaders).map { it.database }.toSet()
        val fresh = mutableMapOf<String, File>()
        ZipInputStream(zip.inputStream().buffered()).use { input ->
            generateSequence { input.nextEntry }.forEach { entry ->
                val name = entry.name.removePrefix("databases/").takeIf { entry.name.startsWith("databases/") && it in wanted } ?: return@forEach
                val file = File(folder, "$name.tmp")
                file.outputStream().use { input.copyTo(it) }
                fresh[name] = file
            }
        }
        check(fresh.isNotEmpty()) { "Not a backup of the app" }
        synchronized(this) {
            fresh.forEach { (name, file) ->
                val into = File(folder, name)
                listOf("", "-wal", "-shm", "-journal").forEach { File(folder, name + it).delete() }
                file.renameTo(into)
            }
        }
    }

    private val parts = LinkedHashMap<BackupReader<*>, BackupPart>()

    /** What [reader] reads of the backup: made, and read, the first time it is asked for, and kept. */
    @Suppress("UNCHECKED_CAST")
    fun <T : BackupPart> part(reader: BackupReader<T>): T =
        synchronized(parts) { parts.getOrPut(reader) { reader.open(this).also { it.reload() } } } as T

    private fun readMade(): BackupRead? = File(folder, MADE).takeIf(File::isFile)?.readText()?.trim()?.let { BackupRead(BackupNames.madeAt(it)) }

    /** Reads [block] from the database [name] of the backup, or [empty] when there is none. */
    fun <T> read(name: String, empty: T, block: SQLiteConnection.() -> T): T = synchronized(this) {
        val file = File(folder, name)
        if (!file.isFile) return empty
        runCatching { driver.open(file.path).let { connection -> try { connection.block() } finally { connection.close() } } }.getOrDefault(empty)
    }

    private companion object {
        /** The name of the backup read last, beside its databases. */
        const val MADE = "backup-name"
    }
}
