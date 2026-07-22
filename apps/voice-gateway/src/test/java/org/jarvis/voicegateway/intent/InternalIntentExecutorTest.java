package org.jarvis.voicegateway.intent;

import org.jarvis.voicegateway.health.VoiceReadinessService;
import org.jarvis.voicegateway.health.VoiceReadinessService.ComponentSnapshot;
import org.jarvis.voicegateway.health.VoiceReadinessService.DownstreamRouteSnapshot;
import org.jarvis.voicegateway.health.VoiceReadinessService.Snapshot;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.LinkedHashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * Unit tests for {@link InternalIntentExecutor}: grounded executors return structured data and speak
 * the REAL health state, a truthful failure carries {@code success=false} + an errorCode, and an
 * unwired backend is reported honestly as NOT_CONNECTED instead of faking success.
 */
@ExtendWith(MockitoExtension.class)
class InternalIntentExecutorTest {

    @Mock
    private VoiceReadinessService voiceReadinessService;

    @InjectMocks
    private InternalIntentExecutor executor;

    // -- Grounded: service status --------------------------------------------

    @Test
    void serviceStatus_allHealthy_reportsGroundedHealthySummary() {
        when(voiceReadinessService.currentSnapshot()).thenReturn(healthySnapshot());

        IntentExecution result = executor.execute("SERVICE_STATUS_SUMMARY", Map.of(), "user-1", "corr-1", true);

        assertTrue(result.success());
        assertEquals(IntentExecution.Status.OK, result.status());
        assertEquals("service_status", result.service());
        assertNull(result.errorCode());
        assertEquals("UP", result.data().get("overall"));
        assertTrue(result.message().contains("штатно"), "healthy summary should say штатно: " + result.message());
    }

    @Test
    void serviceStatus_componentDown_reflectsUnhealthyComponentNotAllStable() {
        Snapshot snapshot = snapshotWith("DEGRADED", Map.of(
                "stt", down("STT_PROVIDER_UNAVAILABLE"),
                "tts", up("TTS_READY"),
                "orchestrator", up("ORCHESTRATOR_READY"),
                "websocket", up("WEBSOCKET_READY"),
                "rabbit", up("RABBIT_READY")), routeUp());
        when(voiceReadinessService.currentSnapshot()).thenReturn(snapshot);

        IntentExecution result = executor.execute("SERVICE_STATUS_SUMMARY", Map.of(), "user-1", "corr-2", true);

        // The status query itself succeeded, but it must reflect the DOWN component, never "all stable".
        assertTrue(result.success());
        assertEquals(IntentExecution.Status.DEGRADED, result.status());
        assertFalse(result.message().contains("штатно"),
                "must not claim all-stable when a component is down: " + result.message());
        assertTrue(result.message().contains("распознавание речи"),
                "must name the failing component: " + result.message());
        assertTrue(((java.util.List<?>) result.data().get("down")).contains("stt"));
    }

    // -- Grounded: truthful failure (success=false + errorCode) ---------------

    @Test
    void voiceStatus_sttDown_returnsTruthfulFailureWithErrorCode() {
        Snapshot snapshot = snapshotWith("DOWN", Map.of(
                "stt", down("STT_SELF_TEST_FAILED"),
                "tts", up("TTS_READY"),
                "orchestrator", up("ORCHESTRATOR_READY"),
                "websocket", up("WEBSOCKET_READY"),
                "rabbit", up("RABBIT_READY")), routeUp());
        when(voiceReadinessService.currentSnapshot()).thenReturn(snapshot);

        IntentExecution result = executor.execute("VOICE_STATUS", Map.of(), "user-1", "corr-3", true);

        assertFalse(result.success());
        assertEquals(IntentExecution.Status.DOWN, result.status());
        assertEquals("VOICE_STT_DOWN", result.errorCode());
        assertTrue(result.message().contains("распознавание речи"));
    }

