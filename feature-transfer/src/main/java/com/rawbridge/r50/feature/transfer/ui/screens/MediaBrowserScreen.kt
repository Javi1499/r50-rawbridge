package com.rawbridge.r50.feature.transfer.ui.screens

import android.graphics.BitmapFactory
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.rememberTransformableState
import androidx.compose.foundation.gestures.transformable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.CloudDownload
import androidx.compose.material.icons.filled.OpenInFull
import androidx.compose.material.icons.filled.PhotoCamera
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material.icons.filled.SelectAll
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Star
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.rawbridge.r50.core.ptpip.transport.CameraObject
import com.rawbridge.r50.core.ptpip.transport.MediaType
import com.rawbridge.r50.feature.transfer.ui.BrowserFilterMode
import com.rawbridge.r50.feature.transfer.ui.BrowserItemUi
import com.rawbridge.r50.feature.transfer.ui.BrowserUiState
import com.rawbridge.r50.feature.transfer.ui.MediaDayGroup
import com.rawbridge.r50.feature.transfer.ui.MediaDayGrouper
import kotlinx.coroutines.delay

@Composable
fun MediaBrowserScreen(
    uiState: BrowserUiState,
    defaultLastN: Int,
    onRefresh: () -> Unit,
    onFilterChange: (BrowserFilterMode) -> Unit,
    onToggleFavorites: () -> Unit,
    onToggleJpg: () -> Unit,
    onToggleMp4: () -> Unit,
    onToggleSelect: (Int) -> Unit,
    onToggleSelectDay: (String) -> Unit,
    onSelectLastN: (Int) -> Unit,
    onSelectFavorites: () -> Unit,
    onSelectAllVisible: () -> Unit,
    onClearSelection: () -> Unit,
    onRequestThumbnail: (Int) -> Unit,
    onStartTransfer: () -> Unit,
    onTransferSingle: (CameraObject) -> Unit,
    onOpenSelectedInLightroom: (List<String>) -> Unit,
    modifier: Modifier = Modifier,
) {
    val haptic = LocalHapticFeedback.current
    var previewItemHandle by remember { mutableStateOf<Int?>(null) }

    BoxWithConstraints(modifier = modifier.fillMaxSize()) {
        val initialColumns = if (maxWidth >= 720.dp) 4 else 3
        var columns by remember(initialColumns) { mutableIntStateOf(initialColumns) }
        var showZoomBadge by remember { mutableStateOf(false) }

        LaunchedEffect(columns, showZoomBadge) {
            if (showZoomBadge) {
                delay(1_100L)
                showZoomBadge = false
            }
        }

        val totalVisibleBytes = remember(uiState.items) {
            uiState.items.sumOf { it.cameraObject.sizeBytes }
        }

        // Only consume multi-touch (2+ finger) pinch gestures so 1-finger vertical scrolling stays smooth.
        val pinchZoomModifier = Modifier.pointerInput(Unit) {
            awaitEachGesture {
                awaitFirstDown(requireUnconsumed = false)
                var accumulatedZoom = 1f
                var isPinching = false
                do {
                    val event = awaitPointerEvent()
                    val pressedCount = event.changes.count { it.pressed }
                    if (pressedCount >= 2) {
                        isPinching = true
                        val zoomChange = event.calculateZoom()
                        accumulatedZoom *= zoomChange
                        event.changes.forEach { it.consume() }

                        if (accumulatedZoom > 1.25f) {
                            if (columns > 1) {
                                columns--
                                showZoomBadge = true
                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            }
                            accumulatedZoom = 1f
                        } else if (accumulatedZoom < 0.78f) {
                            if (columns < 5) {
                                columns++
                                showZoomBadge = true
                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            }
                            accumulatedZoom = 1f
                        }
                    } else if (isPinching && pressedCount == 0) {
                        break
                    }
                } while (event.changes.any { it.pressed })
            }
        }

        Box(modifier = Modifier.fillMaxSize().then(pinchZoomModifier)) {
            Column(modifier = Modifier.fillMaxSize()) {
                // Sleek compact header
                Surface(tonalElevation = 2.dp, modifier = Modifier.fillMaxWidth()) {
                    Column(
                        modifier = Modifier.padding(top = 8.dp, bottom = 6.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 14.dp),
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    "${uiState.items.size} capturas",
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.Bold,
                                )
                                Text(
                                    if (uiState.items.isNotEmpty()) {
                                        "${uiState.dayGroups.size} día(s) • ${formatBytes(totalVisibleBytes)}"
                                    } else {
                                        "Pellizca para cambiar vista (1×1 a 5×5)"
                                    },
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }

                            // Zoom density pill (- / 3× / +)
                            Surface(
                                shape = RoundedCornerShape(20.dp),
                                color = MaterialTheme.colorScheme.surfaceContainerHighest,
                            ) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    IconButton(
                                        onClick = {
                                            if (columns < 5) {
                                                columns++
                                                showZoomBadge = true
                                            }
                                        },
                                        enabled = columns < 5,
                                        modifier = Modifier.size(34.dp),
                                    ) {
                                        Icon(
                                            Icons.Filled.Remove,
                                            contentDescription = "Alejar vista",
                                            modifier = Modifier.size(16.dp),
                                        )
                                    }
                                    Text(
                                        "${columns}×",
                                        style = MaterialTheme.typography.labelMedium,
                                        fontWeight = FontWeight.Bold,
                                        modifier = Modifier.padding(horizontal = 2.dp),
                                    )
                                    IconButton(
                                        onClick = {
                                            if (columns > 1) {
                                                columns--
                                                showZoomBadge = true
                                            }
                                        },
                                        enabled = columns > 1,
                                        modifier = Modifier.size(34.dp),
                                    ) {
                                        Icon(
                                            Icons.Filled.Add,
                                            contentDescription = "Acercar vista",
                                            modifier = Modifier.size(16.dp),
                                        )
                                    }
                                }
                            }

                            Spacer(Modifier.width(4.dp))
                            IconButton(onClick = onRefresh, modifier = Modifier.size(38.dp)) {
                                Icon(Icons.Filled.Refresh, contentDescription = "Actualizar lista")
                            }
                        }

                        // Single scrollable chip row for filters + quick selection
                        LazyRow(
                            contentPadding = PaddingValues(horizontal = 12.dp),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            BrowserFilterMode.entries.forEach { mode ->
                                item(key = "filter_${mode.name}") {
                                    FilterChip(
                                        selected = uiState.filterMode == mode,
                                        onClick = { onFilterChange(mode) },
                                        label = { Text(mode.label) },
                                    )
                                }
                            }
                            item(key = "filter_fav") {
                                FilterChip(
                                    selected = uiState.onlyFavorites,
                                    onClick = onToggleFavorites,
                                    label = { Text("Favoritos") },
                                    leadingIcon = {
                                        Icon(
                                            Icons.Filled.Star,
                                            contentDescription = null,
                                            modifier = Modifier.size(15.dp),
                                        )
                                    },
                                )
                            }
                            item(key = "filter_jpg") {
                                FilterChip(
                                    selected = uiState.includeJpg,
                                    onClick = onToggleJpg,
                                    label = { Text("JPG") },
                                )
                            }
                            item(key = "filter_mp4") {
                                FilterChip(
                                    selected = uiState.includeMp4,
                                    onClick = onToggleMp4,
                                    label = { Text("MP4") },
                                )
                            }
                            item(key = "quick_last_n") {
                                FilterChip(
                                    selected = false,
                                    onClick = { onSelectLastN(defaultLastN) },
                                    label = { Text("Últimos $defaultLastN") },
                                )
                            }
                            item(key = "quick_favs") {
                                FilterChip(
                                    selected = false,
                                    onClick = onSelectFavorites,
                                    label = { Text("Marcar ★") },
                                )
                            }
                            item(key = "quick_all") {
                                FilterChip(
                                    selected = false,
                                    onClick = onSelectAllVisible,
                                    label = { Text("Todo") },
                                    leadingIcon = {
                                        Icon(
                                            Icons.Filled.SelectAll,
                                            contentDescription = null,
                                            modifier = Modifier.size(15.dp),
                                        )
                                    },
                                )
                            }
                        }
                    }
                }

                if (uiState.isLoading) {
                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                }

                if (uiState.dayGroups.isEmpty() && !uiState.isLoading) {
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth()
                            .padding(24.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Icon(
                                Icons.Filled.PhotoCamera,
                                contentDescription = null,
                                modifier = Modifier.size(52.dp),
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            Text(
                                "Sin capturas para los filtros actuales",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.SemiBold,
                            )
                            Text(
                                "Conéctate a la R50 o inicia el servidor Mock en la pestaña Conexión.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                } else {
                    val spacing = when {
                        columns == 1 -> 12.dp
                        columns <= 3 -> 4.dp
                        else -> 2.dp
                    }
                    val horizontalPad = if (columns == 1) 12.dp else 4.dp
                    val bottomPad = if (uiState.selectedCount > 0) 96.dp else 16.dp

                    LazyVerticalGrid(
                        columns = GridCells.Fixed(columns),
                        contentPadding = PaddingValues(
                            start = horizontalPad,
                            end = horizontalPad,
                            top = 4.dp,
                            bottom = bottomPad,
                        ),
                        horizontalArrangement = Arrangement.spacedBy(spacing),
                        verticalArrangement = Arrangement.spacedBy(spacing),
                        modifier = Modifier.weight(1f),
                    ) {
                        uiState.dayGroups.forEach { group ->
                            item(
                                key = "header_${group.dayKey}",
                                span = { GridItemSpan(maxLineSpan) },
                            ) {
                                DayGroupHeader(
                                    group = group,
                                    onToggleSelectDay = { onToggleSelectDay(group.dayKey) },
                                )
                            }

                            items(
                                items = group.items,
                                key = { it.cameraObject.handle },
                            ) { item ->
                                GalleryMediaTile(
                                    item = item,
                                    columns = columns,
                                    onToggleSelect = { onToggleSelect(item.cameraObject.handle) },
                                    onOpenPreview = { previewItemHandle = item.cameraObject.handle },
                                    onRequestThumbnail = { onRequestThumbnail(item.cameraObject.handle) },
                                )
                            }
                        }
                    }
                }
            }

            // Floating zoom level pill
            AnimatedVisibility(
                visible = showZoomBadge,
                enter = fadeIn(),
                exit = fadeOut(),
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .padding(top = 112.dp),
            ) {
                Surface(
                    shape = RoundedCornerShape(20.dp),
                    color = MaterialTheme.colorScheme.scrim.copy(alpha = 0.85f),
                ) {
                    Text(
                        text = if (columns == 1) "Vista 1×1 (Detalle)" else "Vista ${columns}×${columns}",
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.Bold,
                        color = Color.White,
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp),
                    )
                }
            }

            // Floating bottom selection pill
            AnimatedVisibility(
                visible = uiState.selectedCount > 0,
                enter = slideInVertically { it } + fadeIn(),
                exit = slideOutVertically { it } + fadeOut(),
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(horizontal = 12.dp, vertical = 12.dp),
            ) {
                val selectedTransferredUris = uiState.items
                    .filter { it.isSelected && it.transferredUri != null }
                    .mapNotNull { it.transferredUri }

                Surface(
                    shape = RoundedCornerShape(24.dp),
                    tonalElevation = 8.dp,
                    shadowElevation = 10.dp,
                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        IconButton(
                            onClick = onClearSelection,
                            modifier = Modifier.size(34.dp),
                        ) {
                            Icon(Icons.Filled.Close, contentDescription = "Limpiar selección")
                        }
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                "${uiState.selectedCount} sel.",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Bold,
                            )
                            Text(
                                formatBytes(uiState.selectedTotalBytes),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        if (selectedTransferredUris.isNotEmpty()) {
                            OutlinedButton(
                                onClick = { onOpenSelectedInLightroom(selectedTransferredUris) },
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                            ) {
                                Icon(Icons.Filled.Share, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(4.dp))
                                Text("LR")
                            }
                        }
                        Button(
                            onClick = onStartTransfer,
                            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp),
                        ) {
                            Icon(Icons.Filled.CloudDownload, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Transferir")
                        }
                    }
                }
            }
        }
    }

    // Full-screen lightbox preview dialog
    val previewItem = previewItemHandle?.let { handle ->
        uiState.items.firstOrNull { it.cameraObject.handle == handle }
    }
    if (previewItem != null) {
        MediaLightboxDialog(
            item = previewItem,
            onDismiss = { previewItemHandle = null },
            onToggleSelect = { onToggleSelect(previewItem.cameraObject.handle) },
            onTransferNow = {
                onTransferSingle(previewItem.cameraObject)
                previewItemHandle = null
            },
            onRequestThumbnail = { onRequestThumbnail(previewItem.cameraObject.handle) },
        )
    }
}

