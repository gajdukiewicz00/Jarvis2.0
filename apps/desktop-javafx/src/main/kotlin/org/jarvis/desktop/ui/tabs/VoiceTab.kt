package org.jarvis.desktop.ui.tabs

import javafx.application.Platform
import javafx.beans.InvalidationListener
import javafx.geometry.Insets
import javafx.geometry.Pos
import javafx.scene.AccessibleAttribute
import javafx.scene.control.*
import javafx.scene.input.KeyCode
import javafx.scene.layout.BorderPane
import javafx.scene.layout.HBox
import javafx.scene.layout.VBox
import javafx.scene.paint.Color
import javafx.scene.shape.Circle
import org.jarvis.desktop.features.common.ShellPanelSupport
import org.jarvis.desktop.api.ApiClient
import org.jarvis.desktop.audio.AudioPlayer
import org.jarvis.desktop.audio.AudioRecorder
import org.jarvis.desktop.service.CommandCaptureDevices
import org.jarvis.desktop.service.MicrophoneHandoffCoordinator
import javax.sound.sampled.AudioSystem
import org.jarvis.desktop.config.PorcupineAccessKeyResolver
import org.jarvis.desktop.model.VoiceActionAvailability
import org.jarvis.desktop.model.VoiceEventClassifier
import org.jarvis.desktop.model.VoiceRuntimeState
import org.jarvis.desktop.model.VoiceState
import org.jarvis.desktop.model.VoiceUxStatus
import org.jarvis.desktop.runtime.DesktopRuntimeMonitor
import org.jarvis.desktop.service.SystemControlService
import org.jarvis.desktop.service.VoiceControlService
import org.jarvis.desktop.service.VoiceSession
import org.jarvis.desktop.service.VoiceWebSocketClient
import org.jarvis.desktop.service.AccessKeyValidation
import org.jarvis.desktop.service.AccessKeyValidationResult
import org.jarvis.desktop.service.CustomModelInfo
import org.jarvis.desktop.service.StaticInitInfo
import org.jarvis.desktop.service.WakeWordAttempt
import org.jarvis.desktop.service.WakeWordAttemptResult
import org.jarvis.desktop.service.WakeWordDetector
import org.jarvis.desktop.service.WakeWordInitializer
import org.jarvis.desktop.service.WakeWordInputDevice
import org.jarvis.desktop.service.WakeWordInputDevices
import org.jarvis.desktop.service.WakeWordMode
import org.jarvis.desktop.service.wake.ManualOnlyProvider
import org.jarvis.desktop.service.wake.OkHttpWakeSidecarClient
import org.jarvis.desktop.service.wake.OpenWakeWordProvider
import org.jarvis.desktop.service.wake.PorcupineProvider
import org.jarvis.desktop.service.wake.SelectionResult
import org.jarvis.desktop.service.wake.SelfTestResult
import org.jarvis.desktop.service.wake.SidecarDiagnosticsData
import org.jarvis.desktop.service.wake.WakeLiveStatus
import org.jarvis.desktop.service.wake.VoskPhraseSpotterProvider
import org.jarvis.desktop.service.wake.WakeEventGate
import org.jarvis.desktop.service.wake.WakeProviderDiagnostics
import org.jarvis.desktop.service.wake.WakeProviderState
import org.jarvis.desktop.service.wake.WakeSidecarAutostart
import org.jarvis.desktop.service.wake.WakeEvent
import org.jarvis.desktop.service.wake.WakeWordCallback
import org.jarvis.desktop.service.wake.WakeWordConfig
import org.jarvis.desktop.service.wake.WakeWordProvider
import org.jarvis.desktop.service.wake.WakeWordProviderManager
import org.jarvis.desktop.service.wake.WakeWordProviderSelector
import org.jarvis.desktop.service.wake.WakeWordProviderType
import ai.picovoice.porcupine.Porcupine.BuiltInKeyword
import kotlinx.serialization.json.add
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import org.slf4j.LoggerFactory
import java.io.File
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.util.prefs.Preferences

/**
 * Voice control tab with proper session state machine.
 * 
 * Key features:
 * - State machine ensures proper transitions and cleanup
 * - Recording stops IMMEDIATELY when final transcript is received
 * - Cooldown period after TTS prevents background noise triggers
 * - Noise filtering ignores short/filler transcripts silently
 */
