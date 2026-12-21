package com.rawbridge.r50.feature.transfer.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import com.rawbridge.r50.feature.transfer.engine.TransferQueueEngine
import com.rawbridge.r50.feature.transfer.engine.TransferTelemetry
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import java.util.Locale
import javax.inject.Inject

/**
 * Foreground Service (`dataSync`) keeping high-throughput RAW transfers alive when the
 * Samsung Galaxy S24 Ultra screen dims or the user switches apps (e.g., into Lightroom).
 */
@AndroidEntryPoint
class TransferForegroundService : Service() {

    @Inject
    lateinit var queueEngine: TransferQueueEngine

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var observerJob: Job? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        ensureNotificationChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_PAUSE -> {
                queueEngine.pause()
                updateNotification(queueEngine.telemetry.value)
                return START_NOT_STICKY
            }

            ACTION_RESUME -> {
                queueEngine.resume()
                updateNotification(queueEngine.telemetry.value)
                return START_NOT_STICKY
            }

            ACTION_CANCEL -> {
                queueEngine.cancelAll()
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
                return START_NOT_STICKY
            }
        }

        val initialNotification = buildNotification(queueEngine.telemetry.value)
        val serviceType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
        } else {
            0
        }
        ServiceCompat.startForeground(this, NOTIFICATION_ID, initialNotification, serviceType)

        if (observerJob == null) {
            observerJob = serviceScope.launch {
                var sawRunning = false
                queueEngine.telemetry.collect { telemetry ->
                    if (telemetry.isRunning) {
                        sawRunning = true
                        updateNotification(telemetry)
                    } else if (sawRunning) {
                        stopForeground(STOP_FOREGROUND_REMOVE)
                        stopSelf()
                    }
                }
            }
        }

        return START_NOT_STICKY
    }

    override fun onTimeout(startId: Int, fgsType: Int) {
        // Android 15/16 enforces dataSync foreground runtime limits; pause cleanly before exit.
        queueEngine.pause()
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onDestroy() {
        observerJob?.cancel()
        serviceScope.cancel()
        super.onDestroy()
    }

    private fun ensureNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            val channel = NotificationChannel(
                CHANNEL_ID,
                "Transferencias RAW R50",
                NotificationManager.IMPORTANCE_LOW,
            ).apply {
                description = "Progreso de descarga PTP/IP desde Canon EOS R50"
                setShowBadge(false)
            }
            manager.createNotificationChannel(channel)
        }
    }

    private fun updateNotification(telemetry: TransferTelemetry) {
        val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        manager.notify(NOTIFICATION_ID, buildNotification(telemetry))
    }

    private fun buildNotification(telemetry: TransferTelemetry): Notification {
        val title = when {
            telemetry.isPaused -> "Transferencia en pausa"
            telemetry.activeFileName != null ->
                "Transfiriendo ${telemetry.activeFileName}"
            else -> "Preparando cola RAW…"
        }

        val percent = (telemetry.activeProgressFraction * 100f).toInt().coerceIn(0, 100)
        val speedText = String.format(Locale.US, "%.1f MB/s", telemetry.speedMBps)
        val etaText = telemetry.etaSeconds?.let { "ETA ${it}s" } ?: "ETA --"
        val countText = if (telemetry.overallTotalCount > 0) {
            "${telemetry.overallCompletedCount}/${telemetry.overallTotalCount}"
        } else {
            ""
        }
        val content = listOf(countText, speedText, etaText)
            .filter { it.isNotBlank() }
            .joinToString(" • ")

        val pauseOrResumeIntent = Intent(this, TransferForegroundService::class.java).apply {
            action = if (telemetry.isPaused) ACTION_RESUME else ACTION_PAUSE
        }
        val pauseOrResumePending = PendingIntent.getService(
            this,
            if (telemetry.isPaused) 101 else 102,
            pauseOrResumeIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        val cancelIntent = Intent(this, TransferForegroundService::class.java).apply {
            action = ACTION_CANCEL
        }
        val cancelPending = PendingIntent.getService(
            this,
            103,
            cancelIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        val launchIntent = packageManager.getLaunchIntentForPackage(packageName)
        val contentPending = launchIntent?.let {
            PendingIntent.getActivity(
                this,
                100,
                it,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
        }

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentTitle(title)
            .setContentText(content)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setProgress(100, percent, telemetry.activeTotalBytes <= 0L)
            .setContentIntent(contentPending)
            .addAction(
                0,
                if (telemetry.isPaused) "Reanudar" else "Pausar",
                pauseOrResumePending,
            )
            .addAction(0, "Cancelar", cancelPending)
            .build()
    }

    companion object {
        const val CHANNEL_ID = "rawbridge_transfer_channel"
        const val NOTIFICATION_ID = 4501
        const val ACTION_START = "com.rawbridge.r50.action.START_TRANSFER"
        const val ACTION_PAUSE = "com.rawbridge.r50.action.PAUSE_TRANSFER"
        const val ACTION_RESUME = "com.rawbridge.r50.action.RESUME_TRANSFER"
        const val ACTION_CANCEL = "com.rawbridge.r50.action.CANCEL_TRANSFER"

        fun start(context: Context) {
            val intent = Intent(context, TransferForegroundService::class.java).apply {
                action = ACTION_START
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.startForegroundService(intent)
            } else {
                context.startService(intent)
            }
        }
    }
}
