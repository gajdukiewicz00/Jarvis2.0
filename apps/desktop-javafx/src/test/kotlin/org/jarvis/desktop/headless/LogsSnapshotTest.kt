package org.jarvis.desktop.headless

import javafx.application.Platform
import javafx.geometry.Insets
import javafx.scene.Scene
import javafx.scene.control.ToggleButton
import javafx.scene.image.PixelFormat
import javafx.scene.layout.StackPane
import javafx.stage.Stage
import org.jarvis.desktop.api.ApiClient
import org.jarvis.desktop.config.ConfigSource
import org.jarvis.desktop.config.ResolvedDesktopConfig
import org.jarvis.desktop.e2e.E2eFx
import org.jarvis.desktop.features.logs.LogBuffer
import org.jarvis.desktop.features.logs.LogEntry
import org.jarvis.desktop.features.logs.LogSeverity
import org.jarvis.desktop.features.logs.LogsView
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.condition.EnabledIfSystemProperty
import java.awt.image.BufferedImage
import java.io.File
import java.time.Instant
import java.util.Locale
import javax.imageio.ImageIO

/**
 * Renders the Logs view in its meaningful states to PNGs for visual review.
 * Diagnostic-only: gated behind -Djarvis.logs.snapshot.dir=<dir> so it stays out
 * of the normal suite (its Stage lifecycle would otherwise disturb the shared
 * headless toolkit). Deterministic — driven entirely by an injected [LogBuffer].
 */
@EnabledIfSystemProperty(
    named = "jarvis.logs.snapshot.dir",
    matches = ".+",
    disabledReason = "Diagnostic-only: run explicitly with -Djarvis.logs.snapshot.dir=<dir>"
)
class LogsSnapshotTest {

    private companion object {
        const val W = 1200.0
        const val H = 820.0
    }

    private fun deadApiClient() = ApiClient(
        configProvider = {
            ResolvedDesktopConfig(
                apiGatewayBaseUrl = "http://127.0.0.1:1",
                apiBaseUrl = "http://127.0.0.1:1/api/v1",
                voiceWebSocketUrl = "ws://127.0.0.1:1/ws/voice",
                pcControlWebSocketUrl = "ws://127.0.0.1:1/ws/pc-control",
                locale = Locale.ENGLISH,
                voiceLanguage = "en-US",
                apiGatewaySource = ConfigSource.MANUAL_PERSISTED_SETTINGS,
                apiGatewayReason = "logs snapshot",
                usesManualEndpointOverride = true
            )
        }
    )

    private fun entry(i: Int): LogEntry {
        val severity = when (i % 7) {
            0 -> LogSeverity.ERROR
            1 -> LogSeverity.WARN
            2 -> LogSeverity.DEBUG
            else -> LogSeverity.INFO
        }
        val source = listOf("BACKEND", "VOICE", "PC_CONTROL", "ASSISTANT")[i % 4]
        return LogEntry(Instant.now().minusSeconds((1000 - i).toLong()), severity, source, "runtime event #$i on $source")
    }

    private fun bufferOf(count: Int) = LogBuffer().apply { appendAll((1..count).map { entry(it) }) }

    @Test
    fun `render logs states to PNGs`() {
        assumeTrue(E2eFx.toolkitAvailable(), "JavaFX headless toolkit unavailable")
        val outDir = File(System.getProperty("jarvis.logs.snapshot.dir", "target/snapshots")).apply { mkdirs() }

        renderState("logs-empty", outDir) { LogsView(deadApiClient(), LogBuffer()) to {} }
        renderState("logs-100", outDir) { LogsView(deadApiClient(), bufferOf(100)) to {} }
        // A large-volume visual: 1,500 entries prove the list virtualizes (only ~visible rows
        // rasterize) without the software-pipeline cost of snapshotting a 10,000-row scene. The
        // full 10,000-line bound/filter guarantee is covered by LogsLargeVolumePerfTest.
        renderState("logs-1500", outDir) { LogsView(deadApiClient(), bufferOf(1_500)) to {} }
        renderState("logs-following", outDir) { LogsView(deadApiClient(), bufferOf(40)) to {} }
        renderState("logs-paused", outDir) {
            val buffer = bufferOf(40)
            val view = LogsView(deadApiClient(), buffer)
            view to {
                E2eFx.findAll<ToggleButton>(view).firstOrNull { it.text == "Pause" }?.fire()
                (41..60).forEach { buffer.append(entry(it)) }
            }
        }
    }

    private fun renderState(name: String, outDir: File, factory: () -> Pair<LogsView, () -> Unit>) {
        val holder = E2eFx.onFx {
            val (view, afterActivate) = factory()
            val root = StackPane(view).apply {
                styleClass += "shell-root"
                padding = Insets(24.0)
                prefWidth = W
                prefHeight = H
            }
            val scene = Scene(root, W, H)
            loadTheme(scene)
            val stage = Stage().apply { this.scene = scene }
            stage.show()
            root.applyCss()
            root.layout()
            view.onRouteActivated()
            afterActivate()
            Triple(view, scene, stage)
        }
        // Let any coalesced FX updates settle.
        E2eFx.waitForFx(timeoutMs = 5_000, description = "$name settled") { true }
        E2eFx.onFx {
            val (view, scene, stage) = holder
            (scene.root as StackPane).applyCss()
            scene.root.layout()
            writePng(scene.snapshot(null), File(outDir, "$name.png"))
            view.onShellShutdown()
            stage.close()
        }
        println("$name -> ${File(outDir, "$name.png").length()} bytes")
    }

    private fun loadTheme(scene: Scene) {
        listOf("/css/shell.css", "/css/jarvis-design.css").forEach { path ->
            LogsSnapshotTest::class.java.getResource(path)?.toExternalForm()?.let { scene.stylesheets += it }
        }
    }

    private fun writePng(image: javafx.scene.image.WritableImage, file: File) {
        val w = image.width.toInt()
        val h = image.height.toInt()
        val buffer = IntArray(w * h)
        image.pixelReader.getPixels(0, 0, w, h, PixelFormat.getIntArgbInstance(), buffer, 0, w)
        val bufferedImage = BufferedImage(w, h, BufferedImage.TYPE_INT_ARGB)
        bufferedImage.setRGB(0, 0, w, h, buffer, 0, w)
        ImageIO.write(bufferedImage, "png", file)
    }
}
