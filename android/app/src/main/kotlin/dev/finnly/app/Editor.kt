package dev.finnly.app

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import dev.finnly.engine.Kind
import java.time.LocalDate

const val DAY = 86_400_000L

/** Changes a transaction, or adds a spend when [t] is null. Nothing is saved until a button is tapped. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun Editor(d: Data, t: Transaction?, go: Actions) {
    val start = t?.details ?: Details(Kind.SPEND, null, LocalDate.now())
    val startAmount = start.amount?.let(d.setup::plainAmount).orEmpty()
    // Plain values, so a half-filled form survives turning the phone or leaving the app.
    var amount by rememberSaveable { mutableStateOf(startAmount) }
    var kind by rememberSaveable { mutableStateOf(start.kind) }
    var name by rememberSaveable { mutableStateOf(start.name.orEmpty()) }
    var labels by rememberSaveable { mutableStateOf(start.labels.toList()) }
    var date by rememberSaveable { mutableStateOf(start.date) }
    var description by rememberSaveable { mutableStateOf(start.description.orEmpty()) }
    var excluded by rememberSaveable { mutableStateOf(start.excluded) }
    var paidBack by rememberSaveable { mutableStateOf(start.paidBack) }
    val places = (listOf(start.place) + d.setup.accounts.map { Place(it.bank, it.digits, it.name) } + CASH)
        .filter { it != Place() }.distinctBy { if (it.digits != null) it.bank to it.digits else it }
    var place by rememberSaveable { mutableIntStateOf(places.indexOf(start.place)) }
    var problem by rememberSaveable { mutableStateOf<String?>(null) }
    var justSaved by remember { mutableStateOf<String?>(null) }
    var dialog by rememberSaveable { mutableStateOf<String?>(null) }
    var round by rememberSaveable { mutableIntStateOf(0) }
    var closed by remember { mutableStateOf(false) }
    val scroll = rememberScrollState(); val focus = remember { FocusRequester() }

    fun details() = Details(kind, d.setup.typedAmount(amount), date, name.trim().ifEmpty { null }, places.getOrElse(place) { Place() },
        labels.toSet(), description.trim().ifEmpty { null }, excluded, paidBack)
    fun changed() = amount != startAmount || details().copy(amount = null) != start.copy(amount = null)
    fun leave() { if (!closed) { closed = true; go.back() } }
    fun askToLeave() { if (changed()) dialog = "discard" else leave() }

    fun save(reviewed: Boolean, another: Boolean = false) {
        if (closed) return
        justSaved = null
        val x = details()
        problem = when {
            x.amount == null && amount.isNotBlank() -> "Enter an amount like 250 or ${d.setup.plainAmount(9950)}"
            !reviewed -> null
            else -> x.missing
        }
        if (problem != null) return
        if (another) {
            // The day and account often stay the same for several small spends in a row.
            amount = ""; name = ""; labels = emptyList(); description = ""; excluded = false; round++
            justSaved = "Saved ${money(d.setup, x.amount!!)}"
        } else leave()
        go.app.change({ it.save(t?.id, x, reviewed) }) { id ->
            when {
                another -> Unit
                t == null -> go.say("Saved ${money(d.setup, x.amount!!)}", null)
                reviewed && !t.reviewed -> go.sayConfirmed(listOf(id))
                else -> go.say("Saved", null)
            }
        }
    }

    BackHandler { askToLeave() }
    LaunchedEffect(round) { if (t == null) { scroll.scrollTo(0); focus.requestFocus() } }

    Scaffold(
        Modifier.imePadding(),
        topBar = {
            TopAppBar({ Text(if (t == null) "Add spend" else if (t.reviewed) "Edit" else "Check details", Modifier.semantics { heading() }) },
                navigationIcon = { BackButton(::askToLeave) }, actions = { if (t != null && t.pair == null) TextButton({ dialog = "delete" }) { Text("Delete") } })
        },
        bottomBar = {
            Surface(tonalElevation = 3.dp) {
                Column(Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = 16.dp, vertical = 8.dp)) {
                    problem?.let { Text(it, Modifier.padding(bottom = 4.dp), color = MaterialTheme.colorScheme.error) }
                    // Not a snackbar, which would cover the form while the next spend is being entered.
                    justSaved?.let { Text(it, Modifier.padding(bottom = 4.dp).semantics { liveRegion = LiveRegionMode.Polite }, color = MaterialTheme.colorScheme.primary) }
                    Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp, Alignment.End)) {
                        if (t == null) OutlinedButton({ save(true, another = true) }) { Text("Save and add another") }
                        if (t?.reviewed == false) OutlinedButton({ save(false) }) { Text("Save for later") }
                        Button({ save(true) }) { Text(if (t?.reviewed == false) "Confirm" else "Save") }
                    }
                }
            }
        },
    ) { pad ->
        Column(Modifier.padding(pad).verticalScroll(scroll).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            if (t != null && !t.manual) Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp)) { Text("Original message", style = MaterialTheme.typography.labelLarge); Text(t.body) }
            }
            if (t != null && !t.manual) Section("What is it?") {
                Kind.entries.forEach { k -> Chip(k.label, kind == k) { kind = k; problem = null } }
            }
            if (kind != Kind.NONE) {
                OutlinedTextField(amount, { amount = it; problem = null; justSaved = null }, Modifier.fillMaxWidth().focusRequester(focus), label = { Text("Amount") }, prefix = { Text(d.setup.currency) },
                    singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal, imeAction = ImeAction.Next))
                if (kind != Kind.TRANSFER) OutlinedTextField(name, { name = it; problem = null }, Modifier.fillMaxWidth(), label = { Text("Name") }, singleLine = true,
                    keyboardOptions = KeyboardOptions(KeyboardCapitalization.Words, imeAction = ImeAction.Done))
                if (kind.hasLabels) { Section(if (kind == Kind.SPEND) "Labels" else "Labels (optional)") {
                    d.labels.forEach { l -> Chip(l.name, l.id in labels) { labels = if (l.id in labels) labels - l.id else labels + l.id; problem = null } }
                    AssistChip({ dialog = "label" }, { Text("New label") })
                } }
                Section("Date") {
                    OutlinedButton({ dialog = "date" }) { Text(dayName(date)) }
                    if (t != null && !t.dateInMessage && !t.reviewed && date == start.date) Text("The message had no date, so this is the day it arrived.", color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Section("Account") { places.forEachIndexed { i, p -> Chip(placeName(d.setup, p).orEmpty(), place == i) { place = if (place == i) -1 else i } } }
                OutlinedTextField(description, { description = it }, Modifier.fillMaxWidth(), label = { Text("Description (optional)") }, keyboardOptions = KeyboardOptions(KeyboardCapitalization.Sentences))
                if (kind == Kind.SPEND) Either("Budget", "Count in budget", "Exclude from budget", excluded) { excluded = it }
                if (kind == Kind.MONEY_IN) Either("Budget", "Doesn't change what I've spent", "Paid back: take it off what I've spent", paidBack) { paidBack = it }
            }
        }
    }

    val close = { dialog = null }
    when (dialog) {
        "discard" -> Ask("Discard changes?", null, "Discard", "Keep editing", close) { close(); leave() }
        "delete" -> Ask(if (t!!.manual) "Delete this spend?" else "Delete this transaction?",
            if (t.manual) "You added it by hand, so it can't be brought back." else "Finly can't read the bank's message again, so it can't be brought back. To only hide it, choose \"Not a transaction\" instead.", "Delete", "Cancel", close) {
            close(); if (!closed) { leave(); go.app.change({ it.delete(t.id) }) { go.say(if (it) "Deleted" else "Not deleted, because it's now part of a self transfer", null) } }
        }
        "label" -> NameDialog("New label", "", close) { n -> close(); go.app.change({ it.addLabel(n) }) { if (it !in labels) { labels = labels + it; problem = null } }; null }
        "date" -> {
            val today = LocalDate.now()
            val state = rememberDatePickerState(date.toEpochDay() * DAY, selectableDates = remember {
                object : SelectableDates { override fun isSelectableDate(utcTimeMillis: Long) = utcTimeMillis <= today.toEpochDay() * DAY; override fun isSelectableYear(year: Int) = year <= today.year }
            })
            DatePickerDialog(close, { TextButton({ state.selectedDateMillis?.let { date = LocalDate.ofEpochDay(Math.floorDiv(it, DAY)) }; close() }) { Text("OK") } }, dismissButton = { TextButton(close) { Text("Cancel") } }) { DatePicker(state) }
        }
    }
}

@Composable
private fun Section(title: String, content: @Composable FlowRowScope.() -> Unit) = Column {
    Text(title, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), itemVerticalAlignment = Alignment.CenterVertically, content = content)
}

/** Two choices, where [second] says whether the second one is picked. */
@Composable
private fun Either(title: String, first: String, other: String, second: Boolean, choose: (Boolean) -> Unit) = Column(Modifier.selectableGroup()) {
    Text(title, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
    listOf(first to false, other to true).forEach { (text, value) ->
        Row(Modifier.fillMaxWidth().selectable(second == value, role = Role.RadioButton) { choose(value) }.padding(vertical = 10.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) { RadioButton(second == value, null); Text(text) }
    }
}

@Composable
private fun Chip(text: String, selected: Boolean, tap: () -> Unit) = FilterChip(selected, tap, { Text(text) })

@Composable
fun Ask(title: String, text: String?, yes: String, no: String, cancel: () -> Unit, confirm: () -> Unit) = AlertDialog(cancel,
    { TextButton(confirm) { Text(yes) } }, dismissButton = { TextButton(cancel) { Text(no) } }, title = { Text(title) }, text = text?.let { { Text(it) } })

/** [save] returns what's wrong with the name, or null once it's accepted. */
@Composable
fun NameDialog(title: String, start: String, cancel: () -> Unit, delete: (() -> Unit)? = null, save: (String) -> String?) {
    var name by rememberSaveable { mutableStateOf(start) }; var wrong by remember { mutableStateOf<String?>(null) }
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }
    AlertDialog(cancel, { TextButton({ wrong = save(name.trim()) }, enabled = name.isNotBlank()) { Text("Save") } },
        dismissButton = { Row { if (delete != null) TextButton(delete) { Text("Delete") }; TextButton(cancel) { Text("Cancel") } } },
        title = { Text(title) }, text = {
            OutlinedTextField(name, { name = it; wrong = null }, Modifier.focusRequester(focus), label = { Text("Name") }, singleLine = true, isError = wrong != null,
                supportingText = wrong?.let { { Text(it) } }, keyboardOptions = KeyboardOptions(KeyboardCapitalization.Sentences))
        })
}