@Composable
private fun DayGroupHeader(
    group: MediaDayGroup,
    onToggleSelectDay: () -> Unit,
) {
    val pillContainer = if (group.allSelected) {
        MaterialTheme.colorScheme.primary
    } else if (group.selectedCount > 0) {
        MaterialTheme.colorScheme.primaryContainer
    } else {
        MaterialTheme.colorScheme.surfaceContainerHigh
    }
    val pillContent = if (group.allSelected) {
        MaterialTheme.colorScheme.onPrimary
    } else if (group.selectedCount > 0) {
        MaterialTheme.colorScheme.onPrimaryContainer
    } else {
        MaterialTheme.colorScheme.onSurface
    }
    val pillLabel = when {
        group.allSelected -> "Todo el día"
        group.selectedCount > 0 -> "${group.selectedCount}/${group.items.size}"
        else -> "Seleccionar día"
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 8.dp, end = 6.dp, top = 12.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = group.displayLabel,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Bold,
            )
            Text(
                text = "${group.items.size} foto(s) • ${formatBytes(group.totalBytes)}",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Surface(
            onClick = onToggleSelectDay,
            shape = RoundedCornerShape(20.dp),
            color = pillContainer,
            border = if (group.allSelected) null else BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
            ) {
                Icon(
                    imageVector = if (group.allSelected) Icons.Filled.CheckCircle else Icons.Filled.SelectAll,
                    contentDescription = null,
                    tint = pillContent,
                    modifier = Modifier.size(15.dp),
                )
                Spacer(Modifier.width(5.dp))
                Text(
                    text = pillLabel,
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = pillContent,
                )
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun GalleryMediaTile(
    item: BrowserItemUi,
    columns: Int,
    onToggleSelect: () -> Unit,
    onOpenPreview: () -> Unit,
    onRequestThumbnail: () -> Unit,
) {
    val obj = item.cameraObject
    LaunchedEffect(obj.handle) {
        if (item.thumbnailBytes == null && (obj.mediaType == MediaType.CR3 || obj.mediaType == MediaType.JPG)) {
            onRequestThumbnail()
        }
    }

    val decodedBitmap = remember(item.thumbnailBytes) {
        item.thumbnailBytes?.let { bytes ->
            runCatching { BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.asImageBitmap() }
                .getOrNull()
        }
    }

    val scale by animateFloatAsState(
        targetValue = if (item.isSelected && columns >= 2) 0.93f else 1f,
        label = "tileScale",
    )
    val cornerRadius = when {
        columns == 1 -> 16.dp
        columns <= 3 -> 10.dp
        else -> 4.dp
    }
    val tileAspect = when {
        columns == 1 -> 4f / 3f
        columns == 2 -> 4f / 3f
        else -> 1f
    }

    val formatColor = when (obj.mediaType) {
        MediaType.CR3 -> Color(0xFFE53935)
        MediaType.JPG -> Color(0xFF00897B)
        MediaType.MP4 -> Color(0xFF8E24AA)
        MediaType.OTHER -> Color(0xFF546E7A)
    }

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
            .aspectRatio(tileAspect)
            .clip(RoundedCornerShape(cornerRadius))
            .background(MaterialTheme.colorScheme.surfaceContainerHighest)
            .then(
                if (item.isSelected) {
                    Modifier.border(
                        width = if (columns == 1) 3.dp else 2.5.dp,
                        color = MaterialTheme.colorScheme.primary,
                        shape = RoundedCornerShape(cornerRadius),
                    )
                } else {
                    Modifier
                },
            )
            .combinedClickable(
                onClick = onToggleSelect,
                onLongClick = onOpenPreview,
            ),
    ) {
        if (decodedBitmap != null) {
            Image(
                bitmap = decodedBitmap,
                contentDescription = obj.fileName,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
        } else {
            // Clean placeholder when embedded JPEG thumbnail isn't exposed.
            Column(
                modifier = Modifier.align(Alignment.Center).padding(4.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text(
                    text = if (obj.mediaType == MediaType.CR3) "CR3" else obj.mediaType.name,
                    style = if (columns == 1) {
                        MaterialTheme.typography.headlineMedium
                    } else if (columns <= 3) {
                        MaterialTheme.typography.titleMedium
                    } else {
                        MaterialTheme.typography.labelMedium
                    },
                    fontWeight = FontWeight.ExtraBold,
                    color = formatColor.copy(alpha = 0.9f),
                )
                if (columns <= 2) {
                    Text(
                        text = if (obj.mediaType == MediaType.CR3) "RAW 14-bit" else "Sin miniatura",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }

        // Bottom dark scrim for legible metadata
        if (columns <= 3) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(if (columns == 1) 76.dp else 44.dp)
                    .align(Alignment.BottomCenter)
                    .background(
                        Brush.verticalGradient(
                            colors = listOf(Color.Transparent, Color.Black.copy(alpha = 0.80f)),
                        ),
                    ),
            )
        }

        // Top-left format badge (hidden in ultra-dense 5-col view to stay clean)
        if (columns <= 4) {
            Surface(
                shape = RoundedCornerShape(5.dp),
                color = formatColor.copy(alpha = 0.92f),
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .padding(if (columns == 1) 10.dp else 4.dp),
            ) {
                Text(
                    text = obj.mediaType.name,
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.Bold,
                    color = Color.White,
                    modifier = Modifier.padding(horizontal = if (columns == 1) 8.dp else 5.dp, vertical = 1.dp),
                )
            }
        }

        // Top-right selection circle + expand icon (for 1-2 col views)
        Row(
            modifier = Modifier
                .align(Alignment.TopEnd)
                .padding(if (columns == 1) 10.dp else 4.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (columns <= 2) {
                Surface(
                    onClick = onOpenPreview,
                    shape = CircleShape,
                    color = Color.Black.copy(alpha = 0.55f),
                    modifier = Modifier.size(if (columns == 1) 34.dp else 26.dp),
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            Icons.Filled.OpenInFull,
                            contentDescription = "Ampliar",
                            tint = Color.White,
                            modifier = Modifier.size(if (columns == 1) 18.dp else 14.dp),
                        )
                    }
                }
            }
            if (obj.isProtectedOrFavorite && columns <= 3) {
                Icon(
                    Icons.Filled.Star,
                    contentDescription = "Favorito",
                    tint = Color(0xFFFFC107),
                    modifier = Modifier.size(if (columns == 1) 22.dp else 15.dp),
                )
            }
            if (item.isTransferred && !item.isSelected) {
                Icon(
                    Icons.Filled.CheckCircle,
                    contentDescription = "Transferido",
                    tint = Color(0xFF4FC3F7),
                    modifier = Modifier.size(if (columns == 1) 22.dp else 16.dp),
                )
            }
            if (item.isSelected) {
                Surface(
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(if (columns == 1) 26.dp else 20.dp),
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            Icons.Filled.Check,
                            contentDescription = "Seleccionado",
                            tint = MaterialTheme.colorScheme.onPrimary,
                            modifier = Modifier.size(if (columns == 1) 16.dp else 13.dp),
                        )
                    }
                }
            }
        }

        // Bottom info overlay
        if (columns == 1) {
            val timeStr = MediaDayGrouper.formatCaptureTime(obj.captureDateRaw)
            Row(
                modifier = Modifier
                    .align(Alignment.BottomStart)
                    .fillMaxWidth()
                    .padding(12.dp),
                verticalAlignment = Alignment.Bottom,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        obj.fileName,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                        color = Color.White,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        buildString {
                            append(formatBytes(obj.sizeBytes))
                            if (obj.width > 0 && obj.height > 0) append(" • ${obj.width}×${obj.height}")
                            if (timeStr.isNotEmpty()) append(" • $timeStr")
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = Color.White.copy(alpha = 0.85f),
                    )
                }
                if (item.isTransferred) {
                    Text(
                        "✓ Guardado",
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Bold,
                        color = Color(0xFF4FC3F7),
                    )
                }
            }
        } else if (columns <= 3) {
            Column(
                modifier = Modifier
                    .align(Alignment.BottomStart)
                    .fillMaxWidth()
                    .padding(horizontal = 5.dp, vertical = 4.dp),
            ) {
                Text(
                    text = if (columns == 2) obj.fileName else obj.fileName.substringBeforeLast('.'),
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = Color.White,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = formatBytes(obj.sizeBytes),
                    style = MaterialTheme.typography.labelSmall,
                    color = Color.White.copy(alpha = 0.80f),
                    maxLines = 1,
                )
            }
        }
    }
}

@Composable
private fun MediaLightboxDialog(
    item: BrowserItemUi,
    onDismiss: () -> Unit,
    onToggleSelect: () -> Unit,
    onTransferNow: () -> Unit,
    onRequestThumbnail: () -> Unit,
) {
    val obj = item.cameraObject
    LaunchedEffect(obj.handle) {
        if (item.thumbnailBytes == null) onRequestThumbnail()
    }

    val decodedBitmap = remember(item.thumbnailBytes) {
        item.thumbnailBytes?.let { bytes ->
            runCatching { BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.asImageBitmap() }
                .getOrNull()
        }
    }

    var scale by remember { mutableFloatStateOf(1f) }
    var offset by remember { mutableStateOf(Offset.Zero) }
    val transformState = rememberTransformableState { zoomChange, panChange, _ ->
        val nextScale = (scale * zoomChange).coerceIn(1f, 5f)
        scale = nextScale
        offset = if (nextScale > 1f) offset + panChange else Offset.Zero
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black),
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .transformable(transformState)
                    .graphicsLayer {
                        scaleX = scale
                        scaleY = scale
                        translationX = offset.x
                        translationY = offset.y
                    },
                contentAlignment = Alignment.Center,
            ) {
                if (decodedBitmap != null) {
                    Image(
                        bitmap = decodedBitmap,
                        contentDescription = obj.fileName,
                        contentScale = ContentScale.Fit,
                        modifier = Modifier.fillMaxSize(),
                    )
                } else {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(
                            text = if (obj.mediaType == MediaType.CR3) ".CR3 RAW" else obj.mediaType.name,
                            style = MaterialTheme.typography.headlineLarge,
                            fontWeight = FontWeight.ExtraBold,
                            color = Color(0xFF4FC3F7),
                        )
                        Spacer(Modifier.height(6.dp))
                        Text(
                            text = "La cámara no expuso vista previa JPEG",
                            style = MaterialTheme.typography.bodyMedium,
                            color = Color.White.copy(alpha = 0.7f),
                        )
                    }
                }
            }

            // Top bar
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .align(Alignment.TopCenter)
                    .background(
                        Brush.verticalGradient(listOf(Color.Black.copy(alpha = 0.75f), Color.Transparent)),
                    )
                    .padding(horizontal = 12.dp, vertical = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton(onClick = onDismiss) {
                    Icon(Icons.Filled.Close, contentDescription = "Cerrar", tint = Color.White)
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        obj.fileName,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = Color.White,
                    )
                    Text(
                        "${obj.mediaType.name} • ${formatBytes(obj.sizeBytes)} • ${obj.width}×${obj.height}",
                        style = MaterialTheme.typography.bodySmall,
                        color = Color.White.copy(alpha = 0.8f),
                    )
                }
            }

            // Bottom action bar
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .align(Alignment.BottomCenter)
                    .background(
                        Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = 0.88f))),
                    )
                    .padding(horizontal = 16.dp, vertical = 20.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                OutlinedButton(
                    onClick = onToggleSelect,
                    modifier = Modifier.weight(1f),
                ) {
                    Icon(
                        if (item.isSelected) Icons.Filled.CheckCircle else Icons.Filled.Check,
                        contentDescription = null,
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(if (item.isSelected) "Seleccionada" else "Seleccionar")
                }
                Button(
                    onClick = onTransferNow,
                    modifier = Modifier.weight(1f),
                ) {
                    Icon(Icons.Filled.CloudDownload, contentDescription = null)
                    Spacer(Modifier.width(6.dp))
                    Text("Transferir")
                }
            }
        }
    }
}
