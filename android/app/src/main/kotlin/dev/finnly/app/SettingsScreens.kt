package dev.finnly.app

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import dev.finnly.engine.Setup

@Composable
fun SettingsScreen(d: Data, go: Actions) = Screen("Settings", go) {
    item {
        var editing by rememberSaveable { mutableStateOf(false) }
        ListItem({ Text("Monthly budget") }, Modifier.clickable { editing = true }, supportingContent = { Text(d.limit?.let { money(d.setup, it) } ?: "Not set") })
        if (editing) BudgetDialog(d, go) { editing = false }
    }
    item {
        var editing by rememberSaveable { mutableStateOf(false) }
        ListItem({ Text("Daily reminder") }, Modifier.clickable { editing = true }, supportingContent = { Text(d.reminder?.let(::timeText) ?: "Off") })
        if (editing) ReminderDialog(go.app) { editing = false }
    }
    item {
        val context = LocalContext.current; val possible = go.app.lock.possible()
        // Asks both ways, so someone holding the unlocked phone can't turn it off.
        fun toggle() = Lock.ask(context, if (d.lockOn) "Turn off the app lock" else "Turn on the app lock") { go.app.lock.opened(); go.app.change({ go.app.lockOn = !d.lockOn }) }
        ListItem({ Text("App lock") }, Modifier.toggleable(d.lockOn && possible, enabled = possible, role = Role.Switch) { toggle() },
            supportingContent = { Text(if (possible) "Asks for your fingerprint or phone PIN" else "Set a screen lock on your phone first") }, trailingContent = { Switch(d.lockOn && possible, null, enabled = possible) })
    }
    listOf("Accounts" to "accounts" to "${d.setup.accounts.size} from your setup file",
        "Labels" to "labels" to "${d.labels.size}", "Backup" to "backup" to (if (d.hasPassword) "Encrypted, on this phone" else "Off"), "Not a transaction" to "hidden" to "${d.hidden.size} hidden").forEach { (link, detail) ->
        item { ListItem({ Text(link.first) }, Modifier.clickable { go.open(link.second) }, supportingContent = { Text(detail) }) }
    }
    if (d.oldAdded > 0) item {
        var asking by rememberSaveable { mutableStateOf(false) }
        ListItem({ Text("Remove old data") }, Modifier.clickable { asking = true }, supportingContent = { Text("${d.oldAdded} transactions from before you installed Finly") })
        if (asking) Ask("Remove ${d.oldAdded} old transactions?", "Only the ones added from old messages. Everything since you installed Finly stays.", "Remove", "Cancel", { asking = false }) {
            asking = false; go.app.change({ it.removeOld(OldMessages.LABEL) }) { go.say("Old data removed", null) }
        }
    }
}

@Composable
fun Accounts(s: Setup, error: String?, choose: () -> Unit, go: Actions) = Screen("Accounts", go) {
    items(s.accounts) { a ->
        ListItem({ Text(a.name) }, supportingContent = { Text("${s.banks[a.bank] ?: a.bank}, ending ${a.digits.takeLast(4)}") })
        HorizontalDivider()
    }
    item {
        Hint("${s.ruleCount} rules from your setup file. To change your accounts or rules, make a new file and choose it here. Transactions you already have stay as they are.")
        OutlinedButton(choose, Modifier.padding(horizontal = 16.dp)) { Text("Choose another file") }
        error?.let { Text(it, Modifier.padding(16.dp), color = MaterialTheme.colorScheme.error) }
    }
}

/** One list, for both spends and money in. */
@Composable
fun Labels(d: Data, go: Actions) {
    val labels = d.labels
    var editing by rememberSaveable { mutableStateOf<Long?>(null) } // 0 for a new one
    var deleting by rememberSaveable { mutableStateOf<Long?>(null) }
    fun delete(id: Long, moveTo: Long?) { deleting = null; go.app.change({ it.deleteLabel(id, moveTo) }) { go.say("Deleted", null) } }

    Screen("Labels", go, actions = { TextButton({ editing = 0 }) { Text("Add") } }) {
        if (labels.isEmpty()) item { Hint("None yet.") }
        items(labels, key = { it.id }) { n -> ListItem({ Text(n.name) }, Modifier.clickable(onClickLabel = "Rename or delete") { editing = n.id }) }
    }
    val e = editing; val current = labels.firstOrNull { it.id == e }
    if (e != null && (e == 0L || current != null)) NameDialog(if (current == null) "New label" else "Edit label", current?.name.orEmpty(), { editing = null },
        delete = current?.let { { editing = null; if (d.rows.none { t -> it.id in t.details.labels }) delete(it.id, null) else deleting = it.id } }) { name ->
        if (labels.any { it.id != e && it.name.equals(name, ignoreCase = true) }) "You already have this label" else {
            editing = null; go.app.change({ if (current == null) it.addLabel(name) else it.renameLabel(e, name) }); null
        }
    }
    labels.firstOrNull { it.id == deleting }?.let { n ->
        val onlyOne = d.rows.any { it.details.kind == dev.finnly.engine.Kind.SPEND && it.details.labels == setOf(n.id) }
        MoveDialog(n, labels - n, canRemove = !onlyOne, { deleting = null }) { delete(n.id, it) }
    }
}

@Composable
private fun MoveDialog(n: Label, others: List<Label>, canRemove: Boolean, cancel: () -> Unit, delete: (Long?) -> Unit) {
    var chosen by rememberSaveable { mutableStateOf<Long?>(null) } // 0 for "just remove the label"
    AlertDialog(cancel, { TextButton({ delete(chosen.takeIf { it != 0L }) }, enabled = chosen != null) { Text("Delete") } }, dismissButton = { TextButton(cancel) { Text("Cancel") } },
        title = { Text("Delete ${n.name}?") }, text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text(if (!canRemove && others.isEmpty()) "Add another label first, because every spend needs one." else "Replace it with:")
                ((if (canRemove) listOf(Label(0, "Nothing, just remove it")) else emptyList()) + others).forEach { o ->
                    Row(Modifier.fillMaxWidth().selectable(chosen == o.id, role = Role.RadioButton) { chosen = o.id }.padding(vertical = 12.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) { RadioButton(chosen == o.id, null); Text(o.name) }
                }
            }
        })
}
