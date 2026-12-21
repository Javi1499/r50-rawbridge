package com.rawbridge.r50.feature.transfer.ui.screens

import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.BugReport
import androidx.compose.material.icons.filled.Cable
import androidx.compose.material.icons.filled.CloudDownload
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationDrawerItem
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.PermanentDrawerSheet
import androidx.compose.material3.PermanentNavigationDrawer
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.rawbridge.r50.core.ptpip.transport.TransportSessionState
import com.rawbridge.r50.feature.transfer.ui.RawBridgeViewModel

enum class RawBridgeDestination(val label: String, val icon: ImageVector) {
    CONNECTION("Conexión", Icons.Filled.Cable),
    BROWSER("Capturas", Icons.Filled.PhotoLibrary),
    QUEUE("Cola", Icons.Filled.CloudDownload),
    DIAGNOSTICS("Logs", Icons.Filled.BugReport),
    SETTINGS("Ajustes", Icons.Filled.Settings),
}

/**
 * Adaptive root layout tuned for Galaxy S24 Ultra (portrait/landscape) and Samsung DeX.
 * - Compact (< 600dp): Bottom NavigationBar
 * - Medium (600..839dp): NavigationRail
 * - Expanded (>= 840dp): PermanentNavigationDrawer + split-pane Browser/Queue on DeX
 *
 * Keyboard shortcuts (DeX / external keyboard):
 * - Ctrl+R: Refresh catalog or reconnect
 * - Ctrl+A: Select all visible captures
 * - Ctrl+Enter: Start transferring selected captures
 * - Escape: Clear selection
 * - Ctrl+1..5: Switch destination
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RawBridgeRootScreen(
    fileProviderAuthority: String,
    viewModel: RawBridgeViewModel = hiltViewModel(),
) {
    val context = LocalContext.current
    val connectionState by viewModel.connectionUiState.collectAsStateWithLifecycle()
    val browserState by viewModel.browserUiState.collectAsStateWithLifecycle()
    val telemetry by viewModel.queueTelemetry.collectAsStateWithLifecycle()
    val history by viewModel.transferHistory.collectAsStateWithLifecycle()
    val logs by viewModel.protocolLogs.collectAsStateWithLifecycle()
    val settings by viewModel.settings.collectAsStateWithLifecycle()

    var destination by remember { mutableStateOf(RawBridgeDestination.CONNECTION) }
    val snackbarHostState = remember { SnackbarHostState() }

    LaunchedEffect(Unit) {
        viewModel.toastMessages.collect { message ->
            snackbarHostState.showSnackbar(message)
        }
    }

    val keyHandlerModifier = Modifier
        .focusable()
        .onPreviewKeyEvent { event ->
            if (event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
            when {
                event.isCtrlPressed && event.key == Key.One -> {
                    destination = RawBridgeDestination.CONNECTION; true
                }
                event.isCtrlPressed && event.key == Key.Two -> {
                    destination = RawBridgeDestination.BROWSER; true
                }
                event.isCtrlPressed && event.key == Key.Three -> {
                    destination = RawBridgeDestination.QUEUE; true
                }
                event.isCtrlPressed && event.key == Key.Four -> {
                    destination = RawBridgeDestination.DIAGNOSTICS; true
                }
                event.isCtrlPressed && event.key == Key.Five -> {
                    destination = RawBridgeDestination.SETTINGS; true
                }
                event.isCtrlPressed && event.key == Key.R -> {
                    if (connectionState.sessionState is TransportSessionState.Connected) {
                        viewModel.refreshCatalog()
                    } else {
                        viewModel.reconnectClean()
                    }
                    true
                }
                event.isCtrlPressed && event.key == Key.A && destination == RawBridgeDestination.BROWSER -> {
                    viewModel.selectAllVisible(); true
                }
                event.isCtrlPressed && event.key == Key.Enter && destination == RawBridgeDestination.BROWSER -> {
                    viewModel.startSelectedTransfer(); true
                }
                event.key == Key.Escape && destination == RawBridgeDestination.BROWSER -> {
                    viewModel.clearSelection(); true
                }
                else -> false
            }
        }

    BoxWithConstraints(modifier = Modifier.fillMaxSize().then(keyHandlerModifier)) {
        val isExpanded = maxWidth >= 840.dp
        val isMedium = maxWidth in 600.dp..839.dp

        val sessionSubtitle = when (val s = connectionState.sessionState) {
            is TransportSessionState.Connected ->
                "${s.info.friendlyName}${s.latencyMs?.let { " • ${it}ms" } ?: ""}"
            is TransportSessionState.Connecting -> "Conectando…"
            is TransportSessionState.Reconnecting -> "Reconectando…"
            is TransportSessionState.Error -> "Error de sesión"
            TransportSessionState.Disconnected -> "Desconectado"
        }

        val content: @Composable (Modifier) -> Unit = { contentModifier ->
            when (destination) {
                RawBridgeDestination.CONNECTION -> ConnectionScreen(
                    uiState = connectionState,
                    settings = settings,
                    onRefreshDiagnostics = viewModel::refreshNetworkDiagnostics,
                    onBindWifi = viewModel::bindToCameraWifi,
                    onStartScan = viewModel::startSubnetScan,
                    onStopScan = viewModel::stopSubnetScan,
                    onConnectCamera = { host, port ->
                        viewModel.connectToCamera(host, port)
                    },
                    onConnectMock = {
                        viewModel.connectToMockServer()
                    },
                    onReconnect = viewModel::reconnectClean,
                    onDisconnect = viewModel::disconnect,
                    onPingLatency = viewModel::pingLatency,
                    modifier = contentModifier,
                )

                RawBridgeDestination.BROWSER -> {
                    if (isExpanded) {
                        // Two-pane Samsung DeX layout: Browser + Live Transfer Queue side-by-side.
                        Row(modifier = contentModifier.fillMaxSize()) {
                            MediaBrowserScreen(
                                uiState = browserState,
                                defaultLastN = settings.defaultLastN,
                                onRefresh = viewModel::refreshCatalog,
                                onFilterChange = viewModel::setFilterMode,
                                onToggleFavorites = viewModel::toggleOnlyFavorites,
                                onToggleJpg = viewModel::toggleIncludeJpg,
                                onToggleMp4 = viewModel::toggleIncludeMp4,
                                onToggleSelect = viewModel::toggleSelect,
                                onToggleSelectDay = viewModel::toggleSelectDay,
                                onSelectLastN = viewModel::selectLastN,
                                onSelectFavorites = viewModel::selectFavorites,
                                onSelectAllVisible = viewModel::selectAllVisible,
                                onClearSelection = viewModel::clearSelection,
                                onRequestThumbnail = viewModel::requestThumbnail,
                                onStartTransfer = viewModel::startSelectedTransfer,
                                onTransferSingle = viewModel::transferSingleObject,
                                onOpenSelectedInLightroom = { uris ->
                                    viewModel.openInLightroomOrShare(context, uris)
                                },
                                modifier = Modifier.weight(1.6f).fillMaxHeight(),
                            )
                            VerticalDivider()
                            TransferQueueScreen(
                                telemetry = telemetry,
                                history = history,
                                onPause = viewModel::pauseQueue,
                                onResume = viewModel::resumeQueue,
                                onCancelAll = viewModel::cancelQueue,
                                onRetryRecord = viewModel::retryRecord,
                                onOpenInLightroom = { uris, mime ->
                                    viewModel.openInLightroomOrShare(context, uris, mime)
                                },
                                onClearHistory = viewModel::clearHistory,
                                modifier = Modifier.weight(1f).fillMaxHeight(),
                            )
                        }
                    } else {
                        MediaBrowserScreen(
                            uiState = browserState,
                            defaultLastN = settings.defaultLastN,
                            onRefresh = viewModel::refreshCatalog,
                            onFilterChange = viewModel::setFilterMode,
                            onToggleFavorites = viewModel::toggleOnlyFavorites,
                            onToggleJpg = viewModel::toggleIncludeJpg,
                            onToggleMp4 = viewModel::toggleIncludeMp4,
                            onToggleSelect = viewModel::toggleSelect,
                            onToggleSelectDay = viewModel::toggleSelectDay,
                            onSelectLastN = viewModel::selectLastN,
                            onSelectFavorites = viewModel::selectFavorites,
                            onSelectAllVisible = viewModel::selectAllVisible,
                            onClearSelection = viewModel::clearSelection,
                            onRequestThumbnail = viewModel::requestThumbnail,
                            onStartTransfer = viewModel::startSelectedTransfer,
                            onTransferSingle = viewModel::transferSingleObject,
                            onOpenSelectedInLightroom = { uris ->
                                viewModel.openInLightroomOrShare(context, uris)
                            },
                            modifier = contentModifier,
                        )
                    }
                }

                RawBridgeDestination.QUEUE -> TransferQueueScreen(
                    telemetry = telemetry,
                    history = history,
                    onPause = viewModel::pauseQueue,
                    onResume = viewModel::resumeQueue,
                    onCancelAll = viewModel::cancelQueue,
                    onRetryRecord = viewModel::retryRecord,
                    onOpenInLightroom = { uris, mime ->
                        viewModel.openInLightroomOrShare(context, uris, mime)
                    },
                    onClearHistory = viewModel::clearHistory,
                    modifier = contentModifier,
                )

                RawBridgeDestination.DIAGNOSTICS -> DiagnosticsScreen(
                    logs = logs,
                    onClearLogs = viewModel::clearLogs,
                    onExportLogs = { viewModel.exportLogs(context, fileProviderAuthority) },
                    modifier = contentModifier,
                )

                RawBridgeDestination.SETTINGS -> SettingsScreen(
                    settings = settings,
                    onUpdatePort = { port -> viewModel.updateEndpoint(settings.host, port) },
                    onSetCanonEosExtensions = viewModel::setCanonEosExtensions,
                    onSetPartialObjectFallback = viewModel::setPartialObjectFallback,
                    onSetMockFailOnce = viewModel::setMockFailOnce,
                    onSetDefaultLastN = viewModel::setDefaultLastN,
                    onSetWorkingFolderUri = viewModel::setWorkingFolderUri,
                    onSetPreferLightroom = viewModel::setPreferLightroom,
                    modifier = contentModifier,
                )
            }
        }

        if (isExpanded) {
            PermanentNavigationDrawer(
                drawerContent = {
                    PermanentDrawerSheet(modifier = Modifier.width(220.dp)) {
                        Spacer(Modifier.height(16.dp))
                        Column(modifier = Modifier.padding(horizontal = 16.dp)) {
                            Text(
                                "R50 RawBridge",
                                style = MaterialTheme.typography.titleLarge,
                                fontWeight = FontWeight.Bold,
                            )
                            Text(
                                sessionSubtitle,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Spacer(Modifier.height(16.dp))
                        RawBridgeDestination.entries.forEach { dest ->
                            NavigationDrawerItem(
                                label = { Text(dest.label) },
                                selected = destination == dest,
                                onClick = { destination = dest },
                                icon = {
                                    DestinationIcon(
                                        dest = dest,
                                        isQueueRunning = telemetry.isRunning,
                                    )
                                },
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 2.dp),
                            )
                        }
                    }
                },
            ) {
                Scaffold(
                    snackbarHost = { SnackbarHost(snackbarHostState) },
                    topBar = {
                        TopAppBar(
                            title = { Text(destination.label) },
                        )
                    },
                ) { padding ->
                    Box(modifier = Modifier.padding(padding).fillMaxSize()) {
                        content(Modifier.fillMaxSize())
                    }
                }
            }
        } else {
            Scaffold(
                snackbarHost = { SnackbarHost(snackbarHostState) },
                topBar = {
                    TopAppBar(
                        title = {
                            Column {
                                Text(
                                    "R50 RawBridge",
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.Bold,
                                )
                                Text(
                                    sessionSubtitle,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        },
                    )
                },
                bottomBar = {
                    if (!isMedium) {
                        NavigationBar {
                            RawBridgeDestination.entries.forEach { dest ->
                                NavigationBarItem(
                                    selected = destination == dest,
                                    onClick = { destination = dest },
                                    icon = {
                                        DestinationIcon(
                                            dest = dest,
                                            isQueueRunning = telemetry.isRunning,
                                        )
                                    },
                                    label = { Text(dest.label) },
                                )
                            }
                        }
                    }
                },
            ) { padding ->
                Row(modifier = Modifier.padding(padding).fillMaxSize()) {
                    if (isMedium) {
                        NavigationRail {
                            Spacer(Modifier.height(8.dp))
                            RawBridgeDestination.entries.forEach { dest ->
                                NavigationRailItem(
                                    selected = destination == dest,
                                    onClick = { destination = dest },
                                    icon = {
                                        DestinationIcon(
                                            dest = dest,
                                            isQueueRunning = telemetry.isRunning,
                                        )
                                    },
                                    label = { Text(dest.label) },
                                )
                            }
                        }
                    }
                    Box(modifier = Modifier.weight(1f).fillMaxHeight()) {
                        content(Modifier.fillMaxSize())
                    }
                }
            }
        }
    }
}

@Composable
private fun DestinationIcon(dest: RawBridgeDestination, isQueueRunning: Boolean) {
    if (dest == RawBridgeDestination.QUEUE && isQueueRunning) {
        BadgedBox(badge = { Badge() }) {
            Icon(dest.icon, contentDescription = dest.label)
        }
    } else {
        Icon(dest.icon, contentDescription = dest.label)
    }
}
