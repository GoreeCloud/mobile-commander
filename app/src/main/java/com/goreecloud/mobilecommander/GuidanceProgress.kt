package com.goreecloud.mobilecommander

/** Local education state only. Never grants or stores diagnostic access. */
@ConsistentCopyVisibility
internal data class GuidanceProgress private constructor(
    val step: Int, val tipsDismissed: Boolean
) {
    val complete: Boolean get() = step == COMPLETE
    fun advance() = copy(step = (step + 1).coerceAtMost(COMPLETE))
    fun back() = if (complete) this else copy(step = (step - 1).coerceAtLeast(0))
    fun dismissTips() = copy(tipsDismissed = true)
    fun replayTips() = copy(tipsDismissed = false)

    companion object {
        const val COMPLETE = 3
        fun restore(step: Any?, tips: Any?): GuidanceProgress =
            GuidanceProgress((step as? Int)?.takeIf { it in 0..COMPLETE } ?: 0,
                tips as? Boolean ?: false)
    }
}
