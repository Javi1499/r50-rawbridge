package com.rawbridge.r50.feature.transfer.ui.screens

import java.util.Locale

internal fun formatBytes(bytes: Long): String = when {
    bytes >= 1_073_741_824L -> String.format(Locale.US, "%.2f GB", bytes / 1_073_741_824.0)
    bytes >= 1_048_576L -> String.format(Locale.US, "%.1f MB", bytes / 1_048_576.0)
    bytes >= 1024L -> String.format(Locale.US, "%.0f KB", bytes / 1024.0)
    else -> "$bytes B"
}

internal fun formatEta(etaSeconds: Long?): String {
    if (etaSeconds == null || etaSeconds < 0L) return "--"
    val mins = etaSeconds / 60L
    val secs = etaSeconds % 60L
    return if (mins > 0L) "${mins}m ${secs}s" else "${secs}s"
}
