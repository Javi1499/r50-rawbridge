package com.rawbridge.r50.core.media.storage

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Environment
import android.provider.MediaStore
import androidx.documentfile.provider.DocumentFile
import com.rawbridge.r50.core.ptpip.transport.MediaType
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Atomic file writer targeting `Pictures/CanonR50/RAW` (or `Movies/CanonR50` for `.MP4`)
 * via Scoped Storage / MediaStore with `IS_PENDING`.
 *
 * Incoming bytes are always staged to a private temporary `.part` file first. Only after
 * size verification succeeds is the file streamed into MediaStore with `IS_PENDING = 1`
 * and flipped to `IS_PENDING = 0` atomically, guaranteeing zero corrupt `.CR3` files on drop.
 */
@Singleton
class MediaStoreRawFileWriter @Inject constructor(
    @ApplicationContext private val context: Context,
) : RawFileWriter {

    private val stagingDir: File by lazy {
        File(context.cacheDir, "rawbridge_tmp").apply { mkdirs() }
    }

    override suspend fun openSession(
        fileName: String,
        mediaType: MediaType,
        expectedSize: Long,
    ): AtomicWriteSession = withContext(Dispatchers.IO) {
        val sanitized = fileName.replace(Regex("[^A-Za-z0-9._-]"), "_")
        val tempFile = File(stagingDir, "${sanitized}.${UUID.randomUUID()}.part")
        val out = BufferedOutputStream(FileOutputStream(tempFile), 128 * 1024)
        SessionImpl(
            context = context,
            tempFile = tempFile,
            outputStream = out,
            displayName = sanitized,
            mediaType = mediaType,
            expectedSize = expectedSize,
        )
    }

    private class SessionImpl(
        private val context: Context,
        private val tempFile: File,
        private val outputStream: BufferedOutputStream,
        private val displayName: String,
        private val mediaType: MediaType,
        private val expectedSize: Long,
    ) : AtomicWriteSession {

        @Volatile
        private var closed = false

        override suspend fun writeChunk(buffer: ByteArray, length: Int) = withContext(Dispatchers.IO) {
            if (closed) throw IOException("AtomicWriteSession already closed")
            outputStream.write(buffer, 0, length)
        }

        override suspend fun commit(
            verifiedSha256: String,
            workingFolderUri: String?,
        ): SavedMediaResult = withContext(Dispatchers.IO) {
            if (closed) throw IOException("AtomicWriteSession already closed")
            closed = true

            var pendingUri: Uri? = null
            try {
                outputStream.flush()
                outputStream.close()

                val actualSize = tempFile.length()
                if (expectedSize > 0L && actualSize != expectedSize) {
                    throw IOException(
                        "Staged file size mismatch for $displayName: actual=$actualSize expected=$expectedSize",
                    )
                }

                pendingUri = insertPendingMediaStoreItem(displayName, mediaType)
                val resolver = context.contentResolver

                resolver.openOutputStream(pendingUri, "w")?.use { target ->
                    FileInputStream(tempFile).use { source ->
                        source.copyTo(target, bufferSize = 128 * 1024)
                    }
                    target.flush()
                } ?: throw IOException("Unable to open MediaStore OutputStream for $pendingUri")

                val publishValues = ContentValues().apply {
                    put(MediaStore.MediaColumns.IS_PENDING, 0)
                }
                resolver.update(pendingUri, publishValues, null, null)

                val workingCopy = workingFolderUri?.let { folderStr ->
                    runCatching { copyToWorkingFolder(folderStr, tempFile, displayName, mediaType) }
                        .getOrNull()
                }

                SavedMediaResult(
                    mediaStoreUri = pendingUri.toString(),
                    workingCopyUri = workingCopy,
                    bytesWritten = actualSize,
                    sha256 = verifiedSha256,
                )
            } catch (e: Exception) {
                pendingUri?.let { uri ->
                    runCatching { context.contentResolver.delete(uri, null, null) }
                }
                throw e
            } finally {
                runCatching { outputStream.close() }
                tempFile.delete()
            }
        }

        override suspend fun abort() {
            withContext(Dispatchers.IO) {
                if (closed) return@withContext
                closed = true
                runCatching { outputStream.close() }
                runCatching { tempFile.delete() }
            }
        }

        private fun insertPendingMediaStoreItem(name: String, type: MediaType): Uri {
            val resolver = context.contentResolver
            val isVideo = type == MediaType.MP4

            data class InsertCandidate(
                val collection: Uri,
                val relativePath: String,
                val mimeType: String,
            )

            val candidates = when {
                isVideo -> listOf(
                    InsertCandidate(
                        collection = MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY),
                        relativePath = "${Environment.DIRECTORY_MOVIES}/CanonR50",
                        mimeType = type.mimeType,
                    ),
                )

                type == MediaType.JPG -> listOf(
                    InsertCandidate(
                        collection = MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY),
                        relativePath = "${Environment.DIRECTORY_PICTURES}/CanonR50/RAW",
                        mimeType = type.mimeType,
                    ),
                )

                else -> listOf(
                    // 1. Standard Pictures collection (accepted on some Android builds/OEMs).
                    InsertCandidate(
                        collection = MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY),
                        relativePath = "${Environment.DIRECTORY_PICTURES}/CanonR50/RAW",
                        mimeType = type.mimeType,
                    ),
                    // 2. Samsung One UI / Android 14–16 MediaStore.Downloads fallback (no permissions needed).
                    InsertCandidate(
                        collection = MediaStore.Downloads.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY),
                        relativePath = "${Environment.DIRECTORY_DOWNLOADS}/CanonR50/RAW",
                        mimeType = type.mimeType,
                    ),
                    InsertCandidate(
                        collection = MediaStore.Downloads.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY),
                        relativePath = "${Environment.DIRECTORY_DOWNLOADS}/CanonR50/RAW",
                        mimeType = "application/octet-stream",
                    ),
                    // 3. Final fallback: MediaStore.Files under Documents.
                    InsertCandidate(
                        collection = MediaStore.Files.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY),
                        relativePath = "${Environment.DIRECTORY_DOCUMENTS}/CanonR50/RAW",
                        mimeType = "application/octet-stream",
                    ),
                )
            }

            var lastError: Exception? = null
            for (candidate in candidates) {
                val values = ContentValues().apply {
                    put(MediaStore.MediaColumns.DISPLAY_NAME, name)
                    put(MediaStore.MediaColumns.MIME_TYPE, candidate.mimeType)
                    put(MediaStore.MediaColumns.RELATIVE_PATH, candidate.relativePath)
                    put(MediaStore.MediaColumns.IS_PENDING, 1)
                }
                try {
                    val inserted = resolver.insert(candidate.collection, values)
                    if (inserted != null) return inserted
                } catch (e: IllegalArgumentException) {
                    lastError = e
                }
            }
            throw IOException(
                "MediaStore rechazó guardar $name (${lastError?.message ?: "null URI"})",
                lastError,
            )
        }

        private fun copyToWorkingFolder(
            treeUriString: String,
            sourceFile: File,
            name: String,
            type: MediaType,
        ): String? {
            val treeUri = Uri.parse(treeUriString)
            val folder = DocumentFile.fromTreeUri(context, treeUri) ?: return null
            if (!folder.canWrite()) return null
            folder.findFile(name)?.delete()
            val targetDoc = folder.createFile(type.mimeType, name) ?: return null
            context.contentResolver.openOutputStream(targetDoc.uri, "w")?.use { out ->
                FileInputStream(sourceFile).use { input ->
                    input.copyTo(out, bufferSize = 128 * 1024)
                }
                out.flush()
            } ?: return null
            return targetDoc.uri.toString()
        }
    }
}
