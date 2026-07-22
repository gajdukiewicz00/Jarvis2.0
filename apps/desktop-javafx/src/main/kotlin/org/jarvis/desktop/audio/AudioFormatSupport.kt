package org.jarvis.desktop.audio

import org.slf4j.LoggerFactory
import java.util.Locale
import javax.sound.sampled.AudioFormat
import javax.sound.sampled.AudioSystem
import javax.sound.sampled.DataLine
import javax.sound.sampled.LineUnavailableException
import javax.sound.sampled.Mixer
import javax.sound.sampled.TargetDataLine

/**
 * Negotiates a capture [AudioFormat] a microphone actually supports.
 *
 * The old recorder hardcoded 16 kHz mono and called `line.open()` with it — USB mics reject that
 * because they only advertise native rates (48/44.1 kHz) and often stereo, which is why command
 * recording never once started (audit: `command.recording.started` = 0). We instead pick a format
 * the device advertises and let [PcmAudioConverter] bridge it to the 16 kHz mono STT format.
 */
object AudioFormatSupport {
    private val logger = LoggerFactory.getLogger(AudioFormatSupport::class.java)

    /** Preferred capture rates, best first (native USB rates before the STT rate). */
    private val PREFERRED_RATES = floatArrayOf(48_000f, 44_100f, 32_000f, 16_000f, 8_000f)
    private val PREFERRED_CHANNELS = intArrayOf(1, 2)
    private val PREFERRED_BITS = intArrayOf(16, 24, 32, 8)

    /**
     * Choose the best concrete capture format from a device's advertised [supported] formats.
     * Concrete = a real sample rate and sample size (not `AudioSystem.NOT_SPECIFIED`). Prefers
     * higher native rates, fewer channels, and 16-bit signed PCM. Pure function for testability.
     */
    fun pickCaptureFormat(supported: List<AudioFormat>): AudioFormat? {
        val concrete = supported.filter {
            it.sampleRate > 0f && it.sampleSizeInBits > 0 &&
                (it.encoding == AudioFormat.Encoding.PCM_SIGNED ||
                    it.encoding == AudioFormat.Encoding.PCM_UNSIGNED)
        }
        if (concrete.isEmpty()) return null
        return concrete.minByOrNull { fmt ->
            val rateRank = PREFERRED_RATES.indexOfFirst { it == fmt.sampleRate }
                .let { if (it < 0) PREFERRED_RATES.size else it }
            val chRank = PREFERRED_CHANNELS.indexOfFirst { it == fmt.channels }
                .let { if (it < 0) PREFERRED_CHANNELS.size else it }
            val bitRank = PREFERRED_BITS.indexOfFirst { it == fmt.sampleSizeInBits }
                .let { if (it < 0) PREFERRED_BITS.size else it }
            // rate dominates, then channels, then bit depth.
            (rateRank * 100 + chRank * 10 + bitRank).toDouble()
        }
    }

    /**
     * Negotiate a supported capture format on [mixer]. First tries an explicit candidate matrix
     * (rate × channels × bits) via `isLineSupported`; if the mixer advertises wildcard/NOT_SPECIFIED
     * formats, falls back to scanning its target-line formats with [pickCaptureFormat] and
     * substituting a preferred rate for any unspecified one. Returns null when no capture format
     * can be opened.
     */
    fun negotiateCaptureFormat(mixer: Mixer): AudioFormat? {
        for (rate in PREFERRED_RATES) {
            for (ch in PREFERRED_CHANNELS) {
                for (bits in intArrayOf(16, 24, 32)) {
                    val f = AudioFormat(rate, bits, ch, true, false)
                    if (mixer.isLineSupported(DataLine.Info(TargetDataLine::class.java, f))) {
                        logger.info(
                            "command.audio.native_format rate={} channels={} bits={} signed=true endian=LE (candidate-match)",
                            rate.toInt(), ch, bits,
                        )
                        return f
                    }
                }
            }
        }
        // Fallback: scan whatever the target lines advertise.
        val advertised = mixer.targetLineInfo
            .filterIsInstance<DataLine.Info>()
            .flatMap { it.formats.toList() }
            .map { substituteUnspecified(it) }
        val picked = pickCaptureFormat(advertised)
        if (picked != null) {
            logger.info(
                "command.audio.native_format rate={} channels={} bits={} endian={} (advertised-scan)",
                picked.sampleRate.toInt(), picked.channels, picked.sampleSizeInBits,
                if (picked.isBigEndian) "BE" else "LE",
            )
        }
        return picked
    }

    /** Replace `NOT_SPECIFIED` rate/channels/bits with concrete preferred defaults. */
    private fun substituteUnspecified(f: AudioFormat): AudioFormat {
        val rate = if (f.sampleRate <= 0f) 48_000f else f.sampleRate
        val bits = if (f.sampleSizeInBits <= 0) 16 else f.sampleSizeInBits
        val ch = if (f.channels <= 0) 1 else f.channels
        val signed = f.encoding != AudioFormat.Encoding.PCM_UNSIGNED
        return AudioFormat(rate, bits, ch, signed, f.isBigEndian)
    }

