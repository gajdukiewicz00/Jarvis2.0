package org.jarvis.desktop.shell

import java.util.concurrent.CopyOnWriteArrayList

class ShellNavigator(
    initialRoute: ShellRoute = ShellRoute.HOME
) {
    private val listeners = CopyOnWriteArrayList<(ShellRoute) -> Unit>()

    @Volatile
    private var currentRoute = initialRoute

    @Volatile
    private var pendingHint: String? = null

    fun currentRoute(): ShellRoute = currentRoute

    /**
     * The deep-link sub-view hint requested for the most recent navigation (e.g. Planner's "focus"),
     * consumed once by the shell after the route is shown. Null when no hint was requested.
     */
    fun consumePendingViewHint(): String? {
        val hint = pendingHint
        pendingHint = null
        return hint
    }

    /**
     * Navigate to [route], optionally deep-linking to a sub-view via [viewHint]. A no-hint navigation
     * to the already-current route is a no-op; but a hint always fires (so switching to a different
     * in-view lens of the current route still notifies listeners).
     */
    fun navigateTo(route: ShellRoute, viewHint: String? = null) {
        if (currentRoute == route && viewHint == null) {
            return
        }
        pendingHint = viewHint
        currentRoute = route
        listeners.forEach { it(route) }
    }

    fun addListener(listener: (ShellRoute) -> Unit) {
        listeners += listener
        listener(currentRoute)
    }

    fun removeListener(listener: (ShellRoute) -> Unit) {
        listeners -= listener
    }
}
