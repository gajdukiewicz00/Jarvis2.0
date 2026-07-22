package org.jarvis.desktop.e2e.smarthomedevices

import javafx.scene.Node
import javafx.scene.control.Label
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.jarvis.desktop.e2e.E2eFx
import org.jarvis.desktop.ui.tabs.DevicesTab
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * Honesty guard for the Smart Home device list.
 *
 * The shipped backend serves a hardcoded seed catalog dispatched over a `mock`
 * (local simulation) or unacknowledged `mqtt` transport. This test drives the
 * REAL [DevicesTab] widget against a [MockWebServer] returning a mock device, an
 * offline device and one genuinely-live device, then asserts the visible status
 * pills reflect reality: a mock/offline device is NEVER painted with the
 * success/ready (green) tone, and the success tone is reserved for the single
 * real, live-reported device.
 */
class SmartHomeDeviceHonestyE2eTest {

    private val successTone = "shell-status-tone-success"
    private val mutedTone = "shell-status-tone-muted"
    private val warningTone = "shell-status-tone-warning"
    private val pillClass = "shell-status-pill"

    // provider "mock" + no connectivity flag -> simulated (muted), never ready.
    private val mockDevice = """
        {
          "id": "mock-lamp",
          "displayName": "Mock Lamp",
          "room": "Lab",
          "type": "LIGHT",
          "supportedActions": ["TOGGLE"],
          "state": {"power": true, "brightness": 50},
          "provider": "mock",
          "updatedAt": "2026-07-06T10:00:00Z"
        }
    """.trimIndent()

    // real provider but state reports it unreachable -> offline (warning), never ready.
    private val offlineDevice = """
        {
          "id": "hall-lock",
          "displayName": "Hall Lock",
          "room": "Entrance",
          "type": "LOCK",
          "supportedActions": ["LOCK", "UNLOCK"],
          "state": {"locked": true, "online": false},
          "provider": "hue",
          "updatedAt": "2026-07-06T10:00:00Z"
        }
    """.trimIndent()

    // real provider AND state reports it live -> the only device allowed the success tone.
    private val liveDevice = """
        {
          "id": "live-bulb",
          "displayName": "Live Bulb",
          "room": "Kitchen",
          "type": "LIGHT",
          "supportedActions": ["TOGGLE"],
          "state": {"power": true, "brightness": 70, "color": "warm_white", "online": true},
          "provider": "hue",
          "updatedAt": "2026-07-06T10:00:00Z"
        }
    """.trimIndent()

    private fun json(body: String) =
        MockResponse().setHeader("Content-Type", "application/json").setBody(body)

    private fun buildDeviceList(server: MockWebServer): Node =
        E2eFx.onFx { requireNotNull(DevicesTab(E2eFx.apiClientFor(server)).tab.content) }

    /** All status pills (device pills plus the top-of-page load pill) under [root]. */
    private fun statusPills(root: Node): List<Label> =
        E2eFx.findAll<Label>(root).filter { it.styleClass.contains(pillClass) }

    @Test
    fun `mock and offline devices are never painted with the ready tone`() {
        val server = MockWebServer()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                return if (request.path.orEmpty().contains("/smarthome/devices")) {
                    json("[$mockDevice, $offlineDevice, $liveDevice]")
                } else {
                    MockResponse().setResponseCode(404)
                }
            }
        }
        server.start()
        try {
            val root = buildDeviceList(server)

            E2eFx.waitForFx(description = "all three devices render with their status pills") {
                E2eFx.hasText(root, "Mock Lamp") &&
                    E2eFx.hasText(root, "Hall Lock") &&
                    E2eFx.hasText(root, "Live Bulb") &&
                    E2eFx.hasText(root, "Simulated") &&
                    E2eFx.hasText(root, "Offline")
            }

            E2eFx.onFx {
                val pills = statusPills(root)

                // The mock device's pill: muted, and explicitly NOT the success tone.
                val mockPill = pills.first { it.text.startsWith("Simulated") }
                assertTrue(mockPill.styleClass.contains(mutedTone), "mock device pill should be muted")
                assertFalse(mockPill.styleClass.contains(successTone), "mock device must NOT be ready/green")

                // The offline device's pill: warning, and NOT the success tone.
                val offlinePill = pills.first { it.text.startsWith("Offline") }
                assertTrue(offlinePill.styleClass.contains(warningTone), "offline device pill should warn")
                assertFalse(offlinePill.styleClass.contains(successTone), "offline device must NOT be ready/green")

                // Success is reserved for the one genuinely-live real device.
                val successPills = pills.filter { it.styleClass.contains(successTone) }
                assertEquals(1, successPills.size, "only the live device earns the success tone")
                assertTrue(successPills.single().text.startsWith("Connected"), "success pill reads Connected")
            }
        } finally {
            server.shutdown()
        }
    }
}
