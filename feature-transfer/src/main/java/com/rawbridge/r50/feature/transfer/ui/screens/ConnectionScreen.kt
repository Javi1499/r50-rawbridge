package com.rawbridge.r50.feature.transfer.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Cable
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.LinkOff
import androidx.compose.material.icons.filled.Radar
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Science
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material.icons.filled.WarningAmber
import androidx.compose.material.icons.filled.Wifi
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.rawbridge.r50.core.ptpip.transport.TransportSessionState
import com.rawbridge.r50.feature.transfer.settings.AppSettings
import com.rawbridge.r50.feature.transfer.ui.ConnectionUiState

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ConnectionScreen(
    uiState: ConnectionUiState,
    settings: AppSettings,
    onRefreshDiagnostics: () -> Unit,
    onBindWifi: (ssid: String, passphrase: String) -> Unit,
    onStartScan: () -> Unit,
    onStopScan: () -> Unit,
    onConnectCamera: (host: String, port: Int) -> Unit,
    onConnectMock: () -> Unit,
    onReconnect: () -> Unit,
    onDisconnect: () -> Unit,
    onPingLatency: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var hostInput by remember(settings.host) { mutableStateOf(settings.host) }
    var portInput by remember(settings.port) { mutableStateOf(settings.port.toString()) }
    var ssidInput by remember(settings.cameraWifiSsid) { mutableStateOf(settings.cameraWifiSsid) }
    var passInput by remember { mutableStateOf("") }

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        SessionStatusCard(
            sessionState = uiState.sessionState,
            onReconnect = onReconnect,
            onDisconnect = onDisconnect,
            onPingLatency = onPingLatency,
        )

        // VPN / Private DNS / Wi-Fi warnings
        if (uiState.networkDiagnostics.warnings.isNotEmpty()) {
            Card(
                colors = CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.errorContainer,
                ),
            ) {
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            Icons.Filled.WarningAmber,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onErrorContainer,
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(
                            "Advertencias de red (S24 Ultra)",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onErrorContainer,
                        )
                    }
                    uiState.networkDiagnostics.warnings.forEach { warning ->
                        Text(
                            "• $warning",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onErrorContainer,
                        )
                    }
                    OutlinedButton(onClick = onRefreshDiagnostics) {
                        Icon(Icons.Filled.Refresh, contentDescription = null)
                        Spacer(Modifier.width(6.dp))
                        Text("Re-verificar red")
                    }
                }
            }
        }

        // Step-by-step R50 setup guide
        Card(modifier = Modifier.fillMaxWidth()) {
            Column(
                modifier = Modifier.padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text(
                    "Asistente Canon EOS R50 (EOS Utility / PTP-IP)",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                )
                Text(
                    "1. En la R50: Menú → Red inalámbrica → Conexión Wi-Fi/Bluetooth → Conectar a EOS Utility.",
                    style = MaterialTheme.typography.bodySmall,
                )
                Text(
                    "2. Elige 'Conexión fácil' (AP de la cámara, sin internet) o únete a tu misma red Wi-Fi LAN.",
                    style = MaterialTheme.typography.bodySmall,
                )
                Text(
                    "3. Si usas el AP de la cámara, vincúlalo abajo para que Android 14/15/16 no desvíe el socket por 5G.",
                    style = MaterialTheme.typography.bodySmall,
                )
                Text(
                    "4. Ingresa la IP mostrada en la R50 (típico 192.168.1.2) y puerto 15740, o escanea la subred.",
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        }

        // Direct Wi-Fi binding via WifiNetworkSpecifier
        Card(modifier = Modifier.fillMaxWidth()) {
            Column(
                modifier = Modifier.padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Filled.Wifi, contentDescription = null)
                    Spacer(Modifier.width(8.dp))
                    Text(
                        "Vincular AP Wi-Fi de la cámara",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
                val ipLabel = uiState.networkDiagnostics.wifiIpAddress ?: "Sin IP Wi-Fi"
                val boundLabel = if (uiState.networkDiagnostics.isBoundToCameraNetwork) "Enlazada" else "Automática"
                Text(
                    "IP actual: $ipLabel • Interfaz: $boundLabel",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = ssidInput,
                        onValueChange = { ssidInput = it },
                        label = { Text("SSID (ej. EOSR50-123)") },
                        singleLine = true,
                        modifier = Modifier.weight(1f),
                    )
                    OutlinedTextField(
                        value = passInput,
                        onValueChange = { passInput = it },
                        label = { Text("Clave WPA2") },
                        singleLine = true,
                        visualTransformation = PasswordVisualTransformation(),
                        modifier = Modifier.weight(1f),
                    )
                }
                FilledTonalButton(
                    onClick = { onBindWifi(ssidInput, passInput) },
                    enabled = !uiState.isBindingWifi,
                ) {
                    if (uiState.isBindingWifi) {
                        CircularProgressIndicator(
                            modifier = Modifier.padding(end = 8.dp),
                            strokeWidth = 2.dp,
                        )
                    }
                    Text("Enlazar interfaz Wi-Fi")
                }
            }
        }

        // Manual IP/Port + Subnet Scan
        Card(modifier = Modifier.fillMaxWidth()) {
            Column(
                modifier = Modifier.padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text(
                    "Conexión PTP/IP manual y escaneo",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = hostInput,
                        onValueChange = { hostInput = it },
                        label = { Text("IP de la R50") },
                        singleLine = true,
                        modifier = Modifier.weight(2f),
                    )
                    OutlinedTextField(
                        value = portInput,
                        onValueChange = { portInput = it.filter(Char::isDigit) },
                        label = { Text("Puerto") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        modifier = Modifier.weight(1f),
                    )
                }
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Button(
                        onClick = {
                            val port = portInput.toIntOrNull() ?: settings.port
                            onConnectCamera(hostInput, port)
                        },
                    ) {
                        Icon(Icons.Filled.Cable, contentDescription = null)
                        Spacer(Modifier.width(6.dp))
                        Text("Conectar R50")
                    }
                    OutlinedButton(
                        onClick = if (uiState.isScanning) onStopScan else onStartScan,
                    ) {
                        Icon(Icons.Filled.Radar, contentDescription = null)
                        Spacer(Modifier.width(6.dp))
                        Text(if (uiState.isScanning) "Detener escaneo" else "Escanear subred")
                    }
                    FilledTonalButton(onClick = onConnectMock) {
                        Icon(Icons.Filled.Science, contentDescription = null)
                        Spacer(Modifier.width(6.dp))
                        Text("Usar Mock R50")
                    }
                }

                if (uiState.isScanning) {
                    Text(
                        "Buscando puerto ${portInput.ifBlank { settings.port.toString() }} en la subred…",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }

                uiState.discoveredEndpoints.forEach { ep ->
                    OutlinedButton(
                        onClick = {
                            hostInput = ep.host
                            portInput = ep.port.toString()
                            onConnectCamera(ep.host, ep.port)
                        },
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text("Encontrado: ${ep.host}:${ep.port} (${ep.latencyMs} ms)")
                    }
                }
            }
        }

        Spacer(Modifier.height(16.dp))
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SessionStatusCard(
    sessionState: TransportSessionState,
    onReconnect: () -> Unit,
    onDisconnect: () -> Unit,
    onPingLatency: () -> Unit,
) {
    val (title, subtitle, containerColor) = when (sessionState) {
        is TransportSessionState.Connected -> Triple(
            "Conectado: ${sessionState.info.friendlyName}",
            buildString {
                append(sessionState.info.endpoint)
                sessionState.latencyMs?.let { append(" • ${it} ms") }
                append(
                    if (sessionState.info.canonExtensionsActive) " • EOS Ext OK" else " • PTP estándar",
                )
            },
            MaterialTheme.colorScheme.primaryContainer,
        )

        is TransportSessionState.Connecting -> Triple(
            "Conectando…",
            "${sessionState.host}:${sessionState.port}",
            MaterialTheme.colorScheme.secondaryContainer,
        )

        is TransportSessionState.Reconnecting -> Triple(
            "Reconectando (intento ${sessionState.attempt})…",
            sessionState.reason,
            MaterialTheme.colorScheme.secondaryContainer,
        )

        is TransportSessionState.Error -> Triple(
            sessionState.message,
            sessionState.causeSummary ?: "Revisa Wi-Fi y modo EOS Utility en la R50",
            MaterialTheme.colorScheme.errorContainer,
        )

        TransportSessionState.Disconnected -> Triple(
            "Sesión PTP/IP desconectada",
            "Conecta la Canon EOS R50 o inicia el servidor Mock local",
            MaterialTheme.colorScheme.surfaceContainerHigh,
        )
    }

    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = containerColor),
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                when (sessionState) {
                    is TransportSessionState.Connected ->
                        Icon(Icons.Filled.CheckCircle, contentDescription = null)
                    is TransportSessionState.Error ->
                        Icon(Icons.Filled.ErrorOutline, contentDescription = null)
                    is TransportSessionState.Connecting,
                    is TransportSessionState.Reconnecting,
                    -> CircularProgressIndicator(strokeWidth = 2.dp)
                    TransportSessionState.Disconnected ->
                        Icon(Icons.Filled.LinkOff, contentDescription = null)
                }
                Spacer(Modifier.width(10.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        title,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                    )
                    Text(subtitle, style = MaterialTheme.typography.bodySmall)
                }
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = onReconnect) {
                    Icon(Icons.Filled.Refresh, contentDescription = null)
                    Spacer(Modifier.width(4.dp))
                    Text("Reconexión limpia")
                }
                if (sessionState is TransportSessionState.Connected) {
                    OutlinedButton(onClick = onPingLatency) {
                        Icon(Icons.Filled.Speed, contentDescription = null)
                        Spacer(Modifier.width(4.dp))
                        Text("Medir latencia")
                    }
                    OutlinedButton(onClick = onDisconnect) {
                        Text("Desconectar")
                    }
                }
            }
        }
    }
}
