package org.jarvis.desktop.features.diagnostics

import org.jarvis.desktop.config.ConfigSource
import org.jarvis.desktop.config.ResolvedDesktopConfig
import org.jarvis.desktop.features.status.StatusLevel
import org.jarvis.desktop.service.DesktopServiceHealthChecker
import org.jarvis.launcher.HealthCheckService
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.nio.file.Path
import java.util.Locale

class DiagnosticsReadinessTest {

    private fun config() = ResolvedDesktopConfig(
        apiGatewayBaseUrl = "http://localhost:8080",
        apiBaseUrl = "http://localhost:8080/api/v1",
        voiceWebSocketUrl = "ws://localhost:8080/ws/voice",
        pcControlWebSocketUrl = "ws://localhost:8080/ws/pc-control",
        locale = Locale.ENGLISH,
        voiceLanguage = "en-US",
        apiGatewaySource = ConfigSource.DEFAULT_LOCAL,
        apiGatewayReason = "test",
        usesManualEndpointOverride = false
    )

    private fun endpoint(name: String, status: DesktopServiceHealthChecker.Status, detail: String = "HTTP 503") =
        DesktopServiceHealthChecker.ServiceCheck(name, status, "http://localhost:8080/$name", detail)

    private fun runtime(
        overall: HealthCheckService.ServiceHealthStatus.OverallStatus,
        core: Map<String, HealthCheckService.ServiceHealthStatus.ServiceCheck> = emptyMap()
    ) = DiagnosticsReadModel.RuntimeSnapshot(
        apiBaseUrl = "http://localhost:8080",
        runtimeMode = "local",
        backendPid = 123L,
        backendProcessAlive = true,
        llmEnabled = true,
        memoryEnabled = true,
        voiceRequired = false,
        status = HealthCheckService.ServiceHealthStatus(overall, core, emptyMap(), emptyList())
    )

    private fun coreCheck(name: String, status: HealthCheckService.ServiceHealthStatus.ServiceCheck.CheckStatus) =
        name to HealthCheckService.ServiceHealthStatus.ServiceCheck(name, status, "detail")

    private fun logs(exists: Boolean = true) = listOf(
        DiagnosticsReadModel.LogPreview("launcher.log", Path.of("launcher.log"), exists, "text")
    )

    private fun endpoints(vararg checks: DesktopServiceHealthChecker.ServiceCheck) =
        DiagnosticsReadModel.EndpointSnapshot(config(), checks.toList())

    @Test
    fun `all healthy yields a ready verdict with no attention areas`() {
        val report = DiagnosticsReadiness.evaluate(
            runtime = runtime(
                HealthCheckService.ServiceHealthStatus.OverallStatus.READY,
                mapOf(coreCheck("backend", HealthCheckService.ServiceHealthStatus.ServiceCheck.CheckStatus.UP))
            ),
            endpoints = endpoints(
                endpoint("API Gateway", DesktopServiceHealthChecker.Status.ONLINE, "UP"),
                endpoint("Auth Context", DesktopServiceHealthChecker.Status.ONLINE, "OK")
            ),
            logPreviews = logs(exists = true)
        )

        assertEquals(StatusLevel.UP, report.overallLevel)
        assertTrue(report.isReady)
        assertEquals("All systems ready", report.headline)
        assertTrue(report.attentionAreas.isEmpty())
        assertTrue(report.protectedAreas.isEmpty())
    }

    @Test
    fun `a down backend gateway surfaces a recommended action to start the gateway`() {
        val report = DiagnosticsReadiness.evaluate(
            runtime = runtime(
                HealthCheckService.ServiceHealthStatus.OverallStatus.READY,
                mapOf(coreCheck("backend", HealthCheckService.ServiceHealthStatus.ServiceCheck.CheckStatus.UP))
            ),
            endpoints = endpoints(
                endpoint("API Gateway", DesktopServiceHealthChecker.Status.OFFLINE, "HTTP 503"),
                endpoint("Auth Context", DesktopServiceHealthChecker.Status.ONLINE, "OK")
            ),
            logPreviews = logs()
        )

        assertEquals(StatusLevel.DOWN, report.overallLevel)
        assertEquals("Some systems need attention", report.headline)
        val gateway = report.attentionAreas.single { it.name == "API Gateway" }
        assertTrue(gateway.recommendedAction.contains("Start the API gateway"), gateway.recommendedAction)
        // No raw HTTP detail leaks into the primary summary.
        assertFalse(gateway.summary.contains("503"))
    }

    @Test
    fun `a protected endpoint is info toned and never green`() {
        val report = DiagnosticsReadiness.evaluate(
            runtime = runtime(
                HealthCheckService.ServiceHealthStatus.OverallStatus.READY,
                mapOf(coreCheck("backend", HealthCheckService.ServiceHealthStatus.ServiceCheck.CheckStatus.UP))
            ),
            endpoints = endpoints(
                endpoint("Auth Context", DesktopServiceHealthChecker.Status.UNAUTHORIZED, "HTTP 401")
            ),
            logPreviews = logs()
        )

        assertEquals(StatusLevel.PROTECTED, report.overallLevel)
        assertEquals("shell-status-tone-info", report.overallLevel.toneStyleClass)
        assertFalse(report.overallLevel.toneStyleClass.contains("success"), "PROTECTED must never render green")
        val protectedArea = report.protectedAreas.single { it.name == "Auth Context" }
        assertTrue(protectedArea.recommendedAction.contains("sign in"), protectedArea.recommendedAction)
    }

    @Test
    fun `an idle runtime with no service rows still surfaces a runtime area`() {
        val report = DiagnosticsReadiness.evaluate(
            runtime = runtime(HealthCheckService.ServiceHealthStatus.OverallStatus.IDLE),
            endpoints = endpoints(endpoint("Auth Context", DesktopServiceHealthChecker.Status.ONLINE, "OK")),
            logPreviews = logs()
        )

        assertEquals(StatusLevel.UNKNOWN, report.overallLevel)
        assertEquals("Readiness not fully confirmed", report.headline)
        assertTrue(report.attentionAreas.any { it.name == "Launcher runtime" })
    }

    @Test
    fun `missing log previews are flagged as a degraded area`() {
        val report = DiagnosticsReadiness.evaluate(
            runtime = runtime(
                HealthCheckService.ServiceHealthStatus.OverallStatus.READY,
                mapOf(coreCheck("backend", HealthCheckService.ServiceHealthStatus.ServiceCheck.CheckStatus.UP))
            ),
            endpoints = endpoints(endpoint("Auth Context", DesktopServiceHealthChecker.Status.ONLINE, "OK")),
            logPreviews = logs(exists = false)
        )

        assertEquals(StatusLevel.DEGRADED, report.overallLevel)
        assertTrue(report.attentionAreas.any { it.name == "Diagnostic logs" })
    }
}
