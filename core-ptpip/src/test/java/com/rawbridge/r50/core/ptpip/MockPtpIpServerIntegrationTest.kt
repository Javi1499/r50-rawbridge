package com.rawbridge.r50.core.ptpip

import com.rawbridge.r50.core.ptpip.mock.MockPtpIpServer
import com.rawbridge.r50.core.ptpip.transport.ConnectionConfig
import com.rawbridge.r50.core.ptpip.transport.MediaType
import com.rawbridge.r50.core.ptpip.transport.MediaTypeFilter
import com.rawbridge.r50.core.ptpip.transport.PtpIpClientTransport
import com.rawbridge.r50.core.ptpip.transport.PtpLogBuffer
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.ByteArrayOutputStream

class MockPtpIpServerIntegrationTest {

    private lateinit var server: MockPtpIpServer
    private lateinit var transport: PtpIpClientTransport
    private var port: Int = -1

    @Before
    fun setUp() {
        server = MockPtpIpServer()
        port = server.start(preferredPort = 0)
        transport = PtpIpClientTransport(logBuffer = PtpLogBuffer())
    }

    @After
    fun tearDown() {
        runBlocking { transport.disconnect() }
        server.stop()
    }

    @Test
    fun connectsListsCr3DownloadsAndVerifiesHeaderAndSha() = runBlocking {
        val config = ConnectionConfig(
            host = "127.0.0.1",
            port = port,
            useMockServer = true,
            enableCanonEosExtensions = true,
        )
        val info = transport.connect(config).getOrThrow()
        assertTrue(info.canonExtensionsActive)
        assertTrue(info.friendlyName.contains("R50"))

        val latency = transport.pingLatency().getOrThrow()
        assertTrue(latency >= 1L)

        // Ensure event-channel probe leaves the command channel intact for subsequent listing
        val cr3List = transport.listObjects(MediaTypeFilter.CR3_ONLY).getOrThrow()
        assertEquals(8, cr3List.size)
        assertTrue(cr3List.all { it.mediaType == MediaType.CR3 })

        // Verify second consecutive probe + listing still works cleanly
        assertTrue(transport.pingLatency().getOrThrow() >= 1L)
        val allList = transport.listObjects(MediaTypeFilter.ALL).getOrThrow()
        assertEquals(12, allList.size)

        val sample = cr3List.first()
        val out = ByteArrayOutputStream()
        val verification = transport.downloadObject(
            handle = sample.handle,
            expectedSize = sample.sizeBytes,
        ) { buf, len, _ ->
            out.write(buf, 0, len)
        }.getOrThrow()

        val bytes = out.toByteArray()
        assertEquals(sample.sizeBytes, verification.bytesReceived)
        assertEquals(sample.sizeBytes, bytes.size.toLong())
        assertEquals(64, verification.sha256Hex.length)

        // Verify ISO BMFF 'ftypcrx ' signature present in simulated CR3 files
        val magic = String(bytes.copyOfRange(4, 12), Charsets.US_ASCII)
        assertEquals("ftypcrx ", magic)

        val thumb = transport.fetchThumbnail(cr3List.first { it.hasThumbnail }.handle).getOrThrow()
        assertNotNull(thumb)
        assertTrue(thumb!!.isNotEmpty())
    }

    @Test
    fun partialObjectFallbackDownloadsExactFile() = runBlocking {
        val config = ConnectionConfig(
            host = "127.0.0.1",
            port = port,
            useMockServer = true,
            usePartialObjectFallback = true,
            chunkSizeBytes = 32 * 1024,
        )
        transport.connect(config).getOrThrow()
        val sample = transport.listObjects(MediaTypeFilter.CR3_ONLY).getOrThrow().first()

        val out = ByteArrayOutputStream()
        val verification = transport.downloadObject(
            handle = sample.handle,
            expectedSize = sample.sizeBytes,
        ) { buf, len, _ ->
            out.write(buf, 0, len)
        }.getOrThrow()

        assertEquals(sample.sizeBytes, out.size().toLong())
        assertEquals(sample.sizeBytes, verification.bytesReceived)
    }

    @Test
    fun faultInjectionFailsFirstAttemptThenSucceeds() = runBlocking {
        server.failFirstDownloadAttempts = 1
        transport.connect(
            ConnectionConfig(host = "127.0.0.1", port = port, useMockServer = true),
        ).getOrThrow()

        val sample = transport.listObjects(MediaTypeFilter.CR3_ONLY).getOrThrow().first()

        val firstAttempt = transport.downloadObject(sample.handle, sample.sizeBytes) { _, _, _ -> }
        assertTrue(firstAttempt.isFailure)

        val secondAttempt = transport.downloadObject(sample.handle, sample.sizeBytes) { _, _, _ -> }
        assertTrue(secondAttempt.isSuccess)
    }
}
