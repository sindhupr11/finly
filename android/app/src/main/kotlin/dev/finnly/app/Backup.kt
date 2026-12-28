package dev.finnly.app

import android.content.ContentUris
import android.content.ContentValues
import android.net.Uri
import android.provider.MediaStore
import android.util.Log
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import dev.finnly.engine.BackupKey
import dev.finnly.engine.InvalidSetup
import dev.finnly.engine.Sealed
import dev.finnly.engine.Setup
import org.json.JSONException
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime

/**
 * Everything in Finly as one file, in Documents/Finly. That folder survives uninstalling the app.
 * Other apps may be able to open that folder, so the files are encrypted, and nothing is saved until there's a password.
 * One file a day, rewritten after changes, so a mistake today can't spoil yesterday's.
 */
object Backup {
    private const val KEEP = 7
    private val files: Uri = MediaStore.Files.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)

    fun folder(app: FinnlyApp) = "Documents/${app.applicationInfo.loadLabel(app.packageManager)}"

    fun text(app: FinnlyApp): String = JSONObject().put("format", "finnly-backup").put("version", 1).put("database", Store.VERSION)
        .put("setup", app.setupText()?.let(::JSONObject)).put("monthly_limit", app.monthlyLimit)
        .put("reminder_minutes", app.reminderTime?.let { it.hour * 60 + it.minute } ?: -1).put("tables", app.store.dump()).toString()

    /** Starts encrypted backups, then deletes the readable ones older versions of Finly made. False if saving failed. */
    fun setPassword(app: FinnlyApp, password: String): Boolean {
        val before = app.backupKey; app.backupKey = BackupKey.from(password)
        if (!save(app)) { app.backupKey = before; return false }
        deleteReadable(app); return true
    }

    private fun deleteReadable(app: FinnlyApp) = (listOf(folder(app), "Documents/Finnly")).flatMap { mine(app, it) }.forEach { (id, _) ->
        val uri = ContentUris.withAppendedId(files, id); val r = app.contentResolver
        try { if (!Sealed.isSealed(r.openInputStream(uri)!!.use { it.readBytes().decodeToString() })) r.delete(uri, null, null) } catch (e: IOException) { r.delete(uri, null, null) } // the file is already gone
    }

    /** False if there's no password yet, or it couldn't be written. Never throws, because a failed backup mustn't stop a payment from being recorded. */
    @Synchronized fun save(app: FinnlyApp, name: String = "finly-${LocalDate.now()}"): Boolean = try {
        val key = app.backupKey
        if (key != null && app.setup() != null) { write(app, "$name.json", Sealed.close(text(app), key)); prune(app); app.lastBackup = LocalDateTime.now(); true } else false
    } catch (e: Exception) { Log.w("Finly", "Backup failed: ${e.javaClass.simpleName}"); false }

    /** Null for a wrong password. On a new phone, the same password is then used for its own backups. */
    fun restore(app: FinnlyApp, sealed: String, password: String): Int? {
        val (text, key) = Sealed.open(sealed, password) ?: return null
        return restore(app, text).also { if (app.backupKey == null) { app.backupKey = key; save(app) } }
    }

    /** Checks everything first, and changes nothing if the file is wrong. Returns how many transactions came back. */
    fun restore(app: FinnlyApp, text: String): Int {
        val wrong = InvalidSetup("This isn't a Finly backup.")
        try {
            val o = JSONObject(text)
            if (o.optString("format") != "finnly-backup") throw wrong
            if (o.getInt("version") != 1 || o.getInt("database") > Store.VERSION) throw InvalidSetup("This backup is from a newer version of Finly.")
            val setup = o.getJSONObject("setup").toString(); Setup.parse(setup)
            val tables = o.getJSONObject("tables"); val reminder = o.getInt("reminder_minutes")
            if (app.setup() != null && app.backupKey == null) throw InvalidSetup("Set a backup password first, so Finly can save a copy of what you have now.")
            if (app.setup() != null && !save(app, "finly-before-restore")) throw InvalidSetup("Finly couldn't save a copy of what you have now, so nothing was changed.")
            try { app.store.load(tables) } catch (e: RuntimeException) { throw wrong }
            app.monthlyLimit = o.optLong("monthly_limit", 0).takeIf { it > 0 }
            app.reminderTime = if (reminder in 0 until 24 * 60) LocalTime.of(reminder / 60, reminder % 60) else null
            app.importSetup(setup); Reminder.sync(app)
            return tables.getJSONArray("transactions").length()
        } catch (e: JSONException) { throw wrong }
    }

    /** After a reinstall, Android won't let Finly touch its older files, so it adds a number: "finly-2026-12-28 (1).json". */
    private fun plain(name: String) = name.replace(Regex(" \\(\\d+\\)(?=\\.json$)"), "")

    private fun mine(app: FinnlyApp, folder: String = folder(app)): List<Pair<Long, String>> = app.contentResolver.query(files, arrayOf(MediaStore.MediaColumns._ID, MediaStore.MediaColumns.DISPLAY_NAME),
        "${MediaStore.MediaColumns.RELATIVE_PATH}=? AND ${MediaStore.MediaColumns.OWNER_PACKAGE_NAME}=?", arrayOf("$folder/", app.packageName), null)
        ?.use { c -> buildList { while (c.moveToNext()) add(c.getLong(0) to c.getString(1)) } }.orEmpty()

    private fun write(app: FinnlyApp, name: String, text: String) {
        val r = app.contentResolver
        fun put(uri: Uri) = (r.openOutputStream(uri, "wt") ?: throw IOException()).use { it.write(text.toByteArray()) }
        mine(app).firstOrNull { plain(it.second) == name }?.let { (id, _) ->
            val uri = ContentUris.withAppendedId(files, id)
            try { return put(uri) } catch (e: IOException) { r.delete(uri, null, null) } // the file was deleted by hand
        }
        put(r.insert(files, ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, name); put(MediaStore.MediaColumns.MIME_TYPE, "application/json"); put(MediaStore.MediaColumns.RELATIVE_PATH, folder(app))
        }) ?: throw IOException())
    }

    private fun prune(app: FinnlyApp) = mine(app).filter { Regex("finly-\\d{4}-\\d{2}-\\d{2}\\.json").matches(plain(it.second)) }.sortedByDescending { it.second }.drop(KEEP)
        .forEach { app.contentResolver.delete(ContentUris.withAppendedId(files, it.first), null, null) }
}

