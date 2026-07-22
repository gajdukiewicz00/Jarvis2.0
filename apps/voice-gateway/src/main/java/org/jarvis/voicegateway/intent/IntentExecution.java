package org.jarvis.voicegateway.intent;

import java.util.Map;

/**
 * Structured result of executing an INTERNAL voice intent against a real backend or a real
 * health/readiness signal.
 *
 * <p>This replaces the historical canned-success behaviour where every {@code target: internal}
 * rule spoke a fixed string regardless of reality. Here {@link #message} is derived from real
 * {@link #data}, and a failed or unavailable call yields {@code success=false} with a real
 * {@link #errorCode} — never a static success string.
 *
 * @param intent        resolved intent/action name (e.g. {@code SERVICE_STATUS_SUMMARY})
 * @param service       logical service the intent targets (e.g. {@code service_status}, {@code ai_runtime})
 * @param success       whether a real, grounded answer was produced
 * @param status        coarse outcome status (OK / DEGRADED / DOWN / NOT_CONNECTED / LOCAL / ERROR)
 * @param message       ready-to-speak sentence grounded in {@link #data}; {@code null} for
 *                      {@link Status#LOCAL} so the caller keeps its static (non-backend) text
 * @param data          structured facts backing the message (component statuses, counts, …)
 * @param errorCode     coded reason (prefix before {@code ':'}) when {@code success} is false; {@code null} on success
 * @param correlationId request correlation id for tracing
 */
public record IntentExecution(
        String intent,
        String service,
        boolean success,
        Status status,
        String message,
        Map<String, Object> data,
        String errorCode,
        String correlationId) {

    /** Coarse-grained outcome classification for an internal intent execution. */
    public enum Status {
        /** Real call succeeded and the service is healthy. */
        OK,
        /** Real call succeeded but the service (or a dependency) is partially degraded. */
        DEGRADED,
        /** Real call succeeded and truthfully reports the service/component is down. */
        DOWN,
        /** No real backend is wired for this intent yet — honestly reported, never faked. */
        NOT_CONNECTED,
        /** Purely local intent (no backend needed); caller keeps its static response text. */
        LOCAL,
        /** The executor itself could not obtain a grounded answer (probe threw). */
        ERROR
    }

    public IntentExecution {
        data = data == null ? Map.of() : Map.copyOf(data);
    }

    /** A local intent needs no backend; caller should speak its static (non-backend) text. */
    public boolean isLocal() {
        return status == Status.LOCAL;
    }

    public static IntentExecution ok(
            String intent, String service, Status status, String message,
            Map<String, Object> data, String correlationId) {
        return new IntentExecution(intent, service, true, status, message, data, null, correlationId);
    }

    public static IntentExecution failure(
            String intent, String service, Status status, String errorCode, String message,
            Map<String, Object> data, String correlationId) {
        return new IntentExecution(intent, service, false, status, message, data, errorCode, correlationId);
    }

    public static IntentExecution local(String intent, String service, String correlationId) {
        return new IntentExecution(intent, service, true, Status.LOCAL, null, Map.of(), null, correlationId);
    }
}
