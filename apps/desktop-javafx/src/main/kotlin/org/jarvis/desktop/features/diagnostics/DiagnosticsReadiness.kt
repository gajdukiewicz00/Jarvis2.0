package org.jarvis.desktop.features.diagnostics

import org.jarvis.desktop.features.status.StatusLevel

/**
 * One row in the primary readiness band: a named area, its shared [StatusLevel],
 * a CONCISE human summary (never a raw stack trace), and a recommended action.
 */
data class ReadinessArea(
    val name: String,
    val level: StatusLevel,
    val summary: String,
    val recommendedAction: String
)

/**
 * The primary-band readiness verdict derived from a diagnostics snapshot.
 *
 * @property overallLevel the single shared status for the whole desktop. Follows
 *   `.isHealthy`: PROTECTED renders info-tone, never green.
 * @property headline one honest sentence for the operator.
 * @property pillText short label for the status pill.
 * @property attentionAreas areas that need action (DOWN / DEGRADED / UNKNOWN …).
 * @property protectedAreas areas that are reachable but auth-gated (info only).
 */
data class ReadinessReport(
    val overallLevel: StatusLevel,
    val headline: String,
    val pillText: String,
    val attentionAreas: List<ReadinessArea>,
    val protectedAreas: List<ReadinessArea>
) {
    val isReady: Boolean get() = overallLevel.isHealthy && attentionAreas.isEmpty()
}

/**
 * Pure derivation of the diagnostics PRIMARY readiness band.
 *
 * Reduces the launcher runtime health, the desktop endpoint probes and the log
 * previews into one honest verdict plus a concise, action-oriented list — with
 * NO raw technical text (that lives only in the ADVANCED disclosure). Kept
 * side-effect-free so the band's behaviour is unit-testable from fixtures.
 */
object DiagnosticsReadiness {

    private enum class Category {
        BACKEND_GATEWAY,
        ENDPOINT_API,
        WEBSOCKET,
        RUNTIME_CORE,
        RUNTIME_OPTIONAL,
        RUNTIME_OVERALL,
        LOGS
    }

    fun evaluate(
        runtime: DiagnosticsReadModel.RuntimeSnapshot,
        endpoints: DiagnosticsReadModel.EndpointSnapshot,
        logPreviews: List<DiagnosticsReadModel.LogPreview>
    ): ReadinessReport {
        val attention = mutableListOf<ReadinessArea>()
        val protectedAreas = mutableListOf<ReadinessArea>()

        endpoints.checks.forEach { check ->
            val level = check.status.toStatusLevel()
            val category = if (check.name.contains("Gateway", ignoreCase = true)) {
                Category.BACKEND_GATEWAY
            } else if (check.name.contains("WS", ignoreCase = true)) {
                Category.WEBSOCKET
            } else {
                Category.ENDPOINT_API
            }
            classify(check.name, level, category, attention, protectedAreas)
        }

        runtime.status.coreServices.values.forEach { check ->
            classify(check.name, check.toStatusLevel(), Category.RUNTIME_CORE, attention, protectedAreas)
        }
        runtime.status.optionalServices.values.forEach { check ->
            classify(check.name, check.toStatusLevel(), Category.RUNTIME_OPTIONAL, attention, protectedAreas)
        }

        val missingLogs = logPreviews.count { !it.exists }
        if (missingLogs > 0) {
            attention += area("Diagnostic logs", StatusLevel.DEGRADED, Category.LOGS)
        }

        val runtimeOverall = runtime.status.overall.toStatusLevel()
        // If the runtime rolled up to a non-healthy state but produced no per-service
        // rows to explain it (e.g. IDLE/ERROR with empty maps), surface it as one area
        // so the band is never silently degraded with nothing to act on.
        if (!runtimeOverall.isHealthy && attention.none { it.name == RUNTIME_AREA_NAME }) {
            val hasRuntimeRows = attention.any {
                it.name in runtime.status.coreServices.keys || it.name in runtime.status.optionalServices.keys
            }
            if (!hasRuntimeRows) {
                attention += area(RUNTIME_AREA_NAME, runtimeOverall, Category.RUNTIME_OVERALL)
            }
        }

        val overall = overallLevel(attention, protectedAreas, runtimeOverall)
        return ReadinessReport(
            overallLevel = overall,
            headline = headline(overall),
            pillText = pillText(overall),
            attentionAreas = attention.toList(),
            protectedAreas = protectedAreas.toList()
        )
    }

