package org.jarvis.desktop.service.wake

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import okhttp3.Call
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.slf4j.LoggerFactory
import java.io.Closeable
import java.util.concurrent.TimeUnit

/**
 * Production [WakeSidecarClient] over okhttp (already a project dependency, used
 * by `PcControlWebSocketClient`). Short requests use a small-timeout client; the
 * SSE stream uses a separate readTimeout=0 client and reads `text/event-stream`
 * lines directly (`data: {json}`) on a daemon thread — no okhttp-sse module
 * needed. The provider depends only on [WakeSidecarClient], so this class is
 * never referenced from tests.
 *
 * Endpoints (relative to [baseUrl]):
 *   GET  /health       → {"status":"UP"|..., "engine": "..."}
 *   GET  /devices      → {"devices":["..."]}  (or a bare JSON array)
 *   POST /start        → 200 on success; 503 / {"error":"vosk_not_installed"}
 *   POST /stop         → 200 on success
 *   GET  /events       → text/event-stream of `data: {json}` lines
 *   GET  /diagnostics  → {"installed":bool,"models":[...],...}
 */
class OkHttpWakeSidecarClient(
    baseUrl: String,
    private val shortClient: OkHttpClient = defaultShortClient(),
    private val streamClient: OkHttpClient = defaultStreamClient(),
    // Self-test / calibrate RECORD a few seconds of audio, so they need a longer (but still
    // bounded) read timeout than the short polling client — they must never hang the caller.
    private val testClient: OkHttpClient = defaultTestClient()
) : WakeSidecarClient {

    private val logger = LoggerFactory.getLogger(OkHttpWakeSidecarClient::class.java)
    private val base = baseUrl.trimEnd('/')
    private val json = Json { ignoreUnknownKeys = true }

    override fun health(): SidecarHealth {
        return try {
            shortClient.newCall(Request.Builder().url("$base/health").get().build()).execute().use { resp ->
                val body = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) return SidecarHealth(false, detail = "HTTP ${resp.code}")
                val obj = runCatching { json.parseToJsonElement(body).jsonObject }.getOrNull()
                val status = obj?.get("status")?.jsonPrimitive?.contentOrNull
                val up = obj?.get("up")?.jsonPrimitive?.booleanOrNull
                    ?: status?.equals("UP", ignoreCase = true)
                    ?: true
                SidecarHealth(up, engine = obj?.get("engine")?.jsonPrimitive?.contentOrNull, detail = status)
            }
        } catch (e: Exception) {
            SidecarHealth(false, detail = e.message)
        }
    }

    override fun devices(): List<String> {
        return try {
            shortClient.newCall(Request.Builder().url("$base/devices").get().build()).execute().use { resp ->
                if (!resp.isSuccessful) return emptyList()
                val element = json.parseToJsonElement(resp.body?.string().orEmpty())
                val array: JsonArray = when {
                    element is JsonArray -> element
                    else -> element.jsonObject["devices"]?.jsonArray ?: return emptyList()
                }
                // Each /devices entry is an OBJECT {id,name,...}; older/fake shapes may be a
                // bare string. Extract the display name from either form.
                array.mapNotNull { deviceDisplayName(it) }
            }
        } catch (e: Exception) {
            logger.debug("wake.sidecar.devices error: {}", e.message)
            emptyList()
        }
    }

    override fun startEngine(request: StartEngineRequest): StartEngineResponse {
        val payload = buildJsonObject {
            put("device", request.device)
            put("model", request.model)
            put("threshold", request.threshold)
            put("engine", request.engine)
        }.toString()
        return try {
            val httpReq = Request.Builder()
                .url("$base/start")
                .post(payload.toRequestBody(JSON_MEDIA))
                .build()
            // /start RMS-probes microphones server-side (can take a few seconds when the
            // first-preferred mics are dead), so use the longer-timeout client — the 3s
            // shortClient would spuriously time out and force a Manual-only fallback.
            testClient.newCall(httpReq).execute().use { resp ->
                val body = resp.body?.string().orEmpty()
                val error = runCatching {
                    json.parseToJsonElement(body).jsonObject["error"]?.jsonPrimitive?.contentOrNull
                }.getOrNull()
                StartEngineResponse(started = resp.isSuccessful, statusCode = resp.code, error = error)
            }
        } catch (e: Exception) {
            StartEngineResponse(false, statusCode = 0, error = e.message)
        }
    }

    override fun stopEngine(): Boolean {
        return try {
            val httpReq = Request.Builder()
                .url("$base/stop")
                .post(EMPTY_BODY.toRequestBody(JSON_MEDIA))
                .build()
            shortClient.newCall(httpReq).execute().use { it.isSuccessful }
        } catch (e: Exception) {
            logger.debug("wake.sidecar.stop error: {}", e.message)
            false
        }
    }

    override fun pause(): Boolean = postSimple("pause")

    override fun resume(): Boolean = postSimple("resume")

    /** Short-timeout empty-body POST to a control endpoint (`/pause`, `/resume`). Never throws. */
    private fun postSimple(path: String): Boolean {
        return try {
            val httpReq = Request.Builder()
                .url("$base/$path")
                .post(EMPTY_BODY.toRequestBody(JSON_MEDIA))
                .build()
            shortClient.newCall(httpReq).execute().use { it.isSuccessful }
        } catch (e: Exception) {
            logger.debug("wake.sidecar.{} error: {}", path, e.message)
            false
        }
    }

    override fun openEvents(onEvent: (String) -> Unit, onError: (Throwable) -> Unit): Closeable {
        val request = Request.Builder()
            .url("$base/events")
            .header("Accept", "text/event-stream")
            .get()
            .build()
        val call: Call = streamClient.newCall(request)

        val reader = Thread {
            try {
                call.execute().use { resp ->
                    if (!resp.isSuccessful) {
                        onError(IllegalStateException("events HTTP ${resp.code}"))
                        return@use
                    }
                    val source = resp.body?.source() ?: run {
                        onError(IllegalStateException("events: empty body"))
                        return@use
                    }
                    while (!call.isCanceled()) {
                        val line = source.readUtf8Line() ?: break
                        val trimmed = line.trimEnd('\r')
                        if (trimmed.startsWith(SSE_DATA_PREFIX)) {
                            val payload = trimmed.substring(SSE_DATA_PREFIX.length).trimStart()
                            if (payload.isNotEmpty()) onEvent(payload)
                        }
                    }
                }
            } catch (e: Exception) {
                if (!call.isCanceled()) onError(e)
            }
        }.apply {
            name = "jarvis-wake-sse-reader"
            isDaemon = true
            start()
        }

        return Closeable {
            call.cancel()
            reader.interrupt()
        }
    }

    override fun diagnostics(): SidecarDiagnosticsData? {
        return try {
            shortClient.newCall(Request.Builder().url("$base/diagnostics").get().build()).execute().use { resp ->
                if (!resp.isSuccessful) return null
                val obj = json.parseToJsonElement(resp.body?.string().orEmpty()).jsonObject
                SidecarDiagnosticsData(
                    installed = obj["installed"]?.jsonPrimitive?.booleanOrNull,
                    models = obj["models"]?.jsonArray?.mapNotNull { it.jsonPrimitive.contentOrNull } ?: emptyList(),
                    // selectedDevice is an OBJECT {id,name,...} from the real sidecar (or a bare
                    // string in fakes) — calling .jsonPrimitive on the object threw and nulled the
                    // whole diagnostics; extract the name from either shape.
                    selectedDevice = obj["selectedDevice"]?.let { deviceDisplayName(it) },
                    listening = obj["listening"]?.jsonPrimitive?.booleanOrNull ?: false,
                    lastWakeScore = obj["lastWakeScore"]?.jsonPrimitive?.doubleOrNull,
                    lastWakeDetectedAt = obj["lastWakeDetectedAt"]?.jsonPrimitive?.contentOrNull,
                    lastError = obj["lastError"]?.jsonPrimitive?.contentOrNull,
                    paused = obj["paused"]?.jsonPrimitive?.booleanOrNull,
                    currentRms = obj["currentRms"]?.jsonPrimitive?.doubleOrNull,
                    audioSignalPresent = obj["audioSignalPresent"]?.jsonPrimitive?.booleanOrNull,
                    audioFramesReceived = obj["audioFramesReceived"]?.jsonPrimitive?.longOrNull,
                    currentScore = obj["currentScore"]?.jsonPrimitive?.doubleOrNull,
                    maximumScoreLast30Seconds = obj["maximumScoreLast30Seconds"]?.jsonPrimitive?.doubleOrNull,
                    inferenceCount = obj["inferenceCount"]?.jsonPrimitive?.longOrNull,
                    threshold = obj["threshold"]?.jsonPrimitive?.doubleOrNull,
                    modelName = obj["modelName"]?.jsonPrimitive?.contentOrNull,
                    expectedWakePhrase = obj["expectedWakePhrase"]?.jsonPrimitive?.contentOrNull,
                    ready = obj["ready"]?.jsonPrimitive?.booleanOrNull,
                    sampleRate = obj["sampleRate"]?.jsonPrimitive?.intOrNull,
                    channels = obj["channels"]?.jsonPrimitive?.intOrNull,
                    pcmFormat = obj["pcmFormat"]?.jsonPrimitive?.contentOrNull
                )
            }
        } catch (e: Exception) {
            logger.debug("wake.sidecar.diagnostics error: {}", e.message)
            null
        }
    }

    override fun selfTest(): SelfTestResult {
        return try {
            val httpReq = Request.Builder()
                .url("$base/self-test")
                .post(EMPTY_BODY.toRequestBody(JSON_MEDIA))
                .build()
            testClient.newCall(httpReq).execute().use { resp ->
                val body = resp.body?.string().orEmpty()
                val obj = runCatching { json.parseToJsonElement(body).jsonObject }.getOrNull()
                    ?: return SelfTestResult(
                        stage = "transport",
                        ok = false,
                        message = "Self-test failed: HTTP ${resp.code} with no JSON body."
                    )
                SelfTestResult(
                    stage = obj["stage"]?.jsonPrimitive?.contentOrNull ?: "unknown",
                    ok = obj["ok"]?.jsonPrimitive?.booleanOrNull ?: false,
                    maxScore = obj["maxScore"]?.jsonPrimitive?.doubleOrNull,
                    threshold = obj["threshold"]?.jsonPrimitive?.doubleOrNull,
                    message = obj["message"]?.jsonPrimitive?.contentOrNull.orEmpty()
                )
            }
        } catch (e: Exception) {
            logger.debug("wake.sidecar.self-test error: {}", e.message)
            SelfTestResult(stage = "transport", ok = false, message = "Self-test failed: ${e.message}")
        }
    }

    override fun calibrate(seconds: Int): CalibrationResult? {
        return try {
            val payload = buildJsonObject { put("seconds", seconds) }.toString()
            val httpReq = Request.Builder()
                .url("$base/calibrate")
                .post(payload.toRequestBody(JSON_MEDIA))
                .build()
            testClient.newCall(httpReq).execute().use { resp ->
                if (!resp.isSuccessful) return null
                val obj = json.parseToJsonElement(resp.body?.string().orEmpty()).jsonObject
                CalibrationResult(
                    device = obj["device"]?.let { deviceDisplayName(it) },
                    frameCount = obj["frameCount"]?.jsonPrimitive?.longOrNull ?: 0L,
                    minRms = obj["minRms"]?.jsonPrimitive?.doubleOrNull ?: 0.0,
                    avgRms = obj["avgRms"]?.jsonPrimitive?.doubleOrNull ?: 0.0,
                    maxRms = obj["maxRms"]?.jsonPrimitive?.doubleOrNull ?: 0.0,
                    signalDetected = obj["signalDetected"]?.jsonPrimitive?.booleanOrNull ?: false
                )
            }
        } catch (e: Exception) {
            logger.debug("wake.sidecar.calibrate error: {}", e.message)
            null
        }
    }

    override fun releaseMicrophone(): ReleaseMicrophoneResult? {
        return try {
            val httpReq = Request.Builder()
                .url("$base/release-microphone")
                .post(EMPTY_BODY.toRequestBody(JSON_MEDIA))
                .build()
            // Releasing closes the ALSA stream server-side (can take a beat); use the longer,
            // bounded test client so a slow release never spuriously times out on the 3s client.
            testClient.newCall(httpReq).execute().use { resp ->
                if (!resp.isSuccessful) return null
                val obj = json.parseToJsonElement(resp.body?.string().orEmpty()).jsonObject
                ReleaseMicrophoneResult(
                    success = obj["success"]?.jsonPrimitive?.booleanOrNull ?: false,
                    state = obj["state"]?.jsonPrimitive?.contentOrNull ?: "UNKNOWN",
                    streamOpen = obj["streamOpen"]?.jsonPrimitive?.booleanOrNull ?: false,
                    deviceId = obj["deviceId"]?.jsonPrimitive?.contentOrNull,
                    deviceName = obj["deviceName"]?.jsonPrimitive?.contentOrNull,
                    releaseToken = obj["releaseToken"]?.jsonPrimitive?.contentOrNull,
                    releasedAt = obj["releasedAt"]?.jsonPrimitive?.contentOrNull,
                    releaseDurationMs = obj["releaseDurationMs"]?.jsonPrimitive?.longOrNull
                )
            }
        } catch (e: Exception) {
            logger.debug("wake.sidecar.release-microphone error: {}", e.message)
            null
        }
    }

    override fun audioState(): AudioStateSnapshot? {
        return try {
            shortClient.newCall(Request.Builder().url("$base/audio-state").get().build()).execute().use { resp ->
                if (!resp.isSuccessful) return null
                val obj = json.parseToJsonElement(resp.body?.string().orEmpty()).jsonObject
                AudioStateSnapshot(
                    state = obj["state"]?.jsonPrimitive?.contentOrNull ?: "UNKNOWN",
                    streamOpen = obj["streamOpen"]?.jsonPrimitive?.booleanOrNull ?: false,
                    deviceId = obj["deviceId"]?.let { deviceDisplayName(it) },
                    releaseToken = obj["releaseToken"]?.jsonPrimitive?.contentOrNull,
                    listening = obj["listening"]?.jsonPrimitive?.booleanOrNull ?: false
                )
            }
        } catch (e: Exception) {
            logger.debug("wake.sidecar.audio-state error: {}", e.message)
            null
        }
    }

    /** Extract a device display name from a /devices or selectedDevice element that may be
     *  an object {id,name,...} (real sidecar) or a bare JSON string (fakes/legacy). */
    private fun deviceDisplayName(element: JsonElement): String? = when (element) {
        is JsonObject -> element["name"]?.jsonPrimitive?.contentOrNull
        is JsonPrimitive -> element.contentOrNull
        else -> null
    }

    companion object {
        private const val SSE_DATA_PREFIX = "data:"
        private const val EMPTY_BODY = "{}"
        private val JSON_MEDIA = "application/json; charset=utf-8".toMediaType()

        fun defaultShortClient(): OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(2, TimeUnit.SECONDS)
            .readTimeout(3, TimeUnit.SECONDS)
            .writeTimeout(3, TimeUnit.SECONDS)
            .build()

        fun defaultStreamClient(): OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(3, TimeUnit.SECONDS)
            .readTimeout(0, TimeUnit.MILLISECONDS) // SSE: keep the stream open indefinitely.
            .build()

        // Self-test / calibrate record a few seconds of audio server-side: give them room to
        // finish but keep a hard ceiling so a stuck sidecar can never hang the caller thread.
        fun defaultTestClient(): OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(3, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            .writeTimeout(5, TimeUnit.SECONDS)
            .build()
    }
}