    @Test
    void aiRuntime_orchestratorDown_returnsTruthfulFailure() {
        Snapshot snapshot = snapshotWith("DEGRADED", Map.of(
                "stt", up("STT_READY"),
                "tts", up("TTS_READY"),
                "orchestrator", down("ORCHESTRATOR_UNREACHABLE"),
                "websocket", up("WEBSOCKET_READY"),
                "rabbit", up("RABBIT_READY")), routeUp());
        when(voiceReadinessService.currentSnapshot()).thenReturn(snapshot);

        IntentExecution result = executor.execute("AI_RUNTIME_STATUS", Map.of(), "user-1", "corr-4", true);

        assertFalse(result.success());
        assertEquals("AI_RUNTIME_DOWN", result.errorCode());
        assertEquals("DOWN", result.data().get("orchestrator"));
    }

    @Test
    void aiRuntime_orchestratorUp_returnsGroundedSuccess() {
        when(voiceReadinessService.currentSnapshot()).thenReturn(healthySnapshot());

        IntentExecution result = executor.execute("AI_RUNTIME_STATUS", Map.of(), "user-1", "corr-5", true);

        assertTrue(result.success());
        assertEquals(IntentExecution.Status.OK, result.status());
        assertEquals("UP", result.data().get("orchestrator"));
    }

    @Test
    void probeThrows_returnsErrorOutcomeNotFakeSuccess() {
        when(voiceReadinessService.currentSnapshot()).thenThrow(new RuntimeException("boom"));

        IntentExecution result = executor.execute("SERVICE_STATUS_SUMMARY", Map.of(), "user-1", "corr-6", true);

        assertFalse(result.success());
        assertEquals(IntentExecution.Status.ERROR, result.status());
        assertEquals("READINESS_PROBE_FAILED", result.errorCode());
    }

    // -- Not connected (honest) ----------------------------------------------

    @Test
    void notConnectedIntent_reportsNotConnectedWithoutFakingSuccess() {
        IntentExecution result = executor.execute("ANALYTICS_SUMMARY", Map.of(), "user-1", "corr-7", true);

        assertFalse(result.success());
        assertEquals(IntentExecution.Status.NOT_CONNECTED, result.status());
        assertEquals("NOT_CONNECTED", result.errorCode());
        assertEquals("analytics", result.service());
        assertEquals(false, result.data().get("connected"));
        assertTrue(result.message().contains("не подключена"));
        // No real backend reachable → readiness snapshot must not even be probed.
        verifyNoInteractions(voiceReadinessService);
    }

    @Test
    void notConnectedIntent_english() {
        IntentExecution result = executor.execute("MEMORY_SEARCH", Map.of(), "user-1", "corr-8", false);

        assertFalse(result.success());
        assertEquals("NOT_CONNECTED", result.errorCode());
        assertTrue(result.message().contains("not connected"));
    }

    // -- Local (unchanged behaviour) -----------------------------------------

    @Test
    void unknownOrLocalIntent_returnsLocalSoStaticTextIsKept() {
        IntentExecution result = executor.execute("PANIC_ENABLE", Map.of(), "user-1", "corr-9", true);

        assertTrue(result.isLocal());
        assertNull(result.message());
        verifyNoInteractions(voiceReadinessService);
    }

    // -- Fixtures -------------------------------------------------------------

    private Snapshot healthySnapshot() {
        return snapshotWith("UP", Map.of(
                "stt", up("STT_READY"),
                "tts", up("TTS_READY"),
                "orchestrator", up("ORCHESTRATOR_READY"),
                "websocket", up("WEBSOCKET_READY"),
                "rabbit", up("RABBIT_READY")), routeUp());
    }

    private Snapshot snapshotWith(String overall, Map<String, ComponentSnapshot> details,
                                  DownstreamRouteSnapshot route) {
        Map<String, String> statuses = new LinkedHashMap<>();
        details.forEach((name, component) -> statuses.put(name, component.status()));
        return new Snapshot(overall, Map.copyOf(statuses), Map.copyOf(details), route);
    }

    private ComponentSnapshot up(String reasonCode) {
        return new ComponentSnapshot("UP", reasonCode, reasonCode + " ok", Map.of());
    }

    private ComponentSnapshot down(String reasonCode) {
        return new ComponentSnapshot("DOWN", reasonCode, reasonCode + " failed", Map.of());
    }

    private DownstreamRouteSnapshot routeUp() {
        return new DownstreamRouteSnapshot("UP", "API_GATEWAY_ROUTE_READY", "reachable", Map.of());
    }
}