class VoiceTab(
    private val apiClient: ApiClient,
    private val runtimeMonitor: DesktopRuntimeMonitor
) {
    private val logger = LoggerFactory.getLogger(VoiceTab::class.java)
    
    val tab = Tab("Voice")
    private val statusLabel = Label("")
    private val guidanceLabel = Label("")
    private val deviceInfoLabel = Label("")
    private val transcriptionArea = TextArea()
    private val responseArea = TextArea()
    private val pushToTalkBtn = Button("Manual Talk")
    private val cancelBtn = Button("Stop / Cancel")
    private val toggleListeningBtn = Button("Start Always Listening")
    private val testWakeWordBtn = Button("Test Wake Word Setup")
    private val testWakeDetectionBtn = Button("Test Wake Detection")
    private val calibrateWakeBtn = Button("Calibrate Wake Word")
    private val startWakeBtn = Button("Start Wake Word Provider")
    private val restartWakeBtn = Button("Restart Wake Word Provider")
    private val stopWakeBtn = Button("Stop Wake Word Provider")
    private val refreshDevicesBtn = Button("Refresh devices")
    private val wakeRefreshDevicesBtn = Button("Refresh Wake Mics")
    private val wakeInputDeviceCombo = ComboBox<String>()
    private val wakeProviderCombo = ComboBox<String>()
    private val wakePhraseCombo = ComboBox<String>()
    private val wakeThresholdSpinner = Spinner<Double>()
    private val wakeStatusLabel = Label("")
    private val stateIndicator = Circle(10.0)

    // ── "Wake Word Live" panel: honest, real-time view of what the sidecar actually sees ──
    private val wakePhraseLabel = Label("Say: \"Hey Jarvis\"")
    private val wakeModelThresholdLabel = Label("model: —   threshold: —")
    private val wakeLiveScoreLabel = Label("score: n/a   max(30s): n/a   threshold: n/a")
    private val wakeScoreBar = ProgressBar(0.0)
    private val wakeRmsLabel = Label("rms: n/a   mic signal: unknown")
    private val wakeSignalWarningLabel = Label("")
    
    private val audioRecorder = AudioRecorder()

    // ── Layout: the transcript/response scroll region — the ONLY scrolling part of the
    //    tab. The primary controls live in the fixed top region and never scroll away.
    private val transcriptScroll = ScrollPane()
    // Follow the newest transcript only while the user is near the bottom (default true;
    // flipped off when the user scrolls up to read history, back on when they return).
    private var followTranscript = true
    // Guards our own programmatic vvalue writes from being mistaken for a user scroll.
    @Volatile private var transcriptProgrammaticScroll = false

    /** Last sidecar diagnostics seen by the live poll — used to record the command from the
     *  SAME physical mic the wake word is listening on (its `selectedDevice`). */
    @Volatile private var lastSidecarDiag: SidecarDiagnosticsData? = null
    private val audioPlayer = AudioPlayer()
    private lateinit var voiceWebSocketClient: VoiceWebSocketClient
    private lateinit var voiceSession: VoiceSession
    lateinit var voiceControlService: VoiceControlService
        private set
    
    private var wakeWordDetector: WakeWordDetector? = null
    private var isAlwaysListening = false
    @Volatile private var previousVoiceState: VoiceRuntimeState? = null

    // ── provider-based wake-word runtime state ────────────────────────────────
    // The provider that actually started (a real detector, a sidecar, or manual).
    @Volatile private var activeWakeProvider: WakeWordProvider? = null
    // The Porcupine wrapper (if built this round) — bridges its detector's keyword
    // index into a normalized WakeEvent via emitWake.
    @Volatile private var porcupineProvider: PorcupineProvider? = null
    // Lifecycle safety valve between a wake callback and starting a session.
    @Volatile private var wakeGate: WakeEventGate? = null
    // Last selection outcome, reused by the section-8 diagnostics assembly.
    @Volatile private var lastSelection: SelectionResult? = null
    // The single lifecycle owner for the active wake provider. The JavaFX layer talks
    // to THIS (start/pause/resume/stop), never to a raw provider, so "one active
    // instance" + "pause/resume without teardown" live in one place. Built per start.
    @Volatile private var wakeManager: WakeWordProviderManager? = null
    // Phase 4/7: the microphone hand-off authority. Non-null ONLY while a SIDECAR-backed provider
    // (openWakeWord/Vosk) owns always-listening — those are the ones that hold the raw ALSA device
    // and must release it before the desktop opens the command mic. Null for Porcupine/manual/off,
    // where the existing (unchanged) recording path applies and no hand-off gate is enforced.
    @Volatile private var micHandoff: MicrophoneHandoffCoordinator? = null
    // The live Porcupine detector captured by the attempt seam — adopted as the
    // pause/resume handle ONLY when the Porcupine provider actually won.
    @Volatile private var pendingPorcupineDetector: WakeWordDetector? = null
    // Guards against re-firing the toggle while an async selector.select() is running.
    @Volatile private var wakeSelectionInProgress = false

    // Background poller for the "Wake Word Live" panel. Runs ONLY while Always-Listening is
    // active (started in applySelectionOutcome, stopped on any teardown), polling GET
    // /diagnostics every ~500ms off the FX thread — never a busy loop, always torn down.
    @Volatile private var wakeLivePoller: java.util.concurrent.ScheduledExecutorService? = null
    // One sidecar client reused for the whole polling session (never rebuilt per tick) so the
    // poll doesn't churn OkHttp dispatcher/connection pools every 500ms.
    @Volatile private var wakeLivePollClient: OkHttpWakeSidecarClient? = null

    // User's explicit wake-word microphone choice from the dropdown (null == "Auto").
    // A volatile shadow so the background selector can read it off the FX thread
    // without touching a JavaFX property.
    @Volatile private var wakeInputDeviceChoice: String? = null
    // Provider + phrase choices, shadowed so currentWakeConfig() reads them off-thread.
    @Volatile private var wakeProviderChoice: WakeWordProviderType? = null
    @Volatile private var wakePhraseModel: String? = null
    // Detection score threshold from the Threshold control (0.0–1.0), shadowed so the
    // background selector can read it off the FX thread without touching a JavaFX property.
    @Volatile private var wakeThreshold: Double? = null
    // Suppresses persistence while the combo is being repopulated programmatically.
    @Volatile private var suppressComboPersist = false

    init {
        // (root layout is assembled at the end of init, after the pipeline is wired)

        // Initialize VoiceSession state machine first
        voiceSession = VoiceSession(
            onStateChange = { state, correlationId ->
                logger.info("📊 State change: {} (correlationId={})", state, correlationId)
                runtimeMonitor.consumeVoiceStatus(state.name)
                if (::voiceControlService.isInitialized) {
                    voiceControlService.onSessionStateChanged(state, correlationId)
                }
                Platform.runLater { updateState(state) }
            },
            onStartRecording = {
                startRecordingInternal()
            },
            onStopRecording = {
                stopRecordingInternal()
            },
            onSendEndOfSpeech = { correlationId ->
                voiceWebSocketClient.endOfSpeech()
            },
            onEnableWakeWord = {
                // Wake-listening just re-armed (session recovered to LISTENING_WAKE_WORD, or
                // always-listening was enabled). Arm the gate's post-command cooldown so the
                // TTS tail / echo cannot immediately re-trigger a wake (the gate is the
                // "suspenders"). Then RESUME the active provider via the manager (the "belt"):
                // for a sidecar provider this POSTs /resume, for Porcupine it resumes the local
                // detector. markCompleted first so any duplicate/stale wake during the
                // 1.5–3s cooldown is still dropped even though detection is live again.
                wakeGate?.markCompleted(System.currentTimeMillis())
                if (isAlwaysListening) {
                    wakeWordDetector?.resume()
                    wakeManager?.resume()
                    logger.info("🎧 Wake word detection re-armed (gate cooldown started, provider resumed)")
                }
                // Phase 7: on EVERY command completion path (this callback is the single re-arm
                // chokepoint VoiceSession.recoverToWakeListening funnels through — after it has
                // already stopped the recorder), hand the mic back to the sidecar via the
                // coordinator: verify the desktop line is closed → /resume → wait for the LISTENING
                // ack → owner=WAKE_SIDECAR. Off-thread so the bounded LISTENING poll never blocks the
                // FX/scheduler thread that drives recovery.
                micHandoff?.let { coord ->
                    Thread {
                        coord.onCommandComplete("command_completed")
                    }.apply { name = "MicHandoffReacquire"; isDaemon = true; start() }
                }
            },
            onDisableWakeWord = {
                // A command just started (wake detected) / always-listening disabled. PAUSE the
                // active provider through the manager so it stops streaming wake events while the
                // command records and TTS plays — sidecar providers POST /pause, Porcupine pauses
                // its detector (idempotent with the direct detector pause below).
                wakeWordDetector?.pause()
                wakeManager?.pause()
                logger.info("🔇 Wake word detection paused")
            },
            onPauseMedia = {
                // Pause media playback when wake word is detected for clearer audio
                SystemControlService.pauseMediaStatic()
            },
            onResumeMedia = {
                // Resume media playback after command is processed
                SystemControlService.resumeMediaStatic()
            },
            onSpeakTimeout = {
                // Request TTS for timeout message: "Sir, I couldn't hear you"
                // Send a special request to get the timeout phrase from server
                logger.info("🔇 Speaking timeout message")
                voiceWebSocketClient.requestTimeoutPhrase()
            },
            onSessionError = { reason, error ->
                // Do NOT append session errors ("Cancelled by user", "Always-listening disabled",
                // "WebSocket disconnected", ...) into the transcript buffer — they are not spoken
                // text and previously leaked in as if the user had said them. Log only; the status
                // is reflected by the state-machine's onStateChange handler.
                logger.error("❌ Session error: {}", reason, error)
            },
            voiceTransportReady = {
                voiceWebSocketClient.isConnected
            },
            sessionDiagnostics = {
                "recorderActive=${audioRecorder.isRecording}, " +
                    "sendingAllowed=${voiceWebSocketClient.isSendingAllowed}, " +
                    "wsConnected=${voiceWebSocketClient.isConnected}, " +
                    "wakeWordState=${wakeWordDetector?.getState()}, " +
                    "alwaysListening=$isAlwaysListening"
            }
        )
        
        // Initialize WebSocket Client with session-aware callbacks
        voiceWebSocketClient = VoiceWebSocketClient(
            onStateChange = { state ->
                logger.debug("WebSocket State: {}", state)
                runtimeMonitor.consumeVoiceStatus(state)
                if (::voiceControlService.isInitialized) {
                    voiceControlService.onConnectionStateChanged(state)
                }
                if (state == "CONNECTED") {
                    Platform.runLater { statusLabel.text = "Connected" }
                } else if (state == "DISCONNECTED") {
                    Platform.runLater { statusLabel.text = "Disconnected" }
                    voiceSession.cancelSession("WebSocket disconnected")
                }
            },
            onTranscript = { text, isFinal, correlationId ->
                Platform.runLater {
                    if (isFinal) {
                        transcriptionArea.appendText("$text\n")
                        voiceSession.onFinalTranscript(text, correlationId)
                    }
                }
            },
            onResponse = { text, action, handled ->
                runtimeMonitor.recordAssistantResponse(text, action, handled)
                // A RESPONSE arrived — if no TTS audio follows shortly, recover as text-only
                // instead of hanging in PROCESSING until the timeout.
                voiceSession.onResponseReceived()
                // If the user's command WAS an explicit media pause/stop, cancel the session's
                // auto-resume so media stays paused (otherwise playerctl play ~1.5s later undoes it).
                val upper = action?.uppercase().orEmpty()
                if (upper == "PAUSE" || upper == "STOP" || upper == "MEDIA_PAUSE") {
                    SystemControlService.clearPausedByUs()
                }
                Platform.runLater {
                    responseArea.appendText("Jarvis: $text\n")
                }
            },
            onAudioReceived = { audioData ->
                voiceSession.onTtsPlaybackStarted()
                audioPlayer.play(audioData)
            },
            onSttStatusChanged = { available, reason ->
                logger.info("STT status changed: available={}, reason={}", available, reason)
                if (::voiceControlService.isInitialized) {
                    voiceControlService.onSttAvailabilityChanged(available, reason)
                }
            },
            onTtsStatusChanged = { available, reason ->
                logger.info("TTS status changed: available={}, reason={}", available, reason)
                if (::voiceControlService.isInitialized) {
                    voiceControlService.onTtsAvailabilityChanged(available, reason)
                }
            },
            onProtocolError = { code, message ->
                // Diagnostics only — protocol ERROR frames (e.g. END_NOT_ALLOWED) are never
                // rendered as a "Jarvis: …" response. STT/TTS availability is already handled
                // via onSttStatusChanged/onTtsStatusChanged; everything else is just logged.
                logger.debug("Voice protocol error (not surfaced as a response): code={}, message={}", code, message)
            }
        )
        
        // Setup TTS playback callbacks for session state machine
        audioPlayer.onPlaybackStarted = {
            logger.info("🔊 TTS playback started")
            voiceWebSocketClient.isSendingAllowed = false
        }
        audioPlayer.onPlaybackFinished = {
            logger.info("🔊 TTS playback finished")
            voiceSession.onTtsPlaybackFinished()
        }
        audioPlayer.onPlaybackResult = { result ->
            // Client-side playback outcome, kept independent of the server TTS status: a healthy
            // gateway can still fail to speak if the local output device is missing/broken.
            when (result) {
                org.jarvis.desktop.audio.PlaybackResult.SUCCESS ->
                    logger.debug("TTS playback result: spoke through the default output device")
                org.jarvis.desktop.audio.PlaybackResult.NO_OUTPUT_DEVICE ->
                    logger.warn("TTS playback result: NO_OUTPUT_DEVICE — no usable local speaker/line")
                org.jarvis.desktop.audio.PlaybackResult.PLAYBACK_FAILED ->
                    logger.warn("TTS playback result: PLAYBACK_FAILED — local audio playback error")
            }
        }
        
        // Voice control service — single control surface for voice state/actions
        voiceControlService = VoiceControlService(voiceSession, voiceWebSocketClient)
        voiceControlService.addListener { vrs ->
            val events = VoiceEventClassifier.classify(previousVoiceState, vrs)
            previousVoiceState = vrs
            events.forEach { event ->
                runtimeMonitor.recordEvent(
                    source = DesktopRuntimeMonitor.EventSource.VOICE,
                    severity = mapEventSeverity(event.severity),
                    title = event.title,
                    details = event.details
                )
            }
        }
        voiceControlService.addListener { runtimeMonitor.updateVoiceRuntime(it) }
        voiceControlService.addListener { vrs -> Platform.runLater { renderVoiceStatus(vrs) } }
        voiceControlService.refreshDevices()

        // Connect immediately
        voiceWebSocketClient.connect()
        
        // ── Layout ───────────────────────────────────────────────────────────────
        // Fixed primary controls (top) + scrolling transcript (center) + collapsed
        // advanced diagnostics (bottom). ONLY the center scrolls, so the current state
        // and the primary voice actions never leave the viewport as the transcript grows.
        stateIndicator.fill = Color.GRAY
        updateState(VoiceState.IDLE)

        val root = BorderPane()
        root.styleClass += "shell-voice-tab"
        root.top = buildPrimaryHeader()
        root.center = buildTranscriptRegion()
        root.bottom = buildDiagnosticsRegion()
        BorderPane.setMargin(requireNotNull(root.center), Insets(8.0, 0.0, 8.0, 0.0))

        tab.content = root
    }

    /**
     * TOP region (fixed, never scrolls): the friendly current state, the exact active
     * wake phrase, the microphone summary, and the PRIMARY actions — Manual Talk,
     * Always Listening, Stop/Cancel. Kept out of the scrolling center so a growing
     * transcript can never push these controls off-screen.
     */
    private fun buildPrimaryHeader(): VBox {
        val title = Label("Voice Control")
        title.styleClass += "shell-page-title"

        // Friendly current-state pill — human words mapped from VoiceUxStatus (never a
        // raw enum), with a status tone rather than an emoji.
        statusLabel.styleClass += "shell-status-pill"
        ShellPanelSupport.applyTone(statusLabel, TONE_MUTED)
        val stateRow = HBox(10.0, stateIndicator, statusLabel)
        stateRow.alignment = Pos.CENTER_LEFT

        guidanceLabel.styleClass += "shell-section-subtitle"
        guidanceLabel.isWrapText = true

        // The exact active wake phrase (kept up to date by the live diagnostics poll).
        wakePhraseLabel.styleClass += "shell-section-title"

        deviceInfoLabel.styleClass += "shell-section-subtitle"
        refreshDevicesBtn.styleClass += ACTION_BUTTON_CLASS
        refreshDevicesBtn.setOnAction {
            voiceControlService.refreshDevices()
            refreshWakeInputDeviceChoices()
        }
        val micRow = HBox(8.0, deviceInfoLabel, refreshDevicesBtn)
        micRow.alignment = Pos.CENTER_LEFT

        // Primary actions — these MUST stay visible; they live in the fixed top region.
        pushToTalkBtn.styleClass += ACTION_BUTTON_CLASS
        pushToTalkBtn.prefWidth = 200.0
        pushToTalkBtn.prefHeight = 50.0
        pushToTalkBtn.setOnMousePressed { startManualRecording() }
        pushToTalkBtn.setOnMouseReleased {
            val correlationId = voiceSession.currentCorrelationId
            if (voiceSession.state == VoiceState.LISTENING && correlationId != null) {
                logger.info("⏹️ Manual talk button released, ending session")
                voiceControlService.pushToTalkRelease()
                stopRecordingInternal()
                voiceWebSocketClient.endOfSpeech()
            }
            Platform.runLater { pushToTalkBtn.text = "Manual Talk" }
        }
        // Keyboard equivalent of the press-and-hold mouse gesture above (WCAG 2.1.1 Keyboard —
        // this button previously had NO keyboard handler at all, so Enter/Space on a focused
        // "Manual Talk" button silently did nothing). Enter/Space PRESS starts recording exactly
        // like setOnMousePressed; RELEASE ends it exactly like setOnMouseReleased. The session-state
        // guard stops OS key-repeat from re-firing startManualRecording while the key stays down
        // (JavaFX KeyEvent exposes no auto-repeat flag), mirroring the release handler's state check.
        pushToTalkBtn.setOnKeyPressed { event ->
            if ((event.code == KeyCode.ENTER || event.code == KeyCode.SPACE) &&
                voiceSession.state != VoiceState.LISTENING
            ) {
                startManualRecording()
                event.consume()
            }
        }
        pushToTalkBtn.setOnKeyReleased { event ->
            if (event.code == KeyCode.ENTER || event.code == KeyCode.SPACE) {
                val correlationId = voiceSession.currentCorrelationId
                if (voiceSession.state == VoiceState.LISTENING && correlationId != null) {
                    logger.info("⏹️ Manual talk key released, ending session")
                    voiceControlService.pushToTalkRelease()
                    stopRecordingInternal()
                    voiceWebSocketClient.endOfSpeech()
                }
                Platform.runLater { pushToTalkBtn.text = "Manual Talk" }
                event.consume()
            }
        }
        pushToTalkBtn.accessibleHelp =
            "Press and hold Enter or Space (or click and hold) to record a voice command."

        toggleListeningBtn.styleClass += ACTION_BUTTON_CLASS
        toggleListeningBtn.prefWidth = 250.0
        toggleListeningBtn.prefHeight = 40.0
        toggleListeningBtn.setOnAction { toggleAlwaysListening() }

        cancelBtn.styleClass += ACTION_BUTTON_CLASS
        cancelBtn.styleClass += ACTION_BUTTON_DANGER_CLASS
        cancelBtn.prefWidth = 200.0
        cancelBtn.prefHeight = 35.0
        cancelBtn.isDisable = true
        cancelBtn.setOnAction {
            logger.info("⏹ Cancel requested by user")
            voiceControlService.cancelCurrentSession()
        }

        val actions = HBox(10.0, pushToTalkBtn, toggleListeningBtn, cancelBtn)
        actions.alignment = Pos.CENTER_LEFT

        val header = VBox(10.0, title, stateRow, guidanceLabel, wakePhraseLabel, micRow, actions)
        header.styleClass += "voice-primary-header"
        header.padding = Insets(4.0, 0.0, 8.0, 0.0)
        return header
    }

    /**
     * CENTER region (the ONLY scrolling part of the tab): the live transcript and the
     * assistant response. A [ScrollPane] (fitToWidth) so the text wraps and only this
     * region scrolls; the primary controls above stay put. New content auto-follows to
     * the bottom ONLY when the user is already near the bottom — see [configureTranscriptAutoScroll].
     */
    private fun buildTranscriptRegion(): ScrollPane {
        val transcriptionLabel = Label("Transcription:")
        transcriptionLabel.styleClass += "shell-section-title"
        transcriptionArea.isWrapText = true
        transcriptionArea.isEditable = false
        transcriptionArea.prefRowCount = TRANSCRIPT_MIN_ROWS

        val responseLabel = Label("Response:")
        responseLabel.styleClass += "shell-section-title"
        responseArea.isWrapText = true
        responseArea.isEditable = false
        responseArea.prefRowCount = TRANSCRIPT_MIN_ROWS

        val body = VBox(8.0, transcriptionLabel, transcriptionArea, responseLabel, responseArea)
        body.styleClass += "voice-transcript-body"

        transcriptScroll.content = body
        transcriptScroll.isFitToWidth = true
        transcriptScroll.hbarPolicy = ScrollPane.ScrollBarPolicy.NEVER
        transcriptScroll.vbarPolicy = ScrollPane.ScrollBarPolicy.AS_NEEDED
        transcriptScroll.prefViewportHeight = TRANSCRIPT_VIEWPORT_HEIGHT
        transcriptScroll.prefHeight = TRANSCRIPT_VIEWPORT_HEIGHT
        transcriptScroll.styleClass += "voice-transcript-scroll"

        configureTranscriptAutoScroll()
        return transcriptScroll
    }

    /**
     * BOTTOM region (collapsible, collapsed by default): advanced wake-word and voice
     * diagnostics. Collapsed so it never pushes the primary controls away; expanding it
     * grows only this bottom region. Animation is disabled (reduced-motion friendly).
     */
    private fun buildDiagnosticsRegion(): TitledPane {
        val instructions = Label(
            """
            • Click "Start Always Listening" to activate wake-word detection
            • Say "Jarvis" to start recording
            • Or use Manual Talk button (push-to-talk)
            • Recording stops automatically when you finish speaking
            """.trimIndent()
        )
        instructions.styleClass += "shell-section-subtitle"

        // Wake provider status line (Section-9 message). NON-blocking — never a modal.
        wakeStatusLabel.isWrapText = true
        applyWakeStatusTone(TONE_INFO)

        buildWakeProviderCombo()
        val providerRow = HBox(8.0, sectionSubtitleLabel("Wake Word Provider:"), wakeProviderCombo)

        buildWakePhraseCombo()
        val phraseRow = HBox(8.0, sectionSubtitleLabel("Wake Phrase:"), wakePhraseCombo)

        wakeInputDeviceCombo.promptText = AUTO_DEVICE_LABEL
        wakeInputDeviceCombo.prefWidth = 260.0
        wakeInputDeviceCombo.setOnAction {
            if (suppressComboPersist) return@setOnAction
            val value = wakeInputDeviceCombo.value
            wakeInputDeviceChoice = value?.takeIf { it.isNotBlank() && it != AUTO_DEVICE_LABEL }
            persistWakeInputDeviceChoice(wakeInputDeviceChoice)
        }
        wakeRefreshDevicesBtn.styleClass += ACTION_BUTTON_CLASS
        wakeRefreshDevicesBtn.setOnAction { refreshWakeInputDeviceChoices() }
        val wakeDeviceRow = HBox(8.0, sectionSubtitleLabel("Wake Word Microphone:"), wakeInputDeviceCombo, wakeRefreshDevicesBtn)

        buildWakeThresholdSpinner()
        val thresholdRow = HBox(8.0, sectionSubtitleLabel("Wake Threshold:"), wakeThresholdSpinner)

        testWakeWordBtn.styleClass += ACTION_BUTTON_CLASS
        testWakeWordBtn.setOnAction { runWakeWordDiagnostics() }
        startWakeBtn.styleClass += ACTION_BUTTON_CLASS
        startWakeBtn.setOnAction { startWakeProviderExplicit() }
        restartWakeBtn.styleClass += ACTION_BUTTON_CLASS
        restartWakeBtn.setOnAction { restartWakeProvider() }
        stopWakeBtn.styleClass += ACTION_BUTTON_CLASS
        stopWakeBtn.setOnAction { stopAlwaysListening() }
        val wakeButtonsRow = HBox(10.0, testWakeWordBtn, startWakeBtn, restartWakeBtn, stopWakeBtn)

        testWakeDetectionBtn.styleClass += ACTION_BUTTON_CLASS
        testWakeDetectionBtn.setOnAction { testWakeDetection() }
        calibrateWakeBtn.styleClass += ACTION_BUTTON_CLASS
        calibrateWakeBtn.setOnAction { calibrateWakeMic() }
        val wakeTestRow = HBox(10.0, testWakeDetectionBtn, calibrateWakeBtn)

        val body = VBox(
            10.0,
            instructions,
            wakeStatusLabel,
            providerRow,
            phraseRow,
            wakeDeviceRow,
            thresholdRow,
            wakeButtonsRow,
            buildWakeLivePanel(),
            wakeTestRow
        )
        body.styleClass += "voice-diagnostics-body"

        refreshWakeInputDeviceChoices()

        val pane = TitledPane("Advanced diagnostics", body)
        pane.isExpanded = false
        pane.isAnimated = false
        pane.styleClass += "voice-diagnostics-pane"
        return pane
    }

    private fun sectionSubtitleLabel(text: String): Label =
        Label(text).apply { styleClass += "shell-section-subtitle" }

    /** Apply a design-system tone class (never an inline color) to the wake status line. */
    private fun applyWakeStatusTone(tone: String) = ShellPanelSupport.applyTone(wakeStatusLabel, tone)

    /** Swap the Always-Listening toggle between the neutral and the danger (stop) tone. */
    private fun setToggleListeningDanger(danger: Boolean) {
        toggleListeningBtn.styleClass.remove(ACTION_BUTTON_DANGER_CLASS)
        if (danger) toggleListeningBtn.styleClass += ACTION_BUTTON_DANGER_CLASS
    }

    /**
     * Auto-follow the newest transcript to the bottom ONLY when the user is already near
     * the bottom, so reading scrollback is never interrupted. The transcript/response
     * areas grow with their content so the (single) center ScrollPane does the scrolling.
     */
    private fun configureTranscriptAutoScroll() {
        transcriptScroll.vvalueProperty().addListener { _, _, newV ->
            if (transcriptProgrammaticScroll) return@addListener
            followTranscript = shouldFollowTranscript(newV.toDouble())
        }
        val onContent = InvalidationListener {
            applyTranscriptAutoGrow(transcriptionArea)
            applyTranscriptAutoGrow(responseArea)
            if (followTranscript) {
                Platform.runLater {
                    transcriptProgrammaticScroll = true
                    transcriptScroll.vvalue = 1.0
                    transcriptProgrammaticScroll = false
                }
            }
        }
        transcriptionArea.textProperty().addListener(onContent)
        responseArea.textProperty().addListener(onContent)
    }

    /** Size a read-only transcript area to its line count so the center ScrollPane scrolls it. */
    private fun applyTranscriptAutoGrow(area: TextArea) {
        val lines = area.text.count { it == '\n' } + 1
        area.prefRowCount = lines.coerceAtLeast(TRANSCRIPT_MIN_ROWS)
    }

    private fun updateState(newState: VoiceState) {
        Platform.runLater {
            stateIndicator.fill = Color.web(newState.getColorHex())
        }
    }

    private fun renderVoiceStatus(vrs: VoiceRuntimeState) {
        val status = VoiceUxStatus.compute(vrs)
        statusLabel.text = status.headline
        ShellPanelSupport.applyTone(statusLabel, toneForSeverity(status.severity))
        guidanceLabel.text = status.guidance ?: ""
        guidanceLabel.isVisible = status.guidance != null
        guidanceLabel.isManaged = status.guidance != null
        // Voice state (idle/listening/recording/error/...) changes without any direct user
        // action (wake word, server events, timeouts) — nudge AT so it is re-announced.
        statusLabel.notifyAccessibleAttributeChanged(AccessibleAttribute.TEXT)

        val deviceParts = mutableListOf<String>()
        vrs.inputDevice?.let { deviceParts += "Mic: ${it.name}" }
        vrs.outputDevice?.let { deviceParts += "Out: ${it.name}" }
        if (vrs.availableInputDevices.size > 1) {
            deviceParts += "(${vrs.availableInputDevices.size} inputs available)"
        }
        deviceInfoLabel.text = if (deviceParts.isEmpty()) "No audio devices detected" else deviceParts.joinToString(" • ")

        val actions = VoiceActionAvailability.from(vrs)
        pushToTalkBtn.isDisable = !(actions.canPushToTalkStart || actions.canPushToTalkRelease)
        cancelBtn.isDisable = !actions.canCancelSession
        toggleListeningBtn.isDisable = !actions.canToggleAlwaysListening
        // Derive the toggle LABEL from the authoritative runtime flag, not the imperative
        // shadow (isAlwaysListening) that start/stopAlwaysListening flip. Any out-of-band
        // change (WS drop, session reset, disableAlwaysListening) now reconciles the label so
        // it can never read "Stop Always Listening" while always-listening is actually off.
        isAlwaysListening = vrs.alwaysListeningActive
        toggleListeningBtn.text =
            if (vrs.alwaysListeningActive) "Stop Always Listening" else "Start Always Listening"
        setToggleListeningDanger(vrs.alwaysListeningActive)
        refreshDevicesBtn.isDisable = !actions.canRefreshDevices
    }

    private fun mapEventSeverity(s: VoiceEventClassifier.Severity): DesktopRuntimeMonitor.EventSeverity =
        when (s) {
            VoiceEventClassifier.Severity.INFO -> DesktopRuntimeMonitor.EventSeverity.INFO
            VoiceEventClassifier.Severity.SUCCESS -> DesktopRuntimeMonitor.EventSeverity.SUCCESS
            VoiceEventClassifier.Severity.WARNING -> DesktopRuntimeMonitor.EventSeverity.WARNING
            VoiceEventClassifier.Severity.ERROR -> DesktopRuntimeMonitor.EventSeverity.ERROR
        }

    /** Map a UX severity to a shared design-system tone class (never an inline color). */
    private fun toneForSeverity(severity: VoiceUxStatus.Severity): String = when (severity) {
        VoiceUxStatus.Severity.INFO -> TONE_INFO
        VoiceUxStatus.Severity.ACTIVE -> TONE_INFO
        VoiceUxStatus.Severity.SUCCESS -> TONE_SUCCESS
        VoiceUxStatus.Severity.WARNING -> TONE_WARNING
        VoiceUxStatus.Severity.ERROR -> TONE_ERROR
    }

    private fun toggleAlwaysListening() {
        if (wakeSelectionInProgress) return
        if (isAlwaysListening) {
            stopAlwaysListening()
        } else {
            startAlwaysListening()
        }
    }

    /**
     * Provider-based Always-Listening start. Builds a single [WakeWordProviderManager]
     * (over a fresh [WakeWordProviderSelector]) and runs [WakeWordProviderManager.start]
     * OFF the FX thread (it does sidecar health/HTTP + autostart, which can block a few
     * seconds), then applies the outcome on the FX thread. The manager owns the single
     * active provider and is the pause/resume/stop handle the session lifecycle drives.
     * The selector ALWAYS returns a started provider (ManualOnlyProvider is the last
     * resort), so we can never leave Always-Listening half-enabled. Manual Talk / WS /
     * STT are untouched.
     */
    private fun startAlwaysListening() {
        wakeSelectionInProgress = true
        Platform.runLater {
            toggleListeningBtn.isDisable = true
            wakeStatusLabel.text = "Selecting wake word provider…"
            applyWakeStatusTone(TONE_INFO)
        }
        Thread {
            val config = currentWakeConfig()
            pendingPorcupineDetector = null
            val providers = buildProviders(config)
            porcupineProvider = providers[WakeWordProviderType.PORCUPINE] as? PorcupineProvider
            // isBusy: any state other than the idle-armed LISTENING_WAKE_WORD means a
            // command is in flight, so a wake must be ignored (recording/TTS/cooldown).
            val gate = WakeEventGate(isBusy = { voiceSession.state != VoiceState.LISTENING_WAKE_WORD })
            // Inline (not buildWakeCallback) so the accepted WakeEvent — carrying the hand-off
            // micReleased/releaseToken — is threaded to onWakeAccepted for the Phase-4 mic gate.
            val callback = WakeWordCallback { event ->
                if (gate.offer(event, System.currentTimeMillis())) {
                    Platform.runLater { onWakeAccepted(event) }
                }
            }
            val selector = WakeWordProviderSelector(config, providers)
            val manager = WakeWordProviderManager(config, selector)
            val selection = try {
                // The manager wraps the callback in a generation guard (a late wake from a
                // provider that has since been replaced/stopped is dropped) and stores the
                // winning provider as the single active one.
                manager.start(callback)
            } catch (e: Exception) {
                // SAFE STATE: treat as the manual-only outcome — never a hard failure.
                logger.error("Wake provider selection threw; falling back to Manual Talk only", e)
                null
            }
            Platform.runLater {
                wakeSelectionInProgress = false
                if (selection == null) applyManualOnlySafeState() else applySelectionOutcome(selection, gate, manager)
            }
        }.apply {
            name = "WakeProviderSelect"
            isDaemon = true
            start()
        }
    }

    /**
     * Build the four providers against the resolved [config]. The sidecar-backed
     * providers share one [OkHttpWakeSidecarClient]; Porcupine reuses the existing
     * battle-tested initializer/detector tree and is key-gated by [isPorcupineKeyValid].
     * Never mutates instance state — callers adopt the porcupine wrapper explicitly.
     */
    private fun buildProviders(config: WakeWordConfig): Map<WakeWordProviderType, WakeWordProvider> {
        val http = OkHttpWakeSidecarClient(config.sidecarUrl)
        val autostart = WakeSidecarAutostart.of()
        val porcupine = PorcupineProvider(
            keyValid = { isPorcupineKeyValid() },
            buildInitializer = { buildWakeWordInitializer() },
            onWake = { /* legacy index sink — re-arm handled in onWakeAccepted */ }
        )
        return linkedMapOf(
            WakeWordProviderType.OPENWAKEWORD to OpenWakeWordProvider(http, autostart = autostart),
            WakeWordProviderType.VOSK_PHRASE_SPOTTER to VoskPhraseSpotterProvider(http, autostart = autostart),
            WakeWordProviderType.PORCUPINE to porcupine,
            WakeWordProviderType.MANUAL_ONLY to ManualOnlyProvider()
        )
    }

    /** Resolve the Porcupine key and validate it WITHOUT opening a microphone. */
    private fun isPorcupineKeyValid(): Boolean = try {
        val key = PorcupineAccessKeyResolver.resolve()
        if (key.isNullOrBlank()) false
        else WakeWordDetector.validateAccessKey(key).status == AccessKeyValidation.VALID
    } catch (e: Exception) {
        logger.debug("Porcupine key validation failed: {}", e.message)
        false
    }

    /**
     * Apply a started selection on the FX thread. A real detector provider flips the
     * session into always-listening; the manual-only last resort does NOT (wake is
     * off but Manual Talk keeps working). The Section-9 message is shown as INFO on
     * the status line — never a blocking error while a provider is active.
     */
    private fun applySelectionOutcome(selection: SelectionResult, gate: WakeEventGate, manager: WakeWordProviderManager) {
        lastSelection = selection
        wakeGate = gate
        wakeManager = manager
        activeWakeProvider = selection.selected
        // Only adopt the Porcupine detector's pause/resume handle when Porcupine won;
        // sidecar providers have no local detector (gate handles busy-suppression).
        wakeWordDetector =
            if (selection.selectedType == WakeWordProviderType.PORCUPINE) pendingPorcupineDetector else null
        logger.info(
            "Wake provider selected: type={}, status={}, chain={}",
            selection.selectedType, selection.status, selection.fallbackChain
        )

        val ui = uiOutcomeFor(selection)
        applyWakeUi(ui)
        if (ui.enableWakeSession) {
            // Phase 4/7: stand up the mic hand-off coordinator for SIDECAR-backed providers only —
            // openWakeWord/Vosk hold the raw ALSA device and must release it before the desktop
            // records. The real open/close stays in VoiceSession's recording callbacks (which now
            // use the Phase 5 real-open probe + Phase 6 bounded retry inside AudioRecorder); the
            // coordinator owns the ownership state machine, the stale/missing-token wake gate, and
            // the sidecar reacquire + LISTENING wait. It stays null (existing behavior, no gate) for
            // Porcupine/manual, whose local detectors have no sidecar stream to hand off.
            micHandoff = when (selection.selectedType) {
                WakeWordProviderType.OPENWAKEWORD, WakeWordProviderType.VOSK_PHRASE_SPOTTER ->
                    MicrophoneHandoffCoordinator(
                        sidecar = OkHttpWakeSidecarClient(currentWakeConfig().sidecarUrl),
                        openCommandMic = { true },
                        closeCommandMic = { },
                        isRecorderActive = { audioRecorder.isRecording },
                    ).also { it.markSidecarListening() }
                else -> null
            }
            voiceSession.enableAlwaysListening()
            voiceControlService.onAlwaysListeningChanged(true)
            // A real detector is live — start the honest live-score poll so the user can SEE
            // whether the model actually reacts (and the status line reflects ready/signal).
            startWakeLivePolling(currentWakeConfig().sidecarUrl)
        } else {
            // Manual-only: wake word unavailable, but Manual Talk still works. No live poll.
            stopWakeLivePolling()
            voiceControlService.onAlwaysListeningChanged(false)
            recordWakeInfo(ui.statusMessage)
        }
    }

    /**
     * SAFE STATE when select() itself throws: no live detector, always-listening OFF,
     * Manual Talk stays usable, a NON-blocking info is surfaced. No global "voice
     * degraded" flag — only wake word is unavailable.
     */
    private fun applyManualOnlySafeState() {
        lastSelection = null
        activeWakeProvider = null
        wakeWordDetector = null
        wakeGate = null
        wakeManager = null
        micHandoff?.reset()
        micHandoff = null
        stopWakeLivePolling()
        val ui = manualOnlyOutcome()
        applyWakeUi(ui)
        voiceControlService.onAlwaysListeningChanged(false)
        recordWakeInfo(ui.statusMessage)
    }

    /** Apply the outcome→UI mapping to the toggle button + status line (FX thread). */
    private fun applyWakeUi(ui: WakeUiOutcome) {
        isAlwaysListening = ui.isAlwaysListening
        toggleListeningBtn.text = ui.buttonLabel
        setToggleListeningDanger(ui.isAlwaysListening)
        toggleListeningBtn.isDisable = false
        wakeStatusLabel.text = ui.statusMessage
        applyWakeStatusTone(TONE_INFO)
        logger.info("Wake provider outcome: {}", ui.statusMessage)
    }

    /** Non-blocking INFO surface for the manual-only / fallback wording. */
    private fun recordWakeInfo(message: String) {
        runtimeMonitor.recordEvent(
            source = DesktopRuntimeMonitor.EventSource.VOICE,
            severity = DesktopRuntimeMonitor.EventSeverity.INFO,
            title = "Wake word",
            details = message
        )
    }

    /**
     * "Restart Wake Word Provider": stop the active provider, then re-run selection. The
     * UI/session state is reset immediately (FX thread), then the blocking stop and the
     * subsequent start run SEQUENTIALLY on ONE background thread — the old provider's
     * POST /stop fully completes before the new provider's POST /start fires (no sidecar
     * start/stop race), and the FX thread is never blocked on the teardown.
     */
    private fun restartWakeProvider() {
        val teardown = resetAlwaysListeningStateImmediate()
        Thread {
            teardownProviders(teardown)
            Platform.runLater { startAlwaysListening() }
        }.apply {
            name = "WakeProviderRestart"
            isDaemon = true
            start()
        }
    }

    /**
     * "Start Wake Word Provider": explicitly (re)start the provider. When nothing is
     * running this is the same as toggling Always-Listening on; when a provider is already
     * active it does a clean stop→start (restart) so the manager is never left with a
     * leaked previous provider. No-op while a selection is already in flight.
     */
    private fun startWakeProviderExplicit() {
        if (wakeSelectionInProgress) return
        if (isAlwaysListening) restartWakeProvider() else startAlwaysListening()
    }

    /**
     * Assemble the pure [WakeWordInitializer] with production seams: the `attempt`
     * seam builds AND starts a real [WakeWordDetector] for the requested mode/device
     * and converts any Throwable into a captured [WakeWordAttemptResult.Failure]
     * (message + Porcupine 4.x message stack + native code). No native calls happen
     * inside the initializer itself.
     */
    private fun buildWakeWordInitializer(): WakeWordInitializer {
        val accessKey = PorcupineAccessKeyResolver.resolve()
        val accessKeyPresent = !accessKey.isNullOrBlank()
        val accessKeyLooksValidFormat = looksLikeValidKeyFormat(accessKey)
        logAccessKeyShape(accessKey, accessKeyPresent)
        val customModel = buildCustomModelInfo()
        val format = WakeWordInputDevices.PORCUPINE_FORMAT
        // Classify enumerated devices: real mics come back in `accepted` (playback/
        // output devices like "alsa_playback.java [default]" land in `rejected`).
        val classification = WakeWordInputDevices.listWithClassification(format)
        val defaultDeviceName = WakeWordInputDevices.defaultDeviceName(format)
        // Try the user-selected (or last-persisted-working) mic first, else the
        // preferred order the classifier already produced.
        val devices = orderForSelection(classification.accepted, selectedWakeDeviceName())
        // Validate the access key SEPARATELY from opening a mic — building a
        // Porcupine engine validates the key and needs no microphone, so this tells
        // "key invalid" apart from "no real mic".
        val validateAccessKey: () -> AccessKeyValidationResult = {
            val key = accessKey
            if (key.isNullOrBlank()) {
                AccessKeyValidationResult(AccessKeyValidation.UNKNOWN, "no access key")
            } else {
                WakeWordDetector.validateAccessKey(key)
            }
        }
        // Higher default sensitivity (0.65) makes "Jarvis" trigger more reliably on
        // quieter / accented speech. Tune via JARVIS_WAKE_SENSITIVITY.
        val wakeSensitivity =
            System.getenv("JARVIS_WAKE_SENSITIVITY")?.toFloatOrNull()?.coerceIn(0.0f, 1.0f) ?: 0.65f

        val attempt: (WakeWordAttempt) -> WakeWordAttemptResult = { request ->
            try {
                val detector = buildDetector(request, accessKey.orEmpty(), customModel, wakeSensitivity)
                detector.start()
                // Capture the successfully-started detector so applySelectionOutcome can
                // adopt it as the pause/resume handle IF the Porcupine provider wins.
                pendingPorcupineDetector = detector
                WakeWordAttemptResult.Success(detector)
            } catch (e: Throwable) {
                val details = WakeWordDetector.describeFailure(e)
                logger.warn(
                    "Wake word attempt failed: mode={}, device={}, code={}, msg={}",
                    request.mode, request.device?.name, details.nativeCode, details.message
                )
                WakeWordAttemptResult.Failure(
                    exceptionClass = e.javaClass.simpleName,
                    message = details.message,
                    messageStack = details.messageStack,
                    nativeCode = details.nativeCode
                )
            }
        }

        return WakeWordInitializer(
            accessKeyPresent = accessKeyPresent,
            customModel = customModel,
            devices = devices,
            attempt = attempt,
            staticInfo = StaticInitInfo(
                porcupineVersion = PORCUPINE_RUNTIME_VERSION,
                osName = System.getProperty("os.name").orEmpty(),
                osArch = System.getProperty("os.arch").orEmpty(),
                javaVersion = System.getProperty("java.version").orEmpty(),
                manualTalkDevice = defaultDeviceName,
                defaultDevice = defaultDeviceName
            ),
            persistDevice = { device -> persistWakeInputDevice(device) },
            stopProbe = { handle -> (handle as? WakeWordDetector)?.stop() },
            accessKeyLooksValidFormat = accessKeyLooksValidFormat,
            rejectedDevices = classification.rejected,
            selectedDeviceBeforeFilter = defaultDeviceName,
            validateAccessKey = validateAccessKey
        )
    }

    /**
     * Cheap, offline format check for the Porcupine key BEFORE the network-backed
     * engine build: a real key is a long, non-placeholder token. This lets us fail
     * fast on obviously-bad keys and keep the expensive [WakeWordDetector.validateAccessKey]
     * for keys that at least look plausible.
     */
    private fun looksLikeValidKeyFormat(key: String?): Boolean {
        val trimmed = key?.trim().orEmpty()
        if (trimmed.length < MIN_ACCESS_KEY_LENGTH) return false
        val lower = trimmed.lowercase()
        if (KEY_PLACEHOLDER_FRAGMENTS.any { lower.contains(it) }) return false
        if (trimmed.startsWith("<") && trimmed.endsWith(">")) return false
        if (trimmed.toSet().size <= 1) return false // all-same-char (e.g. "xxxx…")
        return true
    }

    /** Log only the SHAPE of the key — presence, length, and a SHA-256 prefix. Never the key. */
    private fun logAccessKeyShape(key: String?, present: Boolean) {
        val length = key?.length ?: 0
        val hashPrefix = key?.takeIf { it.isNotBlank() }?.let { accessKeyHashPrefix(it) } ?: "none"
        logger.info(
            "Porcupine access key shape: accessKeyPresent={}, accessKeyLength={}, accessKeyHashPrefix={}",
            present, length, hashPrefix
        )
    }

    private fun accessKeyHashPrefix(key: String): String = try {
        val digest = java.security.MessageDigest.getInstance("SHA-256").digest(key.toByteArray(Charsets.UTF_8))
        digest.joinToString("") { "%02x".format(it) }.take(8)
    } catch (e: Exception) {
        "unknown"
    }

    /** Front [selectedName] within [accepted] so it is attempted first; else keep classifier order. */
    private fun orderForSelection(
        accepted: List<WakeWordInputDevice>,
        selectedName: String?
    ): List<WakeWordInputDevice> {
        if (selectedName.isNullOrBlank()) return accepted
        val idx = accepted.indexOfFirst { it.name == selectedName }
        if (idx <= 0) return accepted
        return listOf(accepted[idx]) + accepted.filterIndexed { i, _ -> i != idx }
    }

    /** The device to try first: the dropdown choice, else the last-persisted working mic. */
    private fun selectedWakeDeviceName(): String? {
        wakeInputDeviceChoice?.takeIf { it.isNotBlank() }?.let { return it }
        return readPersistedWorkingDevice()
    }

    private fun readPersistedWorkingDevice(): String? = try {
        Preferences.userNodeForPackage(VoiceTab::class.java).get("wakeInputDevice", null)?.takeIf { it.isNotBlank() }
    } catch (e: Exception) {
        null
    }

    /**
     * Repopulate the wake-word microphone dropdown ("Auto" + real input devices) off
     * the FX thread, preselecting the persisted choice when it is still present.
     *
     * The SIDECAR's GET /devices is authoritative (real PortAudio names like "C4K"/
     * "T1"; it does NOT surface the bogus "alsa_playback.java" Java Sound shows). We
     * fall back to the local Java Sound classification only when the sidecar is
     * unreachable, else just "Auto".
     */
    private fun refreshWakeInputDeviceChoices() {
        Thread {
            val fromSidecar = try {
                val url = System.getenv("JARVIS_WAKEWORD_URL")?.takeIf { it.isNotBlank() } ?: DEFAULT_SIDECAR_URL
                OkHttpWakeSidecarClient(url).devices()
            } catch (e: Exception) {
                logger.debug("Could not fetch sidecar wake devices: {}", e.message)
                emptyList()
            }
            val names = if (fromSidecar.isNotEmpty()) fromSidecar else localAcceptedDeviceNames()
            val items = listOf(AUTO_DEVICE_LABEL) + names
            val persisted = readWakeInputDeviceChoicePref()
            val toSelect = if (persisted != null && items.contains(persisted)) persisted else AUTO_DEVICE_LABEL
            Platform.runLater {
                suppressComboPersist = true
                wakeInputDeviceCombo.items.setAll(items)
                wakeInputDeviceCombo.value = toSelect
                suppressComboPersist = false
                wakeInputDeviceChoice = toSelect.takeIf { it != AUTO_DEVICE_LABEL }
            }
        }.apply {
            name = "WakeDeviceEnum"
            isDaemon = true
            start()
        }
    }

    private fun localAcceptedDeviceNames(): List<String> = try {
        WakeWordInputDevices.listWithClassification().accepted.map { it.name }
    } catch (e: Exception) {
        logger.debug("Could not enumerate wake input devices: {}", e.message)
        emptyList()
    }

    // ── provider + phrase dropdowns ───────────────────────────────────────────

    /** Wake provider combo: seed from persisted choice, else JARVIS_WAKE_PROVIDER env. */
    private fun buildWakeProviderCombo() {
        wakeProviderCombo.items.setAll(PROVIDER_LABELS)
        wakeProviderCombo.prefWidth = 200.0
        val initialType = readWakeProviderChoicePref() ?: parseProviderType(System.getenv("JARVIS_WAKE_PROVIDER"))
        wakeProviderCombo.value = labelForProviderType(initialType)
        wakeProviderChoice = initialType
        wakeProviderCombo.setOnAction {
            val type = providerTypeForLabel(wakeProviderCombo.value) ?: WakeWordProviderType.AUTO
            wakeProviderChoice = type
            persistWakeProviderChoice(type)
        }
    }

    /** Wake phrase combo: hey jarvis / jarvis, plus a disabled "custom (later)" note. */
    private fun buildWakePhraseCombo() {
        wakePhraseCombo.items.setAll(PHRASE_LABELS)
        wakePhraseCombo.prefWidth = 220.0
        // Disable the "custom (later)" item so it can be shown but not chosen.
        wakePhraseCombo.setCellFactory {
            object : ListCell<String>() {
                override fun updateItem(item: String?, empty: Boolean) {
                    super.updateItem(item, empty)
                    text = item
                    isDisable = item == PHRASE_CUSTOM_LABEL
                    if (item == PHRASE_CUSTOM_LABEL) style = "-fx-text-fill: #999;"
                }
            }
        }
        val initialModel = readWakePhraseChoicePref()
            ?: System.getenv("JARVIS_WAKEWORD_MODEL")?.takeIf { it.isNotBlank() }
            ?: DEFAULT_MODEL
        wakePhraseCombo.value = labelForPhraseModel(initialModel)
        wakePhraseModel = modelForPhraseLabel(wakePhraseCombo.value)
        wakePhraseCombo.setOnAction {
            val label = wakePhraseCombo.value
            if (label == PHRASE_CUSTOM_LABEL) {
                // Not selectable — revert to the last real phrase.
                wakePhraseCombo.value = labelForPhraseModel(wakePhraseModel ?: DEFAULT_MODEL)
                return@setOnAction
            }
            val model = modelForPhraseLabel(label)
            wakePhraseModel = model
            persistWakePhraseChoice(model)
        }
    }

    /**
     * Build the wake-threshold spinner: seed the value from the persisted choice, else
     * JARVIS_WAKEWORD_THRESHOLD, else the documented default. The value is shadowed into
     * [wakeThreshold] (read off-thread by [currentWakeConfig]) and persisted on change.
     */
    private fun buildWakeThresholdSpinner() {
        val initial = readWakeThresholdPref()
            ?: System.getenv("JARVIS_WAKEWORD_THRESHOLD")?.trim()?.toDoubleOrNull()?.coerceIn(0.0, 1.0)
            ?: DEFAULT_THRESHOLD
        wakeThresholdSpinner.valueFactory =
            SpinnerValueFactory.DoubleSpinnerValueFactory(0.0, 1.0, initial, WAKE_THRESHOLD_STEP)
        wakeThresholdSpinner.isEditable = true
        wakeThresholdSpinner.prefWidth = 110.0
        wakeThreshold = initial
        wakeThresholdSpinner.valueProperty().addListener { _, _, newValue ->
            val v = (newValue ?: DEFAULT_THRESHOLD).coerceIn(0.0, 1.0)
            wakeThreshold = v
            persistWakeThreshold(v)
        }
    }

    private fun persistWakeThreshold(value: Double) {
        try {
            Preferences.userNodeForPackage(VoiceTab::class.java).putDouble("wakeThresholdChoice", value)
        } catch (e: Exception) {
            logger.debug("Could not persist wake threshold: {}", e.message)
        }
    }

    private fun readWakeThresholdPref(): Double? = try {
        val prefs = Preferences.userNodeForPackage(VoiceTab::class.java)
        if (prefs.get("wakeThresholdChoice", null) == null) null
        else prefs.getDouble("wakeThresholdChoice", DEFAULT_THRESHOLD).coerceIn(0.0, 1.0)
    } catch (e: Exception) {
        null
    }

    /**
     * Resolve the effective wake config: env supplies url/threshold defaults, while
     * the controls (provider / phrase / microphone / threshold) override
     * type/model/device/threshold. Read entirely off shadowed @Volatile fields so it
     * is safe off the FX thread.
     */
    private fun currentWakeConfig(): WakeWordConfig {
        val base = parseWakeConfig { System.getenv(it) }
        return base.copy(
            type = wakeProviderChoice ?: base.type,
            model = wakePhraseModel ?: base.model,
            threshold = wakeThreshold ?: base.threshold,
            device = selectedWakeDeviceName() ?: base.device
        )
    }

    private fun persistWakeProviderChoice(type: WakeWordProviderType) {
        try {
            Preferences.userNodeForPackage(VoiceTab::class.java).put("wakeProviderChoice", type.name)
        } catch (e: Exception) {
            logger.debug("Could not persist wake provider choice: {}", e.message)
        }
    }

    private fun readWakeProviderChoicePref(): WakeWordProviderType? = try {
        Preferences.userNodeForPackage(VoiceTab::class.java).get("wakeProviderChoice", null)
            ?.let { name -> WakeWordProviderType.entries.firstOrNull { it.name == name } }
    } catch (e: Exception) {
        null
    }

    private fun persistWakePhraseChoice(model: String) {
        try {
            Preferences.userNodeForPackage(VoiceTab::class.java).put("wakePhraseChoice", model)
        } catch (e: Exception) {
            logger.debug("Could not persist wake phrase choice: {}", e.message)
        }
    }

    private fun readWakePhraseChoicePref(): String? = try {
        Preferences.userNodeForPackage(VoiceTab::class.java).get("wakePhraseChoice", null)?.takeIf { it.isNotBlank() }
    } catch (e: Exception) {
        null
    }

    private fun persistWakeInputDeviceChoice(name: String?) {
        try {
            val prefs = Preferences.userNodeForPackage(VoiceTab::class.java)
            if (name.isNullOrBlank()) prefs.remove("wakeInputDeviceChoice") else prefs.put("wakeInputDeviceChoice", name)
        } catch (e: Exception) {
            logger.debug("Could not persist wake input device choice: {}", e.message)
        }
    }

    private fun readWakeInputDeviceChoicePref(): String? = try {
        Preferences.userNodeForPackage(VoiceTab::class.java)
            .get("wakeInputDeviceChoice", null)
            ?.takeIf { it.isNotBlank() }
    } catch (e: Exception) {
        null
    }

    private fun buildDetector(
        request: WakeWordAttempt,
        accessKey: String,
        customModel: CustomModelInfo?,
        sensitivity: Float
    ): WakeWordDetector = when (request.mode) {
        WakeWordMode.CUSTOM_RU -> WakeWordDetector(
            accessKey = accessKey,
            keywordPaths = listOfNotNull(customModel?.path),
            sensitivity = sensitivity,
            deviceName = request.device?.name,
            onWakeWordDetected = { keywordIndex -> onWakeWordDetected(keywordIndex) }
        )
        WakeWordMode.BUILTIN_JARVIS -> WakeWordDetector.createWithBuiltInKeywords(
            accessKey = accessKey,
            keywords = listOf(BuiltInKeyword.JARVIS),
            sensitivity = sensitivity,
            deviceName = request.device?.name,
            onWakeWordDetected = { keywordIndex -> onWakeWordDetected(keywordIndex) }
        )
    }

    private fun buildCustomModelInfo(): CustomModelInfo? {
        val path = resolveWakeWordModelPath() ?: return null
        val file = File(path)
        val exists = file.exists()
        return CustomModelInfo(
            path = path,
            exists = exists,
            sizeBytes = if (exists) file.length() else 0L,
            readable = exists && file.canRead()
        )
    }

    private fun persistWakeInputDevice(device: WakeWordInputDevice) {
        try {
            Preferences.userNodeForPackage(VoiceTab::class.java).put("wakeInputDevice", device.name)
        } catch (e: Exception) {
            logger.debug("Could not persist wake input device '{}': {}", device.name, e.message)
        }
    }

    /**
     * Build the "Wake Word Live" panel: model + threshold, a live score line + progress
     * bar, the raw mic RMS/signal line, and a hidden-until-needed dead-mic warning. The
     * active wake phrase itself lives in the fixed top region ([wakePhraseLabel]); the
     * live poll updates it there. Values are placeholders until the poller feeds real
     * diagnostics.
     */
    private fun buildWakeLivePanel(): VBox {
        val panel = VBox(4.0)
        panel.styleClass += "shell-section-card"

        val title = Label("Wake Word Live")
        title.styleClass += "shell-section-title"

        wakeModelThresholdLabel.styleClass += "shell-section-subtitle"
        wakeLiveScoreLabel.styleClass += "shell-section-subtitle"

        wakeScoreBar.prefWidth = 240.0
        wakeScoreBar.progress = 0.0

        wakeRmsLabel.styleClass += "shell-section-subtitle"

        ShellPanelSupport.applyTone(wakeSignalWarningLabel, TONE_ERROR)
        wakeSignalWarningLabel.isWrapText = true
        wakeSignalWarningLabel.isVisible = false
        wakeSignalWarningLabel.isManaged = false

        val hint = Label("Live scores appear while Always Listening is on.")
        hint.styleClass += "shell-section-subtitle"

        panel.children.addAll(
            title,
            wakeModelThresholdLabel,
            wakeLiveScoreLabel,
            wakeScoreBar,
            wakeRmsLabel,
            wakeSignalWarningLabel,
            hint
        )
        return panel
    }

    /**
     * Start polling GET /diagnostics (~500ms) to drive the "Wake Word Live" panel + honest
     * status line WHILE Always-Listening is active. Idempotent; a single daemon scheduler is
     * reused. Each tick fetches diagnostics OFF the FX thread, then applies via Platform.runLater.
     * Never a busy loop — a fixed-delay schedule that is always torn down by [stopWakeLivePolling].
     */
    private fun startWakeLivePolling(sidecarUrl: String) {
        stopWakeLivePolling()
        wakeLivePollClient = OkHttpWakeSidecarClient(sidecarUrl)
        val executor = java.util.concurrent.Executors.newSingleThreadScheduledExecutor { r ->
            Thread(r, "WakeLivePoll").apply { isDaemon = true }
        }
        wakeLivePoller = executor
        executor.scheduleWithFixedDelay(
            { pollWakeLiveOnce() },
            0L,
            WAKE_LIVE_POLL_MS,
            java.util.concurrent.TimeUnit.MILLISECONDS
        )
    }

    /** Stop the live-panel poller (if any). Idempotent; safe to call when nothing is running. */
    private fun stopWakeLivePolling() {
        wakeLivePoller?.shutdownNow()
        wakeLivePoller = null
        wakeLivePollClient = null
    }

    /**
     * One poll tick (runs on the poller thread): fetch diagnostics, then update the live panel
     * + the honest Always-Listening status on the FX thread. `sseConnected` is derived from the
     * live provider status so a dropped event stream is reflected honestly, not hidden.
     */
    private fun pollWakeLiveOnce() {
        val client = wakeLivePollClient ?: return
        val diag = try {
            client.diagnostics()
        } catch (e: Exception) {
            logger.debug("wake.live.poll error: {}", e.message)
            null
        }
        val sseConnected = activeWakeProvider?.status()?.state != WakeProviderState.ERROR
        Platform.runLater { applyWakeLiveSnapshot(diag, sseConnected) }
    }

    /** Apply a diagnostics snapshot to the live panel + honest status (FX thread). */
    private fun applyWakeLiveSnapshot(diag: SidecarDiagnosticsData?, sseConnected: Boolean) {
        // Cache the sidecar's ground-truth selected device so the wake→command transition can
        // record from the SAME physical mic the wake word is listening on (see
        // resolveCommandCaptureDevice). Set before any early return in the UI updates below.
        if (diag != null) lastSidecarDiag = diag
        wakePhraseLabel.text = WakeLiveStatus.phraseLine(diag)
        wakeModelThresholdLabel.text = WakeLiveStatus.modelThresholdLine(diag)
        wakeLiveScoreLabel.text = WakeLiveStatus.liveScoreLine(diag)
        wakeScoreBar.progress = WakeLiveStatus.scoreProgress(diag)
        wakeRmsLabel.text = WakeLiveStatus.rmsLine(diag)

        val warning = WakeLiveStatus.signalWarningOrNull(diag, isAlwaysListening)
        wakeSignalWarningLabel.text = warning ?: ""
        wakeSignalWarningLabel.isVisible = warning != null
        wakeSignalWarningLabel.isManaged = warning != null

        // Only overwrite the provider status line while Always-Listening is genuinely on, so a
        // late tick can never clobber the "Wake word stopped" message set during teardown.
        if (isAlwaysListening) {
            wakeStatusLabel.text = WakeLiveStatus.listeningStatus(diag, true, sseConnected)
            applyWakeStatusTone(
                if (diag?.audioSignalPresent == false || diag?.ready == false) TONE_WARNING else TONE_INFO
            )
        }
    }

    /** Reset the live panel to its idle placeholder state (FX thread) after wake stops. */
    private fun resetWakeLivePanel() {
        wakeLiveScoreLabel.text = "score: n/a   max(30s): n/a   threshold: n/a"
        wakeScoreBar.progress = 0.0
        wakeRmsLabel.text = "rms: n/a   mic signal: unknown"
        wakeSignalWarningLabel.text = ""
        wakeSignalWarningLabel.isVisible = false
        wakeSignalWarningLabel.isManaged = false
    }

    /**
     * "Test Wake Detection" (Phase 10): the REAL staged self-test. Off the FX thread, ask the
     * sidecar to open the mic, feed a few seconds through the model, and report the stage it
     * reached. The exact staged message is surfaced in a dialog + the status line — success
     * (green) ONLY when the phrase was really detected, never faked.
     */
    private fun testWakeDetection() {
        Platform.runLater {
            testWakeDetectionBtn.isDisable = true
            wakeStatusLabel.text = "Running wake self-test — say the wake phrase now…"
            applyWakeStatusTone(TONE_INFO)
        }
        Thread {
            val result = try {
                OkHttpWakeSidecarClient(currentWakeConfig().sidecarUrl).selfTest()
            } catch (e: Exception) {
                SelfTestResult(stage = "transport", ok = false, message = "Self-test failed: ${e.message}")
            }
            val text = WakeLiveStatus.selfTestText(result)
            val ok = WakeLiveStatus.selfTestSucceeded(result)
            logger.info("wake.self_test stage={} ok={} maxScore={}", result.stage, result.ok, result.maxScore)
            Platform.runLater {
                testWakeDetectionBtn.isDisable = false
                wakeStatusLabel.text = text
                applyWakeStatusTone(if (ok) TONE_SUCCESS else TONE_WARNING)
                showWakeInfoDialog(
                    title = "Test Wake Detection",
                    header = if (ok) "Wake phrase detected" else "Wake self-test: ${result.stage}",
                    body = text
                )
            }
        }.apply {
            name = "WakeSelfTest"
            isDaemon = true
            start()
        }
    }

    /**
     * "Calibrate Wake Word": off the FX thread, ask the sidecar to sample the selected mic for
     * a few seconds and report the RMS envelope + whether any real signal was detected — the
     * direct dead-mic test. Result shown in a dialog + the status line.
     */
    private fun calibrateWakeMic() {
        Platform.runLater {
            calibrateWakeBtn.isDisable = true
            wakeStatusLabel.text = "Calibrating wake mic (${WAKE_CALIBRATION_SECONDS}s)…"
            applyWakeStatusTone(TONE_INFO)
        }
        Thread {
            val result = try {
                OkHttpWakeSidecarClient(currentWakeConfig().sidecarUrl).calibrate(WAKE_CALIBRATION_SECONDS)
            } catch (e: Exception) {
                logger.debug("wake.calibrate error: {}", e.message)
                null
            }
            Platform.runLater {
                calibrateWakeBtn.isDisable = false
                if (result == null) {
                    wakeStatusLabel.text = "Calibration failed — wake sidecar unreachable."
                    applyWakeStatusTone(TONE_WARNING)
                    showWakeInfoDialog("Calibrate Wake Word", "Calibration failed", "Wake sidecar unreachable.")
                } else {
                    val text = WakeLiveStatus.calibrationText(result)
                    wakeStatusLabel.text = text
                    applyWakeStatusTone(if (result.signalDetected) TONE_SUCCESS else TONE_WARNING)
                    showWakeInfoDialog("Calibrate Wake Word", "Wake mic calibration", text)
                }
            }
        }.apply {
            name = "WakeCalibrate"
            isDaemon = true
            start()
        }
    }

    /** Non-blocking-to-build INFORMATION dialog for the self-test / calibrate results (FX thread). */
    private fun showWakeInfoDialog(title: String, header: String, body: String) {
        val area = TextArea(body).apply {
            isEditable = false
            isWrapText = true
            prefRowCount = 6
            prefColumnCount = 48
        }
        val alert = Alert(Alert.AlertType.INFORMATION)
        alert.title = title
        alert.headerText = header
        alert.dialogPane.content = area
        alert.showAndWait()
    }

    /**
     * "Test Wake Word Setup": assemble the Section-8 aggregate diagnostics JSON
     * (selector.providerDiagnostics() + sidecar /diagnostics + /devices) off the FX
     * thread, then show it in a TextArea dialog + log it. NEVER emits the Porcupine key.
     */
    private fun runWakeWordDiagnostics() {
        Thread {
            val json = try {
                val config = currentWakeConfig()
                // Prefer the LIVE manager (reflects the real active provider incl. its paused
                // state + last selection); fall back to a fresh selector when nothing is running.
                val manager = wakeManager
                val providerDiags = manager?.diagnostics()
                    ?: WakeWordProviderSelector(config, buildProviders(config)).providerDiagnostics()
                val selection = manager?.lastSelection() ?: lastSelection
                val sidecarDiag = try {
                    OkHttpWakeSidecarClient(config.sidecarUrl).diagnostics()
                } catch (e: Exception) {
                    logger.debug("Sidecar diagnostics unreachable: {}", e.message)
                    null
                }
                val rejected = try {
                    WakeWordInputDevices.listWithClassification().rejected.map { it.name to it.reason }
                } catch (e: Exception) {
                    emptyList()
                }
                buildDiagnosticsJson(
                    selection = selection,
                    providerDiags = providerDiags,
                    sidecarDiag = sidecarDiag,
                    rejected = rejected,
                    voiceSessionState = voiceSession.state.name,
                    providerPaused = manager?.isPaused() ?: false,
                    recorderActive = voiceSession.isRecordingActive,
                    lastRecoveryReason = voiceSession.lastRecoveryReason
                )
            } catch (e: Exception) {
                logger.error("Wake word diagnostics failed", e)
                "{\"error\":\"diagnostics failed\"}"
            }
            logger.info("Wake word setup diagnostics: {}", json)
            Platform.runLater {
                val area = TextArea(json).apply {
                    isEditable = false
                    isWrapText = true
                    prefRowCount = 16
                    prefColumnCount = 48
                }
                val alert = Alert(Alert.AlertType.INFORMATION)
                alert.title = "Wake Word Setup"
                alert.headerText = "Wake word diagnostics"
                alert.dialogPane.content = area
                alert.showAndWait()
            }
        }.apply {
            name = "WakeWordDiagnostics"
            isDaemon = true
            start()
        }
    }

    /**
     * Stop the active wake provider (SSE + POST /stop for sidecar; detector stop for
     * Porcupine), disable always-listening, reset the toggle. Manual Talk + WS + STT
     * are untouched. Idempotent — safe to call when nothing is running.
     *
     * The UI/session state is reset SYNCHRONOUSLY so the app is instantly responsive; the
     * provider teardown (a synchronous OkHttp POST /stop, up to a few seconds) is moved OFF
     * the FX thread so it can NEVER freeze the UI.
     */
    private fun stopAlwaysListening() {
        val teardown = resetAlwaysListeningStateImmediate()
        Thread { teardownProviders(teardown) }.apply {
            name = "WakeProviderStop"
            isDaemon = true
            start()
        }
    }

    /** Handles captured by [resetAlwaysListeningStateImmediate] for OFF-thread teardown. */
    private data class WakeTeardown(val manager: WakeWordProviderManager?, val detector: WakeWordDetector?)

    /**
     * Reset always-listening SESSION + UI state immediately (no blocking network), null out
     * every provider ref so a concurrent start can't observe a half-torn-down manager, and
     * return the teardown handles for the caller to stop OFF the FX thread. Keeps the UI
     * instantly responsive — the slow POST /stop never runs here.
     */
    private fun resetAlwaysListeningStateImmediate(): WakeTeardown {
        val teardown = WakeTeardown(manager = wakeManager, detector = wakeWordDetector)
        wakeManager = null
        activeWakeProvider = null
        porcupineProvider = null
        wakeWordDetector = null
        pendingPorcupineDetector = null
        wakeGate = null
        micHandoff?.reset()
        micHandoff = null
        lastSelection = null
        isAlwaysListening = false
        stopWakeLivePolling()
        voiceSession.disableAlwaysListening()
        voiceControlService.onAlwaysListeningChanged(false)

        Platform.runLater {
            toggleListeningBtn.text = START_LABEL
            setToggleListeningDanger(false)
            toggleListeningBtn.isDisable = false
            wakeStatusLabel.text = "Wake word stopped. Manual Talk still works."
            applyWakeStatusTone(TONE_INFO)
            resetWakeLivePanel()
        }
        return teardown
    }

    /**
     * Blocking provider teardown — MUST run OFF the FX thread. A SINGLE [WakeWordProviderManager.stop]
     * (the manager owns and stops the active provider, so no redundant provider.stop()) plus the
     * adopted Porcupine detector (idempotent). Each can do a synchronous OkHttp POST /stop (~5s).
     */
    private fun teardownProviders(teardown: WakeTeardown) {
        try {
            teardown.manager?.stop()
        } catch (e: Exception) {
            logger.debug("Wake manager stop failed: {}", e.message)
        }
        try {
            teardown.detector?.stop()
        } catch (e: Exception) {
            logger.debug("Wake detector stop failed: {}", e.message)
        }
        logger.info("🔇 Always listening mode deactivated")
    }

    private fun resolveWakeWordModelPath(): String? {
        val resource = javaClass.getResource("/models/jarvis_ru.ppn") ?: return null

        return try {
            if (resource.protocol == "file") {
                Path.of(resource.toURI()).toString()
            } else {
                val tmpDir = Path.of(System.getenv("JARVIS_TMP_DIR") ?: System.getProperty("java.io.tmpdir"))
                Files.createDirectories(tmpDir)
                val tempFile = Files.createTempFile(tmpDir, "jarvis-ru-", ".ppn")
                javaClass.getResourceAsStream("/models/jarvis_ru.ppn")?.use { input ->
                    Files.copy(input, tempFile, StandardCopyOption.REPLACE_EXISTING)
                } ?: return null
                tempFile.toFile().deleteOnExit()
                tempFile.toString()
            }
        } catch (e: Exception) {
            logger.warn("Failed to resolve bundled wake-word model path", e)
            null
        }
    }

    /**
     * The Porcupine detector's keyword-index callback. Bridges the raw index into a
     * normalized [org.jarvis.desktop.service.wake.WakeEvent] via [PorcupineProvider.emitWake],
     * which fires the SAME gate-guarded [WakeWordCallback] the sidecar providers use
     * (emitWake → callback → gate → startSession). If, for any reason, no Porcupine
     * wrapper is set, fall straight through to the session-start path.
     */
    private fun onWakeWordDetected(keywordIndex: Int) {
        logger.info("🎤 Wake word detected via Porcupine! (keyword index: {})", keywordIndex)
        val bridge = porcupineProvider
        if (bridge != null) {
            bridge.emitWake(keywordIndex)
        } else {
            // Porcupine is a LOCAL detector — no sidecar hand-off (micHandoff is null for it), so the
            // synthesized event's hand-off fields are irrelevant; the Phase-4 gate is skipped.
            onWakeAccepted(
                WakeEvent(provider = "porcupine", model = "", score = 0.0, device = null, timestampIso = "")
            )
        }
    }

    /**
     * Runs on the FX thread after a wake event is ACCEPTED by the gate (from any
     * provider). Starts a new voice session and hands the correlationId to the
     * WebSocket transport. STT/router logic is unchanged. On a rejected start, restore
     * the transport and (Porcupine only) re-arm the local detector so the next "Jarvis"
     * is still heard.
     */
    private fun onWakeAccepted(event: WakeEvent) {
        // Phase 4: for a SIDECAR-backed provider, the mic hand-off gate must pass before we capture.
        // Verify the sidecar released the device and the release token is fresh; a stale/missing
        // token (or a still-open sidecar stream) is REJECTED with NO capture — the honest outcome
        // rather than opening a device the sidecar still owns and failing with LineUnavailable.
        val handoff = micHandoff
        if (handoff != null) {
            val outcome = handoff.onWakeEvent(event)
            if (!outcome.accepted) {
                logger.warn(
                    "🚫 wake.handoff.rejected reason={} owner={} — no capture; re-arming",
                    outcome.reason, outcome.owner
                )
                if (isAlwaysListening) {
                    wakeWordDetector?.resume()
                    wakeManager?.resume()
                }
                return
            }
        }

        val correlationId = voiceSession.startSession(isManualTalk = false)

        if (correlationId != null) {
            voiceWebSocketClient.startCommand(correlationId)
            logger.info("🎤 Voice session started from wake: correlationId={}", correlationId)
        } else {
            logger.warn("⚠️ Could not start voice session (rejected) — restoring transport / re-arming wake")
            if (!voiceWebSocketClient.isConnected) {
                logger.info("🔌 Voice transport not ready — reconnecting")
                try {
                    voiceWebSocketClient.connect()
                } catch (e: Exception) {
                    logger.warn("Reconnect attempt failed: {}", e.message)
                }
            }
            // Porcupine self-pauses on each hit; sidecar providers have no local detector.
            if (isAlwaysListening) {
                wakeWordDetector?.resume()
            }
        }
    }

    /**
     * Start manual recording when push-to-talk button is pressed.
     * Delegates to VoiceControlService for state management.
     */
    private fun startManualRecording() {
        logger.info("🎤 Manual recording requested")
        
        val correlationId = voiceControlService.pushToTalkStart()
        
        if (correlationId != null) {
            Platform.runLater {
                pushToTalkBtn.text = "Recording..."
            }
            logger.info("🎤 Manual recording started: correlationId={}", correlationId)
        } else {
            logger.warn("⚠️ Could not start manual recording (state machine rejected)")
        }
    }

    /**
     * Internal method to start audio recording and streaming.
     * Called by VoiceSession when transitioning to LISTENING state.
     */
    private fun startRecordingInternal() {
        logger.info("🎙️ Starting audio recording and streaming")

        // Resolve a REAL capture microphone (the same classification wake-word uses, which
        // rejects "alsa_playback.java" playback devices). Recording from a playback line
        // captures silence, so the command never transcribes — refuse loudly instead.
        val captureDevice = resolveCommandCaptureDevice()
        if (captureDevice == null) {
            voiceWebSocketClient.isSendingAllowed = false
            voiceSession.cancelSession(
                "No real capture microphone available for command recording — pick a live Wake Word Microphone."
            )
            return
        }

        // Enable audio sending
        voiceWebSocketClient.isSendingAllowed = true

        audioRecorder.startRecording(
            captureDevice = captureDevice,
            onAudioCaptured = {
                // Legacy callback, not used in streaming mode
            },
            onError = { error ->
                logger.error("Audio recording error", error)
                voiceSession.cancelSession("Audio recording error: ${error.message}", error)
            },
            onChunkCaptured = { chunk ->
                // Only log periodically to avoid spam
                if (voiceWebSocketClient.isSendingAllowed) {
                    voiceWebSocketClient.sendAudio(chunk)
                }
            }
        )
    }

    /**
     * Resolve the microphone to RECORD the command from: the selected wake mic when it is a
     * real accepted capture device, else the first accepted (preferred) mic. Reuses
     * [WakeWordInputDevices]' classification so playback/output devices ("alsa_playback.java")
     * are never chosen. Returns null when the host exposes no real capture device — the caller
     * then refuses to record rather than silently opening a playback line.
     */
    private fun resolveCommandCaptureDevice(): AudioRecorder.CaptureDevice? {
        val classification = WakeWordInputDevices.listWithClassification()
        // Prefer the sidecar's ACTUAL selected device (ground truth even when the dropdown says
        // "Auto"), then the dropdown choice — matched to a Java Sound mixer by ALSA card,device.
        val wanted = lastSidecarDiag?.selectedDevice?.takeIf { it.isNotBlank() } ?: selectedWakeDeviceName()
        val chosen = CommandCaptureDevices.choose(classification, wanted)
        if (chosen == null) {
            logger.error(
                "command.recording.no_capture_device accepted=[] rejected={}",
                classification.rejected.map { it.name }
            )
            return null
        }
        val mixerInfo = AudioSystem.getMixerInfo().getOrNull(chosen.mixerIndex)
        if (mixerInfo == null) {
            logger.error(
                "command.recording.mixer_missing device='{}' index={}", chosen.name, chosen.mixerIndex
            )
            return null
        }
        logger.info(
            "command.recording.device.resolved device='{}' index={} rejected={}",
            chosen.name, chosen.mixerIndex, classification.rejected.map { it.name }
        )
        return AudioRecorder.CaptureDevice(chosen.name, mixerInfo)
    }

    /**
     * Internal method to stop audio recording.
     * Called by VoiceSession when transitioning out of LISTENING state.
     */
    private fun stopRecordingInternal() {
        logger.info("⏹️ Stopping audio recording")
        
        // Disable audio sending FIRST
        voiceWebSocketClient.isSendingAllowed = false
        
        // Stop the recorder
        audioRecorder.stopRecording()
    }

    fun cleanup() {
        logger.info("🧹 Cleaning up VoiceTab resources")
        stopWakeLivePolling()
        stopAlwaysListening()
        audioRecorder.stopRecording()
        voiceWebSocketClient.disconnect()
        voiceSession.shutdown()
    }

    companion object {
        // Pinned to the ai.picovoice:porcupine-java version in this module's pom.
        private const val PORCUPINE_RUNTIME_VERSION = "4.0.0"

        // ── shared design-system classes (see css/shell.css, css/jarvis-design.css) ──
        private const val ACTION_BUTTON_CLASS = "shell-action-button"
        private const val ACTION_BUTTON_DANGER_CLASS = "shell-action-button-danger"
        private const val TONE_MUTED = "shell-status-tone-muted"
        private const val TONE_INFO = "shell-status-tone-info"
        private const val TONE_SUCCESS = "shell-status-tone-success"
        private const val TONE_WARNING = "shell-status-tone-warning"
        private const val TONE_ERROR = "shell-status-tone-error"

        // ── transcript scroll region (the only scrolling part of the tab) ──
        // Minimum visible rows for each read-only text area before it grows with content.
        private const val TRANSCRIPT_MIN_ROWS = 4
        // Bounded preferred height so the tab's own layout never needs the outer page scroll.
        private const val TRANSCRIPT_VIEWPORT_HEIGHT = 320.0
        // Follow the newest transcript only when the user's scroll position is at/above this
        // fraction of the way down (i.e. already near the bottom).
        private const val TRANSCRIPT_STICK_THRESHOLD = 0.92

        // Sentinel dropdown item meaning "let the provider pick the best real mic".
        private const val AUTO_DEVICE_LABEL = "Auto"
        // Picovoice access keys are ~56-char base64 tokens; anything much shorter is bogus.
        private const val MIN_ACCESS_KEY_LENGTH = 40
        private val KEY_PLACEHOLDER_FRAGMENTS = listOf("your-key", "changeme", "placeholder", "xxxx")

        // ── Section-9 button labels (must match renderVoiceStatus literals) ──
        internal const val START_LABEL = "Start Always Listening"
        internal const val STOP_LABEL = "Stop Always Listening"

        /** True when the transcript should auto-follow to the bottom for the given scroll fraction. */
        internal fun shouldFollowTranscript(
            vvalue: Double,
            threshold: Double = TRANSCRIPT_STICK_THRESHOLD
        ): Boolean = vvalue >= threshold

        // Live-panel poll cadence + calibration window.
        private const val WAKE_LIVE_POLL_MS = 500L
        private const val WAKE_CALIBRATION_SECONDS = 3

        // ── wake config defaults (mirror WakeWordConfig defaults) ──
        internal const val DEFAULT_SIDECAR_URL = "http://127.0.0.1:18095"
        internal const val DEFAULT_MODEL = "hey_jarvis"
        internal const val DEFAULT_THRESHOLD = 0.5
        internal const val DEFAULT_DEVICE = "auto"
        // Threshold spinner increment (0.0–1.0 in 0.05 steps).
        private const val WAKE_THRESHOLD_STEP = 0.05

        // ── provider dropdown labels ──
        private const val PROVIDER_AUTO = "Auto"
        private const val PROVIDER_OWW = "openWakeWord"
        private const val PROVIDER_VOSK = "Vosk phrase spotter"
        private const val PROVIDER_PORCUPINE = "Porcupine"
        private const val PROVIDER_MANUAL = "Manual only"
        private val PROVIDER_LABELS = listOf(PROVIDER_AUTO, PROVIDER_OWW, PROVIDER_VOSK, PROVIDER_PORCUPINE, PROVIDER_MANUAL)

        // ── phrase dropdown labels ──
        private const val PHRASE_HEY_JARVIS = "hey jarvis"
        private const val PHRASE_JARVIS = "jarvis"
        private const val PHRASE_CUSTOM_LABEL = "джарвис / custom (coming soon)"
        private val PHRASE_LABELS = listOf(PHRASE_HEY_JARVIS, PHRASE_JARVIS, PHRASE_CUSTOM_LABEL)

        // ── PURE, JavaFX-free decision helpers (unit-tested without a UI) ──

        /** Parse JARVIS_WAKE_PROVIDER into a [WakeWordProviderType] (default AUTO). */
        internal fun parseProviderType(raw: String?): WakeWordProviderType = when (raw?.trim()?.lowercase()) {
            "openwakeword" -> WakeWordProviderType.OPENWAKEWORD
            "vosk", "vosk_phrase_spotter" -> WakeWordProviderType.VOSK_PHRASE_SPOTTER
            "porcupine" -> WakeWordProviderType.PORCUPINE
            "manual", "manual_only" -> WakeWordProviderType.MANUAL_ONLY
            else -> WakeWordProviderType.AUTO
        }

        /** Build the wake config from an env getter, applying documented defaults. */
        internal fun parseWakeConfig(env: (String) -> String?): WakeWordConfig {
            val type = parseProviderType(env("JARVIS_WAKE_PROVIDER"))
            val url = env("JARVIS_WAKEWORD_URL")?.trim()?.takeIf { it.isNotEmpty() } ?: DEFAULT_SIDECAR_URL
            val model = env("JARVIS_WAKEWORD_MODEL")?.trim()?.takeIf { it.isNotEmpty() } ?: DEFAULT_MODEL
            val threshold = env("JARVIS_WAKEWORD_THRESHOLD")?.trim()?.toDoubleOrNull()?.coerceIn(0.0, 1.0) ?: DEFAULT_THRESHOLD
            val device = env("JARVIS_WAKEWORD_DEVICE")?.trim()?.takeIf { it.isNotEmpty() } ?: DEFAULT_DEVICE
            return WakeWordConfig(type, url, model, threshold, device)
        }

        internal fun labelForProviderType(type: WakeWordProviderType): String = when (type) {
            WakeWordProviderType.AUTO -> PROVIDER_AUTO
            WakeWordProviderType.OPENWAKEWORD -> PROVIDER_OWW
            WakeWordProviderType.VOSK_PHRASE_SPOTTER -> PROVIDER_VOSK
            WakeWordProviderType.PORCUPINE -> PROVIDER_PORCUPINE
            WakeWordProviderType.MANUAL_ONLY -> PROVIDER_MANUAL
        }

        internal fun providerTypeForLabel(label: String?): WakeWordProviderType? = when (label) {
            PROVIDER_AUTO -> WakeWordProviderType.AUTO
            PROVIDER_OWW -> WakeWordProviderType.OPENWAKEWORD
            PROVIDER_VOSK -> WakeWordProviderType.VOSK_PHRASE_SPOTTER
            PROVIDER_PORCUPINE -> WakeWordProviderType.PORCUPINE
            PROVIDER_MANUAL -> WakeWordProviderType.MANUAL_ONLY
            else -> null
        }

        internal fun modelForPhraseLabel(label: String?): String = when (label) {
            PHRASE_JARVIS -> "jarvis"
            PHRASE_HEY_JARVIS -> "hey_jarvis"
            else -> DEFAULT_MODEL
        }

        internal fun labelForPhraseModel(model: String): String = when (model.trim().lowercase()) {
            "jarvis" -> PHRASE_JARVIS
            else -> PHRASE_HEY_JARVIS
        }

        /**
         * Map a started [SelectionResult] onto the toggle button + status line. A real
         * detector provider flips into always-listening; MANUAL_ONLY is the "all failed"
         * case (wake off, Manual Talk still works).
         */
        internal fun uiOutcomeFor(selection: SelectionResult): WakeUiOutcome {
            val manualOnly = selection.selectedType == WakeWordProviderType.MANUAL_ONLY
            return WakeUiOutcome(
                buttonLabel = if (manualOnly) START_LABEL else STOP_LABEL,
                isAlwaysListening = !manualOnly,
                enableWakeSession = !manualOnly,
                statusMessage = selection.message,
                manualOnly = manualOnly
            )
        }

        /** The manual-only outcome used when select() itself throws (safe state). */
        internal fun manualOnlyOutcome(): WakeUiOutcome = WakeUiOutcome(
            buttonLabel = START_LABEL,
            isAlwaysListening = false,
            enableWakeSession = false,
            statusMessage = WakeWordProviderSelector.messageFor(WakeWordProviderType.MANUAL_ONLY),
            manualOnly = true
        )

        /** Build the gate-guarded wake callback: an accepted event runs [onAccept]. */
        internal fun buildWakeCallback(
            gate: WakeEventGate,
            now: () -> Long,
            onAccept: () -> Unit
        ): WakeWordCallback = WakeWordCallback { event -> if (gate.offer(event, now())) onAccept() }

        /**
         * Assemble the Section-8 aggregate diagnostics JSON. Dependency-free (kotlinx
         * JSON) and pure. NEVER includes the Porcupine key — only key validity.
         */
        internal fun buildDiagnosticsJson(
            selection: SelectionResult?,
            providerDiags: List<WakeProviderDiagnostics>,
            sidecarDiag: SidecarDiagnosticsData?,
            rejected: List<Pair<String, String>>,
            voiceSessionState: String? = null,
            providerPaused: Boolean? = null,
            recorderActive: Boolean? = null,
            lastRecoveryReason: String? = null
        ): String {
            val oww = providerDiags.firstOrNull { it.providerId == "openwakeword" }
            val vosk = providerDiags.firstOrNull { it.providerId == "vosk" }
            val porcupine = providerDiags.firstOrNull { it.providerId == "porcupine" }
            val porcupineAvailable = porcupine?.installed ?: false
            // The reason a fallback occurred: the first attempt in the chain that did NOT start.
            val fallbackReason = selection?.fallbackChain?.firstOrNull { !it.started }?.reason
            // Sidecar reachability: the openWakeWord provider's own probe result, else a
            // successful /diagnostics fetch implies reachable.
            val sidecarReachable = oww?.reachable ?: (if (sidecarDiag != null) true else null)
            // Models the wake engine reports it has loaded (sidecar authoritative, else provider).
            val modelsLoaded = oww?.models?.takeIf { it.isNotEmpty() } ?: sidecarDiag?.models ?: emptyList()
            val obj = buildJsonObject {
                put("selectedProvider", selection?.selected?.providerId ?: selection?.selectedType?.name?.lowercase() ?: "manual")
                put("providerStatus", (selection?.status ?: WakeProviderState.UNAVAILABLE).name)
                put("providerFallbackReason", fallbackReason)
                put("manualTalkAvailable", true)
                put("sidecarReachable", sidecarReachable)
                putJsonArray("modelsLoaded") { modelsLoaded.forEach { add(it) } }
                put("openWakeWordInstalled", oww?.installed ?: sidecarDiag?.installed)
                put("openWakeWordReachable", oww?.reachable)
                putJsonArray("openWakeWordModels") {
                    (oww?.models?.takeIf { it.isNotEmpty() } ?: sidecarDiag?.models ?: emptyList()).forEach { add(it) }
                }
                put("voskFallbackAvailable", vosk?.installed ?: vosk?.reachable)
                put("porcupineAvailable", porcupineAvailable)
                put("porcupineReason", if (porcupineAvailable) "access key valid" else "access key missing/invalid")
                put("selectedInputDevice", sidecarDiag?.selectedDevice ?: DEFAULT_DEVICE)
                putJsonArray("rejectedDevices") {
                    rejected.forEach { (name, reason) ->
                        addJsonObject {
                            put("name", name)
                            put("reason", reason)
                        }
                    }
                }
                put("lastWakeDetectedAt", sidecarDiag?.lastWakeDetectedAt ?: oww?.lastWakeDetectedAt)
                put("lastWakeScore", sidecarDiag?.lastWakeScore ?: oww?.lastWakeScore)
                // ── Honest live audio/inference observability (null when the sidecar omits them) ──
                put("currentRms", sidecarDiag?.currentRms)
                put("audioSignalPresent", sidecarDiag?.audioSignalPresent)
                put("audioFramesReceived", sidecarDiag?.audioFramesReceived)
                put("currentScore", sidecarDiag?.currentScore)
                put("maximumScoreLast30Seconds", sidecarDiag?.maximumScoreLast30Seconds)
                put("inferenceCount", sidecarDiag?.inferenceCount)
                put("expectedWakePhrase", sidecarDiag?.expectedWakePhrase)
                put("modelName", sidecarDiag?.modelName)
                put("sidecarReady", sidecarDiag?.ready)
                // Live voice-session + provider lifecycle state (null when not supplied by a caller
                // that has a session/manager in hand — the pure unit tests pass neither).
                put("voiceSessionState", voiceSessionState)
                put("providerPaused", providerPaused)
                put("recorderActive", recorderActive)
                put("lastError", sidecarDiag?.lastError ?: oww?.lastError)
                put("lastRecoveryReason", lastRecoveryReason)
                putJsonArray("fallbackChain") {
                    selection?.fallbackChain?.forEach { record ->
                        addJsonObject {
                            put("providerId", record.providerId)
                            put("started", record.started)
                            put("reason", record.reason)
                        }
                    }
                }
            }
            return obj.toString()
        }
    }
}

/**
 * The outcome of a wake-provider selection projected onto the Voice tab UI — the
 * pure decision that [VoiceTab] applies to the toggle button + status line. Kept
 * JavaFX-free so it is unit-testable without an FX runtime.
 */
internal data class WakeUiOutcome(
    val buttonLabel: String,
    val isAlwaysListening: Boolean,
    /** Call voiceSession.enableAlwaysListening() only for a real detector provider. */
    val enableWakeSession: Boolean,
    val statusMessage: String,
    val manualOnly: Boolean,
    /** Manual Talk is ALWAYS available regardless of wake-word availability. */
    val manualTalkAvailable: Boolean = true
)
