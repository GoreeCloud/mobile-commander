package com.goreecloud.mobilecommander

import com.goreecloud.mobilecommander.core.DiagnosticPolicy
import com.goreecloud.mobilecommander.core.DiagnosticPolicy.Capability
import com.goreecloud.mobilecommander.core.DiagnosticPolicy.Decision
import java.time.Instant

/** Process-local, foreground-only consent; the supplied clock must be monotonic.
 * Android supplies SystemClock.elapsedRealtime, including time spent asleep.
 * The synthetic epoch is solely an adapter to the pure policy, not UTC or a
 * transferable credential. All calls are synchronous on the owning UI thread.
 */
internal class LocalConsentSession(private val elapsedRealtimeMillis: () -> Long) {
    private var grant: DiagnosticPolicy.Grant? = null
    private var startedAt = 0L
    private var lastObserved = 0L

    fun approve(scopes: Set<Capability>): Boolean {
        stop()
        require(scopes.isNotEmpty())
        val now = elapsedRealtimeMillis()
        if (now < 0L) return false
        startedAt = now
        lastObserved = now
        grant = DiagnosticPolicy.Grant(DEVICE, PRINCIPAL, scopes,
            Instant.EPOCH, Instant.EPOCH.plusMillis(DURATION_MILLIS), false)
        return true
    }

    private fun elapsed(): Long? {
        if (grant == null) return null
        val now = elapsedRealtimeMillis()
        if (now < lastObserved || now - startedAt >= DURATION_MILLIS) {
            stop()
            return null
        }
        lastObserved = now
        return now - startedAt
    }

    fun remainingMillis(): Long = elapsed()?.let { DURATION_MILLIS - it } ?: 0L

    fun remainingSeconds(): Int {
        val remaining = remainingMillis()
        return ((remaining + 999L) / 1000L).toInt()
    }

    fun check(capability: Capability): Decision {
        val active = grant ?: return Decision.LOCAL_ACCESS_DISABLED
        val age = elapsed() ?: return Decision.EXPIRED
        return DiagnosticPolicy.evaluate(DiagnosticPolicy.Request(DEVICE, PRINCIPAL, capability),
            active, DEVICE, Instant.EPOCH.plusMillis(age), true)
    }

    fun stop() { grant = null; startedAt = 0L; lastObserved = 0L }

    fun <T : Any> read(capability: Capability, collector: (Capability) -> T): T? {
        if (check(capability) != Decision.ALLOW) return null
        val active = grant
        val value = collector(capability)
        // A slow collector or a reentrant stop/reapproval must not publish stale results.
        return if (grant === active && check(capability) == Decision.ALLOW) value else null
    }

    companion object {
        private const val DEVICE = "local-preview"
        private const val PRINCIPAL = "foreground-owner"
        private const val DURATION_MILLIS = 60_000L
    }
}