    /** True when [format] already matches the 16 kHz mono 16-bit LE STT target (no conversion). */
    fun isTargetFormat(format: AudioFormat): Boolean =
        format.sampleRate == PcmAudioConverter.TARGET_SAMPLE_RATE.toFloat() &&
            format.channels == PcmAudioConverter.TARGET_CHANNELS &&
            format.sampleSizeInBits == PcmAudioConverter.TARGET_BITS &&
            !format.isBigEndian &&
            format.encoding == AudioFormat.Encoding.PCM_SIGNED

    // ─────────────────────────────────────────────────────────────────────────────────────────
    // Phase 5 — REAL-OPEN FORMAT PROBE
    //
    // The audit's second finding: `Mixer.isLineSupported()` returned TRUE for 48000/mono which then
    // FAILED to `open()` — so metadata support is NOT proof. Selection must actually `line.open()`
    // each candidate (bounded, closed immediately) and pick only one that TRULY opens. We must not
    // assume T1 is mono either, so both mono and stereo candidates are tried in a fixed order.
    // ─────────────────────────────────────────────────────────────────────────────────────────

    /** Why a real `open()` on a candidate format failed — mapped from the thrown exception. */
    enum class OpenFailureClass {
        /** The format itself is not accepted by the line (Java Sound `IllegalArgumentException`). */
        FORMAT_UNSUPPORTED,

        /** The device is held by another owner (the sidecar's raw ALSA stream) — TRANSIENT/retryable. */
        DEVICE_BUSY,

        /** The OS refused access to the capture device (`SecurityException` / "permission" / "access denied"). */
        PERMISSION_DENIED,

        /** The device vanished mid-probe (unplugged): "no such device" / "disconnected". */
        DEVICE_DISCONNECTED,

        /** The Java Sound service provider errored (mixer/SPI failure). */
        PROVIDER_ERROR,

        /** Anything not classifiable from the exception. */
        UNKNOWN_OPEN_FAILURE
    }

    /** One probed candidate: the format, whether metadata *claimed* support, and the real-open result. */
    data class CandidateProbe(
        val format: AudioFormat,
        val metadataSupported: Boolean,
        val openProbeSucceeded: Boolean,
        val failure: OpenFailureClass?
    )

    /** Outcome of [probeCaptureFormat]: the first format that truly opened (or null) + every probe. */
    data class ProbeResult(
        val selected: AudioFormat?,
        val candidates: List<CandidateProbe>
    ) {
        /** Compact, log-friendly diagnostics for every candidate that was tried. */
        fun diagnostics(): String = candidates.joinToString("; ") { c ->
            "{format=${describe(c.format)} metaSupported=${c.metadataSupported} " +
                "openProbeSucceeded=${c.openProbeSucceeded} failure=${c.failure ?: "-"}}"
        }
    }

    /** The TRANSIENT failure classes worth retrying (the device is busy, not fundamentally wrong). */
    fun isTransient(failure: OpenFailureClass?): Boolean = failure == OpenFailureClass.DEVICE_BUSY

    /**
     * Map an `open()`/`getLine()` failure to an [OpenFailureClass]. `IllegalArgumentException` means
     * the FORMAT is wrong; `SecurityException` means PERMISSION; a `LineUnavailableException` means
     * the line couldn't be acquired — its message disambiguates busy vs. disconnected vs. permission
     * (note: Java Sound's generic "not supported" wording on a `LineUnavailableException` actually
     * denotes a busy/unopenable line, so it maps to DEVICE_BUSY, not FORMAT_UNSUPPORTED).
     */
    fun classifyOpenFailure(t: Throwable): OpenFailureClass {
        val msg = (t.message ?: "").lowercase(Locale.ROOT)
        return when {
            t is SecurityException -> OpenFailureClass.PERMISSION_DENIED
            msg.contains("permission") || msg.contains("access denied") || msg.contains("not permitted") ->
                OpenFailureClass.PERMISSION_DENIED
            msg.contains("no such device") || msg.contains("disconnected") || msg.contains("not present") ||
                msg.contains("no such file") || msg.contains("cannot find the device") ->
                OpenFailureClass.DEVICE_DISCONNECTED
            msg.contains("busy") || msg.contains("resource temporarily unavailable") ||
                msg.contains("in use") || msg.contains("already open") ->
                OpenFailureClass.DEVICE_BUSY
            t is IllegalArgumentException -> OpenFailureClass.FORMAT_UNSUPPORTED
            msg.contains("provider") || msg.contains("no line matching") && t !is LineUnavailableException ->
                OpenFailureClass.PROVIDER_ERROR
            // A bare LineUnavailableException (incl. Java Sound's generic "not supported") = busy line.
            t is LineUnavailableException -> OpenFailureClass.DEVICE_BUSY
            else -> OpenFailureClass.UNKNOWN_OPEN_FAILURE
        }
    }

