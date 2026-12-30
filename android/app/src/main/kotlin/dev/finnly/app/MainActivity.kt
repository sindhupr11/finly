package dev.finnly.app

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import dev.finnly.engine.InvalidSetup
import dev.finnly.engine.Kind
import dev.finnly.engine.Meter
import dev.finnly.engine.Sealed
import dev.finnly.engine.Setup
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.IOException
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.YearMonth

class MainActivity : ComponentActivity() {
    private val resumed = MutableStateFlow(0)
    /** Goes up each time the reminder is tapped. */
    private val reviewTaps = MutableStateFlow(0)

    private val locked = MutableStateFlow(true)
    private var askOnResume = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        // Not when the screen is only being rebuilt, or reopened from recent apps.
        if (savedInstanceState == null && intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY == 0) checkReminderTap(intent)
        app.change({ Reminder.sync(app) })
        setContent {
            FinnlyTheme {
                // While locked, nothing else is drawn. A half-filled form is kept and comes back after unlocking.
                val states = rememberSaveableStateHolder()
                if (locked.collectAsState().value) LockScreen(::unlock)
                else states.SaveableStateProvider("app") { Finly(app, resumed.collectAsState().value, reviewTaps) }
            }
        }
    }

    private val app get() = application as FinnlyApp
    fun unlock() = Lock.ask(this, "Unlock Finly") { app.lock.opened(); locked.value = false }

    override fun onStart() {
        super.onStart()
        val lock = app.lock.needed(); if (lock && (!locked.value || !asked)) askOnResume = true
        locked.value = lock; asked = asked || lock
        setRecentsScreenshotEnabled(!app.lockOn)
    }
    private var asked = false
    override fun onStop() { super.onStop(); if (!isChangingConfigurations) app.lock.left() }
    override fun onResume() {
        super.onResume(); resumed.value++; Reminder.clear(this)
        if (askOnResume) { askOnResume = false; unlock() }
    }
    override fun onNewIntent(intent: Intent) { super.onNewIntent(intent); checkReminderTap(intent) }
    private fun checkReminderTap(intent: Intent) { if (intent.getBooleanExtra(Reminder.OPEN_REVIEW, false)) reviewTaps.value++ }
}

@Composable
fun FinnlyTheme(content: @Composable () -> Unit) {
    val context = LocalContext.current
    MaterialTheme(if (isSystemInDarkTheme()) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)) { Surface(Modifier.fillMaxSize(), content = content) }
}

/** What the screens show. Loaded again after every change. */
class Data(val setup: Setup, val rows: List<Transaction>, val labels: List<Label>, val limit: Long?, val reminder: LocalTime?,
    val lastBackup: LocalDateTime?, val oldWaiting: Int, val oldAdded: Int, val hasPassword: Boolean, val lockOn: Boolean) {
    val month: YearMonth = YearMonth.now()
    val spent = rows.spentIn(month)
    val meter = limit?.let { Meter(spent, it) }
    val parts = rows.partsIn(month, labels)
    val waiting = rows.filter { !it.reviewed }.sortedByDescending { it.needsChecking }
    val hidden = rows.filter { it.reviewed && it.details.kind == Kind.NONE }
    val listed = rows.filter { it.reviewed && (it.details.kind == Kind.SPEND || it.details.kind == Kind.MONEY_IN) }
    /** A pair is one transfer, shown once. */
    val transfers = rows.filter { it.reviewed && it.details.kind == Kind.TRANSFER && (it.pair == null || it.id < it.pair) }
    /** This month and every month with something in it, newest first. */
    val months = (rows.filter { it.reviewed }.map { YearMonth.from(it.details.date) } + month).distinct().sortedDescending()
    fun labels(x: Details) = labels.filter { x.kind.hasLabels && it.id in x.labels }
}

/** What every screen can do. */
class Actions(val app: FinnlyApp, val snackbar: SnackbarHostState, val open: (String) -> Unit, val back: () -> Unit, val say: (String, (() -> Unit)?) -> Unit)

