package com.goreecloud.mobilecommander

import com.goreecloud.mobilecommander.core.DiagnosticPolicy
import com.goreecloud.mobilecommander.core.DiagnosticPolicy.Capability
import com.goreecloud.mobilecommander.core.DiagnosticPolicy.Decision
import java.time.Instant
import java.time.Clock

/**
 * A process-local, foreground-only preview. It is deliberately not a remote
 * principal or authenticated device identity. Android lifecycle revokes it.
 * All access occurs synchronously on the owning UI thread.
 */
internal class LocalConsentSession(private val clock: Clock = Clock.systemUTC()) {
    private var grant: DiagnosticPolicy.Grant? = null
    private var enabled = false
    fun approve(scopes: Set<Capability>) {
        stop()
        require(scopes.isNotEmpty())
        val now = clock.instant()
        grant = DiagnosticPolicy.Grant(DEVICE, PRINCIPAL, scopes, now, now.plusSeconds(60), false)
        enabled = true
    }
    fun check(capability: Capability): Decision =
        DiagnosticPolicy.evaluate(DiagnosticPolicy.Request(DEVICE, PRINCIPAL, capability),
            grant, DEVICE, clock.instant(), enabled)
    fun stop() { enabled = false; grant = null }
    fun read(capability: Capability, collector: (Capability) -> String): String? {
        if (check(capability) != Decision.ALLOW) return null
        return collector(capability)
    }
    companion object {
        private const val DEVICE = "local-preview"
        private const val PRINCIPAL = "foreground-owner"
    }
}