/** Bank messages from before Finly was installed, already checked by hand. Put in Finly's own folder over USB, which other apps can't read. */
object OldMessages {
    const val LABEL = "Old data"
    fun file(app: FinnlyApp) = File(app.getExternalFilesDir(null), "old-messages.json")
    fun count(app: FinnlyApp): Int = try { file(app).takeIf { it.exists() }?.let { read(it).length() } ?: 0 } catch (e: JSONException) { 0 }
    private fun read(f: File) = JSONObject(f.readText()).also { if (it.optString("format") != "finnly-old-messages") throw JSONException("format") }.getJSONArray("messages")

    /** Null if it wasn't safe to go on. The file is deleted once its messages are in. */
    fun add(app: FinnlyApp): Int? {
        val setup = app.setup() ?: return null
        val list = read(file(app)).let { a -> (0 until a.length()).map { a.getJSONObject(it) } }
        if (!Backup.save(app, "finly-before-old-data")) return null
        return app.store.addOld(setup, list.map { Store.Old(it.getString("sender"), it.getString("body"), LocalDateTime.parse(it.getString("at")), it.getString("type")) }, LABEL).also { file(app).delete() }
    }
}

@Composable
fun OldMessagesCard(d: Data, go: Actions) {
    if (d.oldWaiting == 0) return
    Card(Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 16.dp)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Add ${d.oldWaiting} old bank messages?", style = MaterialTheme.typography.titleMedium)
            Text("You've already checked these, so they'll be added as confirmed, with the label \"${OldMessages.LABEL}\". You can remove them all later in Settings.")
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button({ go.app.change({ OldMessages.add(go.app) }) { n -> go.say(if (n == null) "Couldn't save a backup first, so nothing was added" else "Added $n transactions", null) } }) { Text("Add them") }
                TextButton({ go.app.change({ OldMessages.file(go.app).delete() }) }) { Text("Don't add") }
            }
        }
    }
}

