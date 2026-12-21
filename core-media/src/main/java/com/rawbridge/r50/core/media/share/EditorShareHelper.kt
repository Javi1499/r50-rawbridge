package com.rawbridge.r50.core.media.share

import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import androidx.core.content.FileProvider
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Builds Android share / edit intents targeting Adobe Lightroom Mobile or system chooser,
 * plus FileProvider export intents for diagnostic logs.
 */
@Singleton
class EditorShareHelper @Inject constructor() {

    fun isLightroomInstalled(context: Context): Boolean = try {
        context.packageManager.getPackageInfo(LIGHTROOM_PACKAGE, 0)
        true
    } catch (_: PackageManager.NameNotFoundException) {
        false
    }

    fun buildOpenInLightroomOrShareIntent(
        context: Context,
        uris: List<Uri>,
        mimeType: String = "image/x-canon-cr3",
        preferLightroom: Boolean = true,
    ): Intent {
        require(uris.isNotEmpty()) { "At least one URI is required to share" }

        val baseIntent = if (uris.size == 1) {
            Intent(Intent.ACTION_SEND).apply {
                type = mimeType
                putExtra(Intent.EXTRA_STREAM, uris.first())
                clipData = ClipData.newRawUri("RAW", uris.first())
            }
        } else {
            Intent(Intent.ACTION_SEND_MULTIPLE).apply {
                type = mimeType
                putParcelableArrayListExtra(Intent.EXTRA_STREAM, ArrayList(uris))
                val clip = ClipData.newRawUri("RAW", uris.first())
                for (i in 1 until uris.size) {
                    clip.addItem(ClipData.Item(uris[i]))
                }
                clipData = clip
            }
        }
        baseIntent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)

        if (preferLightroom && isLightroomInstalled(context)) {
            baseIntent.setPackage(LIGHTROOM_PACKAGE)
            return baseIntent
        }

        return Intent.createChooser(baseIntent, "Abrir o compartir RAW")
    }

    fun exportLogFileAndShareIntent(
        context: Context,
        logText: String,
        fileProviderAuthority: String,
    ): Intent {
        val logDir = File(context.cacheDir, "logs").apply { mkdirs() }
        val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
        val logFile = File(logDir, "r50_rawbridge_ptpip_$stamp.log")
        logFile.writeText(logText)

        val uri = FileProvider.getUriForFile(context, fileProviderAuthority, logFile)
        val shareIntent = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_STREAM, uri)
            putExtra(Intent.EXTRA_SUBJECT, "R50 RawBridge PTP/IP Log ($stamp)")
            clipData = ClipData.newRawUri("PTP/IP Log", uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        return Intent.createChooser(shareIntent, "Exportar log PTP/IP")
    }

    companion object {
        const val LIGHTROOM_PACKAGE: String = "com.adobe.lrmobile"
    }
}
