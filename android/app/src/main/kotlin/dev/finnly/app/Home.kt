package dev.finnly.app

import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import dev.finnly.engine.Kind
import dev.finnly.engine.Setup
import java.time.YearMonth
import java.time.format.DateTimeFormatter

/** What the list can be narrowed to. Several picks in one group mean any of them; picks in different groups must all fit. */
enum class Filter(val one: String, val title: String) {
    LABEL("Label", "Labels"), NAME("Name", "Names"), ACCOUNT("Account", "Accounts");

    /** Names match whatever their capitals, because banks aren't consistent. */
    fun values(d: Data, t: Transaction): List<String> = when (this) {
        LABEL -> d.labels(t.details).map { it.name }
        NAME -> listOfNotNull(t.details.name)
        ACCOUNT -> listOf(placeName(d.setup, t.details.place) ?: "No account")
    }
}

/** No [month] means all of them. */
fun filter(d: Data, month: YearMonth?, picks: Map<Filter, Set<String>>) = d.listed.filter { t ->
    (month == null || YearMonth.from(t.details.date) == month) && picks.all { (f, chosen) -> chosen.isEmpty() || f.values(d, t).any { it.lowercase() in chosen } }
}

/** For the bottom of the list. Adds up everything shown, including spends left out of the budget. */
fun totals(s: Setup, rows: List<Transaction>): String {
    fun sum(k: Kind) = rows.filter { it.details.kind == k }.sumOf { it.details.amount ?: 0 }
    return "Out ${money(s, sum(Kind.SPEND))} · In ${money(s, sum(Kind.MONEY_IN))}"
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun Home(d: Data, resumed: Int, go: Actions) {
    var tab by rememberSaveable { mutableIntStateOf(0) }
    val picked = Filter.entries.associateWith { rememberSaveable(it) { mutableStateOf(emptyList<String>()) } }
    var choosing by rememberSaveable { mutableStateOf<Filter?>(null) }
    // "now" moves on by itself when a new month starts.
    var showing by rememberSaveable { mutableStateOf("now") }
    val month = when (showing) { "now" -> d.month; "all" -> null; else -> YearMonth.parse(showing) }
    val transfers = d.transfers.filter { month == null || YearMonth.from(it.details.date) == month }
    val filtering = picked.values.any { it.value.isNotEmpty() }
    val shown = filter(d, month, picked.mapValues { it.value.value.toSet() })

    Screen("Finly", go, isHome = true, addSpend = true, actions = { TextButton({ go.open("settings") }) { Text("Settings") } }, bottom = {
        Surface(tonalElevation = 3.dp) {
            Column(Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = 16.dp, vertical = 10.dp)) {
                if (tab == 0) {
                    Text(totals(d.setup, shown), style = MaterialTheme.typography.titleMedium)
                    Text(count(shown.size, "transaction") + if (filtering) " in this filter" else "", color = MaterialTheme.colorScheme.onSurfaceVariant)
                } else Text(count(transfers.size, "self transfer"), style = MaterialTheme.typography.titleMedium)
            }
        }
    }) {
        item { SmsAccess(resumed) }
        item { NotificationAccess(d, resumed, go) }
        item { BackupCard(d, go) }
        item { OldMessagesCard(d, go) }
        item { BudgetCard(d, go) }
        item {
            Card({ go.open("review") }, Modifier.fillMaxWidth().padding(16.dp)) {
                Column(Modifier.padding(16.dp)) {
                    val n = d.waiting.size
                    Text(if (n == 0) "Nothing to review" else "$n to review", style = MaterialTheme.typography.titleLarge)
                    Text(if (n == 0) "Add any spends your bank didn't message you about." else "These don't count in budgets until you confirm them.")
                }
            }
        }
        stickyHeader {
            Surface {
                Column {
                    PrimaryTabRow(tab) { listOf("Transactions", "Self transfers").forEachIndexed { i, name -> Tab(tab == i, { tab = i }, text = { Text(name) }) } }
                    MonthPicker(d.months, month) { showing = if (it == null) "all" else if (it == d.month) "now" else it.toString() }
                    if (tab == 0) Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 4.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
                        picked.forEach { (f, chosen) -> FilterChip(chosen.value.isNotEmpty(), { choosing = f }, { Text(if (chosen.value.isEmpty()) f.title else if (chosen.value.size == 1) "1 ${f.one.lowercase()}" else "${chosen.value.size} ${f.title.lowercase()}") }) }
                        if (filtering) TextButton({ picked.values.forEach { it.value = emptyList() } }) { Text("Clear") }
                    }
                }
            }
        }
        if (tab == 0) {
            if (shown.isEmpty()) item {
                Hint(if (filtering) "Nothing fits this filter." else if (d.listed.isNotEmpty()) "Nothing in this month." else if (d.rows.isEmpty()) "Your next bank message will show up here. Older messages aren't read." else "Transactions you've reviewed will show up here.")
            }
            shown.groupBy { it.details.date }.forEach { (day, list) ->
                item(key = day.toString()) { Header(dayName(day)) }
                items(list, key = { it.id }) { ReviewedRow(d, it) { go.open("edit:${it.id}") } }
            }
        } else {
            item { Hint("Money moved between your own accounts. It never counts as spending. Finly adds one when the same amount leaves one account and reaches another within 10 minutes.") }
            items(transfers, key = { it.id }) { t ->
                ListItem({ Text(route(d, t)) }, Modifier.clickable { go.open(if (t.pair == null) "edit:${t.id}" else "transfer:${t.id}") }, supportingContent = { Text(dayName(t.details.date)) },
                    trailingContent = { Text(t.details.amount?.let { money(d.setup, it) } ?: "No amount", style = MaterialTheme.typography.titleMedium) })
            }
        }
    }
    choosing?.let { f -> FilterDialog(f, d.listed.flatMap { f.values(d, it) }.distinctBy { it.lowercase() }.sortedBy { it.lowercase() }, picked.getValue(f)) { choosing = null } }
}

