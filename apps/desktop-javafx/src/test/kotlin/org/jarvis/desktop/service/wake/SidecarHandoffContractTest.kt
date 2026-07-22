package org.jarvis.desktop.service.wake

import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test

/**
 * Coverage for the microphone HAND-OFF contract additions: the [OkHttpWakeSidecarClient]
 * `POST /release-microphone` + `GET /audio-state` round-trips, and the [SidecarWakeProvider]
 * SSE parse of the new `micReleased` / `releaseToken` / `eventId` fields on `WAKE_DETECTED`.
 */
class SidecarHandoffContractTest {

    private lateinit var server: MockWebServer
    private lateinit var client: OkHttpWakeSidecarClient

    @BeforeEach
    fun setup() {
        server = MockWebServer()
        server.start()
        client = OkHttpWakeSidecarClient(server.url("/").toString().trimEnd('/'))
    }

    @AfterEach
    fun tearDown() {
        server.shutdown()
    }

    @Test
    fun `releaseMicrophone parses the sidecar confirmation`() {
        server.enqueue(
            MockResponse().setBody(
                """{"success":true,"state":"MIC_RELEASED","streamOpen":false,
                    "deviceId":"hw:3,0","deviceName":"T1: USB Audio (hw:3,0)",
                    "releaseToken":"rel-abc-123","releasedAt":"2026-07-22T10:00:00Z","releaseDurationMs":42}"""
            ).addHeader("Content-Type", "application/json")
        )

        val result = client.releaseMicrophone()

        assertNotNull(result)
        assertTrue(result!!.success)
        assertEquals("MIC_RELEASED", result.state)
        assertFalse(result.streamOpen, "the sidecar CLOSED its stream")
        assertEquals("rel-abc-123", result.releaseToken)
        assertEquals(42L, result.releaseDurationMs)
    }

    @Test
    fun `audioState parses ground-truth ownership`() {
        server.enqueue(
            MockResponse().setBody(
                """{"state":"LISTENING","streamOpen":true,"deviceId":"hw:3,0",
                    "releaseToken":null,"listening":true}"""
            ).addHeader("Content-Type", "application/json")
        )

        val state = client.audioState()

        assertNotNull(state)
        assertEquals("LISTENING", state!!.state)
        assertTrue(state.streamOpen)
        assertTrue(state.listening)
    }

    @Test
    fun `audioState returns null on transport error without throwing`() {
        server.enqueue(MockResponse().setResponseCode(500))
        assertNull(client.audioState())
    }

    @Test
    fun `WAKE_DETECTED SSE carries the hand-off micReleased releaseToken and eventId`() {
        val sidecar = FakeWakeSidecarClient()
        val provider = OpenWakeWordProvider(http = sidecar)
        val events = mutableListOf<WakeEvent>()

        provider.start(WakeWordConfig()) { events += it }
        sidecar.emit(
            """{"type":"WAKE_DETECTED","eventId":"evt-9","model":"hey_jarvis","score":0.93,
                "micReleased":true,"releaseToken":"rel-xyz","deviceId":"T1: USB Audio (hw:3,0)"}"""
        )

        assertEquals(1, events.size)
        val e = events.single()
        assertTrue(e.micReleased, "sidecar released the mic")
        assertEquals("rel-xyz", e.releaseToken)
        assertEquals("evt-9", e.eventId)
        assertEquals("T1: USB Audio (hw:3,0)", e.device, "deviceId is mapped onto device")
        assertEquals("T1: USB Audio (hw:3,0)", e.deviceId)
    }

    @Test
    fun `a legacy WAKE_DETECTED without hand-off fields defaults to not-released`() {
        val sidecar = FakeWakeSidecarClient()
        val provider = OpenWakeWordProvider(http = sidecar)
        val events = mutableListOf<WakeEvent>()

        provider.start(WakeWordConfig()) { events += it }
        sidecar.emit("""{"event":"WAKE_DETECTED","model":"hey_jarvis","score":0.8,"device":"mic0"}""")

        val e = events.single()
        assertFalse(e.micReleased, "no hand-off fields → micReleased defaults false (gate will reject)")
        assertNull(e.releaseToken)
    }
}
