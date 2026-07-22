package org.jarvis.voicegateway.intent;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.jarvis.voicegateway.health.VoiceReadinessService;
import org.jarvis.voicegateway.health.VoiceReadinessService.ComponentSnapshot;
import org.jarvis.voicegateway.health.VoiceReadinessService.Snapshot;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;

/**
 * Executes {@code target: internal} voice intents against a REAL signal and returns a structured
 * {@link IntentExecution} instead of a canned success string.
 *
 * <p>Three classes of internal intent are handled:
 * <ol>
 *   <li><b>Grounded</b> — service status, diagnostics, voice-subsystem status and AI-runtime status
 *       are answered from the live {@link VoiceReadinessService} snapshot (real STT/TTS/orchestrator/
 *       websocket/rabbit health + the API-gateway route). When a component is down the spoken message
 *       reflects that, and when the AI orchestrator is unreachable the result is a truthful failure.</li>
 *   <li><b>Not connected</b> — status/query intents whose backend is not reachable from voice-gateway
 *       yet (memory, analytics, insights, wellness, smart-home status, proactive, security audit,
 *       agents, media jobs, finance review, sync). These are reported honestly as
 *       {@link IntentExecution.Status#NOT_CONNECTED} — success=false — never faked.</li>
 *   <li><b>Local</b> — everything else (command catalog, privacy/panic toggles, settings,
 *       confirmation prompts). These need no backend, so the caller keeps its existing static text.</li>
 * </ol>
 *
 * <p>The locale is passed as {@code ru} (voice + desktop default to ru-RU, matching the planner and
 * finance gateways); English callers still receive a grounded — not canned — sentence.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class InternalIntentExecutor {

    private static final String STATUS_UP = "UP";
    private static final String STATUS_DOWN = "DOWN";

    /** Intents whose backend is not reachable from voice-gateway yet: {intent -> [serviceId, ruLabel, enLabel]}. */
    private static final Map<String, String[]> NOT_CONNECTED = Map.ofEntries(
            Map.entry("MEMORY_SEARCH", new String[] {"memory", "поиск в памяти", "memory search"}),
            Map.entry("MEMORY_RECENT", new String[] {"memory", "последние воспоминания", "recent memories"}),
            Map.entry("ANALYTICS_SUMMARY", new String[] {"analytics", "аналитика", "analytics"}),
            Map.entry("INSIGHTS_SUMMARY", new String[] {"insights", "инсайты", "insights"}),
            Map.entry("LIFE_SUMMARY", new String[] {"life", "здоровье и wellness", "wellness"}),
            Map.entry("SMART_HOME_STATUS", new String[] {"smart_home", "статус умного дома", "smart-home status"}),
            Map.entry("PROACTIVE_STATUS", new String[] {"proactive", "проактивные наблюдения", "proactive observations"}),
            Map.entry("SECURITY_AUDIT_RECENT", new String[] {"security_sessions", "журнал безопасности", "the security audit log"}),
            Map.entry("AGENT_STATUS", new String[] {"agent", "статус агентов", "agent status"}),
            Map.entry("MEDIA_JOBS_STATUS", new String[] {"media_jobs", "медиа-задачи", "media jobs"}),
            Map.entry("FINANCE_REVIEW_LIST", new String[] {"finance_review", "транзакции на проверку", "the finance review inbox"}),
            Map.entry("PAIRING_STATUS", new String[] {"sync", "статус синхронизации", "sync status"}));

    /** Component key -> {ruName, enName} for building grounded status sentences. */
    private static final Map<String, String[]> COMPONENT_NAMES = Map.of(
            "stt", new String[] {"распознавание речи", "speech recognition"},
            "tts", new String[] {"синтез речи", "speech synthesis"},
            "orchestrator", new String[] {"оркестратор", "the orchestrator"},
            "websocket", new String[] {"голосовой канал", "the voice channel"},
            "rabbit", new String[] {"шина сообщений", "the message bus"},
            "assets", new String[] {"голосовые ресурсы", "voice assets"});

    private final VoiceReadinessService voiceReadinessService;

    /**
     * Executes an internal intent and returns a structured, grounded result.
     *
     * @param intent        resolved action name (e.g. {@code SERVICE_STATUS_SUMMARY})
     * @param params        matched rule parameters (unused for the current grounded set, kept for extension)
     * @param userId        the end-user, for future per-user backends
     * @param correlationId request correlation id for tracing
     * @param ru            whether to speak Russian (true) or English (false)
     */
    public IntentExecution execute(
            String intent, Map<String, Object> params, String userId, String correlationId, boolean ru) {
        if (intent == null || intent.isBlank()) {
            return IntentExecution.local("UNKNOWN", "voice", correlationId);
        }
        IntentExecution result = switch (intent) {
            case "SERVICE_STATUS_SUMMARY", "DIAGNOSTICS_RUN" -> serviceStatus(intent, ru, correlationId);
            case "VOICE_STATUS" -> voiceStatus(intent, ru, correlationId);
            case "AI_RUNTIME_STATUS" -> aiRuntimeStatus(intent, ru, correlationId);
            default -> NOT_CONNECTED.containsKey(intent)
                    ? notConnected(intent, ru, correlationId)
                    : IntentExecution.local(intent, "voice", correlationId);
        };
        if (!result.isLocal()) {
            log.info("🧠 Internal intent executed: intent={}, service={}, success={}, status={}, errorCode={}, correlationId={}",
                    result.intent(), result.service(), result.success(), result.status(), result.errorCode(), correlationId);
        }
        return result;
    }

    // -- Grounded executors ---------------------------------------------------

    private IntentExecution serviceStatus(String intent, boolean ru, String cid) {
        return readinessBased(intent, "service_status", ru, cid, snap -> {
            List<String> down = downComponents(snap);
            Map<String, Object> data = new LinkedHashMap<>();
            data.put("overall", snap.status());
            data.put("components", snap.components());
            data.put("apiGatewayRoute", snap.apiGatewayRoute().status());
            if (!down.isEmpty()) {
                data.put("down", List.copyOf(down));
            }
            String message = serviceStatusMessage(ru, snap, down);
            // The status QUERY itself succeeded even when components are unhealthy: success=true, but
            // the message and status faithfully report DEGRADED/DOWN — never a canned "all stable".
            return IntentExecution.ok(intent, "service_status", mapStatus(snap.status()), message, data, cid);
        });
    }

    private IntentExecution voiceStatus(String intent, boolean ru, String cid) {
        return readinessBased(intent, "voice_control", ru, cid, snap -> {
            ComponentSnapshot stt = snap.componentDetails().get("stt");
            ComponentSnapshot tts = snap.componentDetails().get("tts");
            Map<String, Object> data = new LinkedHashMap<>();
            data.put("stt", statusOf(stt));
            data.put("tts", statusOf(tts));
            data.put("websocket", statusOf(snap.componentDetails().get("websocket")));
            if (!isUp(stt)) {
                String reason = stt != null ? stt.message() : "unavailable";
                String message = ru
                        ? "Сэр, распознавание речи недоступно: " + reason + "."
                        : "Sir, speech recognition is unavailable: " + reason + ".";
                return IntentExecution.failure(intent, "voice_control", IntentExecution.Status.DOWN,
                        "VOICE_STT_DOWN", message, data, cid);
            }
            boolean ttsUp = isUp(tts);
            String message = ttsUp
                    ? (ru
                            ? "Сэр, голосовая подсистема активна: распознавание и синтез речи работают."
                            : "Sir, the voice subsystem is active: recognition and speech synthesis are working.")
                    : (ru
                            ? "Сэр, распознавание работает, но синтез речи сейчас недоступен."
                            : "Sir, recognition is working, but speech synthesis is currently unavailable.");
            return IntentExecution.ok(intent, "voice_control",
                    ttsUp ? IntentExecution.Status.OK : IntentExecution.Status.DEGRADED, message, data, cid);
        });
    }

    private IntentExecution aiRuntimeStatus(String intent, boolean ru, String cid) {
        return readinessBased(intent, "ai_runtime", ru, cid, snap -> {
            ComponentSnapshot orchestrator = snap.componentDetails().get("orchestrator");
            Map<String, Object> data = new LinkedHashMap<>();
            data.put("orchestrator", statusOf(orchestrator));
            if (orchestrator != null) {
                data.put("reasonCode", orchestrator.reasonCode());
            }
            if (isUp(orchestrator)) {
                String message = ru
                        ? "Сэр, оркестратор ИИ доступен, языковая модель отвечает."
                        : "Sir, the AI orchestrator is reachable and the language model is responding.";
                return IntentExecution.ok(intent, "ai_runtime", IntentExecution.Status.OK, message, data, cid);
            }
            String reason = orchestrator != null ? orchestrator.message() : "orchestrator unreachable";
            String message = ru
                    ? "Сэр, оркестратор ИИ недоступен, языковая модель может не отвечать: " + reason + "."
                    : "Sir, the AI orchestrator is unreachable; the language model may be down: " + reason + ".";
            return IntentExecution.failure(intent, "ai_runtime", IntentExecution.Status.DOWN,
                    "AI_RUNTIME_DOWN", message, data, cid);
        });
    }

    // -- Not-connected (honest) ----------------------------------------------

    private IntentExecution notConnected(String intent, boolean ru, String cid) {
        String[] meta = NOT_CONNECTED.get(intent);
        String service = meta[0];
        String label = ru ? meta[1] : meta[2];
        String message = ru
                ? "Сэр, возможность «" + label + "» пока не подключена к бэкенду; реальные данные недоступны."
                : "Sir, " + label + " is not connected to a backend yet, so I can't show real data.";
        return IntentExecution.failure(intent, service, IntentExecution.Status.NOT_CONNECTED,
                "NOT_CONNECTED", message, Map.of("connected", false), cid);
    }

    // -- Helpers --------------------------------------------------------------

    private IntentExecution readinessBased(
            String intent, String service, boolean ru, String cid, Function<Snapshot, IntentExecution> fn) {
        try {
            Snapshot snapshot = voiceReadinessService.currentSnapshot();
            return fn.apply(snapshot);
        } catch (RuntimeException e) {
            log.warn("Readiness probe failed for intent={}, service={}: {}", intent, service, e.getMessage());
            String message = ru
                    ? "Сэр, не удалось получить статус: проверка готовности не сработала."
                    : "Sir, I couldn't read the status: the readiness probe failed.";
            return IntentExecution.failure(intent, service, IntentExecution.Status.ERROR,
                    "READINESS_PROBE_FAILED", message, Map.of("error", String.valueOf(e.getMessage())), cid);
        }
    }

    private List<String> downComponents(Snapshot snap) {
        List<String> down = new ArrayList<>();
        snap.componentDetails().forEach((name, component) -> {
            if (component != null && STATUS_DOWN.equals(component.status())) {
                down.add(name);
            }
        });
        if (STATUS_DOWN.equals(snap.apiGatewayRoute().status())) {
            down.add("api-gateway");
        }
        return down;
    }

    private String serviceStatusMessage(boolean ru, Snapshot snap, List<String> down) {
        int total = snap.components().size();
        if (down.isEmpty()) {
            return ru
                    ? "Сэр, все основные сервисы работают штатно: " + total + " из " + total + " компонентов в норме."
                    : "Sir, all core services are healthy: " + total + " of " + total + " components are up.";
        }
        String names = joinComponentNames(ru, down);
        return ru
                ? "Сэр, обнаружены проблемы: не отвечают " + names + ". Остальные сервисы в норме."
                : "Sir, there are problems: " + names + " " + (down.size() == 1 ? "is" : "are")
                        + " not responding. The rest are healthy.";
    }

    private String joinComponentNames(boolean ru, List<String> keys) {
        List<String> names = new ArrayList<>();
        for (String key : keys) {
            String[] pair = COMPONENT_NAMES.get(key);
            names.add(pair != null ? (ru ? pair[0] : pair[1]) : key);
        }
        return String.join(ru ? ", " : ", ", names);
    }

    private IntentExecution.Status mapStatus(String overall) {
        if (STATUS_UP.equalsIgnoreCase(overall)) {
            return IntentExecution.Status.OK;
        }
        if (STATUS_DOWN.equalsIgnoreCase(overall)) {
            return IntentExecution.Status.DOWN;
        }
        return IntentExecution.Status.DEGRADED;
    }

    private boolean isUp(ComponentSnapshot component) {
        return component != null && STATUS_UP.equals(component.status());
    }

    private String statusOf(ComponentSnapshot component) {
        return component != null ? component.status() : "UNKNOWN";
    }
}
