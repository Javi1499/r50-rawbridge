package com.rawbridge.r50.core.media

import com.rawbridge.r50.core.media.db.TransferRecordEntity
import com.rawbridge.r50.core.media.db.TransferStatus
import com.rawbridge.r50.core.media.dedup.TransferDeduplicator
import com.rawbridge.r50.core.ptpip.transport.CameraObject
import com.rawbridge.r50.core.ptpip.transport.MediaType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TransferDeduplicatorTest {

    private val deduplicator = TransferDeduplicator()

    private fun sampleObject(
        handle: Int = 1001,
        fileName: String = "IMG_4801.CR3",
        sizeBytes: Long = 28_000_000L,
        captureDateRaw: String = "20261220T111024",
    ) = CameraObject(
        handle = handle,
        storageId = 1,
        fileName = fileName,
        mediaType = MediaType.CR3,
        sizeBytes = sizeBytes,
        width = 6000,
        height = 4000,
        captureDateRaw = captureDateRaw,
        captureEpochMs = 1_700_000_000L,
        isProtectedOrFavorite = false,
        hasThumbnail = true,
    )

    private fun completedRecord(obj: CameraObject) = TransferRecordEntity(
        dedupKey = deduplicator.primaryKey(obj),
        secondaryFingerprint = deduplicator.secondaryFingerprint(obj),
        objectHandle = obj.handle,
        fileName = obj.fileName,
        mediaType = obj.mediaType.name,
        fileSizeBytes = obj.sizeBytes,
        captureDateRaw = obj.captureDateRaw,
        status = TransferStatus.COMPLETED.name,
    )

    @Test
    fun detectsExactPrimaryKeyDuplicate() {
        val obj = sampleObject()
        val records = listOf(completedRecord(obj))
        assertTrue(deduplicator.isAlreadyTransferred(obj, records))
    }

    @Test
    fun detectsDuplicateEvenIfCameraReassignsHandle() {
        val original = sampleObject(handle = 1001, fileName = "IMG_4801.CR3")
        val afterReboot = sampleObject(handle = 9999, fileName = "img_4801.cr3")
        val records = listOf(completedRecord(original))

        assertTrue(deduplicator.isAlreadyTransferred(afterReboot, records))
    }

    @Test
    fun doesNotFlagDifferentSizeOrFailedRecordAsDuplicate() {
        val original = sampleObject(handle = 1001, sizeBytes = 28_000_000L)
        val differentSize = sampleObject(handle = 1001, sizeBytes = 29_000_000L)
        val failedRecord = completedRecord(original).copy(status = TransferStatus.FAILED.name)

        assertFalse(deduplicator.isAlreadyTransferred(differentSize, listOf(completedRecord(original))))
        assertFalse(deduplicator.isAlreadyTransferred(original, listOf(failedRecord)))
    }

    @Test
    fun filterPendingReturnsOnlyUntransferredObjects() {
        val a = sampleObject(handle = 1, fileName = "IMG_0001.CR3")
        val b = sampleObject(handle = 2, fileName = "IMG_0002.CR3")
        val c = sampleObject(handle = 3, fileName = "IMG_0003.CR3")

        val pending = deduplicator.filterPending(
            objects = listOf(a, b, c),
            completedRecords = listOf(completedRecord(b)),
        )
        assertEquals(listOf(a, c), pending)
    }
}
