package org.jarvis.desktop.features.home

import org.jarvis.desktop.auth.TokenManager

/**
 * Whether the app is in DEMO mode.
 *
 * There is intentionally no configurable demo flag: the single well-known demo
 * account ("test1111") is the only trigger. ONLY in demo mode may the dashboard
 * show clearly-labelled sample data (see [HomeDemoData]); every other account
 * gets real data or an honest Empty/Unavailable state.
 */
object DemoMode {
    const val DEMO_USERNAME = "test1111"

    fun isActive(): Boolean = TokenManager.getUsername() == DEMO_USERNAME
}
