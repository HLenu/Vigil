package dev.vigil.komari.ui.screen.duty

import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import dev.vigil.komari.R
import dev.vigil.komari.data.local.crypto.BackupManager
import dev.vigil.komari.data.local.crypto.BackupResult
import dev.vigil.komari.data.repository.BackupCoordinator
import dev.vigil.komari.ui.components.QuietOutlinedButton
import dev.vigil.komari.ui.components.QuietPrimaryButton
import dev.vigil.komari.ui.components.SectionHeader
import dev.vigil.komari.ui.components.quietCheckboxColors
import dev.vigil.komari.ui.components.quietTextFieldColors
import dev.vigil.komari.ui.theme.VigilTextStyles
import dev.vigil.komari.ui.theme.VigilThemeTokens
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.koin.compose.koinInject

private enum class BackupDialogMode { EXPORT, IMPORT }

@Composable
internal fun BackupSection(
    coordinator: BackupCoordinator = koinInject(),
) {
    val context = LocalContext.current
    val resources = LocalResources.current
    val scope = rememberCoroutineScope()
    val colors = VigilThemeTokens.colors
    var mode by remember { mutableStateOf<BackupDialogMode?>(null) }
    var passphrase by remember { mutableStateOf("") }
    var includeCreds by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var pendingExportPass by remember { mutableStateOf("") }
    var pendingExportCreds by remember { mutableStateOf(false) }
    var pendingImportPass by remember { mutableStateOf("") }

    val exportLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/json")
    ) { uri: Uri? ->
        if (uri == null || pendingExportPass.isBlank()) return@rememberLauncherForActivityResult
        busy = true
        scope.launch {
            try {
                when (val res = coordinator.export(pendingExportPass, pendingExportCreds)) {
                    is BackupResult.Success -> {
                        withContext(Dispatchers.IO) {
                            context.contentResolver.openOutputStream(uri)?.bufferedWriter()?.use {
                                it.write(res.value.envelopeJson)
                            } ?: error("Output stream unavailable")
                        }
                        Toast.makeText(
                            context,
                            resources.getString(R.string.backup_exported, res.value.panelCount),
                            Toast.LENGTH_SHORT,
                        ).show()
                    }
                    is BackupResult.Error -> {
                        Toast.makeText(
                            context,
                            resources.getString(R.string.backup_failed, res.detail),
                            Toast.LENGTH_LONG,
                        ).show()
                    }
                }
            } catch (e: Exception) {
                Toast.makeText(
                    context,
                    resources.getString(R.string.backup_failed, e.message ?: "I/O error"),
                    Toast.LENGTH_LONG,
                ).show()
            } finally {
                pendingExportPass = ""
                busy = false
            }
        }
    }

    val importLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        if (uri == null || pendingImportPass.isBlank()) return@rememberLauncherForActivityResult
        busy = true
        scope.launch {
            try {
                val content = withContext(Dispatchers.IO) {
                    context.contentResolver.openInputStream(uri)?.use { stream ->
                        val max = BackupManager.MAX_ENVELOPE_BYTES + 1
                        val out = java.io.ByteArrayOutputStream()
                        val chunk = ByteArray(8192)
                        while (out.size() < max) {
                            val n = stream.read(chunk, 0, minOf(chunk.size, max - out.size()))
                            if (n <= 0) break
                            out.write(chunk, 0, n)
                        }
                        out.toString(Charsets.UTF_8.name())
                    } ?: error("Input stream unavailable")
                }
                when (val res = coordinator.import(content, pendingImportPass)) {
                    is BackupResult.Success -> {
                        Toast.makeText(
                            context,
                            resources.getString(R.string.backup_imported, res.value.totalPanels, res.value.addedPanels),
                            Toast.LENGTH_SHORT,
                        ).show()
                    }
                    is BackupResult.Error -> {
                        Toast.makeText(
                            context,
                            resources.getString(R.string.backup_failed, res.detail),
                            Toast.LENGTH_LONG,
                        ).show()
                    }
                }
            } catch (e: Exception) {
                Toast.makeText(
                    context,
                    resources.getString(R.string.backup_failed, e.message ?: "I/O error"),
                    Toast.LENGTH_LONG,
                ).show()
            } finally {
                pendingImportPass = ""
                busy = false
            }
        }
    }

    SectionHeader(label = stringResource(R.string.backup_title))
    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        QuietOutlinedButton(
            text = stringResource(R.string.backup_export),
            onClick = {
                passphrase = ""
                includeCreds = false
                mode = BackupDialogMode.EXPORT
            },
            enabled = !busy,
            modifier = Modifier.weight(1f),
        )
        QuietOutlinedButton(
            text = stringResource(R.string.backup_import),
            onClick = {
                passphrase = ""
                mode = BackupDialogMode.IMPORT
            },
            enabled = !busy,
            modifier = Modifier.weight(1f),
        )
    }

    mode?.let { dialogMode ->
        AlertDialog(
            onDismissRequest = { mode = null },
            containerColor = colors.surface,
            titleContentColor = colors.ink,
            textContentColor = colors.ink,
            title = {
                Text(
                    stringResource(
                        if (dialogMode == BackupDialogMode.EXPORT) R.string.backup_export else R.string.backup_import
                    )
                )
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = passphrase,
                        onValueChange = { passphrase = it },
                        label = { Text(stringResource(R.string.backup_passphrase)) },
                        singleLine = true,
                        visualTransformation = PasswordVisualTransformation(),
                        colors = quietTextFieldColors(),
                        modifier = Modifier.fillMaxWidth(),
                    )
                    if (dialogMode == BackupDialogMode.EXPORT) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Checkbox(
                                checked = includeCreds,
                                onCheckedChange = { includeCreds = it },
                                colors = quietCheckboxColors(),
                            )
                            Text(
                                text = stringResource(R.string.backup_include_creds),
                                style = VigilTextStyles.Body,
                                color = colors.ink,
                            )
                        }
                        Text(
                            text = stringResource(R.string.backup_creds_note),
                            style = VigilTextStyles.Caption,
                            color = colors.inkMuted,
                        )
                    }
                    Text(
                        text = stringResource(R.string.backup_passphrase_hint),
                        style = VigilTextStyles.Caption,
                        color = colors.warn,
                    )
                }
            },
            confirmButton = {
                QuietPrimaryButton(
                    text = stringResource(
                        if (dialogMode == BackupDialogMode.EXPORT) R.string.backup_export else R.string.backup_import
                    ),
                    enabled = passphrase.length >= BackupManager.MIN_PASSPHRASE_LENGTH,
                    onClick = {
                        if (dialogMode == BackupDialogMode.EXPORT) {
                            pendingExportPass = passphrase
                            pendingExportCreds = includeCreds
                            mode = null
                            exportLauncher.launch("vigil-backup.json")
                        } else {
                            pendingImportPass = passphrase
                            mode = null
                            importLauncher.launch(arrayOf("application/json", "text/plain", "*/*"))
                        }
                        passphrase = ""
                    },
                )
            },
            dismissButton = {
                TextButton(onClick = {
                    passphrase = ""
                    mode = null
                }) {
                    Text(stringResource(R.string.traffic_cancel))
                }
            },
        )
    }
}
