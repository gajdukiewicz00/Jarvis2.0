package org.jarvis.desktop.shell

import javafx.scene.Node
import javafx.scene.control.ScrollPane

/**
 * Bounded per-route scroll-position memory. When you leave a route its page [ScrollPane]'s
 * `vvalue`/`hvalue` are captured, and when you return they are restored — so coming back to
 * Home / Planner / Finance / Memory / Diagnostics lands where you were instead of jumping to the
 * top. Retention is bounded to [maxRoutes] (least-recently-used evicted), so it can never grow
 * without limit. Chat is [excluded] because `ChatScrollController` owns chat-history behaviour.
 *
 * Sensitive state must be cleared on logout / profile change and on shutdown — call [clear].
 *
 * The store logic ([capture]/[positionFor]) is toolkit-free so it can be unit-tested without a
 * JavaFX scene; [save]/[restore] are thin adapters over a real [ScrollPane].
 */
class RouteScrollMemory(
    private val maxRoutes: Int = DEFAULT_MAX_ROUTES,
    private val excluded: Set<ShellRoute> = setOf(ShellRoute.BRAIN),
) {
    data class Position(val vvalue: Double, val hvalue: Double)

    // Access-ordered LRU: reading (get) and writing both count as "use"; eldest evicted past cap.
    private val store = object : LinkedHashMap<ShellRoute, Position>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: Map.Entry<ShellRoute, Position>): Boolean = size > maxRoutes
    }

    /** Record a route's scroll fractions (clamped to a valid 0..1). Excluded routes are ignored. */
    fun capture(route: ShellRoute, vvalue: Double, hvalue: Double) {
        if (route in excluded) return
        store[route] = Position(vvalue.coerceIn(0.0, 1.0), hvalue.coerceIn(0.0, 1.0))
    }

    /** The remembered position for [route], or null if none is retained. */
    fun positionFor(route: ShellRoute): Position? = store[route]

    /** Capture the current scroll position of the route's page ScrollPane (no-op for other nodes). */
    fun save(route: ShellRoute, display: Node?) {
        val scroll = display as? ScrollPane ?: return
        capture(route, scroll.vvalue, scroll.hvalue)
    }

    /**
     * Restore the remembered position onto the route's page ScrollPane. If nothing is remembered the
     * pane is left at its natural position (no forced jump). Fractions are 0..1 so they remain valid
     * even when the content height changed; JavaFX additionally clamps on assignment.
     */
    fun restore(route: ShellRoute, display: Node?) {
        val scroll = display as? ScrollPane ?: return
        val position = store[route] ?: return
        scroll.vvalue = position.vvalue.coerceIn(0.0, 1.0)
        scroll.hvalue = position.hvalue.coerceIn(0.0, 1.0)
    }

    /** Drop a single route's memory (e.g. its content was replaced wholesale). */
    fun forget(route: ShellRoute) { store.remove(route) }

    /** Clear everything — call on logout / profile change and on shutdown. */
    fun clear() { store.clear() }

    /** Number of retained route positions (test/diagnostic aid). */
    fun size(): Int = store.size

    private companion object {
        const val DEFAULT_MAX_ROUTES = 12
    }
}
