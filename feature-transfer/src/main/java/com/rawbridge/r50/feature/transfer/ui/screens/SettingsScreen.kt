package com.rawbridge.r50.feature.transfer.ui.screens

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material3.Card
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.rawbridge.r50.feature.transfer.settings.AppSettings

@Composable
fun SettingsScreen(
    settings: AppSettings,
    onUpdatePort: (Int) -> Unit,
    onSetCanonEosExtensions: (Boolean) -> Unit,
    onSetPartialObjectFallback: (Boolean) -> Unit,
    onSetMockFailOnce: (Boolean) -> Unit,
    onSetDefaultLastN: (Int) -> Unit,
    onSetWorkingFolderUri: (Uri?) -> Unit,
    onSetPreferLightroom: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    var portText by remember(settings.port) { mutableStateOf(settings.port.toString()) }
    var lastNText by remember(settings.defaultLastN) { mutableStateOf(settings.defaultLastN.toString()) }

    val folderLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocumentTree(),
    ) { uri ->
        if (uri != null) onSetWorkingFolderUri(uri)
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Card(modifier = Modifier.fillMaxWidth()) {
            Column(
                modifier = Modifier.padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text(
                    "Protocolo PTP/IP",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                )
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    OutlinedTextField(
                        value = portText,
                        onValueChange = { portText = it.filter(Char::isDigit) },
                        label = { Text("Puerto TCP (estándar 15740)") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        modifier = Modifier.weight(1f),
                    )
                    OutlinedButton(
                        onClick = {
                            portText.toIntOrNull()?.let(onUpdatePort)
                        },
                    ) {
                        Text("Guardar")
                    }
                }
                SettingToggleRow(
                    title = "Comandos extendidos Canon EOS",
                    subtitle = "Envía 0x9114 (SetRemoteMode) y 0x9115 (SetEventMode) tras OpenSession.",
                    checked = settings.enableCanonEosExtensions,
                    onCheckedChange = onSetCanonEosExtensions,
                )
                SettingToggleRow(
                    title = "Modo chunks (GetPartialObject 0x101B)",
                    subtitle = "Útil si la conexión Wi-Fi se corta en archivos .CR3 grandes.",
                    checked = settings.usePartialObjectFallback,
                    onCheckedChange = onSetPartialObjectFallback,
                )
            }
        }

        Card(modifier = Modifier.fillMaxWidth()) {
            Column(
                modifier = Modifier.padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text(
                    "Almacenamiento y edición",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                )
                Text(
                    "Destino principal: Download/CanonR50/RAW para .CR3 (Samsung/Android 14+) o Pictures/CanonR50/RAW para .JPG.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                SettingToggleRow(
                    title = "Preferir Adobe Lightroom Mobile",
                    subtitle = "Envía directamente a com.adobe.lrmobile si está instalado.",
                    checked = settings.preferLightroom,
                    onCheckedChange = onSetPreferLightroom,
                )
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    OutlinedTextField(
                        value = lastNText,
                        onValueChange = { lastNText = it.filter(Char::isDigit) },
                        label = { Text("Botón 'Últimos N'") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        modifier = Modifier.weight(1f),
                    )
                    OutlinedButton(
                        onClick = { lastNText.toIntOrNull()?.let(onSetDefaultLastN) },
                    ) {
                        Text("Aplicar")
                    }
                }
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    OutlinedButton(onClick = { folderLauncher.launch(null) }) {
                        Icon(Icons.Filled.FolderOpen, contentDescription = null)
                        Spacer(Modifier.width(6.dp))
                        Text("Carpeta de trabajo opcional")
                    }
                    if (settings.workingFolderUri != null) {
                        TextButton(onClick = { onSetWorkingFolderUri(null) }) {
                            Text("Quitar")
                        }
                    }
                }
                settings.workingFolderUri?.let { uri ->
                    Text(
                        "Copia adicional activa: $uri",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }

        Card(modifier = Modifier.fillMaxWidth()) {
            Column(
                modifier = Modifier.padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    "Simulador Mock / QA",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                )
                SettingToggleRow(
                    title = "Inyectar fallo en primer intento",
                    subtitle = "Hace fallar la 1.ª descarga del Mock para validar aborto atómico y reintento.",
                    checked = settings.mockFailOnce,
                    onCheckedChange = onSetMockFailOnce,
                )
            }
        }
    }
}

@Composable
private fun SettingToggleRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
            Text(title, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
            Text(
                subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}
