package org.jarvis.desktop.headless

import javafx.application.Platform
import javafx.geometry.Insets
import javafx.scene.Scene
import javafx.scene.image.PixelFormat
import javafx.scene.image.WritableImage
import javafx.scene.layout.StackPane
import javafx.stage.Stage
import org.jarvis.desktop.api.ApiClient
import org.jarvis.desktop.config.ConfigSource
import org.jarvis.desktop.config.ResolvedDesktopConfig
import org.jarvis.desktop.features.planner.PlannerFixtures
import org.jarvis.desktop.features.planner.PlannerView
import org.jarvis.desktop.features.planner.PlannerViewMode
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.condition.EnabledIfSystemProperty
import java.awt.image.BufferedImage
import java.io.File
import java.time.Clock
import java.util.Locale
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import javax.imageio.ImageIO

/**
 * Renders the redesigned planner at 0 / 10 / 100 / 1,000 tasks offscreen (Monocle
 * software pipeline) so the virtualized list can be eyeballed without a display.
 * The 1,000-task frame is the proof of virtualization: it lays out and rasterizes
 * as fast as the tiny ones because only the visible rows ever become cells.
 *
 * Data is installed synchronously via [PlannerView.renderWith] (no worker / no
 * network), and a fixed clock pins "today" so overdue styling is stable. Long
 * Russian / Polish titles are included to check ellipsis behaviour.
 *
 * Output dir: -Djarvis.planner.snapshot.dir=<abs>. Diagnostic-only and skipped
 * gracefully if the headless toolkit cannot start.
 */
@EnabledIfSystemProperty(
    named = "jarvis.planner.snapshot.dir",
    matches = ".+",
    disabledReason = "Diagnostic-only: run explicitly with -Djarvis.planner.snapshot.dir=<dir>.",
)
class PlannerLargeDataSnapshotTest {

    companion object {
        private var toolkitStarted = false
        private const val W = 1200.0
        private const val H = 820.0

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

    private val clock: Clock = Clock.fixed(PlannerFixtures.REFERENCE_INSTANT, PlannerFixtures.REFERENCE_ZONE)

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
                apiGatewayReason = "planner snapshot",
                usesManualEndpointOverride = true,
            )
        },
    )

    private data class Frame(val name: String, val size: Int, val view: PlannerViewMode, val longRu: Boolean = false, val longPl: Boolean = false)

    private val frames = listOf(
        Frame("planner-0", 0, PlannerViewMode.TODAY),
        Frame("planner-10", 10, PlannerViewMode.ALL),
        Frame("planner-100", 100, PlannerViewMode.ALL, longPl = true),
        Frame("planner-1000", 1000, PlannerViewMode.ALL, longRu = true),
    )

    @Test
    fun `render planner at 0 10 100 and 1000 tasks`() {
        assumeTrue(toolkitStarted, "JavaFX headless toolkit unavailable")

        val outDir = File(System.getProperty("jarvis.planner.snapshot.dir")).apply { mkdirs() }
        val themeCss = javaClass.getResource("/css/stark-lab.css")?.toExternalForm()
        val designCss = javaClass.getResource("/css/jarvis-design.css")?.toExternalForm()

        val latch = CountDownLatch(1)
        val results = mutableListOf<String>()
        var failure: Throwable? = null

        Platform.runLater {
            try {
                val stage = Stage()
                for (frame in frames) {
                    val view = PlannerView(deadApiClient, clock = clock)
                    view.renderWith(PlannerFixtures.tasks(frame.size, frame.longRu, frame.longPl), frame.view)
                    val root = StackPane(view).apply {
                        styleClass += "shell-root"
                        padding = Insets(24.0)
                        prefWidth = W
                        prefHeight = H
                    }
                    val scene = Scene(root, W, H)
                    themeCss?.let { scene.stylesheets += it }
                    designCss?.let { scene.stylesheets += it }
                    stage.scene = scene
                    stage.show()
                    root.applyCss()
                    root.layout()
                    val image = scene.snapshot(null)
                    val file = File(outDir, "${frame.name}.png")
                    writePng(image, file)
                    results += "${frame.name} -> ${file.length()} bytes (${image.width.toInt()}x${image.height.toInt()})"
                }
                stage.close()
            } catch (t: Throwable) {
                failure = t
            } finally {
                latch.countDown()
            }
        }

        check(latch.await(60, TimeUnit.SECONDS)) { "planner snapshot render did not finish in time" }
        failure?.let { throw AssertionError("planner snapshot render threw on the FX thread", it) }

        results.forEach(::println)
        check(results.size == frames.size) { "expected ${frames.size} frames, wrote ${results.size}" }
        frames.forEach { frame ->
            val file = File(outDir, "${frame.name}.png")
            check(file.exists() && file.length() > 0) { "snapshot ${frame.name}.png was not written" }
        }
    }

    private fun writePng(image: WritableImage, file: File) {
        val w = image.width.toInt()
        val h = image.height.toInt()
        val buffer = IntArray(w * h)
        image.pixelReader.getPixels(0, 0, w, h, PixelFormat.getIntArgbInstance(), buffer, 0, w)
        val bufferedImage = BufferedImage(w, h, BufferedImage.TYPE_INT_ARGB)
        bufferedImage.setRGB(0, 0, w, h, buffer, 0, w)
        ImageIO.write(bufferedImage, "png", file)
    }
}
