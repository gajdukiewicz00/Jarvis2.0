package org.jarvis.desktop.audio

import org.slf4j.LoggerFactory
import java.io.ByteArrayOutputStream
import java.util.Locale
import java.util.concurrent.atomic.AtomicLong
import javax.sound.sampled.*
import kotlin.concurrent.thread
import kotlin.math.sqrt

/**
 * Audio recorder for capturing microphone input for command recognition.
 *
 * Opens the selected capture device in a **supported native format** ([AudioFormatSupport]) and
 * converts each captured chunk to the STT target format (16 kHz mono 16-bit signed LE) via
 * [PcmAudioConverter] before streaming it out. This is the P0 fix for the audit's headline bug:
 * the old recorder opened the line directly at 16 kHz mono, which USB mics reject, so command audio
 * never started (`command.recording.started` = 0). Now capture uses the device's native rate and
 * downmix+resample produces the exact bytes Vosk expects.
 *
 * Thread-safe: the recording flag is volatile and checked in the recording loop. Call
 * [stopRecording] to immediately stop capture and release the OS capture line.
 */
class AudioRecorder {
    private val logger = LoggerFactory.getLogger(AudioRecorder::class.java)

    private var targetLine: TargetDataLine? = null
    @Volatile private var recording = false
    private var recordingThread: Thread? = null

    // Diagnostics (P0.5) — exposed for VoiceTab/diagnostics panels.
    @Volatile var nativeFormat: AudioFormat? = null
        private set
    private val capturedFrameCount = AtomicLong(0)
    private val resampledFrameCount = AtomicLong(0)
    @Volatile var lastRms: Double = 0.0
        private set
    @Volatile var signalPresent: Boolean = false
        private set

    /**
     * A resolved real capture microphone: a display name plus the exact [Mixer.Info] to open the
     * line from. VoiceTab resolves this via [org.jarvis.desktop.service.WakeWordInputDevices] so
     * playback devices ("alsa_playback.java") are never chosen — see [startRecording].
     */
    data class CaptureDevice(val name: String, val mixerInfo: Mixer.Info)

    /** Returns true if currently recording */
    val isRecording: Boolean get() = recording

    val capturedFrames: Long get() = capturedFrameCount.get()
    val resampledFrames: Long get() = resampledFrameCount.get()

    fun startRecording(
        captureDevice: CaptureDevice?,
        onAudioCaptured: (ByteArray) -> Unit,
        onError: (Exception) -> Unit,
        onChunkCaptured: ((ByteArray) -> Unit)? = null
    ) {
        if (recording) {
            logger.warn("Already recording, ignoring start request")
            return
        }

        try {
            // Refuse to record from anything but a resolved real capture device. Falling back to
            // the JVM default line (a PLAYBACK device on this host) is exactly the old silent-
            // failure; a missing/non-capture device is a hard, LOGGED error instead.
            if (captureDevice == null) {
                val msg = "command.recording.rejected reason=NO_CAPTURE_DEVICE " +
                    "(no real microphone resolved; refusing to record from the default line, which may be playback)"
                logger.error(msg)
                onError(IllegalStateException(msg))
                return
            }

            logger.info("command.audio.device.selected device='{}'", captureDevice.name)

            val mixer = AudioSystem.getMixer(captureDevice.mixerInfo)

            // Negotiate a NATIVE format the device actually supports (48 kHz stereo etc.), instead
            // of forcing 16 kHz mono which the device rejects.
            val native = AudioFormatSupport.negotiateCaptureFormat(mixer)
            if (native == null) {
                val msg = "command.recording.rejected reason=NO_SUPPORTED_CAPTURE_FORMAT device='${captureDevice.name}'"
                logger.error(msg)
                onError(IllegalStateException(msg))
                return
            }
            nativeFormat = native

            val info = DataLine.Info(TargetDataLine::class.java, native)
            if (!mixer.isLineSupported(info)) {
                val msg = "command.recording.rejected reason=NOT_A_CAPTURE_LINE device='${captureDevice.name}'"
                logger.error(msg)
                onError(IllegalStateException(msg))
                return
            }

            val line = mixer.getLine(info) as TargetDataLine
            targetLine = line
            line.open(native)
            line.start()
            recording = true
            capturedFrameCount.set(0)
            resampledFrameCount.set(0)
            signalPresent = false

            val resampler = PcmAudioConverter.Resampler(native.sampleRate.toInt(), PcmAudioConverter.TARGET_SAMPLE_RATE)
            val passthrough = AudioFormatSupport.isTargetFormat(native)

            logger.info(
                "command.audio.capture_started device='{}' nativeRate={} nativeChannels={} nativeBits={} target=16000/mono/16 passthrough={}",
                captureDevice.name, native.sampleRate.toInt(), native.channels, native.sampleSizeInBits, passthrough,
            )
            logger.info(
                "command.audio.output_format rate=16000 channels=1 bits=16 signed=true endian=LE",
            )
            logger.info("command.recording.started device='{}' capture=true", captureDevice.name)

            val convertedAll = ByteArrayOutputStream()
            val frameBytes = (native.sampleSizeInBits / 8) * native.channels.coerceAtLeast(1)

            recordingThread = thread(name = "AudioRecorder", isDaemon = true) {
                // ~100 ms native buffer, frame-aligned.
                val bufSize = ((native.sampleRate.toInt() / 10) * frameBytes).coerceAtLeast(frameBytes * 160)
                val buffer = ByteArray(bufSize)
                var firstSignalLogged = false
                var frameLogTick = 0L
                try {
                    while (recording && targetLine != null) {
                        val l = targetLine ?: break
                        val bytesRead = l.read(buffer, 0, buffer.size)
                        if (bytesRead > 0 && recording) {
                            val nativeChunk = buffer.copyOfRange(0, bytesRead)
                            capturedFrameCount.addAndGet((bytesRead / frameBytes).toLong())

                            // Decode → mono 16-bit → resample to 16 kHz → LE bytes.
                            val mono = PcmAudioConverter.decodeToMonoPcm16(nativeChunk, native)
                            updateSignal(mono)
                            if (!firstSignalLogged && signalPresent) {
                                logger.info("command.audio.signal_detected rms={}", fmtRms(lastRms))
                                firstSignalLogged = true
                            }
                            val converted = if (passthrough) {
                                PcmAudioConverter.shortsToLittleEndianBytes(mono)
                            } else {
                                PcmAudioConverter.shortsToLittleEndianBytes(resampler.resample(mono))
                            }
                            if (converted.isNotEmpty()) {
                                resampledFrameCount.addAndGet((converted.size / 2).toLong())
                                // Stream to the WS unconditionally, but bound the in-memory legacy
                                // WAV buffer so a stuck/very long session can't grow it without limit.
                                if (convertedAll.size() < MAX_LEGACY_WAV_BYTES) {
                                    convertedAll.write(converted)
                                }
                                onChunkCaptured?.invoke(converted)
                                if (frameLogTick++ % 20 == 0L) {
                                    logger.debug(
                                        "command.audio.frame_received capturedFrames={} resampledFrames={} rms={}",
                                        capturedFrameCount.get(), resampledFrameCount.get(), fmtRms(lastRms),
                                    )
                                }
                            }
                        }
                    }

                    logger.debug("Recording loop exited, recording={}", recording)

                    // Legacy WAV callback (target-format PCM wrapped as a 16 kHz mono WAV).
                    if (convertedAll.size() > 0) {
                        onAudioCaptured(convertToWav(convertedAll.toByteArray()))
                    }
                } catch (e: InterruptedException) {
                    logger.debug("Recording thread interrupted")
                } catch (e: Exception) {
                    if (recording) {
                        logger.error("Error in recording loop", e)
                        onError(e)
                    }
                }
            }
        } catch (e: Exception) {
            recording = false
            logger.error("Failed to start recording", e)
            onError(e)
        }
    }

