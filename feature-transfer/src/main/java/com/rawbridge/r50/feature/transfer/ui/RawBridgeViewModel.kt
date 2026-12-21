package com.rawbridge.r50.feature.transfer.ui

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.util.LruCache
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.rawbridge.r50.core.media.db.TransferRecordDao
import com.rawbridge.r50.core.media.db.TransferRecordEntity
import com.rawbridge.r50.core.media.db.TransferStatus
import com.rawbridge.r50.core.media.dedup.TransferDeduplicator
import com.rawbridge.r50.core.media.share.EditorShareHelper
import com.rawbridge.r50.core.ptpip.mock.MockPtpIpServer
import com.rawbridge.r50.core.ptpip.network.CameraNetworkManager
import com.rawbridge.r50.core.ptpip.network.DiscoveredEndpoint
import com.rawbridge.r50.core.ptpip.network.NetworkDiagnostics
import com.rawbridge.r50.core.ptpip.network.SubnetScanner
import com.rawbridge.r50.core.ptpip.transport.CameraObject
import com.rawbridge.r50.core.ptpip.transport.CameraTransport
import com.rawbridge.r50.core.ptpip.transport.ConnectionConfig
import com.rawbridge.r50.core.ptpip.transport.MediaType
import com.rawbridge.r50.core.ptpip.transport.MediaTypeFilter
import com.rawbridge.r50.core.ptpip.transport.PtpLogEntry
import com.rawbridge.r50.core.ptpip.transport.TransportSessionState
import com.rawbridge.r50.feature.transfer.engine.TransferQueueEngine
import com.rawbridge.r50.feature.transfer.engine.TransferTelemetry
import com.rawbridge.r50.feature.transfer.service.TransferForegroundService
import com.rawbridge.r50.feature.transfer.settings.AppSettings
import com.rawbridge.r50.feature.transfer.settings.AppSettingsStore
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import javax.inject.Inject

enum class BrowserFilterMode(val label: String) {
    ALL("Todos"),
    CR3_ONLY("Solo CR3"),
    PENDING("Pendientes"),
    TRANSFERRED("Ya transferidos"),
}

data class BrowserItemUi(
    val cameraObject: CameraObject,
    val dedupKey: String,
    val isTransferred: Boolean,
    val transferredUri: String?,
    val isSelected: Boolean,
    val thumbnailBytes: ByteArray?,
)

data class ConnectionUiState(
    val sessionState: TransportSessionState = TransportSessionState.Disconnected,
    val networkDiagnostics: NetworkDiagnostics = NetworkDiagnostics(),
    val isScanning: Boolean = false,
    val discoveredEndpoints: List<DiscoveredEndpoint> = emptyList(),
    val isMockRunning: Boolean = false,
    val mockBoundPort: Int = -1,
    val isBindingWifi: Boolean = false,
)

data class BrowserUiState(
    val isLoading: Boolean = false,
    val filterMode: BrowserFilterMode = BrowserFilterMode.ALL,
    val onlyFavorites: Boolean = false,
    val includeJpg: Boolean = true,
    val includeMp4: Boolean = true,
    val items: List<BrowserItemUi> = emptyList(),
    val dayGroups: List<MediaDayGroup> = emptyList(),
    val selectedCount: Int = 0,
    val selectedTotalBytes: Long = 0L,
    val totalCatalogCount: Int = 0,
)

