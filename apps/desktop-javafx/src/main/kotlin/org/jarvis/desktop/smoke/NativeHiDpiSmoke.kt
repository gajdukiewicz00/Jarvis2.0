package org.jarvis.desktop.smoke

import javafx.application.Application
import javafx.application.Platform
import javafx.geometry.Insets
import javafx.geometry.Pos
import javafx.scene.Scene
import javafx.scene.control.Button
import javafx.scene.control.ComboBox
import javafx.scene.control.Label
import javafx.scene.control.TextField
import javafx.scene.control.Tooltip
import javafx.scene.layout.HBox
import javafx.scene.layout.VBox
import javafx.stage.Screen
import javafx.stage.Stage

/**
 * A tiny REAL-Stage smoke used by scripts/native-hidpi-smoke.sh to exercise the OS/GTK scaling path
 * (unlike the deterministic Monocle Scale-transform snapshots). It shows a representative surface —
 * a form with labelled inputs, a ComboBox (popup), tooltips, primary buttons and a status pill —
 * applies the shell design system, prints the JavaFX-reported render/output scale + Screen geometry
 * (multi-monitor) + the honored window minimum size, then auto-exits so a frame can be captured.
 *
 * Scale is driven externally via `-Dglass.gtk.uiScale=<f>` (and/or GDK_SCALE); this class only reports
 * what JavaFX actually resolved. Auto-exit delay: `-Djarvis.smoke.holdMs` (default 3500).
 */
class NativeHiDpiSmoke : Application() {

    override fun start(stage: Stage) {
        val form = VBox(12.0).apply {
            padding = Insets(24.0)
            styleClass += "shell-section-card"
            children += Label("Native HiDPI smoke").apply { styleClass += "shell-page-title" }
            children += Label("Real GTK Stage — verify placement, wrapping and min-size at scale").apply {
                styleClass += "shell-page-subtitle"; isWrapText = true
            }
            children += labelled("API Gateway URL", TextField("http://127.0.0.1:8080").also { it.prefColumnCount = 24 })
            children += labelled(
                "Language",
                ComboBox<String>().apply {
                    items.addAll("English", "Русский (long RU label)", "Polski (długa etykieta)")
                    selectionModel.selectFirst()
                }
            )
            children += HBox(12.0).apply {
                alignment = Pos.CENTER_LEFT
                children += Button("Primary action").apply {
                    styleClass += "shell-action-button"; styleClass += "shell-action-button-primary"
                    tooltip = Tooltip("Tooltip placement check at scale")
                }
                children += Button("Danger").apply { styleClass += "shell-action-button"; styleClass += "shell-action-button-danger" }
                children += Label("PROTECTED").apply { styleClass += "shell-status-pill"; styleClass += "shell-status-tone-info" }
            }
        }
        val root = VBox(form).apply { styleClass += "shell-root"; padding = Insets(24.0) }
        val scene = Scene(root, 720.0, 460.0)
        listOf("/css/shell.css", "/css/jarvis-design.css").forEach { path ->
            NativeHiDpiSmoke::class.java.getResource(path)?.toExternalForm()?.let { scene.stylesheets += it }
        }
        stage.title = "Jarvis — Native HiDPI Smoke"
        stage.scene = scene
        stage.minWidth = 480.0
        stage.minHeight = 360.0
        stage.show()

        report(stage)

        val holdMs = System.getProperty("jarvis.smoke.holdMs", "3500").toLong()
        Thread {
            try { Thread.sleep(holdMs) } catch (_: InterruptedException) {}
            Platform.runLater { stage.close(); Platform.exit() }
        }.apply { isDaemon = true; start() }
    }

    private fun labelled(text: String, control: javafx.scene.Node): VBox = VBox(4.0).apply {
        val label = Label(text).apply { styleClass += "shell-section-subtitle"; labelFor = control as? javafx.scene.control.Control }
        children += label
        children += control
    }

    private fun report(stage: Stage) {
        val screens = Screen.getScreens().joinToString("; ") { s ->
            "bounds=${s.bounds.width.toInt()}x${s.bounds.height.toInt()}@(${s.bounds.minX.toInt()},${s.bounds.minY.toInt()}) " +
                "outputScale=${s.outputScaleX}x${s.outputScaleY} dpi=${"%.0f".format(s.dpi)}"
        }
        println("SMOKE glass.gtk.uiScale=${System.getProperty("glass.gtk.uiScale", "<unset>")} GDK_SCALE=${System.getenv("GDK_SCALE") ?: "<unset>"}")
        println("SMOKE stage.renderScale=${stage.renderScaleX}x${stage.renderScaleY} outputScale=${stage.outputScaleX}x${stage.outputScaleY}")
        println("SMOKE stage.size=${stage.width.toInt()}x${stage.height.toInt()} min=${stage.minWidth.toInt()}x${stage.minHeight.toInt()}")
        println("SMOKE screens[${Screen.getScreens().size}]: $screens")
    }

}

/**
 * Entry point deliberately OUTSIDE the [Application] subclass so JavaFX can be launched with its jars
 * on the classpath (a class that extends Application, launched directly, trips the "JavaFX runtime
 * components are missing" module check). Run: `java -cp <cp> org.jarvis.desktop.smoke.NativeHiDpiSmokeKt`.
 */
fun main(args: Array<String>) {
    Application.launch(NativeHiDpiSmoke::class.java, *args)
}