    /** Rolling RMS on the mono 16-bit samples; sets [signalPresent] once above the noise floor. */
    private fun updateSignal(mono: ShortArray) {
        if (mono.isEmpty()) return
        var sumSq = 0.0
        for (s in mono) {
            val n = s.toDouble() / Short.MAX_VALUE
            sumSq += n * n
        }
        val rms = sqrt(sumSq / mono.size)
        lastRms = rms
        if (rms > SIGNAL_RMS_THRESHOLD) signalPresent = true
    }

    /**
     * Stop recording immediately. Thread-safe; callable from any thread. Always releases the OS
     * capture line so the source-output file descriptor is freed every command.
     */
    fun stopRecording() {
        if (!recording) return

        logger.info("command.recording.stopping")
        recording = false

        try {
            targetLine?.flush()
            targetLine?.stop()
            targetLine?.close()
        } catch (e: Exception) {
            logger.debug("Error closing audio line", e)
        }
        targetLine = null

        try {
            recordingThread?.interrupt()
            recordingThread?.join(1500)
            if (recordingThread?.isAlive == true) {
                logger.warn("AudioRecorder thread did not exit within 1500ms")
            }
        } catch (e: Exception) {
            logger.debug("Error interrupting recording thread", e)
        }
        recordingThread = null
        logger.debug("Audio recording stopped (capturedFrames={} resampledFrames={})", capturedFrameCount.get(), resampledFrameCount.get())
    }

    private fun convertToWav(pcmData: ByteArray): ByteArray {
        val output = ByteArrayOutputStream()
        output.write("RIFF".toByteArray())
        writeInt(output, 36 + pcmData.size)
        output.write("WAVE".toByteArray())
        output.write("fmt ".toByteArray())
        writeInt(output, 16)
        writeShort(output, 1) // PCM
        writeShort(output, PcmAudioConverter.TARGET_CHANNELS)
        writeInt(output, PcmAudioConverter.TARGET_SAMPLE_RATE)
        writeInt(output, PcmAudioConverter.TARGET_SAMPLE_RATE * PcmAudioConverter.TARGET_CHANNELS * (PcmAudioConverter.TARGET_BITS / 8))
        writeShort(output, PcmAudioConverter.TARGET_CHANNELS * (PcmAudioConverter.TARGET_BITS / 8))
        writeShort(output, PcmAudioConverter.TARGET_BITS)
        output.write("data".toByteArray())
        writeInt(output, pcmData.size)
        output.write(pcmData)
        return output.toByteArray()
    }

    private fun writeInt(out: ByteArrayOutputStream, value: Int) {
        out.write(value and 0xFF)
        out.write((value shr 8) and 0xFF)
        out.write((value shr 16) and 0xFF)
        out.write((value shr 24) and 0xFF)
    }

    private fun writeShort(out: ByteArrayOutputStream, value: Int) {
        out.write(value and 0xFF)
        out.write((value shr 8) and 0xFF)
    }

    /** Locale-independent RMS formatting so `command.audio.*` logs never emit a comma decimal. */
    private fun fmtRms(v: Double): String = String.format(Locale.ROOT, "%.4f", v)

    companion object {
        /** Below this normalized RMS the input is treated as silence for [signalPresent]. */
        private const val SIGNAL_RMS_THRESHOLD = 0.005

        /** Cap the in-memory legacy-WAV accumulation (~60 s of 16 kHz mono 16-bit ≈ 1.92 MB). */
        private const val MAX_LEGACY_WAV_BYTES = 16_000 * 2 * 60
    }
}