private fun monthName(m: YearMonth?) = m?.format(DateTimeFormatter.ofPattern("MMMM yyyy")) ?: "All months"

/** Arrows for the month before and after, or tap the name to jump. */
@Composable
private fun MonthPicker(months: List<YearMonth>, month: YearMonth?, choose: (YearMonth?) -> Unit) {
    var listing by rememberSaveable { mutableStateOf(false) }
    Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp), Arrangement.SpaceBetween, Alignment.CenterVertically) {
        IconButton({ choose(month!!.minusMonths(1)) }, enabled = month != null && month > months.last()) { Icon(painterResource(R.drawable.back), "Earlier month") }
        TextButton({ listing = true }) { Text(monthName(month), style = MaterialTheme.typography.titleMedium) }
        IconButton({ choose(month!!.plusMonths(1)) }, enabled = month != null && month < months.first()) { Icon(painterResource(R.drawable.back), "Later month", Modifier.rotate(180f)) }
    }
    if (listing) AlertDialog({ listing = false }, { TextButton({ listing = false }) { Text("Cancel") } }, title = { Text("Month") }, text = {
        LazyColumn { items(listOf<YearMonth?>(null) + months) { m ->
            Row(Modifier.fillMaxWidth().selectable(m == month, role = Role.RadioButton) { listing = false; choose(m) }.padding(vertical = 12.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) { RadioButton(m == month, null); Text(monthName(m)) }
        } }
    })
}

private fun count(n: Int, what: String) = "$n $what${if (n == 1) "" else "s"}"

/** Such as "Savings → Salary account", or one side when that's all there is. */
private fun route(d: Data, t: Transaction): String {
    val here = placeName(d.setup, t.details.place) ?: "an account"
    val other = d.rows.firstOrNull { it.id == t.pair } ?: return when (t.incoming) { true -> "Into $here"; false -> "Out of $here"; null -> here }
    val there = placeName(d.setup, other.details.place) ?: "an account"
    return if (t.incoming == true) "$there → $here" else "$here → $there"
}

@Composable
private fun FilterDialog(f: Filter, options: List<String>, chosen: MutableState<List<String>>, close: () -> Unit) = AlertDialog(close, { TextButton(close) { Text("Done") } },
    dismissButton = { if (chosen.value.isNotEmpty()) TextButton({ chosen.value = emptyList() }) { Text("Clear") } }, title = { Text(f.title) }, text = {
        if (options.isEmpty()) Text("Nothing to choose from yet.")
        LazyColumn {
            items(options) { o ->
                val key = o.lowercase(); val on = key in chosen.value
                Row(Modifier.fillMaxWidth().toggleable(on, role = Role.Checkbox) { chosen.value = if (on) chosen.value - key else chosen.value + key }.padding(vertical = 12.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) { Checkbox(on, null); Text(o) }
            }
        }
    })

/** Both halves of a transfer Finly found, with a way back if it's wrong. */
@Composable
fun Transfer(d: Data, t: Transaction, go: Actions) = Screen("Self transfer", go) {
    item {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(t.details.amount?.let { money(d.setup, it) }.orEmpty(), style = MaterialTheme.typography.headlineMedium)
            Text("${route(d, t)} · ${dayName(t.details.date)}")
            d.rows.filter { it.id == t.id || it.id == t.pair }.sortedBy { it.incoming }.forEach { half ->
                Card(Modifier.fillMaxWidth()) { Column(Modifier.padding(16.dp)) { Text(if (half.incoming == true) "Money in" else "Money out", style = MaterialTheme.typography.labelLarge); Text(half.body) } }
            }
            OutlinedButton({ go.back(); go.app.change({ it.unpair(t.id) }) { go.say("Both moved back to the review", null) } }) { Text("Not a self transfer") }
        }
    }
}
