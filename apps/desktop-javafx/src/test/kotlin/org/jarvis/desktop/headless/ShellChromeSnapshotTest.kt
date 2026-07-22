package org.jarvis.desktop.headless

import javafx.application.Platform
import javafx.scene.Node
import javafx.scene.Scene
import javafx.scene.control.ScrollPane
import javafx.scene.control.TitledPane
import javafx.scene.image.PixelFormat
import javafx.scene.image.WritableImage
import javafx.scene.layout.Region
import javafx.scene.layout.StackPane
import javafx.stage.Stage
import org.jarvis.desktop.api.ApiClient
import org.jarvis.desktop.config.ConfigSource
import org.jarvis.desktop.config.ResolvedDesktopConfig
import org.jarvis.desktop.runtime.DesktopRuntimeMonitor
import org.jarvis.desktop.shell.ShellNavPane
import org.jarvis.desktop.shell.ShellNavigator
import org.jarvis.desktop.ui.tabs.VoiceTab
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.condition.EnabledIfSystemProperty
import java.awt.image.BufferedImage
import java.io.File
import java.util.Locale
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import javax.imageio.ImageIO

/**
 * Renders the actual application CHROME (nav pane + Voice tab) at several window sizes so the
 * reachability claims (nav scrolls with a fixed footer; Voice primary controls stay put) can be
 * REVIEWED as real rasters, not only asserted structurally. Diagnostic-only; run with
 * -Djarvis.shell.snapshot.dir=<dir>.
 *
 * The small heights double as HiDPI-scaling proof: a 224x360 nav ≈ the nav's share of a 768px
 * window at ~200% scale, so if the footer is reachable there, it is reachable when scaled.
 */
@EnabledIfSystemProperty(named = "jarvis.shell.snapshot.dir", matches = ".+", disabledReason = "diagnostic-only")
class ShellChromeSnapshotTest {

    companion object {
        private var toolkitStarted = false

        @JvmStatic
        @BeforeAll
        fun startToolkit() {
            System.setProperty("testfx.headless", "true")
            System.setProperty("prism.order", "sw")
            System.setProperty("prism.text", "t2k")
            System.setProperty("glass.platform", "Monocle")
            System.setProperty("monocle.platform", "Headless")
            System.setProperty("java.awt.headless", "true")
            val latch = CountDownLatch(1)
            try {
                Platform.startup { latch.countDown() }
            } catch (alreadyStarted: IllegalStateException) {
                latch.countDown()
            }
            toolkitStarted = latch.await(10, TimeUnit.SECONDS)
        }
    }

    private val deadApiClient = ApiClient(configProvider = {
        ResolvedDesktopConfig(
            apiGatewayBaseUrl = "http://127.0.0.1:1",
            apiBaseUrl = "http://127.0.0.1:1/api/v1",
            voiceWebSocketUrl = "ws://127.0.0.1:1/ws/voice",
            pcControlWebSocketUrl = "ws://127.0.0.1:1/ws/pc-control",
            locale = Locale.ENGLISH,
            voiceLanguage = "en-US",
            apiGatewaySource = ConfigSource.MANUAL_PERSISTED_SETTINGS,
            apiGatewayReason = "shell snapshot",
            usesManualEndpointOverride = true
        )
    })

    @Test
    fun `render shell chrome to PNGs`() {
        assumeTrue(toolkitStarted, "headless toolkit unavailable")
        val outDir = File(System.getProperty("jarvis.shell.snapshot.dir", "target/shell-snapshots")).apply { mkdirs() }
        val shellCss = javaClass.getResource("/css/shell.css")?.toExternalForm()
        val designCss = javaClass.getResource("/css/jarvis-design.css")?.toExternalForm()

        val latch = CountDownLatch(1)
        val results = mutableListOf<String>()
        var failure: Throwable? = null

        Platform.runLater {
            try {
                val stage = Stage()
                fun snap(node: Node, name: String, w: Double, h: Double, prepare: (Node) -> Unit = {}) {
                    val root = StackPane(node).apply { styleClass += "shell-root"; prefWidth = w; prefHeight = h }
                    val scene = Scene(root, w, h)
                    shellCss?.let { scene.stylesheets += it }
                    designCss?.let { scene.stylesheets += it }
                    stage.scene = scene
                    stage.show()
                    root.applyCss(); root.layout()
                    prepare(node)
                    root.applyCss(); root.layout()
                    val img = scene.snapshot(null)
                    val f = File(outDir, "$name.png")
                    writePng(img, f)
                    results += "$name -> ${f.length()}B (${img.width.toInt()}x${img.height.toInt()})"
                }

                // --- Navigation: prove it scrolls + the footer stays reachable at every size ---
                // 760px = comfortable; 420 & 300 = the pressure of a small window / 150-200% scale.
                for (h in listOf(760.0, 420.0, 300.0)) {
                    val nav = ShellNavPane(ShellNavigator())
                    snap(nav, "nav-h${h.toInt()}-top", 224.0, h)
                    val nav2 = ShellNavPane(ShellNavigator())
                    snap(nav2, "nav-h${h.toInt()}-bottom", 224.0, h) { n ->
                        (n.lookup(".shell-nav-scroll") as? ScrollPane)?.vvalue = 1.0
                    }
                }

                // --- Voice: prove primary controls stay in the fixed top region ---
                val voiceIdle = VoiceTab(deadApiClient, DesktopRuntimeMonitor()).tab.content
                if (voiceIdle != null) {
                    snap(voiceIdle, "voice-1024x768-idle", 1024.0, 768.0)
                    val voiceSmall = VoiceTab(deadApiClient, DesktopRuntimeMonitor()).tab.content
                    if (voiceSmall != null) snap(voiceSmall, "voice-1024x430-small", 1024.0, 430.0)
                    val voiceDiag = VoiceTab(deadApiClient, DesktopRuntimeMonitor()).tab.content
                    if (voiceDiag != null) snap(voiceDiag, "voice-1024x768-diagnostics-open", 1024.0, 768.0) { n ->
                        (n.lookupAll(".titled-pane").firstOrNull() as? TitledPane)?.isExpanded = true
                    }
                }
                stage.close()
            } catch (t: Throwable) {
                failure = t
            } finally {
                latch.countDown()
            }
        }

        check(latch.await(60, TimeUnit.SECONDS)) { "shell snapshot did not finish" }
        failure?.let { throw AssertionError("shell snapshot threw", it) }
        results.forEach(::println)
        check(results.isNotEmpty()) { "no shell snapshots written" }
    }

    private fun writePng(image: WritableImage, file: File) {
        val w = image.width.toInt(); val h = image.height.toInt()
        val buf = IntArray(w * h)
        image.pixelReader.getPixels(0, 0, w, h, PixelFormat.getIntArgbInstance(), buf, 0, w)
        val bi = BufferedImage(w, h, BufferedImage.TYPE_INT_ARGB)
        bi.setRGB(0, 0, w, h, buf, 0, w)
        ImageIO.write(bi, "png", file)
    }
}
