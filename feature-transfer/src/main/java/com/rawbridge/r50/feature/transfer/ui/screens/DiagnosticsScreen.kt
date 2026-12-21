package com.rawbridge.r50.feature.transfer.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.IosShare
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.rawbridge.r50.core.ptpip.transport.PtpLogDirection
import com.rawbridge.r50.core.ptpip.transport.PtpLogEntry
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun DiagnosticsScreen(
    logs: List<PtpLogEntry>,
    onClearLogs: () -> Unit,
    onExportLogs: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var errorsOnly by remember { mutableStateOf(false) }
    val formatter = remember { SimpleDateFormat("HH:mm:ss.SSS", Locale.US) }

    val visibleLogs = remember(logs, errorsOnly) {
        val base = if (errorsOnly) logs.filter { it.direction == PtpLogDirection.ERR } else logs
        base.asReversed()
    }

    Column(modifier = modifier.fillMaxSize()) {
        Surface(tonalElevation = 1.dp, modifier = Modifier.fillMaxWidth()) {
            Column(
                modifier = Modifier.padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(
                        "Logs PTP/IP (${visibleLogs.size}/500)",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.weight(1f),
                    )
                    FilterChip(
                        selected = errorsOnly,
                        onClick = { errorsOnly = !errorsOnly },
                        label = { Text("Solo errores") },
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = onExportLogs, enabled = logs.isNotEmpty()) {
                        Icon(Icons.Filled.IosShare, contentDescription = null)
                        Spacer(Modifier.width(6.dp))
                        Text("Exportar log")
                    }
                    OutlinedButton(onClick = onClearLogs, enabled = logs.isNotEmpty()) {
                        Icon(Icons.Filled.DeleteSweep, contentDescription = null)
                        Spacer(Modifier.width(6.dp))
                        Text("Limpiar")
                    }
                }
            }
        }

        if (visibleLogs.isEmpty()) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(24.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
            ) {
                Text(
                    "Sin tramas PTP/IP registradas",
                    style = MaterialTheme.typography.titleSmall,
                )
                Text(
                    "Conecta a la Canon EOS R50 o al servidor Mock para inspeccionar handshakes y frames.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        } else {
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(12.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                items(visibleLogs, key = { it.id }) { entry ->
                    val dirColor = when (entry.direction) {
                        PtpLogDirection.TX -> MaterialTheme.colorScheme.primary
                        PtpLogDirection.RX -> MaterialTheme.colorScheme.tertiary
                        PtpLogDirection.ERR -> MaterialTheme.colorScheme.error
                        PtpLogDirection.INFO -> MaterialTheme.colorScheme.secondary
                    }
                    Card(modifier = Modifier.fillMaxWidth()) {
                        Column(
                            modifier = Modifier.padding(10.dp),
                            verticalArrangement = Arrangement.spacedBy(2.dp),
                        ) {
                            Row(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    formatter.format(Date(entry.timestampMs)),
                                    style = MaterialTheme.typography.labelSmall,
                                    fontFamily = FontFamily.Monospace,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                                Text(
                                    entry.direction.name,
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.Bold,
                                    color = dirColor,
                                )
                                Text(
                                    entry.packetType,
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.SemiBold,
                                )
                            }
                            Text(
                                entry.summary,
                                style = MaterialTheme.typography.bodySmall,
                            )
                            if (entry.hexPreview.isNotBlank()) {
                                Text(
                                    entry.hexPreview,
                                    style = MaterialTheme.typography.labelSmall,
                                    fontFamily = FontFamily.Monospace,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
