package org.jarvis.desktop.audio

import org.slf4j.LoggerFactory
import javax.sound.sampled.AudioSystem
import javax.sound.sampled.DataLine
import javax.sound.sampled.TargetDataLine

/**
 * Microphone diagnostic mode for the P0 capture path. Enumerates every Java Sound mixer, marks the
 * ones that can actually capture, shows the native format [AudioFormatSupport] would negotiate, and
 * flags playback devices (e.g. "alsa_playback.java") that must never be recorded from. Pure
 * enumeration — it does NOT open lines or require a signal, so it is safe to run headless and is the
 * first thing to check when "wake fires but nothing records".
 */
object MicrophoneDiagnostics {
    private val logger = LoggerFactory.getLogger(MicrophoneDiagnostics::class.java)

    data class DeviceReport(
        val index: Int,
        val name: String,
        val canCapture: Boolean,
        val negotiatedFormat: String?,
        val note: String,
    )

    /** Build a structured report for every mixer, capture-capable first. */
    fun scan(): List<DeviceReport> {
        val reports = ArrayList<DeviceReport>()
        val infos = AudioSystem.getMixerInfo()
        for ((i, info) in infos.withIndex()) {
            val name = info.name ?: "(unnamed)"
            val looksPlayback = PLAYBACK_TOKENS.any { name.lowercase().contains(it) }
            val mixer = runCatching { AudioSystem.getMixer(info) }.getOrNull()
            val hasCaptureLine = mixer?.targetLineInfo
                ?.any { it is DataLine.Info && TargetDataLine::class.java.isAssignableFrom(it.lineClass) }
                ?: false
            val canCapture = hasCaptureLine && !looksPlayback
            val negotiated = if (canCapture && mixer != null) {
                runCatching { AudioFormatSupport.negotiateCaptureFormat(mixer) }.getOrNull()
                    ?.let { "${it.sampleRate.toInt()}Hz/${it.channels}ch/${it.sampleSizeInBits}bit" }
            } else {
                null
            }
            val note = when {
                looksPlayback -> "REJECTED: playback device — never record command audio from this"
                !hasCaptureLine -> "no capture line"
                negotiated == null -> "capture line present but no openable format negotiated"
                else -> "capture OK → converts to ${PcmAudioConverter.TARGET_SAMPLE_RATE}Hz/mono/16bit"
            }
            reports.add(DeviceReport(i, name, canCapture, negotiated, note))
        }
        return reports.sortedByDescending { it.canCapture }
    }

    /** Human-readable multi-line diagnostic, also emitted to the log. */
    fun render(): String {
        val lines = scan().joinToString("\n") { r ->
            "  [${if (r.canCapture) "CAPTURE" else "  --   "}] #${r.index} '${r.name}' " +
                "native=${r.negotiatedFormat ?: "-"} — ${r.note}"
        }
        val out = "microphone.diagnostics (${scan().count { it.canCapture }} capture device(s))\n$lines"
        logger.info(out)
        return out
    }

    private val PLAYBACK_TOKENS = listOf("playback", "output", "monitor", "sink", "speaker")
}
