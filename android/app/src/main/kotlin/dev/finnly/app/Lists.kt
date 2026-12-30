package dev.finnly.app

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.finnly.engine.Kind
import dev.finnly.engine.Setup
import java.text.NumberFormat
import java.time.LocalDate
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.util.Locale

@Composable
fun FirstRun(error: String?, choose: () -> Unit, restore: () -> Unit) = Column(
    Modifier.fillMaxSize().safeDrawingPadding().verticalScroll(rememberScrollState()).padding(24.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
    Text("Finly", Modifier.semantics { heading() }, style = MaterialTheme.typography.headlineLarge)
    Text("Choose the setup file made from your own bank messages. It tells Finly which accounts are yours and how your banks write.", style = MaterialTheme.typography.bodyLarge)
    Button(choose) { Text("Choose setup file") }
    TextButton(restore) { Text("Restore a backup instead") }
    error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
}

@Composable
fun Review(d: Data, go: Actions) {
    val ready = d.waiting.filter { it.ready }
    fun confirm(ids: List<Long>) = go.app.change({ it.confirm(ids) }) { done -> if (done.isNotEmpty()) go.sayConfirmed(done) }
    Screen("Review", go, addSpend = true, actions = { if (ready.size > 1) TextButton({ confirm(ready.map { it.id }) }) { Text("Confirm all (${ready.size})") } }) {
        if (d.waiting.isEmpty()) item { Hint("Nothing left to review. Add any spends your bank didn't message you about.") }
        items(d.waiting, key = { it.id }) { t ->
            Column(Modifier.animateItem()) {
                ReviewItem(d, t, { go.open("edit:${t.id}") }, { l -> go.app.change({ it.setLabels(t.id, l) }) }) { confirm(listOf(t.id)) }
                HorizontalDivider()
            }
        }
    }
}

fun Actions.sayConfirmed(ids: List<Long>) = say(if (ids.size == 1) "Confirmed" else "Confirmed ${ids.size}") { app.change({ it.unconfirm(ids) }) }

@Composable
private fun ReviewItem(d: Data, t: Transaction, open: () -> Unit, choose: (Set<Long>) -> Unit, confirm: () -> Unit) =
    Column(Modifier.fillMaxWidth().clickable(onClickLabel = "Open details and message", onClick = open).padding(horizontal = 16.dp, vertical = 12.dp)) {
        val x = t.details
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Column(Modifier.weight(1f)) {
                Text(title(x), style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(listOfNotNull(if (x.kind == Kind.MONEY_IN) x.kind.label else null, placeName(d.setup, x.place), dayName(x.date), budgetNote(x)).joinToString(" · "), color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Amount(d.setup, x)
        }
        Row(Modifier.fillMaxWidth().padding(top = 8.dp), Arrangement.SpaceBetween, Alignment.CenterVertically) {
            if (t.needsChecking) {
                Text("Needs checking", color = MaterialTheme.colorScheme.tertiary)
                FilledTonalButton(open) { Text("Check") }
            } else {
                if (x.kind.hasLabels) LabelMenu(d, x, choose) else Text(x.kind!!.label, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Button(confirm, enabled = t.ready) { Text("Confirm") }
            }
        }
    }

@Composable
private fun LabelMenu(d: Data, x: Details, choose: (Set<Long>) -> Unit) = Box {
    var shown by remember { mutableStateOf(false) }
    OutlinedButton({ shown = true }, Modifier.widthIn(max = 200.dp)) {
        Text(d.labels(x).joinToString(", ") { it.name }.ifEmpty { if (x.kind == Kind.SPEND) "Choose label" else "Label (optional)" }, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
    DropdownMenu(shown, { shown = false }) {
        d.labels.forEach { l ->
            val on = l.id in x.labels
            DropdownMenuItem({ Text(l.name) }, { shown = false; choose(if (on) x.labels - l.id else x.labels + l.id) }, trailingIcon = if (on) { { Text("✓") } } else null)
        }
    }
}

@Composable
fun ReviewedRow(d: Data, t: Transaction, showDay: Boolean = false, open: () -> Unit) {
    val x = t.details
    ListItem(
        modifier = Modifier.clickable(onClick = open),
        headlineContent = { Text(title(x), maxLines = 1, overflow = TextOverflow.Ellipsis) },
        supportingContent = {
            Column {
                Text((listOf(if (showDay) dayName(x.date) else null) + d.labels(x).map { it.name } + placeName(d.setup, x.place)).filterNotNull().joinToString(" · "))
                budgetNote(x)?.let { Text(it, color = MaterialTheme.colorScheme.tertiary) }
            }
        },
        trailingContent = { Amount(d.setup, x) },
    )
}

private fun budgetNote(x: Details) = if (x.excluded) "Not in budget" else if (x.paidBack) "Paid back" else null

@Composable
fun Hidden(d: Data, go: Actions) = Screen("Not a transaction", go) {
    item { Hint(if (d.hidden.isEmpty()) "Nothing here. Messages you mark as \"Not a transaction\" are kept here, so you can bring them back." else "These are left out of your lists and budgets.") }
    items(d.hidden, key = { it.id }) { t ->
        ListItem(
            headlineContent = { Text(listOf(placeName(d.setup, t.details.place), dayName(t.details.date)).filterNotNull().joinToString(" · ")) },
            supportingContent = { Text(t.body) },
            trailingContent = { TextButton({ go.app.change({ it.bringBack(t.id) }) { go.say("Moved back to the review", null) } }) { Text("Bring back") } },
        )
        HorizontalDivider()
    }
}

/** A scrolling list with a title. Every screen but the editor uses it. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun Screen(title: String, go: Actions, isHome: Boolean = false, addSpend: Boolean = false, actions: @Composable RowScope.() -> Unit = {}, bottom: @Composable () -> Unit = {}, content: LazyListScope.() -> Unit) = Scaffold(
    topBar = { TopAppBar({ Text(title, Modifier.semantics { heading() }) }, navigationIcon = { if (!isHome) BackButton(go.back) }, actions = actions) },
    floatingActionButton = { if (addSpend) ExtendedFloatingActionButton({ go.open("add") }) { Text("Add spend") } },
    bottomBar = bottom,
    snackbarHost = { SnackbarHost(go.snackbar) },
) { pad -> LazyColumn(Modifier.fillMaxSize().padding(top = pad.calculateTopPadding()), contentPadding = PaddingValues(bottom = pad.calculateBottomPadding() + if (addSpend) 88.dp else 16.dp), content = content) }

@Composable
fun BackButton(back: () -> Unit) = IconButton(back) { Icon(painterResource(R.drawable.back), "Back") }

@Composable
fun SmsAccess(resumed: Int) = Access(Manifest.permission.RECEIVE_SMS, resumed, "Finly can't see new bank messages yet",
    "It only keeps transactions from the banks in your setup file. Everything else is ignored.", "Allow SMS")

@Composable
fun NotificationAccess(d: Data, resumed: Int, go: Actions) {
    if (d.reminder == null) return
    Access(Manifest.permission.POST_NOTIFICATIONS, resumed, "Get a reminder at ${timeText(d.reminder)}?", "Finly can remind you to review each day. It shows how many are waiting, never amounts or merchants.",
        "Allow notifications", "No reminder") { go.app.change({ go.app.reminderTime = null; Reminder.sync(go.app) }) }
}

/** Shown only while the permission is missing. */
@Composable
private fun Access(permission: String, resumed: Int, title: String, text: String, allow: String, decline: String? = null, onDecline: () -> Unit = {}) {
    val context = LocalContext.current
    var allowed by remember(resumed) { mutableStateOf(context.checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED) }
    var refused by remember { mutableStateOf(false) }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { allowed = it; refused = !it }
    if (allowed) return
    Card(Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 16.dp)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium)
            Text(text)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { Button({ ask.launch(permission) }) { Text(allow) }; if (decline != null) TextButton(onDecline) { Text(decline) } }
            if (refused) TextButton({ context.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null))) }) { Text("Open Finly's settings instead") }
        }
    }
}

