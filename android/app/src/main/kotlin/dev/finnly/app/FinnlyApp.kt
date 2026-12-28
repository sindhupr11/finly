package dev.finnly.app

import android.app.Application
import dev.finnly.engine.BackupKey
import dev.finnly.engine.InvalidSetup
import dev.finnly.engine.Setup
import dev.finnly.engine.read
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.time.LocalDateTime
import java.time.LocalTime
import java.util.Base64

class FinnlyApp : Application() {
    val store by lazy { Store(this) }
    /** Goes up whenever stored data changes, so an open screen can refresh. */
    val changes = MutableStateFlow(0)
    private val file by lazy { File(filesDir, "setup.json") }
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val oneAtATime = Dispatchers.IO.limitedParallelism(1)
    private val settings by lazy { getSharedPreferences("settings", MODE_PRIVATE) }
    /** The most to spend in a calendar month, in whole paise. Null when there's no limit. */
    var monthlyLimit: Long?
        get() = settings.getLong("monthly_limit", 0).takeIf { it > 0 }
        set(value) { settings.edit().apply { if (value == null) remove("monthly_limit") else putLong("monthly_limit", value) }.commit() }
    val lock by lazy { Lock(this) }
    var lockOn: Boolean
        get() = settings.getBoolean("lock", true)
        set(value) { settings.edit().putBoolean("lock", value).commit() }
    /** Made from the backup password, which itself is never stored. Kept here so backups can be saved without asking each time. */
    var backupKey: BackupKey?
        get() = settings.getString("backup_key", null)?.split(":")?.let { (key, salt, rounds) -> Base64.getDecoder().let { BackupKey(it.decode(key), it.decode(salt), rounds.toInt()) } }
        set(value) { settings.edit().putString("backup_key", value?.let { k -> Base64.getEncoder().let { "${it.encodeToString(k.bytes)}:${it.encodeToString(k.salt)}:${k.rounds}" } }).commit() }
    var lastBackup: LocalDateTime?
        get() = settings.getString("last_backup", null)?.let(LocalDateTime::parse)
        set(value) { settings.edit().putString("last_backup", value?.toString()).commit() }
    /** 9 pm until it's changed. Null when turned off. A new time starts from its next occurrence. */
    var reminderTime: LocalTime?
        get() = settings.getInt("reminder_minutes", 21 * 60).takeIf { it >= 0 }?.let { LocalTime.of(it / 60, it % 60) }
        set(value) { settings.edit().putInt("reminder_minutes", value?.let { it.hour * 60 + it.minute } ?: -1).remove("reminder_next").commit() }
    var nextReminder: LocalDateTime?
        get() = settings.getString("reminder_next", null)?.let(LocalDateTime::parse)
        set(value) { settings.edit().putString("reminder_next", value?.toString()).commit() }
    @Volatile private var cached: Setup? = null

    /** The imported setup, or null before the first import. */
    @Synchronized fun setup(): Setup? {
        cached?.let { return it }
        if (!file.exists()) return null
        return try { Setup.parse(file.readText()).also { cached = it } } catch (e: InvalidSetup) { null }
    }

    /** Checks the file before replacing the old one, so a bad file changes nothing. */
    @Synchronized fun importSetup(text: String): Setup {
        val setup = Setup.parse(text)
        val temp = File(filesDir, "setup.tmp"); temp.writeText(text)
        check(temp.renameTo(file)) { "Couldn't save the setup file" }
        cached = setup; changed()
        return setup
    }

    /** Messages from other senders, and bank messages that aren't transactions, are dropped here and never stored. */
    fun receive(sender: String, body: String, at: LocalDateTime, test: Boolean = false) {
        val r = setup()?.read(sender, body, at.toLocalDate()) ?: return
        if (r.kind == dev.finnly.engine.Kind.NONE) return
        store.add(sender, body, at, r, test); changed(); Backup.save(this)
    }

    private fun changed() { changes.update { it + 1 } }

    /** Waits for a short pause, so several quick changes make one backup. */
    private var backup: Job? = null
    @Synchronized private fun backUpSoon() { backup?.cancel(); backup = scope.launch(Dispatchers.IO) { delay(1500); if (Backup.save(this@FinnlyApp)) changes.update { it + 1 } } }
    fun setupText(): String? = file.takeIf { it.exists() }?.readText()

    /** Saves in the order things were tapped, and finishes even if the screen closes. [then] runs on the main thread. */
    fun <T> change(write: (Store) -> T, then: (T) -> Unit = {}) {
        scope.launch { val result = withContext(oneAtATime) { write(store).also { changed() } }; backUpSoon(); then(result) }
    }
}