    /**
     * The fixed candidate order Phase 5 requires: advertised native → 48000/mono → 48000/stereo →
     * 44100/mono → 44100/stereo → other preferred combos. [advertisedNative] is the format the mixer
     * advertises (from [negotiateCaptureFormat]); it leads so a device that honestly supports its own
     * native format is tried first. Deduplicated, order-preserving. Never assumes mono.
     */
    fun buildCandidateFormats(advertisedNative: AudioFormat?): List<AudioFormat> {
        val ordered = ArrayList<AudioFormat>()
        advertisedNative?.let { ordered.add(it) }
        ordered.add(AudioFormat(48_000f, 16, 1, true, false)) // 48000/mono/S16LE
        ordered.add(AudioFormat(48_000f, 16, 2, true, false)) // 48000/stereo/S16LE
        ordered.add(AudioFormat(44_100f, 16, 1, true, false)) // 44100/mono
        ordered.add(AudioFormat(44_100f, 16, 2, true, false)) // 44100/stereo
        // "other": the remaining preferred rates × channels at 16-bit signed LE, thorough but bounded.
        for (rate in floatArrayOf(32_000f, 16_000f, 8_000f)) {
            for (ch in intArrayOf(1, 2)) ordered.add(AudioFormat(rate, 16, ch, true, false))
        }
        return ordered.distinctBy { formatKey(it) }
    }

    /**
     * Probe [candidates] IN ORDER by really opening each one via [tryOpen] (which MUST open then
     * immediately close, never leaving a line open). [metadataSupported] is recorded as a pre-filter
     * hint only — it is NEVER the sole proof; a candidate is selected only when its real open
     * succeeds. Stops at (and returns) the first format that opens. Pure/deterministic given its
     * seams, so tests drive it with a fake that opens some formats and throws for others.
     */
    fun probeCaptureFormat(
        candidates: List<AudioFormat>,
        metadataSupported: (AudioFormat) -> Boolean,
        tryOpen: (AudioFormat) -> Unit
    ): ProbeResult {
        val probes = ArrayList<CandidateProbe>(candidates.size)
        var selected: AudioFormat? = null
        for (fmt in candidates) {
            val meta = runCatching { metadataSupported(fmt) }.getOrDefault(false)
            val failure = try {
                tryOpen(fmt)
                null
            } catch (t: Throwable) {
                classifyOpenFailure(t)
            }
            val opened = failure == null
            probes.add(CandidateProbe(fmt, meta, opened, failure))
            if (opened) {
                selected = fmt
                break
            }
        }
        return ProbeResult(selected, probes)
    }

    /**
     * Real-open negotiation against a live [mixer]: build the candidate matrix (advertised native
     * first), then [probeCaptureFormat] by actually opening+closing a [TargetDataLine] for each.
     * Returns the [ProbeResult]; `selected` is guaranteed to be a format that TRULY opened on this
     * device right now. Never leaves a probe line open (each open is closed in a `finally`).
     */
    fun negotiateOpenableFormat(mixer: Mixer): ProbeResult {
        val advertised = negotiateCaptureFormat(mixer)
        val candidates = buildCandidateFormats(advertised)
        val result = probeCaptureFormat(
            candidates = candidates,
            metadataSupported = { fmt ->
                mixer.isLineSupported(DataLine.Info(TargetDataLine::class.java, fmt))
            },
            tryOpen = { fmt -> openAndCloseProbe(mixer, fmt) }
        )
        if (result.selected != null) {
            logger.info(
                "command.audio.format_probe selected={} candidates=[{}]",
                describe(result.selected), result.diagnostics(),
            )
        } else {
            logger.error("command.audio.format_probe.no_openable_format candidates=[{}]", result.diagnostics())
        }
        return result
    }

    /** Open a capture line in [format] on [mixer] then immediately close it — the real-open proof. */
    private fun openAndCloseProbe(mixer: Mixer, format: AudioFormat) {
        val info = DataLine.Info(TargetDataLine::class.java, format)
        val line = mixer.getLine(info) as TargetDataLine
        try {
            line.open(format)
        } finally {
            runCatching { line.close() }
        }
    }

    /** Stable identity for dedup — a format's audible/binary shape (ignores frame-size derivation). */
    private fun formatKey(f: AudioFormat): String =
        "${f.sampleRate}/${f.sampleSizeInBits}/${f.channels}/${f.encoding}/${f.isBigEndian}"

    /** Compact human-readable format description for logs. */
    fun describe(f: AudioFormat): String =
        "${f.sampleRate.toInt()}Hz/${f.channels}ch/${f.sampleSizeInBits}bit/" +
            "${if (f.isBigEndian) "BE" else "LE"}/${f.encoding}"
}