    private fun classify(
        name: String,
        level: StatusLevel,
        category: Category,
        attention: MutableList<ReadinessArea>,
        protectedAreas: MutableList<ReadinessArea>
    ) {
        when {
            level == StatusLevel.PROTECTED -> protectedAreas += area(name, level, category)
            !level.isHealthy -> attention += area(name, level, category)
            // UP / MOCK / DISABLED — healthy, nothing to surface in the primary band.
        }
    }

    private fun area(name: String, level: StatusLevel, category: Category): ReadinessArea =
        ReadinessArea(
            name = name,
            level = level,
            summary = summaryFor(level),
            recommendedAction = actionFor(level, category)
        )

    private fun summaryFor(level: StatusLevel): String = when (level) {
        StatusLevel.DOWN -> "Not reachable"
        StatusLevel.DEGRADED, StatusLevel.PARTIAL -> "Reachable but unhealthy"
        StatusLevel.UNAVAILABLE -> "Confirmed unavailable"
        StatusLevel.PROTECTED -> "Reachable — requires sign-in"
        StatusLevel.UNKNOWN -> "Status unconfirmed"
        StatusLevel.UP, StatusLevel.MOCK, StatusLevel.DISABLED -> "Healthy"
    }

    private fun actionFor(level: StatusLevel, category: Category): String = when (level) {
        StatusLevel.DOWN -> when (category) {
            Category.BACKEND_GATEWAY, Category.RUNTIME_OVERALL, Category.RUNTIME_CORE ->
                "Start the API gateway / check the runtime is running."
            Category.WEBSOCKET ->
                "Channel unreachable — confirm the gateway and voice/PC services are up."
            Category.ENDPOINT_API ->
                "Service not responding — check the runtime and this service's logs."
            Category.RUNTIME_OPTIONAL ->
                "Optional capability is down — restart it or disable it if unused."
            Category.LOGS ->
                "Log file not found yet — start the launcher to generate diagnostics logs."
        }
        StatusLevel.DEGRADED, StatusLevel.PARTIAL, StatusLevel.UNAVAILABLE ->
            if (category == Category.LOGS) {
                "Some log files are missing — start the launcher to generate them."
            } else {
                "Reachable but unhealthy — open Advanced details for the technical error."
            }
        StatusLevel.UNKNOWN -> "Status not yet confirmed — retry the check."
        StatusLevel.PROTECTED -> "Reachable but auth-gated — sign in to verify."
        StatusLevel.UP, StatusLevel.MOCK, StatusLevel.DISABLED -> "No action needed."
    }

    private fun overallLevel(
        attention: List<ReadinessArea>,
        protectedAreas: List<ReadinessArea>,
        runtimeOverall: StatusLevel
    ): StatusLevel {
        val levels = attention.map { it.level } + protectedAreas.map { it.level } + runtimeOverall
        val worst = levels.maxByOrNull { rank(it) } ?: StatusLevel.UP
        return when (rank(worst)) {
            RANK_DOWN -> StatusLevel.DOWN
            RANK_DEGRADED -> StatusLevel.DEGRADED
            RANK_UNKNOWN -> StatusLevel.UNKNOWN
            RANK_PROTECTED -> StatusLevel.PROTECTED
            else -> StatusLevel.UP
        }
    }

    private fun rank(level: StatusLevel): Int = when (level) {
        StatusLevel.DOWN -> RANK_DOWN
        StatusLevel.DEGRADED, StatusLevel.PARTIAL, StatusLevel.UNAVAILABLE -> RANK_DEGRADED
        StatusLevel.UNKNOWN -> RANK_UNKNOWN
        StatusLevel.PROTECTED -> RANK_PROTECTED
        StatusLevel.UP, StatusLevel.MOCK, StatusLevel.DISABLED -> RANK_HEALTHY
    }

    private fun headline(overall: StatusLevel): String = when (overall) {
        StatusLevel.DOWN -> "Some systems need attention"
        StatusLevel.DEGRADED -> "Running with degraded areas"
        StatusLevel.UNKNOWN -> "Readiness not fully confirmed"
        StatusLevel.PROTECTED -> "Ready — some areas require sign-in"
        else -> "All systems ready"
    }

    private fun pillText(overall: StatusLevel): String = when (overall) {
        StatusLevel.DOWN -> "Needs attention"
        StatusLevel.DEGRADED -> "Degraded"
        StatusLevel.UNKNOWN -> "Checking"
        StatusLevel.PROTECTED -> "Ready (protected)"
        else -> "Ready"
    }

    private const val RANK_HEALTHY = 0
    private const val RANK_PROTECTED = 1
    private const val RANK_UNKNOWN = 2
    private const val RANK_DEGRADED = 3
    private const val RANK_DOWN = 4
    private const val RUNTIME_AREA_NAME = "Launcher runtime"
}
