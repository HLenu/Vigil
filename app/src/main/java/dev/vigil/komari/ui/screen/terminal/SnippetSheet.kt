package dev.vigil.komari.ui.screen.terminal

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.vigil.komari.R
import dev.vigil.komari.data.local.entity.CommandSnippetEntity
import dev.vigil.komari.ui.components.HairlineDivider
import dev.vigil.komari.ui.components.QuietChip
import dev.vigil.komari.ui.components.QuietOutlinedButton
import dev.vigil.komari.ui.components.SectionHeader
import dev.vigil.komari.ui.components.quietTextFieldColors
import dev.vigil.komari.ui.theme.VigilMetrics
import dev.vigil.komari.ui.theme.VigilTextStyles
import dev.vigil.komari.ui.theme.VigilThemeTokens

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SnippetSheet(
    snippets: List<CommandSnippetEntity>,
    onDismiss: () -> Unit,
    onApply: (command: String, runImmediately: Boolean) -> Unit,
    onSave: (id: Long, name: String, command: String, category: String) -> Unit,
    onDelete: (id: Long) -> Unit,
) {
    val colors = VigilThemeTokens.colors
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var editingSnippet by remember { mutableStateOf<CommandSnippetEntity?>(null) }
    var creatingNew by remember { mutableStateOf(false) }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = colors.surface,
        contentColor = colors.ink,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = VigilMetrics.PagePadding)
                .padding(bottom = 24.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = stringResource(R.string.snippets_title),
                    style = VigilTextStyles.StatusHeadline,
                    color = colors.ink,
                )
                QuietChip(
                    label = "+ ${stringResource(R.string.snippets_add)}",
                    selected = true,
                    onClick = { creatingNew = true },
                )
            }
            Spacer(Modifier.height(12.dp))

            LazyColumn(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 440.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                item {
                    SectionHeader(label = stringResource(R.string.snippets_custom))
                }
                if (snippets.isEmpty()) {
                    item {
                        Text(
                            text = stringResource(R.string.snippets_empty),
                            style = VigilTextStyles.Caption,
                            color = colors.inkMuted,
                            modifier = Modifier.padding(vertical = 8.dp),
                        )
                    }
                } else {
                    items(snippets, key = { it.id }) { snippet ->
                        SnippetRow(
                            name = snippet.name,
                            command = snippet.command,
                            category = snippet.category,
                            onInsert = { onApply(snippet.command, false) },
                            onRun = { onApply(snippet.command, true) },
                            onEdit = { editingSnippet = snippet },
                            onDelete = { onDelete(snippet.id) },
                        )
                    }
                }

                item {
                    Spacer(Modifier.height(6.dp))
                    HairlineDivider()
                    Spacer(Modifier.height(6.dp))
                    SectionHeader(label = stringResource(R.string.snippets_builtin))
                }
                items(BUILTIN_DIAGNOSTIC_SNIPPETS, key = { "builtin:${it.command}" }) { item ->
                    SnippetRow(
                        name = item.name,
                        command = item.command,
                        category = item.category,
                        onInsert = { onApply(item.command, false) },
                        onRun = { onApply(item.command, true) },
                        onEdit = null,
                        onDelete = null,
                    )
                }
            }
        }
    }

    if (creatingNew || editingSnippet != null) {
        val current = editingSnippet
        SnippetEditorDialog(
            initial = current,
            onDismiss = {
                creatingNew = false
                editingSnippet = null
            },
            onSave = { name, cmd, category ->
                onSave(current?.id ?: 0L, name, cmd, category)
                creatingNew = false
                editingSnippet = null
            },
        )
    }
}

