package dev.finnly.app

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.res.colorResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.finnly.engine.Level
import dev.finnly.engine.Meter
import java.time.format.TextStyle
import java.util.Locale

@Composable
fun BudgetCard(d: Data, go: Actions) {
    var editing by rememberSaveable { mutableStateOf(false) }
    Card({ if (d.meter == null) editing = true else go.open("breakdown") }, Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 16.dp), colors = CardDefaults.cardColors(contentColor = MaterialTheme.colorScheme.onSurface)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            val m = d.meter
            if (m == null) {
                Text("Set a monthly budget", style = MaterialTheme.typography.titleLarge)
                Text("See how much of it you've used, across all your accounts and cash.")
                if (d.parts.isNotEmpty()) OutlinedButton({ go.open("breakdown") }, border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)) { Text("See spending by label") }
            } else {
                Gauge(m.fraction, levelColor(m.level), Modifier.align(Alignment.CenterHorizontally)) {
                    Text("${monthName(d)} spending", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text(money(d.setup, m.spent), style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.SemiBold, maxLines = 1)
                }
                // The words say the same as the colour, so it isn't the only sign.
                Text(meterText(d, m), Modifier.fillMaxWidth(), textAlign = TextAlign.Center)
            }
        }
    }
    if (editing) BudgetDialog(d, go) { editing = false }
}

/** The half circle from the icon. It fills from the left as the budget is used. */
@Composable
private fun Gauge(fraction: Float, color: Color, modifier: Modifier, inside: @Composable ColumnScope.() -> Unit) {
    val track = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.15f)
    Box(modifier.widthIn(max = 280.dp).fillMaxWidth().aspectRatio(1.85f).drawBehind {
        val w = 18.dp.toPx(); val across = Size(size.width - w, size.width - w); val from = Offset(w / 2, w / 2); val line = Stroke(w, cap = StrokeCap.Round)
        drawArc(track, 180f, 180f, false, from, across, style = line)
        if (fraction > 0) drawArc(color, 180f, 180f * fraction.coerceAtMost(1f), false, from, across, style = line)
    }, Alignment.BottomCenter) { Column(Modifier.padding(horizontal = 32.dp, vertical = 12.dp), horizontalAlignment = Alignment.CenterHorizontally, content = inside) }
}

private fun meterText(d: Data, m: Meter) = if (m.level == Level.OVER) "${money(d.setup, -m.left)} over your ${money(d.setup, m.limit)} limit" else "${money(d.setup, m.left)} left of ${money(d.setup, m.limit)} · ${m.percent}% used"

private fun monthName(d: Data) = d.month.month.getDisplayName(TextStyle.FULL_STANDALONE, Locale.getDefault())

/** Money paid back can take a label below zero. */
private fun signed(d: Data, amount: Long) = if (amount < 0) "−" + money(d.setup, -amount) else money(d.setup, amount)

/** This month's spending by label. Counts exactly what the meter counts. */
@Composable
fun Breakdown(d: Data, go: Actions) {
    var editing by rememberSaveable { mutableStateOf(false) }
    Screen("${monthName(d)} by label", go, actions = { TextButton({ editing = true }) { Text(if (d.limit == null) "Set limit" else "Change limit") } }) {
        item {
            Column(Modifier.padding(16.dp)) {
                Text(money(d.setup, d.spent), style = MaterialTheme.typography.headlineMedium)
                Text(d.meter?.let { meterText(d, it) } ?: "Spent this month", color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        if (d.parts.isEmpty()) item { Hint("Nothing counts in this month's budget yet.") }
        items(d.parts, key = { it.label?.id ?: 0L }) { p ->
            // No percentage where it would make no sense, such as after someone pays back more than the label's total.
            val percent = if (p.amount in 0..d.spent && d.spent > 0) (p.amount.toDouble() * 100 / d.spent).let { if (it > 0 && it < 1) "Under 1%" else "${it.toInt()}%" } else null
            Column(Modifier.fillMaxWidth().clickable(onClickLabel = "Show transactions") { go.open("part:${p.label?.id ?: "none"}") }.padding(horizontal = 16.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(p.label?.name ?: "No label", Modifier.weight(1f), style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(signed(d, p.amount), style = MaterialTheme.typography.titleMedium)
                }
                LinearProgressIndicator({ if (d.spent > 0) (p.amount.toDouble() / d.spent).coerceIn(0.0, 1.0).toFloat() else 0f }, Modifier.fillMaxWidth().height(6.dp).clearAndSetSemantics {},
                    trackColor = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.12f), strokeCap = StrokeCap.Round, gapSize = 0.dp, drawStopIndicator = {})
                Text(listOfNotNull(percent, "${p.rows.size} transaction${if (p.rows.size == 1) "" else "s"}").joinToString(" · "), color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        if (d.parts.any { p -> p.rows.any { it.details.labels.size > 1 } }) item { Hint("Some transactions have more than one label and count under each, so the labels add up to more than the total.") }
    }
    if (editing) BudgetDialog(d, go) { editing = false }
}

/** The transactions behind one line of the breakdown. */
@Composable
fun PartScreen(d: Data, id: Long?, go: Actions) {
    val part = d.parts.firstOrNull { it.label?.id == id }
    Screen(if (id == null) "No label" else d.labels.firstOrNull { it.id == id }?.name ?: "Label", go) {
        if (part == null) item { Hint("Nothing here counts in this month's budget any more.") }
        else {
            item { Text("${signed(d, part.amount)} in ${monthName(d)}", Modifier.padding(16.dp), style = MaterialTheme.typography.titleLarge) }
            items(part.rows, key = { it.id }) { t -> ReviewedRow(d, t, showDay = true) { go.open("edit:${t.id}") } }
        }
    }
}

@Composable
fun levelColor(level: Level) = colorResource(when (level) { Level.OK -> R.color.level_ok; Level.YELLOW -> R.color.level_yellow; Level.RED -> R.color.level_red; Level.OVER -> R.color.level_over })

@Composable
fun BudgetDialog(d: Data, go: Actions, close: () -> Unit) {
    var text by rememberSaveable { mutableStateOf(d.limit?.let(d.setup::plainAmount).orEmpty()) }
    var wrong by remember { mutableStateOf(false) }
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }
    fun set(limit: Long?) { close(); go.app.change({ go.app.monthlyLimit = limit }) }
    AlertDialog(close, { TextButton({ d.setup.typedAmount(text)?.let(::set) ?: run { wrong = true } }, enabled = text.isNotBlank()) { Text("Save") } },
        dismissButton = { Row { if (d.limit != null) TextButton({ set(null) }) { Text("Remove") }; TextButton(close) { Text("Cancel") } } },
        title = { Text("Monthly budget") }, text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("Counts every reviewed spend from all your accounts and cash, unless you've excluded it. Starts again on the 1st.")
                OutlinedTextField(text, { text = it; wrong = false }, Modifier.focusRequester(focus), label = { Text("Limit") }, prefix = { Text(d.setup.currency) }, singleLine = true, isError = wrong,
                    supportingText = if (wrong) { { Text("Enter an amount like 20000") } } else null, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal))
            }
        })
}
