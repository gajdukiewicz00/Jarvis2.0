package org.jarvis.desktop.features.status

import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.jarvis.agent.status.StatusAggregator
import org.jarvis.desktop.features.diagnostics.toStatusLevel
import org.jarvis.desktop.service.DesktopServiceHealthChecker
import org.jarvis.launcher.HealthCheckService
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * Contract test for the status classifiers — the single place the desktop shell
 * decides "what does this HTTP status / probe outcome MEAN?". Every status pill
 * in the shell renders from a [StatusLevel] produced by one of these classifiers,
 * so pinning the mapping here is what stops the canonical failure mode: the same
 * fact (e.g. a 401) being drawn green "UP" on one screen and red "DOWN" on another.
 *
 * Unlike [ServiceStatusReadModelTest] / [org.jarvis.desktop.features.diagnostics.DiagnosticsReadModelTest],
 * which exercise the pure `ProbeStatus -> StatusLevel` enum mapping with
 * hand-built enum values, this test drives REAL HTTP status codes through the
 * actual probe classifier ([StatusAggregator] via [ServiceStatusReadModel.refresh])
 * so the HTTP-code -> [StatusLevel] path is covered end to end.
 *
 * The project's HTTP probe vocabulary is intentionally coarse
 * ([StatusAggregator.ProbeStatus] = UP / PROTECTED / DEGRADED / DOWN). It has no
 * dedicated NOT_CONFIGURED level, so an "absent provider" HTTP answer (404) is
 * classified as the closest honest level — DEGRADED (a reachable endpoint that
 * did not answer healthily) — never a green UP. The richer levels the spec asks
 * about (DISABLED for an absent/off provider, UNKNOWN for a stale/unresolved
 * answer, MOCK for a simulated one) are produced by the sibling status
 * classifiers, which this test also pins so the whole table lives in one place.
 */
class StatusClassifierContractTest {

    /** Answers every StatusAggregator health target with the same HTTP [code]. */
    private fun constantDispatcher(code: Int): Dispatcher = object : Dispatcher() {
        override fun dispatch(request: RecordedRequest): MockResponse = MockResponse().setResponseCode(code)
    }

    /**
     * Runs the real probe path against a server that returns [code] for every
     * target and returns the single [StatusLevel] all five services classify to.
     * Asserts they agree, because a classifier that split on target would be a bug.
     */
    private fun levelForHttp(code: Int): StatusLevel {
        val server = MockWebServer()
        server.dispatcher = constantDispatcher(code)
        server.start()
        try {
            val baseUrl = server.url("/").toString().removeSuffix("/")
            val services = ServiceStatusReadModel(baseUrlProvider = { baseUrl }).refresh().services
            val levels = services.map { it.status.toStatusLevel() }.toSet()
            assertEquals(1, levels.size, "every target must classify identically for HTTP $code: $levels")
            return levels.single()
        } finally {
            server.shutdown()
        }
    }

    /** The offline / timeout family: nothing listening -> connection refused -> DOWN. */
    private fun levelForConnectionFailure(): StatusLevel {
        val deadServer = MockWebServer()
        deadServer.start()
        val deadUrl = deadServer.url("/").toString().removeSuffix("/")
        deadServer.shutdown()
        val services = ServiceStatusReadModel(baseUrlProvider = { deadUrl }).refresh().services
        val levels = services.map { it.status.toStatusLevel() }.toSet()
        assertEquals(1, levels.size, "every target must classify identically on connection failure: $levels")
        return levels.single()
    }

    // ---- HTTP-status classifier (StatusAggregator.probe -> ProbeStatus.toStatusLevel) ----

    @Test
    fun `HTTP 200 functional classifies as UP and renders healthy-success`() {
        val level = levelForHttp(200)
        assertEquals(StatusLevel.UP, level)
        assertTrue(level.isHealthy)
        assertEquals("shell-status-tone-success", level.toneStyleClass)
    }

    @Test
    fun `HTTP 401 classifies as PROTECTED - reachable, healthy, info tone (never success, never DOWN)`() {
        val level = levelForHttp(401)
        assertEquals(StatusLevel.PROTECTED, level)
        assertTrue(level.isHealthy, "401 proves the process answered — it must count as reachable/healthy")
        assertEquals("shell-status-tone-info", level.toneStyleClass, "PROTECTED must not borrow the green success tone")
    }

    @Test
    fun `HTTP 403 classifies as PROTECTED - same reachable-behind-auth conclusion as 401`() {
        val level = levelForHttp(403)
        assertEquals(StatusLevel.PROTECTED, level)
        assertTrue(level.isHealthy)
        assertEquals("shell-status-tone-info", level.toneStyleClass)
    }

