package com.ar.dosarcusina.ui.shell

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/**
 * Holds a route that arrived from outside the screens (a reminder tap, a widget, a link) until the
 * shell takes it, as the iPhone app's `AppNavigator`, and a backup opened from another app until
 * Setări's „Pune înapoi o copie” takes it ([pendingBackup], the iPhone app's `pendingArchiveURL`).
 * While the app lock is closed nothing is handed out: links, backups and what the app says of a file
 * it can't open wait until it opens ([isAppLocked], the lock's answer, Phase 6).
 */
@Stable
class AppNavigator(private val isAppLocked: () -> Boolean = { false }) {
    /** The route waiting to be opened; the newest wins. */
    var pendingRoute: AppRoute? by mutableStateOf(null)
        private set

    /**
     * A backup another app opened or shared (its `content://` address), waiting for Setări's „Pune
     * înapoi o copie” ([consumeBackup]); the newest wins.
     */
    var pendingBackup: String? by mutableStateOf(null)
        private set

    /** Another app opened a file the app can't open: said once the lock lets it ([dismissUnopenedFile]). */
    var hasUnopenedFile: Boolean by mutableStateOf(false)
        private set

    /** Whether the app lock holds routes back now. */
    val isLocked: Boolean get() = isAppLocked()

    /** How many routes were asked for so far, so the app doesn't steer a person who is opening something. */
    var openCount: Int = 0
        private set

    fun open(route: AppRoute) {
        openCount += 1
        pendingRoute = route
    }

    /** Opens a `dosarcusina://` link; false for anything that isn't one. */
    fun open(url: String): Boolean {
        val route = DeepLink.route(url) ?: return false
        open(route)
        return true
    }

    /**
     * Opens Setări at „Pune înapoi o copie” with the backup at [uri], as picking it there does: the
     * route waits like any other, and the backup until that page takes it.
     */
    fun openBackup(uri: String) {
        pendingBackup = uri
        open(AppRoute.Settings(SettingsSection.BACKUP))
    }

    /**
     * A backup that was waiting when Android closed the app ([ShellPlaces.waitingBackup]), waiting
     * again: its route comes back with the places.
     */
    fun keepWaiting(backup: String) {
        pendingBackup = backup
    }

    /** The waiting backup, once, cleared as it is handed out; null while the app is locked. */
    fun consumeBackup(): String? {
        if (isAppLocked()) return null
        val backup = pendingBackup
        pendingBackup = null
        return backup
    }

    /** Another app opened a file that is neither a backup nor anything De verificat takes. */
    fun cannotOpenFile() {
        hasUnopenedFile = true
    }

    /** The message about a file the app can't open was read. */
    fun dismissUnopenedFile() {
        hasUnopenedFile = false
    }

    /** The pending route, once, cleared as it is handed out; null while the app is locked. */
    fun consume(): AppRoute? {
        if (isAppLocked()) return null
        val route = pendingRoute
        pendingRoute = null
        return route
    }
}
