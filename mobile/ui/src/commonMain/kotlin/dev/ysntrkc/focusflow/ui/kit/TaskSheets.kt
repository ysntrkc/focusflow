package dev.ysntrkc.focusflow.ui.kit

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.ysntrkc.focusflow.api.generated.TaskResponse
import dev.ysntrkc.focusflow.api.generated.TaskStatus
import dev.ysntrkc.focusflow.ui.i18n.LocalStrings
import dev.ysntrkc.focusflow.ui.theme.Focus

/** A sheet that opens in full, from the bottom, where a thumb reaches. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BottomSheet(title: String, onDismiss: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = Focus.colors.surface,
        contentColor = Focus.colors.ink,
    ) {
        SectionTitle(title, Modifier.padding(horizontal = 20.dp).padding(bottom = 8.dp))
        content()
    }
}

/** One action in a sheet. */
@Composable
fun SheetAction(label: String, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable(role = Role.Button, onClick = onClick).heightIn(min = 52.dp).padding(horizontal = 20.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) { Text(label, style = MaterialTheme.typography.bodyLarge) }
}

/** Picks the task to focus on; null is [noTaskLabel]. */
@Composable
fun TaskPickerSheet(
    tasks: List<TaskResponse>,
    selectedId: String?,
    noTaskLabel: String,
    onPick: (String?) -> Unit,
    onDismiss: () -> Unit,
) {
    fun pick(id: String?) {
        onPick(id)
        onDismiss()
    }
    BottomSheet(LocalStrings.current.pickTask, onDismiss) {
        SearchableTasks(tasks, header = { ChoiceRow(noTaskLabel, null, selectedId == null) { pick(null) } }) { task ->
            ChoiceRow(task.title, taskHint(task), task.id == selectedId) { pick(task.id) }
        }
    }
}

/** Picks any number of tasks for today. */
@Composable
fun AddToTodaySheet(tasks: List<TaskResponse>, onAdd: (List<String>) -> Unit, onDismiss: () -> Unit) {
    val strings = LocalStrings.current
    var picked by remember { mutableStateOf(emptyList<String>()) }
    BottomSheet(strings.pickTasksTitle, onDismiss) {
        if (tasks.isEmpty()) {
            MutedText(strings.nothingToPick, Modifier.padding(horizontal = 20.dp).padding(bottom = 24.dp))
            return@BottomSheet
        }
        Column(Modifier.weight(1f, fill = false)) {
            SearchableTasks(tasks) { task ->
                val checked = task.id in picked
                Row(
                    Modifier.fillMaxWidth()
                        .toggleable(checked, role = Role.Checkbox) { picked = if (it) picked + task.id else picked - task.id }
                        .heightIn(min = 56.dp).padding(horizontal = 20.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Checkbox(checked, null, Modifier.padding(end = 12.dp))
                    TaskLines(task.title, taskHint(task))
                }
            }
        }
        PrimaryButton(
            strings.addToToday,
            {
                onAdd(picked)
                onDismiss()
            },
            Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 12.dp),
            enabled = picked.isNotEmpty(),
        )
    }
}

@Composable
private fun SearchableTasks(
    tasks: List<TaskResponse>,
    header: (@Composable () -> Unit)? = null,
    row: @Composable (TaskResponse) -> Unit,
) {
    val strings = LocalStrings.current
    var search by rememberSaveable { mutableStateOf("") }
    val words = search.trim().split(' ')
    val shown = tasks.filter { task -> words.all { task.title.contains(it, ignoreCase = true) } }
    Column {
        if (tasks.size > SEARCH_FROM) {
            OutlinedTextField(
                search,
                { search = it },
                Modifier.fillMaxWidth().padding(horizontal = 20.dp).padding(bottom = 8.dp),
                placeholder = { Text(strings.searchTasks) },
                singleLine = true,
                colors = fieldColors(),
            )
        }
        LazyColumn {
            if (header != null && search.isBlank()) item { header() }
            items(shown, key = { it.id }) { row(it) }
            if (shown.isEmpty() && search.isNotBlank()) {
                item { MutedText(strings.noTasksFound, Modifier.padding(horizontal = 20.dp, vertical = 16.dp)) }
            }
        }
    }
}

@Composable
private fun ChoiceRow(title: String, hint: String?, selected: Boolean, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().selectable(selected, role = Role.RadioButton, onClick = onClick)
            .heightIn(min = 56.dp).padding(horizontal = 20.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) { TaskLines(title, hint) }
        if (selected) Icon(Icons.Check, null, Modifier.padding(start = 12.dp).size(20.dp), Focus.colors.hema)
    }
}

@Composable
private fun TaskLines(title: String, hint: String?) {
    Column {
        Text(title, style = MaterialTheme.typography.bodyLarge, maxLines = 2, overflow = TextOverflow.Ellipsis)
        if (hint != null) MutedText(hint)
    }
}

@Composable
private fun taskHint(task: TaskResponse): String? =
    if (task.status == TaskStatus.INBOX) LocalStrings.current.inbox else task.nextStep?.ifBlank { null }

private const val SEARCH_FROM = 8
