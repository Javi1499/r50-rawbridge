package com.rawbridge.r50.core.ptpip.transport

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.atomic.AtomicLong
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Memory-bounded ring buffer for PTP/IP packet traces and diagnostic events.
 */
@Singleton
class PtpLogBuffer @Inject constructor() {
    private val maxEntries: Int = 500
    private val idGenerator = AtomicLong(1L)
    private val lock = Any()
    private val entriesDeque = ArrayDeque<PtpLogEntry>(maxEntries)
    private val _entries = MutableStateFlow<List<PtpLogEntry>>(emptyList())

    val entries: StateFlow<List<PtpLogEntry>> = _entries.asStateFlow()

    fun append(
        direction: PtpLogDirection,
        packetType: String,
        summary: String,
        hexPreview: String = "",
    ) {
        val entry = PtpLogEntry(
            id = idGenerator.getAndIncrement(),
            timestampMs = System.currentTimeMillis(),
            direction = direction,
            packetType = packetType,
            summary = summary,
            hexPreview = hexPreview,
        )
        synchronized(lock) {
            if (entriesDeque.size >= maxEntries) {
                entriesDeque.removeFirst()
            }
            entriesDeque.addLast(entry)
            _entries.value = entriesDeque.toList()
        }
    }

    fun clear() {
        synchronized(lock) {
            entriesDeque.clear()
            _entries.value = emptyList()
        }
    }

    fun exportAsText(): String {
        val formatter = SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS", Locale.US)
        val snapshot = synchronized(lock) { entriesDeque.toList() }
        return buildString(snapshot.size * 96) {
            appendLine("=== R50 RawBridge PTP/IP Diagnostic Log ===")
            appendLine("Entries: ${snapshot.size}")
            appendLine("Exported: ${formatter.format(Date())}")
            appendLine("-------------------------------------------")
            snapshot.forEach { entry ->
                append(formatter.format(Date(entry.timestampMs)))
                append(" [").append(entry.direction.name).append("] ")
                append(entry.packetType).append(" | ").append(entry.summary)
                if (entry.hexPreview.isNotBlank()) {
                    append(" | HEX: ").append(entry.hexPreview)
                }
                appendLine()
            }
        }
    }
}