@Composable
private fun SnippetRow(
    name: String,
    command: String,
    category: String,
    onInsert: () -> Unit,
    onRun: () -> Unit,
    onEdit: (() -> Unit)?,
    onDelete: (() -> Unit)?,
) {
    val colors = VigilThemeTokens.colors
    val shape = RoundedCornerShape(VigilMetrics.CornerRadius)
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(colors.surfaceTonal)
            .border(1.dp, colors.line, shape)
            .clickable(onClick = onInsert)
            .padding(horizontal = 12.dp, vertical = 10.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = name,
                style = VigilTextStyles.BodyStrong,
                color = colors.ink,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            if (category.isNotBlank()) {
                Text(
                    text = category,
                    style = VigilTextStyles.MonoSmall,
                    color = colors.inkMuted,
                    modifier = Modifier.padding(start = 8.dp),
                )
            }
        }
        Spacer(Modifier.height(4.dp))
        Text(
            text = command,
            style = VigilTextStyles.MonoSmall,
            color = colors.accent,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        Spacer(Modifier.height(8.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            QuietChip(
                label = stringResource(R.string.snippets_fill),
                selected = false,
                onClick = onInsert,
            )
            QuietChip(
                label = stringResource(R.string.snippets_run),
                selected = true,
                onClick = onRun,
            )
            Spacer(Modifier.weight(1f))
            if (onEdit != null) {
                Text(
                    text = stringResource(R.string.snippets_edit),
                    style = VigilTextStyles.Caption,
                    color = colors.inkMuted,
                    modifier = Modifier
                        .clip(RoundedCornerShape(6.dp))
                        .clickable(onClick = onEdit)
                        .padding(horizontal = 6.dp, vertical = 4.dp),
                )
            }
            if (onDelete != null) {
                Text(
                    text = stringResource(R.string.snippets_delete),
                    style = VigilTextStyles.Caption,
                    color = colors.crit,
                    modifier = Modifier
                        .clip(RoundedCornerShape(6.dp))
                        .clickable(onClick = onDelete)
                        .padding(horizontal = 6.dp, vertical = 4.dp),
                )
            }
        }
    }
}

@Composable
private fun SnippetEditorDialog(
    initial: CommandSnippetEntity?,
    onDismiss: () -> Unit,
    onSave: (name: String, command: String, category: String) -> Unit,
) {
    val colors = VigilThemeTokens.colors
    var name by remember(initial) { mutableStateOf(initial?.name.orEmpty()) }
    var command by remember(initial) { mutableStateOf(initial?.command.orEmpty()) }
    var category by remember(initial) { mutableStateOf(initial?.category.orEmpty()) }
    var showError by remember { mutableStateOf(false) }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = colors.surface,
        titleContentColor = colors.ink,
        textContentColor = colors.ink,
        title = {
            Text(
                text = stringResource(if (initial == null) R.string.snippets_add else R.string.snippets_edit),
                style = VigilTextStyles.PageTitle,
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = name,
                    onValueChange = {
                        name = it
                        showError = false
                    },
                    label = { Text(stringResource(R.string.snippets_name)) },
                    singleLine = true,
                    colors = quietTextFieldColors(),
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = command,
                    onValueChange = {
                        command = it
                        showError = false
                    },
                    label = { Text(stringResource(R.string.snippets_command)) },
                    maxLines = 4,
                    textStyle = VigilTextStyles.Mono,
                    colors = quietTextFieldColors(),
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = category,
                    onValueChange = { category = it },
                    label = { Text(stringResource(R.string.snippets_category)) },
                    singleLine = true,
                    colors = quietTextFieldColors(),
                    modifier = Modifier.fillMaxWidth(),
                )
                if (showError) {
                    Text(
                        text = stringResource(R.string.snippets_validation_error),
                        style = VigilTextStyles.Caption,
                        color = colors.crit,
                    )
                }
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.snippets_cancel), color = colors.inkMuted)
            }
        },
        confirmButton = {
            QuietOutlinedButton(
                text = stringResource(R.string.snippets_save),
                onClick = {
                    val cleanName = name.trim()
                    val cleanCmd = command.trim()
                    if (cleanName.isEmpty() || cleanCmd.isEmpty()) {
                        showError = true
                    } else {
                        onSave(cleanName, cleanCmd, category.trim())
                    }
                },
            )
        },
    )
}
