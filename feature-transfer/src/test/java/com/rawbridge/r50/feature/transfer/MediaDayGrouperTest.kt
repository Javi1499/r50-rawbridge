package com.rawbridge.r50.feature.transfer

import com.rawbridge.r50.core.ptpip.transport.CameraObject
import com.rawbridge.r50.core.ptpip.transport.MediaType
import com.rawbridge.r50.feature.transfer.ui.BrowserItemUi
import com.rawbridge.r50.feature.transfer.ui.MediaDayGrouper
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Calendar
import java.util.Locale

class MediaDayGrouperTest {

    private fun item(
        handle: Int,
        name: String,
        captureDateRaw: String,
        sizeBytes: Long = 30_000_000L,
        isSelected: Boolean = false,
    ) = BrowserItemUi(
        cameraObject = CameraObject(
            handle = handle,
            storageId = 1,
            fileName = name,
            mediaType = MediaType.CR3,
            sizeBytes = sizeBytes,
            width = 6000,
            height = 4000,
            captureDateRaw = captureDateRaw,
            captureEpochMs = CameraObject.parsePtpCaptureDateMs(captureDateRaw),
            isProtectedOrFavorite = false,
            hasThumbnail = true,
        ),
        dedupKey = "$handle:$sizeBytes:$captureDateRaw",
        isTransferred = false,
        transferredUri = null,
        isSelected = isSelected,
        thumbnailBytes = null,
    )

    @Test
    fun groupsCapturesByDayNewestFirstWithFriendlyLabels() {
        val now = Calendar.getInstance().apply {
            set(2026, Calendar.DECEMBER, 20, 12, 30, 0)
        }.timeInMillis

        val items = listOf(
            item(1, "IMG_0201.CR3", "20261220T101500", sizeBytes = 35L),
            item(2, "IMG_0202.CR3", "20261220T102000", sizeBytes = 25L, isSelected = true),
            item(3, "IMG_0199.CR3", "20261219T180500", sizeBytes = 40L),
            item(4, "IMG_0150.CR3", "20261210T090000", sizeBytes = 20L),
            item(5, "IMG_NO_DATE.CR3", "", sizeBytes = 10L),
        )

        val groups = MediaDayGrouper.groupByDay(items, nowEpochMs = now, locale = Locale("es", "MX"))

        assertEquals(listOf("2026-12-20", "2026-12-19", "2026-12-10", "unknown"), groups.map { it.dayKey })
        assertEquals("Hoy", groups[0].displayLabel)
        assertEquals(60L, groups[0].totalBytes)
        assertEquals(1, groups[0].selectedCount)
        assertFalse(groups[0].allSelected)

        assertEquals("Ayer", groups[1].displayLabel)
        assertEquals(40L, groups[1].totalBytes)
        assertEquals("Sin fecha", groups[3].displayLabel)
    }

    @Test
    fun toggleDaySelectionSelectsAllThenDeselectsAll() {
        val dayItems = listOf(
            item(10, "IMG_0010.CR3", "20261220T100000"),
            item(11, "IMG_0011.CR3", "20261220T100100"),
        )

        val afterFirstTap = MediaDayGrouper.computeDayToggleSelection(setOf(99, 10), dayItems)
        assertEquals(setOf(99, 10, 11), afterFirstTap)

        val afterSecondTap = MediaDayGrouper.computeDayToggleSelection(afterFirstTap, dayItems)
        assertEquals(setOf(99), afterSecondTap)
    }
}
