package com.rawbridge.r50.core.media.dedup

import com.rawbridge.r50.core.media.db.TransferRecordEntity
import com.rawbridge.r50.core.media.db.TransferStatus
import com.rawbridge.r50.core.ptpip.transport.CameraObject
import java.util.Locale
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Pure Kotlin deduplication strategy preventing accidental re-downloads of RAW files.
 *
 * Primary identity combines `objectHandle + sizeBytes + captureDateRaw`.
 * Secondary fingerprint combines `fileName + sizeBytes + captureDateRaw` so deduplication still
 * works if the camera reassigns PTP object handles after a power cycle or card re-insertion.
 */
@Singleton
class TransferDeduplicator @Inject constructor() {

    fun primaryKey(objectHandle: Int, sizeBytes: Long, captureDateRaw: String): String =
        "$objectHandle:$sizeBytes:$captureDateRaw"

    fun primaryKey(obj: CameraObject): String =
        primaryKey(obj.handle, obj.sizeBytes, obj.captureDateRaw)

    fun secondaryFingerprint(fileName: String, sizeBytes: Long, captureDateRaw: String): String =
        "${fileName.trim().uppercase(Locale.ROOT)}:$sizeBytes:$captureDateRaw"

    fun secondaryFingerprint(obj: CameraObject): String =
        secondaryFingerprint(obj.fileName, obj.sizeBytes, obj.captureDateRaw)

    fun isAlreadyTransferred(
        obj: CameraObject,
        completedKeys: Set<String>,
        completedFingerprints: Set<String>,
    ): Boolean {
        val primary = primaryKey(obj)
        if (primary in completedKeys) return true
        val secondary = secondaryFingerprint(obj)
        return secondary in completedFingerprints
    }

    fun isAlreadyTransferred(
        obj: CameraObject,
        completedRecords: List<TransferRecordEntity>,
    ): Boolean {
        val completedOnly = completedRecords.filter { it.status == TransferStatus.COMPLETED.name }
        val keys = completedOnly.mapTo(HashSet()) { it.dedupKey }
        val fingerprints = completedOnly.mapTo(HashSet()) { it.secondaryFingerprint }
        return isAlreadyTransferred(obj, keys, fingerprints)
    }

    fun filterPending(
        objects: List<CameraObject>,
        completedRecords: List<TransferRecordEntity>,
    ): List<CameraObject> {
        val completedOnly = completedRecords.filter { it.status == TransferStatus.COMPLETED.name }
        val keys = completedOnly.mapTo(HashSet()) { it.dedupKey }
        val fingerprints = completedOnly.mapTo(HashSet()) { it.secondaryFingerprint }
        return objects.filterNot { isAlreadyTransferred(it, keys, fingerprints) }
    }
}