/** Shown until backups are set up, because nothing is being saved. */
@Composable
fun BackupCard(d: Data, go: Actions) {
    if (d.hasPassword) return
    var setting by rememberSaveable { mutableStateOf(false) }
    Card(Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 16.dp)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Backups are off", style = MaterialTheme.typography.titleMedium)
            Text("Set a password to turn them on. Backups are encrypted, so other apps can't read them.")
            Button({ setting = true }) { Text("Set a password") }
        }
    }
    if (setting) NewPassword(go) { setting = false }
}

@Composable
fun BackupScreen(d: Data, error: String?, restore: () -> Unit, go: Actions) {
    var asking by rememberSaveable { mutableStateOf(false) }; var setting by rememberSaveable { mutableStateOf(false) }
    Screen("Backup", go) {
        item {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(if (!d.hasPassword) "Backups are off" else d.lastBackup?.let { "Last saved ${dayName(it.toLocalDate()).let { n -> if (n == "Today" || n == "Yesterday") n.lowercase() else "on $n" }} at ${timeText(it.toLocalTime())}" } ?: "Not saved yet", style = MaterialTheme.typography.titleMedium)
                if (d.hasPassword) {
                    Text("Finly saves an encrypted backup on this phone after every change, in ${Backup.folder(go.app)}. It keeps the last 7 days, and the files stay if you uninstall Finly.")
                    Text("If you lose the phone, you lose them too, so copy one somewhere safe now and then. You need your backup password to open them, and nobody can recover it for you.")
                    Button({ go.app.change({ Backup.save(go.app) }) { ok -> go.say(if (ok) "Backup saved" else "Couldn't save the backup", null) } }) { Text("Save now") }
                    OutlinedButton({ setting = true }) { Text("Change password") }
                } else {
                    Text("Set a password to turn them on. Backups are encrypted, so other apps can't read them.")
                    Button({ setting = true }) { Text("Set a password") }
                }
                OutlinedButton({ asking = true }) { Text("Restore a backup") }
                error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            }
        }
    }
    if (setting) NewPassword(go) { setting = false }
    if (asking) Ask("Replace everything in Finly?", "The backup you choose replaces all transactions, labels and settings. A copy of what you have now is saved first.", "Choose backup", "Cancel", { asking = false }) { asking = false; restore() }
}

@Composable
private fun PasswordField(label: String, value: String, wrong: String?, change: (String) -> Unit) = OutlinedTextField(value, change, label = { Text(label) }, singleLine = true, isError = wrong != null,
    supportingText = wrong?.let { { Text(it) } }, visualTransformation = PasswordVisualTransformation(), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, imeAction = ImeAction.Next))

@Composable
private fun NewPassword(go: Actions, close: () -> Unit) {
    var first by remember { mutableStateOf("") }; var second by remember { mutableStateOf("") }; var wrong by remember { mutableStateOf<String?>(null) }
    AlertDialog(close, { TextButton({
        wrong = if (first.length < 8) "Use at least 8 characters" else if (first != second) "The two don't match" else null
        if (wrong == null) { close(); go.app.change({ Backup.setPassword(go.app, first) }) { ok -> go.say(if (ok) "Backups are on" else "Couldn't save a backup, so the password wasn't set", null) } }
    }) { Text("Save") } }, dismissButton = { TextButton(close) { Text("Cancel") } }, title = { Text("Backup password") }, text = {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Write it down somewhere safe. Without it, a backup can't be opened. Older backups keep the password they were saved with.")
            PasswordField("Password", first, wrong) { first = it; wrong = null }
            PasswordField("Password again", second, null) { second = it; wrong = null }
        }
    })
}

/** For opening an encrypted backup. */
@Composable
fun BackupPassword(wrong: Boolean, busy: Boolean, cancel: () -> Unit, open: (String) -> Unit) {
    var password by remember { mutableStateOf("") }
    AlertDialog(cancel, { TextButton({ open(password) }, enabled = password.isNotEmpty() && !busy) { Text(if (busy) "Opening…" else "Restore") } }, dismissButton = { TextButton(cancel) { Text("Cancel") } },
        title = { Text("Backup password") }, text = { PasswordField("Password", password, if (wrong) "Wrong password, or the file is damaged" else null) { password = it } })
}
