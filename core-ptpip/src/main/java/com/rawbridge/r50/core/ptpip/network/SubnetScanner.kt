package com.rawbridge.r50.core.ptpip.network

import com.rawbridge.r50.core.ptpip.protocol.PtpConstants
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import java.net.InetSocketAddress
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Fast bounded-concurrency TCP scanner that probes the active Wi-Fi /24 subnet
 * plus common Canon EOS camera AP gateway addresses on the configured PTP/IP port.
 */
@Singleton
class SubnetScanner @Inject constructor(
    private val networkManager: CameraNetworkManager,
) {
    fun scan(
        port: Int = PtpConstants.DEFAULT_PORT,
        timeoutMs: Int = 350,
    ): Flow<DiscoveredEndpoint> = channelFlow {
        val diagnostics = networkManager.inspectNetwork()
        val socketFactory = networkManager.activeSocketFactory()

        val candidates = linkedSetOf(
            "192.168.1.2",
            "192.168.0.1",
            "192.168.1.1",
        )
        diagnostics.subnetPrefix?.let { prefix ->
            for (hostSuffix in 1..254) {
                val ip = "$prefix.$hostSuffix"
                if (ip != diagnostics.wifiIpAddress) {
                    candidates += ip
                }
            }
        }

        val semaphore = Semaphore(permits = 24)
        coroutineScope {
            candidates.map { host ->
                async(Dispatchers.IO) {
                    semaphore.withPermit {
                        val endpoint = probeHost(socketFactory, host, port, timeoutMs)
                        if (endpoint != null) {
                            send(endpoint)
                        }
                    }
                }
            }.awaitAll()
        }
    }

    private suspend fun probeHost(
        socketFactory: javax.net.SocketFactory,
        host: String,
        port: Int,
        timeoutMs: Int,
    ): DiscoveredEndpoint? = withContext(Dispatchers.IO) {
        val startNs = System.nanoTime()
        return@withContext try {
            socketFactory.createSocket().use { socket ->
                socket.connect(InetSocketAddress(host, port), timeoutMs)
            }
            val latencyMs = ((System.nanoTime() - startNs) / 1_000_000L).coerceAtLeast(1L)
            DiscoveredEndpoint(host = host, port = port, latencyMs = latencyMs)
        } catch (_: Exception) {
            null
        }
    }
}
