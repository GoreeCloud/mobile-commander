package com.goreecloud.mobilecommander

import android.app.Activity
import android.content.SharedPreferences
import android.os.Build
import android.view.WindowManager
import androidx.compose.runtime.*
import androidx.core.content.edit

/** How the owner wants Android to treat screenshots, recording and screen sharing of this app. */
internal enum class ScreenshotMode(val label: Int, val detail: Int, val short: Int) {
    BLOCK(R.string.screenshots_block, R.string.screenshots_block_detail, R.string.screenshots_block_short),
    UNTIL_LEAVING(R.string.screenshots_until_leaving, R.string.screenshots_until_leaving_detail, R.string.screenshots_until_leaving_short),
    ALWAYS(R.string.screenshots_always, R.string.screenshots_always_detail, R.string.screenshots_always_short);

    companion object {
        /** Only a lasting choice is ever stored. Anything unreadable, or unknown, counts as blocked. */
        fun restore(stored: Map<String, *>): ScreenshotMode = when {
            stored[MODE] == ALWAYS.name -> ALWAYS
            MODE !in stored && stored[OLD_SWITCH] == true -> ALWAYS
            else -> BLOCK
        }
        const val MODE = "screenshot_mode"
        const val OLD_SWITCH = "allow_screenshots" // 0.1.0-dev.4
    }
}

/** Applies the owner's choice to the window. It never grants or extends diagnostic or file access. */
internal class ScreenPrivacy(private val activity: Activity, private val preferences: SharedPreferences,
                             restored: ScreenshotMode? = null) {
    private val stored = preferences.all
    var mode by mutableStateOf(restored ?: ScreenshotMode.restore(stored))
        private set
    var hiddenFromRecents by mutableStateOf(stored[HIDE_RECENTS] as? Boolean ?: true)
        private set
    /** Older Android versions cannot hide the recent apps picture while screenshots are allowed. */
    val canHideRecents = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU

    init { apply() }

    fun choose(next: ScreenshotMode) {
        mode = next
        apply()
        val lasting = if (next == ScreenshotMode.ALWAYS) next else ScreenshotMode.BLOCK
        preferences.edit { putString(ScreenshotMode.MODE, lasting.name).remove(ScreenshotMode.OLD_SWITCH) }
    }

    fun hideFromRecents(hidden: Boolean) {
        hiddenFromRecents = hidden
        apply()
        preferences.edit { putBoolean(HIDE_RECENTS, hidden) }
    }

    /** The app is no longer on screen, so a temporary choice is over. */
    fun onLeft() { if (mode == ScreenshotMode.UNTIL_LEAVING) choose(ScreenshotMode.BLOCK) }

    private fun apply() {
        if (mode == ScreenshotMode.BLOCK) activity.window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        else activity.window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) activity.setRecentsScreenshotEnabled(
            mode == ScreenshotMode.ALWAYS && !hiddenFromRecents)
    }

    private companion object { const val HIDE_RECENTS = "hide_from_recents" }
}
