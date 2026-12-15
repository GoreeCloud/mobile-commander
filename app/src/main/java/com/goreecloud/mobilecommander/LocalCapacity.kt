package com.goreecloud.mobilecommander

/** Validate platform-provided capacity values before displaying a local summary. */
@ConsistentCopyVisibility
internal data class LocalCapacity private constructor(val available: Long, val total: Long) {
    val unavailable: Long get() = total - available

    companion object {
        fun validated(available: Long, total: Long): LocalCapacity? =
            if (total > 0 && available in 0..total) LocalCapacity(available, total) else null
    }
}