@Composable
private fun Finly(app: FinnlyApp, resumed: Int, reviewTaps: MutableStateFlow<Int>) {
    val change by app.changes.collectAsState()
    var loaded by remember { mutableStateOf(false) }
    var data by remember { mutableStateOf<Data?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()

    LaunchedEffect(change, resumed) {
        data = withContext(Dispatchers.IO) { app.setup()?.let { Data(it, app.store.all(), app.store.labels(), app.monthlyLimit, app.reminderTime, app.lastBackup, OldMessages.count(app), app.store.oldCount(), app.backupKey != null, app.lockOn) } }
        loaded = true
    }
    // The open screens, such as home/review/edit:12. Each keeps its scroll position until it's closed.
    var path by rememberSaveable { mutableStateOf("home") }
    val states = rememberSaveableStateHolder()
    val snackbar = remember { SnackbarHostState() }
    val go = remember {
        Actions(app, snackbar, open = { path += "/$it" }, back = { states.removeState(path); path = path.substringBeforeLast('/') }, say = { text, undo ->
            scope.launch {
                snackbar.currentSnackbarData?.dismiss()
                val result = snackbar.showSnackbar(text, if (undo == null) null else "Undo", duration = if (undo == null) SnackbarDuration.Short else SnackbarDuration.Long)
                if (result == SnackbarResult.ActionPerformed) undo?.invoke()
            }
        })
    }

    var restoring by rememberSaveable { mutableStateOf(false) }
    var sealed by remember { mutableStateOf<String?>(null) }
    var wrongPassword by remember { mutableStateOf(false) }; var opening by remember { mutableStateOf(false) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) app.scope.launch {
            error = withContext(Dispatchers.IO) {
                try {
                    val text = app.contentResolver.openInputStream(uri)?.use { it.readNBytes(50_000_000).decodeToString() } ?: throw IOException()
                    if (!restoring) app.importSetup(text) else if (Sealed.isSealed(text)) { wrongPassword = false; sealed = text } else Backup.restore(app, text)
                    null
                } catch (e: InvalidSetup) { e.message } catch (e: Exception) { "Finly couldn't open that file. Try choosing it again." }
            }
            if (error == null && restoring && sealed == null) go.say("Backup restored", null)
        }
    }
    val choose = { restoring = false; error = null; picker.launch(arrayOf("application/json", "application/octet-stream", "text/plain")) }
    val restore = { restoring = true; error = null; picker.launch(arrayOf("application/json", "application/octet-stream", "text/plain")) }

    val taps by reviewTaps.collectAsState()
    LaunchedEffect(taps) {
        if (taps == 0) return@LaunchedEffect
        reviewTaps.value = 0 // so unlocking again later doesn't jump to the review
        // A half-filled form stays open rather than being lost.
        val editing = path.substringAfterLast('/').let { it == "add" || it.startsWith("edit:") }
        if (!editing) path = "home/review"
    }

    sealed?.let { file ->
        BackupPassword(wrongPassword, opening, { if (!opening) sealed = null }) { password ->
            opening = true
            app.scope.launch {
                try {
                    val count = withContext(Dispatchers.IO) { Backup.restore(app, file, password) }
                    wrongPassword = count == null
                    if (count != null) { sealed = null; go.say("Backup restored", null) }
                } catch (e: InvalidSetup) { sealed = null; error = e.message }
                opening = false
            }
        }
    }
    if (!loaded) return
    val d = data ?: return FirstRun(error, choose, restore)
    BackHandler(path.contains('/')) { go.back() }
    states.SaveableStateProvider(path) {
        val screen = path.substringAfterLast('/')
        when (screen.substringBefore(':')) {
            "review" -> Review(d, go)
            "transfer" -> d.rows.firstOrNull { it.id == screen.substringAfter(':').toLong() && it.pair != null }?.let { Transfer(d, it, go) } ?: LaunchedEffect(Unit) { go.back() }
            "add" -> Editor(d, null, go)
            "edit" -> d.rows.firstOrNull { it.id == screen.substringAfter(':').toLong() }?.let { Editor(d, it, go) } ?: LaunchedEffect(Unit) { go.back() }
            "breakdown" -> Breakdown(d, go)
            "part" -> PartScreen(d, screen.substringAfter(':').toLongOrNull(), go)
            "settings" -> SettingsScreen(d, go)
            "accounts" -> Accounts(d.setup, error, choose, go)
            "backup" -> BackupScreen(d, error, restore, go)
            "labels" -> Labels(d, go)
            "hidden" -> Hidden(d, go)
            else -> Home(d, resumed, go)
        }
    }
}
