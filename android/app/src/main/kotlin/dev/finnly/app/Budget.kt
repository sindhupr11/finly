package dev.finnly.app

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.res.colorResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import dev.finnly.engine.Level
import java.time.format.TextStyle
import java.util.Locale

@Composable
fun BudgetCard(d: Data, go: Actions) {
    var editing by rememberSaveable { mutableStateOf(false) }
    Card({ editing = true }, Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 16.dp)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            val m = d.meter
            if (m == null) {
                Text("Set a monthly budget", style = MaterialTheme.typography.titleLarge)
                Text("See how much of it you've used, across all your accounts and cash.")
            } else {
                Text("${d.month.month.getDisplayName(TextStyle.FULL_STANDALONE, Locale.getDefault())} spending", style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(money(d.setup, m.spent), style = MaterialTheme.typography.headlineMedium)
                LinearProgressIndicator({ m.fraction }, Modifier.fillMaxWidth().height(12.dp), color = levelColor(m.level),
                    trackColor = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.15f), strokeCap = StrokeCap.Round, gapSize = 0.dp, drawStopIndicator = {})
                // The words say the same as the colour, so it isn't the only sign.
                Text(if (m.level == Level.OVER) "${money(d.setup, -m.left)} over your ${money(d.setup, m.limit)} limit" else "${money(d.setup, m.left)} left of ${money(d.setup, m.limit)} · ${m.percent}% used")
            }
        }
    }
    if (editing) BudgetDialog(d, go) { editing = false }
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
