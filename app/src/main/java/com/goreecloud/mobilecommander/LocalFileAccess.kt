package com.goreecloud.mobilecommander

/** UI-thread-only state for one explicitly selected local file.
 * No network, persistent grants, filesystem traversal or write access.
 */
@ConsistentCopyVisibility
internal data class LocalFileAccess private constructor(
    val enabled: Boolean, val pickerPending: Boolean, val revision: Long
) {
    fun enable() = if (enabled) this else copy(enabled = true, pickerPending = false, revision = revision + 1)
    fun disable() = copy(enabled = false, pickerPending = false, revision = revision + 1)
    fun beginPicker() = if (enabled && !pickerPending)
        copy(pickerPending = true, revision = revision + 1) else this
    fun finishPicker() = if (pickerPending)
        copy(pickerPending = false, revision = revision + 1) else this
    fun onBackground() = if (pickerPending) copy(revision = revision + 1) else disable()
    fun beginInspection() = if (enabled && !pickerPending) copy(revision = revision + 1) else this
    fun canPublish(token: Long) = enabled && !pickerPending && token == revision

    companion object {
        fun initial() = LocalFileAccess(false, false, 0)
    }
}

/** Treat provider labels as untrusted text. Do not render control/bidi characters. */
internal fun safeFileLabel(value: String?): String? =
    value?.take(160)?.map {
        if (it.isISOControl() || Character.getType(it) == Character.FORMAT.toInt()) ' ' else it
    }?.joinToString("")?.trim()?.takeIf { it.isNotEmpty() }

internal data class LocalFileDetails(val name: String?, val size: Long?, val mime: String?)