    @Test
    fun `HTTP 404 absent-provider classifies as DEGRADED - the closest honest level, never a green UP`() {
        // The HTTP probe vocabulary has no NOT_CONFIGURED level. A 404 is a reachable
        // endpoint answering un-healthily, so it maps to DEGRADED (documented mapping).
        val level = levelForHttp(404)
        assertEquals(StatusLevel.DEGRADED, level)
        assertFalse(level.isHealthy)
        assertEquals("shell-status-tone-warning", level.toneStyleClass)
    }

    @Test
    fun `HTTP 500 classifies as DEGRADED - reachable but impaired`() {
        val level = levelForHttp(500)
        assertEquals(StatusLevel.DEGRADED, level)
        assertFalse(level.isHealthy)
    }

    @Test
    fun `HTTP 503 classifies as DEGRADED - reachable but unavailable capacity`() {
        val level = levelForHttp(503)
        assertEquals(StatusLevel.DEGRADED, level)
        assertFalse(level.isHealthy)
    }

    @Test
    fun `connection failure (offline or timeout family) classifies as DOWN - the project offline level`() {
        val level = levelForConnectionFailure()
        assertEquals(StatusLevel.DOWN, level)
        assertFalse(level.isHealthy)
        assertEquals("shell-status-tone-error", level.toneStyleClass)
    }

    // ---- Desktop client probe classifier (exceptions/HTTP -> DesktopServiceHealthChecker.Status) ----

    @Test
    fun `desktop probe UNAUTHORIZED reconciles to PROTECTED, ONLINE to UP, OFFLINE to DOWN`() {
        assertEquals(StatusLevel.UP, DesktopServiceHealthChecker.Status.ONLINE.toStatusLevel())
        assertEquals(StatusLevel.PROTECTED, DesktopServiceHealthChecker.Status.UNAUTHORIZED.toStatusLevel())
        assertEquals(StatusLevel.DOWN, DesktopServiceHealthChecker.Status.OFFLINE.toStatusLevel())
        assertTrue(DesktopServiceHealthChecker.Status.UNAUTHORIZED.toStatusLevel().isHealthy)
    }

    // ---- Absent / disabled provider -> DISABLED (the project's "off, not an error" level) ----

    @Test
    fun `an intentionally disabled provider classifies as DISABLED (healthy, muted), not an error`() {
        val disabled = HealthCheckService.ServiceHealthStatus.ServiceCheck(
            name = "llm-service",
            status = HealthCheckService.ServiceHealthStatus.ServiceCheck.CheckStatus.UNKNOWN,
            message = "Disabled by flag",
            isDisabled = true
        )
        val level = disabled.toStatusLevel()
        assertEquals(StatusLevel.DISABLED, level)
        assertTrue(level.isHealthy)
        assertEquals("shell-status-tone-muted", level.toneStyleClass)
    }

    // ---- Stale / unresolved -> UNKNOWN (the project's "not READY yet" level) ----

    @Test
    fun `an unresolved launcher state classifies as UNKNOWN - explicitly not READY`() {
        // STARTING and IDLE are in-flight/unresolved: the classifier must refuse to
        // guess READY. UNKNOWN is the project's stand-in for STALE / no-confirmed-answer.
        val starting = HealthCheckService.ServiceHealthStatus.OverallStatus.STARTING.toStatusLevel()
        val idle = HealthCheckService.ServiceHealthStatus.OverallStatus.IDLE.toStatusLevel()
        assertEquals(StatusLevel.UNKNOWN, starting)
        assertEquals(StatusLevel.UNKNOWN, idle)
        assertFalse(starting.isHealthy)
        assertFalse(idle.isHealthy)
        assertTrue(starting != StatusLevel.UP, "an unresolved state must never read as READY/UP")
    }

    // ---- MOCK: reserved simulated-provider level, not reachable via the HTTP probe path ----

    @Test
    fun `MOCK is a reserved healthy info-toned level and is never produced by the HTTP probe path`() {
        // A 200 from a stubbed/mock server is indistinguishable from a real UP by the
        // HTTP probe — MOCK is only ever set by a provider that self-declares simulated.
        // Pin its semantics here so the vocabulary stays honest even while unused.
        assertTrue(StatusLevel.MOCK.isHealthy)
        assertEquals("shell-status-tone-info", StatusLevel.MOCK.toneStyleClass)
        assertEquals(StatusLevel.UP, levelForHttp(200), "a 200 mock server still classifies as UP, not MOCK")
    }

    // ---- Full agreement guard across the ProbeStatus vocabulary ----

    @Test
    fun `ProbeStatus reachability and StatusLevel healthiness never disagree`() {
        StatusAggregator.ProbeStatus.values().forEach { status ->
            assertEquals(
                status.isReachable,
                status.toStatusLevel().isHealthy,
                "ProbeStatus.$status: isReachable=${status.isReachable} but " +
                    "StatusLevel=${status.toStatusLevel()} isHealthy=${status.toStatusLevel().isHealthy}"
            )
        }
    }
}