fun timeText(t: LocalTime): String = t.format(DateTimeFormatter.ofLocalizedTime(FormatStyle.SHORT))

@Composable
private fun Amount(s: Setup, x: Details) = Text(x.amount?.let { (if (x.kind == Kind.MONEY_IN) "+" else "") + money(s, it) } ?: "No amount",
    style = MaterialTheme.typography.titleMedium, color = if (x.kind == Kind.MONEY_IN) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface)

@Composable
fun Header(text: String) = Text(text, Modifier.padding(start = 16.dp, end = 16.dp, top = 20.dp, bottom = 4.dp).semantics { heading() },
    style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)

@Composable
fun Hint(text: String) = Text(text, Modifier.padding(16.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)

private fun title(x: Details) = x.name ?: when (x.kind) { null -> "Not sure what this is"; Kind.SPEND, Kind.MONEY_IN -> "No name"; else -> x.kind.label }

/** Null when no account was chosen. */
fun placeName(s: Setup, p: Place): String? = s.accounts.firstOrNull { it.bank == p.bank && it.digits == p.digits }?.name ?: p.name ?: s.banks[p.bank] ?: p.bank.ifEmpty { null }

fun money(s: Setup, amount: Long): String {
    val locale = if (s.currency == "₹") Locale.forLanguageTag("en-IN") else Locale.getDefault()
    val n = NumberFormat.getNumberInstance(locale).apply { minimumFractionDigits = s.minorDigits; maximumFractionDigits = s.minorDigits }
    return s.currency + n.format(amount.toBigDecimal().movePointLeft(s.minorDigits))
}

fun dayName(d: LocalDate): String {
    val today = LocalDate.now()
    return when (d) { today -> "Today"; today.minusDays(1) -> "Yesterday"; else -> d.format(DateTimeFormatter.ofPattern(if (d.year == today.year) "EEE d MMM" else "d MMM yyyy")) }
}
