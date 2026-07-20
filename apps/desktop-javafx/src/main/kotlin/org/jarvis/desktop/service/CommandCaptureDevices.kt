package org.jarvis.desktop.service

/**
 * Pure selection of the microphone used to RECORD the spoken command after a wake fires.
 *
 * The command recorder previously opened the JVM default line, which on hosts with a
 * PipeWire/ALSA loopback resolves to a playback device ("alsa_playback.java") that reads
 * pure silence — so the wake fired but the command produced no transcript. This selector
 * reuses the wake-word device classification (which already rejects playback/output/monitor
 * devices) and picks a REAL capture microphone, preferring the same device the wake word
 * uses so both channels share one physical mic.
 *
 * Kept free of JavaFX / AudioSystem so it is unit-testable without a sound card.
 */
object CommandCaptureDevices {

    /**
     * Choose the command-recording mic from a [DeviceClassification], matching [selectedName]
     * (the device the wake word actually listens on) so BOTH channels use the SAME physical mic:
     *
     *  1. exact name match, else
     *  2. same ALSA `card,device` token — the reliable cross-API key, because the sidecar
     *     (PortAudio) name `"T1: USB Audio (hw:3,0)"` and Java Sound's `"T1 [plughw:3,0]"`
     *     both carry `3,0` even though nothing else lines up, else
     *  3. same leading label token (`"T1: ..."` vs `"T1 [...]"` → `t1`), else
     *  4. the first accepted device (classifier already fronts real mics: C4K/T1/USB/plughw).
     *
     * A blank or `"auto"` [selectedName] skips straight to the fallback. Returns null only when
     * there is NO accepted capture device — the caller must then refuse to record (rather than
     * silently fall back to a playback line).
     */
    fun choose(classification: DeviceClassification, selectedName: String?): WakeWordInputDevice? {
        val accepted = classification.accepted
        if (accepted.isEmpty()) return null

        val sel = selectedName?.trim()?.takeIf { it.isNotBlank() && !it.equals("auto", ignoreCase = true) }
        if (sel != null) {
            accepted.firstOrNull { it.name.equals(sel, ignoreCase = true) }?.let { return it }
            hwToken(sel)?.let { want ->
                accepted.firstOrNull { hwToken(it.name) == want }?.let { return it }
            }
            labelToken(sel)?.let { want ->
                accepted.firstOrNull { labelToken(it.name) == want }?.let { return it }
            }
        }
        return accepted.first()
    }

    private val HW_TOKEN = Regex("""(\d+,\d+)""")

    /** The ALSA `card,device` pair (e.g. `3,0`) embedded in a device name, or null. */
    fun hwToken(name: String): String? = HW_TOKEN.find(name)?.groupValues?.getOrNull(1)

    /** The leading device label before the first `:`/`[`/`(`, lowercased (e.g. `t1`), or null. */
    fun labelToken(name: String): String? =
        name.trim().substringBefore(':').substringBefore('[').substringBefore('(')
            .trim().lowercase().takeIf { it.isNotBlank() }
}
