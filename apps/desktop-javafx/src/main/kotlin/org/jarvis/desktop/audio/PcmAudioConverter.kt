package org.jarvis.desktop.audio

import javax.sound.sampled.AudioFormat

/**
 * Pure, deterministic PCM conversion used by [AudioRecorder] to bridge a microphone's *native*
 * capture format to the exact format Vosk STT expects over the voice WebSocket:
 * **16 kHz, mono, 16-bit signed little-endian PCM**.
 *
 * Why this exists: opening a USB mic (e.g. "T1 USB Audio") directly at 16 kHz mono is rejected by
 * `javax.sound` — the device only advertises its native rates/channels (typically 48 kHz stereo).
 * The audit found `command.recording.started` = 0 for exactly this reason: the recorder tried to
 * open an unsupported line and every wake session died with
 * `line with format PCM_SIGNED 16000.0 Hz, 16 bit, mono … not supported`. The fix is to capture in
 * a supported native format and convert here.
 *
 * All functions are stateless except [Resampler], which keeps the minimal interpolation state
 * needed to avoid clicks across streaming chunk boundaries.
 */
object PcmAudioConverter {

    const val TARGET_SAMPLE_RATE = 16_000
    const val TARGET_BITS = 16
    const val TARGET_CHANNELS = 1

    /** The exact output format produced by [nativeToTargetPcm]: 16 kHz mono 16-bit signed LE. */
    val TARGET_FORMAT: AudioFormat =
        AudioFormat(TARGET_SAMPLE_RATE.toFloat(), TARGET_BITS, TARGET_CHANNELS, true, false)

    /**
     * Decode a buffer of interleaved native-format PCM into **mono 16-bit signed samples**.
     * Handles 8/16/24/32-bit, signed/unsigned, little/big-endian, any channel count.
     * Multi-channel frames are down-mixed by averaging channels (no clipping — the average of
     * in-range samples is always in range). Trailing bytes that don't complete a frame are ignored.
     *
     * @throws IllegalArgumentException for an unsupported sample size.
     */
    fun decodeToMonoPcm16(data: ByteArray, format: AudioFormat): ShortArray {
        val bits = format.sampleSizeInBits
        val bytesPerSample = bits / 8
        require(bytesPerSample in 1..4) { "unsupported sampleSizeInBits=$bits" }
        val channels = format.channels.coerceAtLeast(1)
        val frameBytes = bytesPerSample * channels
        if (frameBytes <= 0) return ShortArray(0)
        val frames = data.size / frameBytes
        val out = ShortArray(frames)
        val bigEndian = format.isBigEndian
        val signed = format.encoding == AudioFormat.Encoding.PCM_SIGNED

        var pos = 0
        for (f in 0 until frames) {
            var acc = 0L
            for (c in 0 until channels) {
                acc += readSampleAsPcm16(data, pos, bytesPerSample, bigEndian, signed).toLong()
                pos += bytesPerSample
            }
            val mono = (acc / channels)
            out[f] = clampToShort(mono)
        }
        return out
    }

    /** Read one native sample at [offset] and scale it into the 16-bit signed range. */
    private fun readSampleAsPcm16(
        data: ByteArray,
        offset: Int,
        bytesPerSample: Int,
        bigEndian: Boolean,
        signed: Boolean,
    ): Int {
        // Assemble the raw little-endian value first.
        var raw = 0L
        if (bigEndian) {
            for (i in 0 until bytesPerSample) {
                raw = (raw shl 8) or (data[offset + i].toLong() and 0xFF)
            }
        } else {
            for (i in bytesPerSample - 1 downTo 0) {
                raw = (raw shl 8) or (data[offset + i].toLong() and 0xFF)
            }
        }
        val totalBits = bytesPerSample * 8
        // Sign-extend / center to a signed integer of the native width.
        val signedVal: Long = if (signed) {
            val signBit = 1L shl (totalBits - 1)
            if (raw and signBit != 0L) raw - (1L shl totalBits) else raw
        } else {
            // Unsigned: center around zero (e.g. 8-bit WAV is unsigned 0..255 → -128..127).
            raw - (1L shl (totalBits - 1))
        }
        // Scale native width down/up to 16-bit.
        return when {
            totalBits == 16 -> signedVal.toInt()
            totalBits < 16 -> (signedVal shl (16 - totalBits)).toInt()
            else -> (signedVal shr (totalBits - 16)).toInt()
        }
    }

    /**
     * Full native→target conversion for one streaming chunk: decode to mono 16-bit, resample to
     * 16 kHz using the supplied stateful [resampler], and emit little-endian bytes ready for the
     * voice WebSocket. Returns an empty array for an empty input.
     */
    fun nativeToTargetPcm(data: ByteArray, sourceFormat: AudioFormat, resampler: Resampler): ByteArray {
        if (data.isEmpty()) return ByteArray(0)
        val mono = decodeToMonoPcm16(data, sourceFormat)
        val resampled = resampler.resample(mono)
        return shortsToLittleEndianBytes(resampled)
    }

    fun shortsToLittleEndianBytes(samples: ShortArray): ByteArray {
        val out = ByteArray(samples.size * 2)
        var i = 0
        for (s in samples) {
            out[i++] = (s.toInt() and 0xFF).toByte()
            out[i++] = ((s.toInt() shr 8) and 0xFF).toByte()
        }
        return out
    }

    private fun clampToShort(v: Long): Short = when {
        v > Short.MAX_VALUE -> Short.MAX_VALUE
        v < Short.MIN_VALUE -> Short.MIN_VALUE
        else -> v.toShort()
    }

    /**
     * Streaming linear-interpolation resampler from [inputRate] to [outputRate].
     *
     * Keeps just enough state (the previous input sample + fractional phase) to produce a
     * click-free continuous stream across many [resample] calls. When the rates are equal it is a
     * zero-cost identity pass-through. Not thread-safe — one instance per recording session.
     */
    class Resampler(private val inputRate: Int, private val outputRate: Int) {
        init {
            require(inputRate > 0 && outputRate > 0) { "rates must be positive" }
        }

        /** input samples advanced per output sample (>1 = downsample). */
        private val ratio: Double = inputRate.toDouble() / outputRate.toDouble()
        private val identity = inputRate == outputRate
        private var last: Short = 0
        private var primed = false
        /** fractional position of the next output sample, measured past [last] in input samples. */
        private var phase = 0.0

        fun resample(input: ShortArray): ShortArray {
            if (identity) return input.copyOf()
            if (input.isEmpty()) return ShortArray(0)
            // Worst-case output size for upsampling; ArrayList grows if needed.
            val out = ArrayList<Short>((input.size / ratio).toInt() + 2)
            var i = 0
            if (!primed) {
                last = input[0]
                primed = true
                phase = 0.0
                i = 1
                if (input.size == 1) return ShortArray(0) // wait for the next chunk to interpolate
            }
            while (i < input.size) {
                val cur = input[i]
                while (phase < 1.0) {
                    val interp = last + (cur - last) * phase
                    out.add(clampToShort(Math.round(interp)))
                    phase += ratio
                }
                phase -= 1.0
                last = cur
                i++
            }
            return out.toShortArray()
        }
    }
}
