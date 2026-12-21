package com.rawbridge.r50.feature.transfer.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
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
import androidx.compose.material.icons.filled.Cancel
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.rawbridge.r50.core.media.db.TransferRecordEntity
import com.rawbridge.r50.core.media.db.TransferStatus
import com.rawbridge.r50.feature.transfer.engine.TransferTelemetry
import java.util.Locale

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun TransferQueueScreen(
    telemetry: TransferTelemetry,
    history: List<TransferRecordEntity>,
    onPause: () -> Unit,
    onResume: () -> Unit,
    onCancelAll: () -> Unit,
    onRetryRecord: (TransferRecordEntity) -> Unit,
    onOpenInLightroom: (List<String>, String) -> Unit,
    onClearHistory: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val completedUris = history
        .filter { it.status == TransferStatus.COMPLETED.name && it.mediaStoreUri.isNotBlank() }
        .map { it.mediaStoreUri }

    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(
                    containerColor = if (telemetry.isRunning) {
                        MaterialTheme.colorScheme.primaryContainer
                    } else {
                        MaterialTheme.colorScheme.surfaceContainerHigh
                    },
                ),
            ) {
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        if (telemetry.isRunning) {
                            telemetry.activeFileName?.let { "Descargando $it" } ?: "Cola activa…"
                        } else {
                            "Motor de transferencia en espera"
                        },
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                    )

                    if (telemetry.isRunning) {
                        LinearProgressIndicator(
                            progress = { telemetry.activeProgressFraction },
                            modifier = Modifier.fillMaxWidth(),
                        )
                        val speed = String.format(Locale.US, "%.2f MB/s", telemetry.speedMBps)
                        Text(
                            "${formatBytes(telemetry.activeBytesTransferred)} / ${formatBytes(telemetry.activeTotalBytes)} • " +
                                "$speed • ETA ${formatEta(telemetry.etaSeconds)} • " +
                                "${telemetry.overallCompletedCount}/${telemetry.overallTotalCount}",
                            style = MaterialTheme.typography.bodySmall,
                        )
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            if (telemetry.isPaused) {
                                Button(onClick = onResume) {
                                    Icon(Icons.Filled.PlayArrow, contentDescription = null)
                                    Spacer(Modifier.width(4.dp))
                                    Text("Reanudar")
                                }
                            } else {
                                OutlinedButton(onClick = onPause) {
                                    Icon(Icons.Filled.Pause, contentDescription = null)
                                    Spacer(Modifier.width(4.dp))
                                    Text("Pausar")
                                }
                            }
                            OutlinedButton(onClick = onCancelAll) {
                                Icon(Icons.Filled.Cancel, contentDescription = null)
                                Spacer(Modifier.width(4.dp))
                                Text("Cancelar")
                            }
                        }
                    } else {
                        Text(
                            "Destino MediaStore: Download/CanonR50/RAW (o Pictures/CanonR50/RAW) con escritura atómica IS_PENDING.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }

                    telemetry.lastError?.let { err ->
                        Text(
                            err,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error,
                        )
                    }
                }
            }
        }

        item {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(
                    "Historial (${history.size})",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.weight(1f),
                )
                if (completedUris.isNotEmpty()) {
                    TextButton(
                        onClick = { onOpenInLightroom(completedUris.take(10), "image/x-canon-cr3") },
                    ) {
                        Icon(Icons.Filled.Share, contentDescription = null)
                        Spacer(Modifier.width(4.dp))
                        Text("Abrir en Lightroom")
                    }
                }
                if (history.isNotEmpty()) {
                    TextButton(onClick = onClearHistory) {
                        Icon(Icons.Filled.DeleteSweep, contentDescription = null)
                        Spacer(Modifier.width(4.dp))
                        Text("Limpiar")
                    }
                }
            }
        }

        if (history.isEmpty()) {
            item {
                Text(
                    "Aún no hay transferencias registradas en Room.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        } else {
            items(history, key = { it.dedupKey }) { record ->
                TransferRecordRow(
                    record = record,
                    onRetry = { onRetryRecord(record) },
                    onShare = {
                        val mime = when (record.mediaType) {
                            "JPG" -> "image/jpeg"
                            "MP4" -> "video/mp4"
                            else -> "image/x-canon-cr3"
                        }
                        onOpenInLightroom(listOf(record.mediaStoreUri), mime)
                    },
                )
            }
        }
    }
}

@Composable
private fun TransferRecordRow(
    record: TransferRecordEntity,
    onRetry: () -> Unit,
    onShare: () -> Unit,
) {
    val statusColor = when (record.status) {
        TransferStatus.COMPLETED.name -> MaterialTheme.colorScheme.primary
        TransferStatus.FAILED.name -> MaterialTheme.colorScheme.error
        TransferStatus.DOWNLOADING.name -> MaterialTheme.colorScheme.tertiary
        else -> MaterialTheme.colorScheme.onSurfaceVariant
    }

    Card(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    record.fileName,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.weight(1f),
                )
                Text(
                    record.status,
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.Bold,
                    color = statusColor,
                )
            }
            Text(
                "${formatBytes(record.fileSizeBytes)} • ${record.mediaType} • Reintentos: ${record.retryCount}",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (record.sha256.isNotBlank()) {
                Text(
                    "SHA-256: ${record.sha256.take(16)}…",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            record.errorMessage?.let { err ->
                Text(
                    err,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                )
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (record.status == TransferStatus.FAILED.name || record.status == TransferStatus.CANCELLED.name) {
                    OutlinedButton(onClick = onRetry) {
                        Icon(Icons.Filled.Refresh, contentDescription = null)
                        Spacer(Modifier.width(4.dp))
                        Text("Reintentar")
                    }
                }
                if (record.status == TransferStatus.COMPLETED.name && record.mediaStoreUri.isNotBlank()) {
                    OutlinedButton(onClick = onShare) {
                        Icon(Icons.Filled.Share, contentDescription = null)
                        Spacer(Modifier.width(4.dp))
                        Text("Lightroom / Compartir")
                    }
                }
            }
        }
    }
}
