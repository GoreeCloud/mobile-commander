package com.goreecloud.mobilecommander

/**
 * Turns the owner's own words into plain report text. It reads no device state,
 * sends nothing and saves nothing. [environment] stays null unless the owner opts in.
 */
internal data class ProblemReport(
    val summary: String, val details: String, val steps: String, val environment: String? = null
) {
    private val cleanSummary get() = reportText(summary, SUMMARY_LIMIT, multiline = false)
    private val cleanDetails get() = reportText(details, BODY_LIMIT, multiline = true)
    private val cleanSteps get() = reportText(steps, BODY_LIMIT, multiline = true)

    val ready: Boolean get() = cleanSummary.isNotEmpty() && cleanDetails.isNotEmpty()

    /** Exactly what the share action hands over, or null until the required parts exist. */
    fun text(): String? = if (!ready) null else buildString {
        append("Mobile Commander problem report\n\nSummary: ").append(cleanSummary)
        append("\n\nWhat happened:\n").append(cleanDetails)
        if (cleanSteps.isNotEmpty()) append("\n\nSteps to repeat it:\n").append(cleanSteps)
        environment?.let { reportText(it, SUMMARY_LIMIT, multiline = false) }
            ?.takeIf { it.isNotEmpty() }?.let { append("\n\nApp and Android version: ").append(it) }
    }

    companion object {
        const val SUMMARY_LIMIT = 160
        const val BODY_LIMIT = 4000
    }
}

/** Bound the text and drop control and direction-override characters, keeping other scripts intact. */
internal fun reportText(value: String, limit: Int, multiline: Boolean): String {
    val bounded = value.take(limit).let { if (it.lastOrNull()?.isHighSurrogate() == true) it.dropLast(1) else it }
    return bounded.replace("\r\n", "\n").mapNotNull { char ->
        when {
            char == '\n' -> if (multiline) char else ' '
            char.isISOControl() -> ' '
            char in '\u202A'..'\u202E' || char in '\u2066'..'\u2069' -> null
            else -> char
        }
    }.joinToString("").trim()
}
