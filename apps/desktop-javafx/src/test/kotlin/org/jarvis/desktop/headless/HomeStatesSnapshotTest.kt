package org.jarvis.desktop.headless

import javafx.application.Platform
import javafx.scene.Scene
import javafx.scene.image.PixelFormat
import javafx.scene.layout.StackPane
import javafx.stage.Stage
import org.jarvis.desktop.api.ApiClient
import org.jarvis.desktop.config.ConfigSource
import org.jarvis.desktop.config.ResolvedDesktopConfig
import org.jarvis.desktop.features.controlcenter.ControlCenterView
import org.jarvis.desktop.features.home.HomeFixtures
import org.jarvis.desktop.runtime.DesktopRuntimeMonitor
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
 * Renders each of the ten required Home dashboard states offscreen (Monocle
 * software pipeline) and writes one PNG per state. This is the required Home
 * screenshots deliverable — driven purely by [HomeFixtures] through the pure
 * `render()`, so no backend is needed.
 *
 * Run explicitly with `-Djarvis.home.snapshot.dir=<abs>`. Kept out of the
 * normal suite (its own Stage lifecycle must not disturb the shared headless
 * toolkit) and does NOT touch the shared [ScreenSnapshotTest].
 */
@EnabledIfSystemProperty(
    named = "jarvis.home.snapshot.dir",
    matches = ".+",
    disabledReason = "Diagnostic-only: run explicitly with -Djarvis.home.snapshot.dir=<dir>."
)
class HomeStatesSnapshotTest {

    companion object {
        private var toolkitStarted = false
        private const val W = 1200.0
        private const val H = 820.0
        // States whose degradation lives in the SECONDARY grid (finance / memory / health), which
        // sits below the ~820px fold — captured scrolled to the bottom so the degraded card shows
        // instead of a healthy-looking top identical to "normal".
        private val SCROLL_TO_BOTTOM = setOf("05-finance-unavailable", "06-memory-unavailable", "07-partial-services")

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

    private val deadApiClient = ApiClient(
        configProvider = {
            ResolvedDesktopConfig(
                apiGatewayBaseUrl = "http://127.0.0.1:1",
                apiBaseUrl = "http://127.0.0.1:1/api/v1",
                voiceWebSocketUrl = "ws://127.0.0.1:1/ws/voice",
                pcControlWebSocketUrl = "ws://127.0.0.1:1/ws/pc-control",
                locale = Locale.ENGLISH,
                voiceLanguage = "en-US",
                apiGatewaySource = ConfigSource.MANUAL_PERSISTED_SETTINGS,
                apiGatewayReason = "home snapshot test",
                usesManualEndpointOverride = true
            )
        }
    )

    @Test
    fun `render each Home state to a PNG`() {
        assumeTrue(toolkitStarted, "JavaFX headless toolkit unavailable")

        val outDir = File(System.getProperty("jarvis.home.snapshot.dir", "target/home-snapshots")).apply { mkdirs() }
        val shellCss = javaClass.getResource("/css/shell.css")?.toExternalForm()
        val designCss = javaClass.getResource("/css/jarvis-design.css")?.toExternalForm()

        val states = HomeFixtures.allStates()
        val latch = CountDownLatch(1)
        val results = mutableListOf<String>()
        var failure: Throwable? = null

        Platform.runLater {
            try {
                val stage = Stage()
                for ((name, snapshot) in states) {
                    val view = ControlCenterView(
                        onNavigate = {},
                        apiClient = deadApiClient,
                        runtimeMonitor = DesktopRuntimeMonitor()
                    )
                    val root = StackPane(view).apply {
                        styleClass += "shell-root"
                        prefWidth = W
                        prefHeight = H
                    }
                    val scene = Scene(root, W, H)
                    shellCss?.let { scene.stylesheets += it }
                    designCss?.let { scene.stylesheets += it }
                    stage.scene = scene
                    stage.show()
                    view.render(snapshot)
                    root.applyCss()
                    root.layout()
                    if (name in SCROLL_TO_BOTTOM) {
                        view.vvalue = 1.0
                        root.applyCss()
                        root.layout()
                    }
                    val image = scene.snapshot(null)
                    val file = File(outDir, "$name.png")
                    writePng(image, file)
                    results += "$name -> ${file.length()} bytes (${image.width.toInt()}x${image.height.toInt()})"
                }
                stage.close()
            } catch (t: Throwable) {
                failure = t
            } finally {
                latch.countDown()
            }
        }

        check(latch.await(60, TimeUnit.SECONDS)) { "Home snapshot render did not finish in time" }
        failure?.let { throw AssertionError("Home snapshot render threw on the FX thread", it) }

        results.forEach(::println)
        check(results.size == states.size) { "expected ${states.size} snapshots, wrote ${results.size}" }
        states.forEach { (name, _) ->
            val f = File(outDir, "$name.png")
            check(f.exists() && f.length() > 0) { "snapshot $name.png was not written" }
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