@HiltViewModel
class RawBridgeViewModel @Inject constructor(
    @ApplicationContext private val appContext: Context,
    private val transport: CameraTransport,
    private val mockServer: MockPtpIpServer,
    private val networkManager: CameraNetworkManager,
    private val subnetScanner: SubnetScanner,
    private val recordDao: TransferRecordDao,
    private val deduplicator: TransferDeduplicator,
    private val queueEngine: TransferQueueEngine,
    private val settingsStore: AppSettingsStore,
    private val editorShareHelper: EditorShareHelper,
) : ViewModel() {

    val settings: StateFlow<AppSettings> = settingsStore.settingsFlow.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = AppSettings(),
    )

    val transferHistory: StateFlow<List<TransferRecordEntity>> = recordDao.observeAll().stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = emptyList(),
    )

    val queueTelemetry: StateFlow<TransferTelemetry> = queueEngine.telemetry
    val protocolLogs: StateFlow<List<PtpLogEntry>> = transport.logs

    private val _toastMessages = MutableSharedFlow<String>(extraBufferCapacity = 8)
    val toastMessages: SharedFlow<String> = _toastMessages.asSharedFlow()

    private val _connectionState = MutableStateFlow(ConnectionUiState())
    val connectionUiState: StateFlow<ConnectionUiState> = _connectionState.asStateFlow()

    private val _rawCatalog = MutableStateFlow<List<CameraObject>>(emptyList())
    private val _selectedHandles = MutableStateFlow<Set<Int>>(emptySet())
    private val _filterMode = MutableStateFlow(BrowserFilterMode.ALL)
    private val _onlyFavorites = MutableStateFlow(false)
    private val _includeJpg = MutableStateFlow(true)
    private val _includeMp4 = MutableStateFlow(true)
    private val _isLoadingCatalog = MutableStateFlow(false)
    private val _thumbnailVersion = MutableStateFlow(0)

    // Memory-bounded thumbnail cache (max ~6 MiB of decoded JPEG byte arrays).
    private val thumbnailCache = object : LruCache<Int, ByteArray>(6 * 1024 * 1024) {
        override fun sizeOf(key: Int, value: ByteArray): Int = value.size.coerceAtLeast(1)
    }
    private val inFlightThumbnails = mutableSetOf<Int>()

    private var scanJob: Job? = null

    private data class BrowserFilters(
        val mode: BrowserFilterMode,
        val onlyFavorites: Boolean,
        val includeJpg: Boolean,
        val includeMp4: Boolean,
        val isLoading: Boolean,
    )

    val browserUiState: StateFlow<BrowserUiState> = combine(
        _rawCatalog,
        transferHistory,
        _selectedHandles,
        combine(_filterMode, _onlyFavorites, _includeJpg, _includeMp4, _isLoadingCatalog) { mode, fav, jpg, mp4, loading ->
            BrowserFilters(mode, fav, jpg, mp4, loading)
        },
        _thumbnailVersion,
    ) { catalog, history, selected, filters, _ ->
        val completed = history.filter { it.status == TransferStatus.COMPLETED.name }
        val completedByKey = completed.associateBy { it.dedupKey }
        val completedByFp = completed.associateBy { it.secondaryFingerprint }

        val mapped = catalog.mapNotNull { obj ->
            val typeAllowed = when (obj.mediaType) {
                MediaType.CR3 -> true
                MediaType.JPG -> filters.includeJpg
                MediaType.MP4 -> filters.includeMp4
                MediaType.OTHER -> false
            }
            if (!typeAllowed) return@mapNotNull null

            val key = deduplicator.primaryKey(obj)
            val fp = deduplicator.secondaryFingerprint(obj)
            val record = completedByKey[key] ?: completedByFp[fp]
            val transferred = record != null

            val filterMatch = when (filters.mode) {
                BrowserFilterMode.ALL -> true
                BrowserFilterMode.CR3_ONLY -> obj.mediaType == MediaType.CR3
                BrowserFilterMode.PENDING -> !transferred
                BrowserFilterMode.TRANSFERRED -> transferred
            }
            if (!filterMatch) return@mapNotNull null
            if (filters.onlyFavorites && !obj.isProtectedOrFavorite) return@mapNotNull null

            BrowserItemUi(
                cameraObject = obj,
                dedupKey = key,
                isTransferred = transferred,
                transferredUri = record?.mediaStoreUri?.takeIf { it.isNotBlank() },
                isSelected = obj.handle in selected,
                thumbnailBytes = thumbnailCache.get(obj.handle)?.takeIf { it.isNotEmpty() },
            )
        }

        val dayGroups = MediaDayGrouper.groupByDay(mapped)
        val selectedItems = mapped.filter { it.isSelected }

        BrowserUiState(
            isLoading = filters.isLoading,
            filterMode = filters.mode,
            onlyFavorites = filters.onlyFavorites,
            includeJpg = filters.includeJpg,
            includeMp4 = filters.includeMp4,
            items = mapped,
            dayGroups = dayGroups,
            selectedCount = selectedItems.size,
            selectedTotalBytes = selectedItems.sumOf { it.cameraObject.sizeBytes },
            totalCatalogCount = catalog.size,
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = BrowserUiState(),
    )

    init {
        refreshNetworkDiagnostics()
        viewModelScope.launch {
            transport.sessionState.collect { session ->
                _connectionState.update { it.copy(sessionState = session) }
            }
        }
    }

    fun refreshNetworkDiagnostics() {
        val diag = networkManager.inspectNetwork()
        _connectionState.update {
            it.copy(
                networkDiagnostics = diag,
                isMockRunning = mockServer.isRunning,
                mockBoundPort = mockServer.boundPort,
            )
        }
    }

    fun bindToCameraWifi(ssid: String, passphrase: String) {
        if (ssid.isBlank()) {
            _toastMessages.tryEmit("Ingresa el SSID del AP Wi-Fi de la R50.")
            return
        }
        viewModelScope.launch {
            settingsStore.setCameraWifiSsid(ssid)
        }
        _connectionState.update { it.copy(isBindingWifi = true) }
        networkManager.requestCameraWifiNetwork(
            ssid = ssid,
            passphrase = passphrase.ifBlank { null },
        ) { result ->
            _connectionState.update {
                it.copy(
                    isBindingWifi = false,
                    networkDiagnostics = networkManager.inspectNetwork(),
                )
            }
            result.onSuccess {
                _toastMessages.tryEmit("Vinculado al Wi-Fi '$ssid' sin desviación por datos móviles.")
            }.onFailure { err ->
                _toastMessages.tryEmit(err.message ?: "Error al vincular Wi-Fi")
            }
        }
    }

    fun startSubnetScan() {
        scanJob?.cancel()
        val port = settings.value.port
        _connectionState.update { it.copy(isScanning = true, discoveredEndpoints = emptyList()) }
        scanJob = viewModelScope.launch {
            try {
                subnetScanner.scan(port = port).collect { endpoint ->
                    _connectionState.update { state ->
                        val updated = (state.discoveredEndpoints + endpoint)
                            .distinctBy { "${it.host}:${it.port}" }
                            .sortedBy { it.latencyMs }
                        state.copy(discoveredEndpoints = updated)
                    }
                }
            } finally {
                _connectionState.update { it.copy(isScanning = false) }
            }
        }
    }

    fun stopSubnetScan() {
        scanJob?.cancel()
        scanJob = null
        _connectionState.update { it.copy(isScanning = false) }
    }

    fun updateEndpoint(host: String, port: Int) {
        viewModelScope.launch {
            settingsStore.updateEndpoint(host, port)
        }
    }

    fun connectToCamera(hostOverride: String? = null, portOverride: Int? = null) {
        val current = settings.value
        val host = hostOverride?.trim().takeUnless { it.isNullOrBlank() } ?: current.host
        val port = portOverride ?: current.port
        viewModelScope.launch {
            settingsStore.setUseMockServer(false)
            settingsStore.updateEndpoint(host, port)
            val result = transport.connect(
                ConnectionConfig(
                    host = host,
                    port = port,
                    useMockServer = false,
                    enableCanonEosExtensions = current.enableCanonEosExtensions,
                    usePartialObjectFallback = current.usePartialObjectFallback,
                ),
            )
            result.onSuccess {
                _toastMessages.tryEmit("Conectado a ${it.friendlyName} (${it.endpoint})")
                refreshCatalog()
            }.onFailure { err ->
                _toastMessages.tryEmit("Error PTP/IP: ${err.message}")
            }
        }
    }

    fun connectToMockServer() {
        val current = settings.value
        viewModelScope.launch {
            mockServer.failFirstDownloadAttempts = if (current.mockFailOnce) 1 else 0
            mockServer.resetFaultCounter()
            val port = mockServer.start(preferredPort = 15741)
            settingsStore.setUseMockServer(true)
            _connectionState.update {
                it.copy(isMockRunning = true, mockBoundPort = port)
            }
            val result = transport.connect(
                ConnectionConfig(
                    host = "127.0.0.1",
                    port = port,
                    useMockServer = true,
                    enableCanonEosExtensions = current.enableCanonEosExtensions,
                    usePartialObjectFallback = current.usePartialObjectFallback,
                ),
            )
            result.onSuccess {
                _toastMessages.tryEmit("Conectado al servidor Mock R50 en 127.0.0.1:$port")
                refreshCatalog()
            }.onFailure { err ->
                _toastMessages.tryEmit("Error al conectar Mock: ${err.message}")
            }
        }
    }

    fun reconnectClean() {
        val current = settings.value
        viewModelScope.launch {
            transport.disconnect()
            if (current.useMockServer) {
                connectToMockServer()
            } else {
                connectToCamera(current.host, current.port)
            }
        }
    }

    fun disconnect() {
        viewModelScope.launch {
            transport.disconnect()
            if (mockServer.isRunning) {
                mockServer.stop()
                _connectionState.update { it.copy(isMockRunning = false, mockBoundPort = -1) }
            }
            _rawCatalog.value = emptyList()
            _selectedHandles.value = emptySet()
            thumbnailCache.evictAll()
            _toastMessages.tryEmit("Sesión PTP/IP cerrada")
        }
    }

    fun pingLatency() {
        viewModelScope.launch {
            transport.pingLatency().onSuccess { ms ->
                _toastMessages.tryEmit("Latencia PTP/IP: ${ms} ms")
            }.onFailure { err ->
                _toastMessages.tryEmit("Ping falló: ${err.message}")
            }
        }
    }

    fun refreshCatalog() {
        viewModelScope.launch {
            _isLoadingCatalog.value = true
            try {
                val result = transport.listObjects(MediaTypeFilter.ALL)
                result.onSuccess { list ->
                    _rawCatalog.value = list
                    _selectedHandles.update { existing ->
                        val valid = list.mapTo(HashSet()) { it.handle }
                        existing.intersect(valid)
                    }
                    // Pre-fetch thumbnails for the first batch asynchronously.
                    list.take(24)
                        .filter { it.mediaType == MediaType.CR3 || it.mediaType == MediaType.JPG }
                        .forEach { requestThumbnail(it.handle) }
                }.onFailure { err ->
                    _toastMessages.tryEmit("No se pudo listar objetos: ${err.message}")
                }
            } finally {
                _isLoadingCatalog.value = false
            }
        }
    }

    fun requestThumbnail(handle: Int) {
        if (thumbnailCache.get(handle) != null) return
        val shouldFetch = synchronized(inFlightThumbnails) { inFlightThumbnails.add(handle) }
        if (!shouldFetch) return

        viewModelScope.launch {
            try {
                val result = transport.fetchThumbnail(handle)
                val bytes = result.getOrNull()
                if (bytes != null && bytes.isNotEmpty()) {
                    thumbnailCache.put(handle, bytes)
                    _thumbnailVersion.update { it + 1 }
                } else {
                    // Cache empty sentinel to avoid retrying unavailable thumbnails endlessly.
                    thumbnailCache.put(handle, ByteArray(0))
                }
            } finally {
                synchronized(inFlightThumbnails) { inFlightThumbnails.remove(handle) }
            }
        }
    }

    fun setFilterMode(mode: BrowserFilterMode) {
        _filterMode.value = mode
    }

    fun toggleOnlyFavorites() {
        _onlyFavorites.update { !it }
    }

    fun toggleIncludeJpg() {
        _includeJpg.update { !it }
    }

    fun toggleIncludeMp4() {
        _includeMp4.update { !it }
    }

    fun toggleSelect(handle: Int) {
        _selectedHandles.update { current ->
            if (handle in current) current - handle else current + handle
        }
    }

    fun toggleSelectDay(dayKey: String) {
        val group = browserUiState.value.dayGroups.firstOrNull { it.dayKey == dayKey } ?: return
        _selectedHandles.update { current ->
            MediaDayGrouper.computeDayToggleSelection(current, group.items)
        }
    }

    fun transferSingleObject(cameraObject: CameraObject) {
        viewModelScope.launch {
            val enqueued = queueEngine.enqueue(
                objects = listOf(cameraObject),
                workingFolderUri = settings.value.workingFolderUri,
            )
            if (enqueued > 0) {
                TransferForegroundService.start(appContext)
                _toastMessages.tryEmit("${cameraObject.fileName} agregado a la cola.")
            } else {
                _toastMessages.tryEmit("${cameraObject.fileName} ya fue transferido.")
            }
        }
    }

    fun selectAllVisible() {
        val visible = browserUiState.value.items.map { it.cameraObject.handle }.toSet()
        _selectedHandles.value = visible
    }

    fun selectLastN(n: Int = settings.value.defaultLastN) {
        val visible = browserUiState.value.items.take(n.coerceAtLeast(1))
        _selectedHandles.value = visible.map { it.cameraObject.handle }.toSet()
    }

    fun selectFavorites() {
        val favs = browserUiState.value.items
            .filter { it.cameraObject.isProtectedOrFavorite }
            .map { it.cameraObject.handle }
            .toSet()
        _selectedHandles.value = favs
        if (favs.isEmpty()) {
            _toastMessages.tryEmit("No hay archivos marcados/protegidos en la vista actual.")
        }
    }

    fun clearSelection() {
        _selectedHandles.value = emptySet()
    }

    fun startSelectedTransfer() {
        val selected = browserUiState.value.items
            .filter { it.isSelected }
            .map { it.cameraObject }
        if (selected.isEmpty()) {
            _toastMessages.tryEmit("Selecciona al menos un archivo para transferir.")
            return
        }
        viewModelScope.launch {
            val enqueued = queueEngine.enqueue(
                objects = selected,
                workingFolderUri = settings.value.workingFolderUri,
            )
            if (enqueued > 0) {
                TransferForegroundService.start(appContext)
                _selectedHandles.value = emptySet()
                _toastMessages.tryEmit("$enqueued archivo(s) en cola de transferencia.")
            } else {
                _toastMessages.tryEmit("Todos los seleccionados ya fueron transferidos.")
            }
        }
    }

    fun pauseQueue() = queueEngine.pause()
    fun resumeQueue() = queueEngine.resume()
    fun cancelQueue() = queueEngine.cancelAll()

    fun retryRecord(record: TransferRecordEntity) {
        viewModelScope.launch {
            queueEngine.retryRecord(record, settings.value.workingFolderUri)
            TransferForegroundService.start(appContext)
        }
    }

    fun clearHistory() {
        viewModelScope.launch {
            recordDao.clearHistory()
            _toastMessages.tryEmit("Historial limpio.")
        }
    }

    fun openInLightroomOrShare(context: Context, uriStrings: List<String>, mimeType: String = "image/x-canon-cr3") {
        val uris = uriStrings.filter { it.isNotBlank() }.map { Uri.parse(it) }
        if (uris.isEmpty()) {
            _toastMessages.tryEmit("No hay archivos transferidos listos para compartir.")
            return
        }
        runCatching {
            val intent = editorShareHelper.buildOpenInLightroomOrShareIntent(
                context = context,
                uris = uris,
                mimeType = mimeType,
                preferLightroom = settings.value.preferLightroom,
            ).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
        }.onFailure { err ->
            _toastMessages.tryEmit("No se pudo abrir editor: ${err.message}")
        }
    }

    fun clearLogs() = transport.clearLogs()

    fun exportLogs(context: Context, fileProviderAuthority: String) {
        val logText = transport.exportLogs()
        runCatching {
            val intent = editorShareHelper.exportLogFileAndShareIntent(
                context = context,
                logText = logText,
                fileProviderAuthority = fileProviderAuthority,
            ).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
        }.onFailure { err ->
            _toastMessages.tryEmit("Error exportando log: ${err.message}")
        }
    }

    fun setCanonEosExtensions(enabled: Boolean) {
        viewModelScope.launch { settingsStore.setCanonEosExtensions(enabled) }
    }

    fun setPartialObjectFallback(enabled: Boolean) {
        viewModelScope.launch { settingsStore.setPartialObjectFallback(enabled) }
    }

    fun setMockFailOnce(enabled: Boolean) {
        mockServer.failFirstDownloadAttempts = if (enabled) 1 else 0
        viewModelScope.launch { settingsStore.setMockFailOnce(enabled) }
    }

    fun setDefaultLastN(count: Int) {
        viewModelScope.launch { settingsStore.setDefaultLastN(count) }
    }

    fun setWorkingFolderUri(uri: Uri?) {
        uri?.let {
            runCatching {
                appContext.contentResolver.takePersistableUriPermission(
                    it,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION,
                )
            }
        }
        viewModelScope.launch { settingsStore.setWorkingFolderUri(uri?.toString()) }
    }

    fun setPreferLightroom(prefer: Boolean) {
        viewModelScope.launch { settingsStore.setPreferLightroom(prefer) }
    }

    override fun onCleared() {
        scanJob?.cancel()
        mockServer.stop()
        networkManager.releaseCameraNetwork()
        super.onCleared()
    }
}
