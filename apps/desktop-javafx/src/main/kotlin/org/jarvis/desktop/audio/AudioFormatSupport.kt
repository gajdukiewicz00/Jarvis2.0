package org.jarvis.desktop.audio

import org.slf4j.LoggerFactory
import javax.sound.sampled.AudioFormat
import javax.sound.sampled.AudioSystem
import javax.sound.sampled.DataLine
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
}
