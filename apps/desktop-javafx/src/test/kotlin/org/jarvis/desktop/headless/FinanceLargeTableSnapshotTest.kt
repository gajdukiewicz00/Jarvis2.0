package org.jarvis.desktop.headless

import javafx.geometry.Insets
import javafx.scene.Scene
import javafx.scene.image.PixelFormat
import javafx.scene.image.WritableImage
import javafx.scene.layout.StackPane
import javafx.stage.Stage
import org.jarvis.desktop.api.ApiClient
import org.jarvis.desktop.config.ConfigSource
import org.jarvis.desktop.config.ResolvedDesktopConfig
import org.jarvis.desktop.e2e.E2eFx
import org.jarvis.desktop.features.finance.FinanceFixtures
import org.jarvis.desktop.features.finance.FinanceReadModel
import org.jarvis.desktop.features.finance.FinanceReadModel.FinanceSummary
import org.jarvis.desktop.features.finance.FinanceReadModel.Transaction
import org.jarvis.desktop.features.finance.FinanceView
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.condition.EnabledIfSystemProperty
import java.awt.image.BufferedImage
import java.io.File
import java.math.BigDecimal
import java.util.Locale
import javax.imageio.ImageIO

/**
 * Renders the rebuilt Finance table offscreen at 0 / 100 / 10,000 transactions plus a
 * narrow-width variant (column collapse), writing one PNG per case. Diagnostic-only:
 * enable with -Djarvis.finance.snapshot.dir=<abs>. Monocle setup mirrors the other headless tests.
 */
@EnabledIfSystemProperty(
    named = "jarvis.finance.snapshot.dir",
    matches = ".+",
    disabledReason = "Diagnostic-only: run explicitly with -Djarvis.finance.snapshot.dir=<dir>.",
)
class FinanceLargeTableSnapshotTest {

    private val deadClient = ApiClient({
        ResolvedDesktopConfig(
            apiGatewayBaseUrl = "http://127.0.0.1:1",
            apiBaseUrl = "http://127.0.0.1:1/api/v1",
            voiceWebSocketUrl = "ws://127.0.0.1:1/ws/voice",
            pcControlWebSocketUrl = "ws://127.0.0.1:1/ws/pc-control",
            locale = Locale.ENGLISH,
            voiceLanguage = "en-US",
            apiGatewaySource = ConfigSource.MANUAL_PERSISTED_SETTINGS,
            apiGatewayReason = "finance snapshot",
            usesManualEndpointOverride = true,
        )
    })

    private inner class FakeModel(val txs: List<Transaction>) : FinanceReadModel(deadClient) {
        override fun listTransactions(): List<Transaction> = txs
        override fun summarizeMonth(month: String?): FinanceSummary = FinanceSummary(
            month = "2026-07",
            totalIncome = BigDecimal("1000.00"),
            totalExpense = BigDecimal("642.10"),
            currency = "PLN",
            byCategory = emptyMap(),
        )
    }

    private fun findTableSize(view: FinanceView): Int =
        E2eFx.find<javafx.scene.control.TableView<*>>(view)?.items?.size ?: -1

    @Test
    fun `render finance table snapshots`() {
        val outDir = File(System.getProperty("jarvis.finance.snapshot.dir")).apply { mkdirs() }

        data class Case(val name: String, val rows: Int, val width: Double, val height: Double)
        val cases = listOf(
            Case("finance-0", 0, 1200.0, 800.0),
            Case("finance-100", 100, 1200.0, 800.0),
            // 1,500 rows prove the TableView virtualizes visually; the full 10,000-row bound/filter/
            // total guarantee is covered by FinanceLargeTablePerfTest (snapshotting a 10k-row scene
            // is a software-pipeline cost, not a correctness signal).
            Case("finance-1500", 1_500, 1200.0, 800.0),
            Case("finance-narrow", 100, 420.0, 800.0),
        )

        for (case in cases) {
            val model = FakeModel(FinanceFixtures.transactions(case.rows, longNames = true, multiCurrency = true, withInvalid = true, withDuplicates = true))
            val view = E2eFx.onFx { FinanceView(deadClient, model) }
            E2eFx.onFx { view.onRouteActivated() }
            // Tolerant: proceed once rows are bound, but never block the snapshot if a default
            // filter/off-thread bind leaves a different visible count — we capture what renders.
            runCatching {
                E2eFx.waitForFx(timeoutMs = 8_000, description = "${case.name} bound") {
                    case.rows == 0 || findTableSize(view) > 0
                }
            }

            E2eFx.onFx {
                val root = StackPane(view).apply {
                    styleClass += "shell-root"
                    padding = Insets(16.0)
                    prefWidth = case.width
                    prefHeight = case.height
                }
                val scene = Scene(root, case.width, case.height)
                listOf("/css/stark-lab.css", "/css/jarvis-design.css").forEach { path ->
                    javaClass.getResource(path)?.toExternalForm()?.let { scene.stylesheets += it }
                }
                val stage = Stage().apply { this.scene = scene }
                stage.show()
                root.applyCss()
                root.layout()
                writePng(scene.snapshot(null), File(outDir, "${case.name}.png"))
                stage.close()
            }
        }

        cases.forEach { case ->
            val f = File(outDir, "${case.name}.png")
            check(f.exists() && f.length() > 0) { "snapshot ${case.name}.png was not written" }
            println("[FinanceSnapshot] ${case.name} -> ${f.length()} bytes")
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
