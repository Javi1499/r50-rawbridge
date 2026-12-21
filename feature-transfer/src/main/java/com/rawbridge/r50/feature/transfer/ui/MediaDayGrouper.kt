package com.rawbridge.r50.feature.transfer.ui

import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

data class MediaDayGroup(
    val dayKey: String,
    val displayLabel: String,
    val items: List<BrowserItemUi>,
    val totalBytes: Long,
    val selectedCount: Int,
    val allSelected: Boolean,
)

/**
 * Pure Kotlin helper that groups camera captures by calendar day and handles 1-tap
 * select-all / deselect-all toggling for an entire day.
 */
object MediaDayGrouper {

    const val UNKNOWN_DAY_KEY = "unknown"

    fun groupByDay(
        items: List<BrowserItemUi>,
        nowEpochMs: Long = System.currentTimeMillis(),
        locale: Locale = Locale("es", "MX"),
    ): List<MediaDayGroup> {
        if (items.isEmpty()) return emptyList()

        val grouped = LinkedHashMap<String, MutableList<BrowserItemUi>>()
        for (item in items) {
            val key = extractDayKey(
                captureDateRaw = item.cameraObject.captureDateRaw,
                captureEpochMs = item.cameraObject.captureEpochMs,
            )
            grouped.getOrPut(key) { mutableListOf() }.add(item)
        }

        val todayKey = formatDayKey(nowEpochMs)
        val yesterdayKey = formatDayKey(
            Calendar.getInstance().apply {
                timeInMillis = nowEpochMs
                add(Calendar.DAY_OF_YEAR, -1)
            }.timeInMillis,
        )

        val sortedKeys = grouped.keys.sortedWith { a, b ->
            when {
                a == b -> 0
                a == UNKNOWN_DAY_KEY -> 1
                b == UNKNOWN_DAY_KEY -> -1
                else -> b.compareTo(a) // newest day first
            }
        }

        return sortedKeys.map { key ->
            val dayItems = grouped.getValue(key)
            val selectedCount = dayItems.count { it.isSelected }
            MediaDayGroup(
                dayKey = key,
                displayLabel = formatDisplayLabel(key, todayKey, yesterdayKey, locale),
                items = dayItems,
                totalBytes = dayItems.sumOf { it.cameraObject.sizeBytes },
                selectedCount = selectedCount,
                allSelected = dayItems.isNotEmpty() && selectedCount == dayItems.size,
            )
        }
    }

    fun computeDayToggleSelection(
        currentSelected: Set<Int>,
        dayItems: List<BrowserItemUi>,
    ): Set<Int> {
        if (dayItems.isEmpty()) return currentSelected
        val handles = dayItems.mapTo(HashSet()) { it.cameraObject.handle }
        val allSelected = handles.all { it in currentSelected }
        return if (allSelected) {
            currentSelected - handles
        } else {
            currentSelected + handles
        }
    }

    fun extractDayKey(captureDateRaw: String, captureEpochMs: Long): String {
        val trimmed = captureDateRaw.trim()
        if (trimmed.length >= 8 && trimmed.substring(0, 8).all { it.isDigit() }) {
            val y = trimmed.substring(0, 4)
            val m = trimmed.substring(4, 6)
            val d = trimmed.substring(6, 8)
            return "$y-$m-$d"
        }
        if (captureEpochMs > 0L) {
            return formatDayKey(captureEpochMs)
        }
        return UNKNOWN_DAY_KEY
    }

    fun formatCaptureTime(captureDateRaw: String): String {
        val trimmed = captureDateRaw.trim()
        if (trimmed.length >= 13 && trimmed[8] == 'T') {
            val hh = trimmed.substring(9, 11)
            val mm = trimmed.substring(11, 13)
            return "$hh:$mm"
        }
        return ""
    }

    private fun formatDayKey(epochMs: Long): String =
        SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date(epochMs))

    private fun formatDisplayLabel(
        dayKey: String,
        todayKey: String,
        yesterdayKey: String,
        locale: Locale,
    ): String = when (dayKey) {
        UNKNOWN_DAY_KEY -> "Sin fecha"
        todayKey -> "Hoy"
        yesterdayKey -> "Ayer"
        else -> runCatching {
            val date = SimpleDateFormat("yyyy-MM-dd", Locale.US).parse(dayKey)
            if (date != null) {
                val formatted = SimpleDateFormat("EEE, d MMM yyyy", locale).format(date)
                formatted.replaceFirstChar { ch ->
                    if (ch.isLowerCase()) ch.titlecase(locale) else ch.toString()
                }
            } else {
                dayKey
            }
        }.getOrDefault(dayKey)
    }
}
