package org.jarvis.desktop.headless

import javafx.geometry.Insets
import javafx.scene.Scene
import javafx.scene.image.PixelFormat
import javafx.scene.layout.StackPane
import javafx.stage.Stage
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.jarvis.desktop.e2e.E2eFx
import org.jarvis.desktop.features.diagnostics.DiagnosticsView
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.condition.EnabledIfSystemProperty
import java.awt.image.BufferedImage
import java.io.File
import javax.imageio.ImageIO

/**
 * Renders the restructured Diagnostics view (primary readiness band + collapsed
 * advanced disclosure) across readiness states to PNGs for visual review.
 *
 * Diagnostic-only: gated behind -Djarvis.diag.snapshot.dir=<dir>. The endpoint
 * layer is driven deterministically by a [MockWebServer] per state; the launcher
 * runtime layer still reflects the host, so the "degraded" fixture is driven by
 * an auth-gated (401) endpoint response and "down" by 503.
 */
@EnabledIfSystemProperty(
    named = "jarvis.diag.snapshot.dir",
    matches = ".+",
    disabledReason = "Diagnostic-only: run explicitly with -Djarvis.diag.snapshot.dir=<dir>"
)
class DiagnosticsSnapshotTest {

    private companion object {
        const val W = 1200.0
        const val H = 900.0
    }

    private fun dispatcher(code: Int, body: String): Dispatcher = object : Dispatcher() {
        override fun dispatch(request: RecordedRequest): MockResponse =
            MockResponse().setResponseCode(code).setHeader("Content-Type", "application/json").setBody(body)
    }

    @Test
    fun `render diagnostics readiness states to PNGs`() {
        assumeTrue(E2eFx.toolkitAvailable(), "JavaFX headless toolkit unavailable")
        val outDir = File(System.getProperty("jarvis.diag.snapshot.dir", "target/snapshots")).apply { mkdirs() }

        renderState("diagnostics-ready", outDir, dispatcher(200, """{"status":"UP"}"""))
        renderState("diagnostics-degraded", outDir, dispatcher(401, """{"error":"unauthorized"}"""))
        renderState("diagnostics-down", outDir, dispatcher(503, """{"status":"DOWN"}"""))
    }

    private fun renderState(name: String, outDir: File, dispatcher: Dispatcher) {
        val server = MockWebServer()
        server.dispatcher = dispatcher
        server.start()
        try {
            val holder = E2eFx.onFx {
                val view = DiagnosticsView(E2eFx.apiClientFor(server))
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
                Triple(view, scene, stage)
            }

            // Wait for the async refresh to render, but tolerate degraded/down states that never
            // print "Updated " — we still capture whatever the readiness band rendered.
            runCatching {
                E2eFx.waitForFx(timeoutMs = 10_000, description = "$name refreshed") {
                    E2eFx.hasText(holder.first, "Updated ")
                }
            }

            E2eFx.onFx {
                val (view, scene, stage) = holder
                (scene.root as StackPane).applyCss()
                scene.root.layout()
                writePng(scene.snapshot(null), File(outDir, "$name.png"))
                view.onShellShutdown()
                stage.close()
            }
            println("$name -> ${File(outDir, "$name.png").length()} bytes")
        } finally {
            server.shutdown()
        }
    }

    private fun loadTheme(scene: Scene) {
        listOf("/css/shell.css", "/css/jarvis-design.css").forEach { path ->
            DiagnosticsSnapshotTest::class.java.getResource(path)?.toExternalForm()?.let { scene.stylesheets += it }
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
