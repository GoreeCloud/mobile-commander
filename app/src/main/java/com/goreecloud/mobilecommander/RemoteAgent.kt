package com.goreecloud.mobilecommander

import com.goreecloud.mobilecommander.core.DiagnosticPolicy.Capability
import java.io.ByteArrayInputStream
import java.io.IOException
import java.security.MessageDigest
import java.security.cert.CertificateException
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import java.util.Base64

/** Where the owner's hub is and the one certificate that proves it. Holds public data only. */
internal class RemoteHub private constructor(val code: String, val address: String, val certificate: X509Certificate) {
    companion object {
        /** Reads a pairing code. Only a numeric private-network address is accepted. */
        fun parse(text: String): RemoteHub? {
            val code = text.filterNot(Char::isWhitespace)
            val parts = code.split('|')
            if (code.length > 4_096 || parts.size != 3 || parts[0] != "mc1") return null
            val at = Regex("""(\d{1,3})\.(\d{1,3})\.(\d{1,3})\.(\d{1,3}):(\d{1,5})""").matchEntire(parts[1])
                ?.groupValues?.drop(1)?.map(String::toInt) ?: return null
            if (at.take(4).any { it > 255 } || at[4] !in 1..65_535 || !private(at[0], at[1])) return null
            val certificate = try {
                CertificateFactory.getInstance("X.509").generateCertificate(
                    ByteArrayInputStream(Base64.getUrlDecoder().decode(parts[2]))) as? X509Certificate
            } catch (_: IllegalArgumentException) { null } catch (_: CertificateException) { null }
            return certificate?.let { RemoteHub(code, parts[1], it) }
        }

        private fun private(a: Int, b: Int) = a == 10 || a == 127 || a == 192 && b == 168 ||
            a == 172 && b in 16..31 || a == 100 && b in 64..127
    }
}

/** The first 125 bits of the phone key's SHA-256, for the owner to compare with what the hub shows. */
internal fun checkCode(publicKey: ByteArray): String {
    val hash = MessageDigest.getInstance("SHA-256").digest(publicKey)
    return (0 until 25).map { i ->
        val value = (0 until 5).fold(0) { sum, j ->
            val bit = i * 5 + j
            sum * 2 + (hash[bit / 8].toInt() shr (7 - bit % 8) and 1)
        }
        "ABCDEFGHIJKLMNOPQRSTUVWXYZ234567"[value]
    }.chunked(5).joinToString("-") { it.joinToString("") }
}

/**
 * What the owner allows during this one run. Only the owner's own taps in the app change it; nothing
 * the hub sends can. Once it has ended it stays ended, whatever is chosen later.
 */
internal class RemoteGrant(allowed: Set<Capability>, limitMillis: Long?, private val elapsedMillis: () -> Long) {
    private class Time(val started: Long, val limitMillis: Long?)
    @Volatile private var allowed = allowed.toSet()
    @Volatile private var time = Time(elapsedMillis(), limitMillis)
    @Volatile private var stopped = false

    fun active(): Boolean {
        val now = time
        return !stopped && (now.limitMillis == null || elapsedMillis() - now.started in 0 until now.limitMillis)
    }
    fun allow(next: Set<Capability>) { allowed = next.toSet() }
    /** The new time counts from now. */
    fun limit(limitMillis: Long?) { if (active()) time = Time(elapsedMillis(), limitMillis) else stopped = true }
    fun permits(capability: Capability) = active() && capability in allowed
    fun stop() { stopped = true }
}

/** The phone always calls the hub. Nothing listens on the phone. */
internal interface HubConnection {
    sealed interface Message
    class Question(val id: String, val read: String) : Message
    /** The set of changes that wait for the owner is now another one. */
    class Changes(val tag: String, val count: Int) : Message
    /** An older hub that does not know this request. */
    class Unsupported : IOException()
    class NotApproved : IOException()
    class WrongHub : IOException()
    /** Returns at once if the hub has approved this phone. */
    fun hello()
    /** Waits for the next message. Null means there was none this time. [known] is the last tag, for an approver. */
    fun next(known: String?): Message?
    /** Offers this phone's approval key. True once the owner has confirmed that key on the hub. */
    fun offer(key: String): Boolean
    fun answer(id: String, status: String, text: String)
    fun close()
}

/** Asks the hub for questions and answers only what the grant permits at that moment. */
internal class RemoteAgent(
    private val hub: HubConnection,
    private val grant: RemoteGrant,
    private val read: (Capability) -> String,
    private val report: (State) -> Unit,
    private val answered: (Capability) -> Unit,
    private val pause: (Long) -> Unit,
    /** The approval key to offer, or null while the owner has not set up approvals. */
    private val approvalKey: () -> String? = { null },
    private val approver: (Boolean) -> Unit = {},
    private val changes: (Int) -> Unit = {},
) {
    private var known = NOTHING
    private var confirmed = false
    private var offered: String? = null

    enum class State { CALLING, CONNECTED, NOT_APPROVED, UNREACHABLE, WRONG_HUB }

    fun run() {
        var wait = FIRST_WAIT
        var connected = false
        while (grant.active()) {
            try {
                if (!connected) {
                    hub.hello()
                    if (!grant.active()) break
                    connected = true
                    wait = FIRST_WAIT
                    report(State.CONNECTED)
                    offered = null
                }
                offer()
                val message = hub.next(known.takeIf { confirmed })
                if (!grant.active()) break
                when (message) {
                    is HubConnection.Question -> serve(message)
                    is HubConnection.Changes -> { known = message.tag; changes(message.count) }
                    null -> pause(BETWEEN_CALLS)
                }
            } catch (_: HubConnection.WrongHub) {
                report(State.WRONG_HUB)
                break
            } catch (_: HubConnection.NotApproved) {
                connected = false
                report(State.NOT_APPROVED)
                pause(APPROVAL_WAIT)
            } catch (_: IOException) {
                connected = false
                if (!grant.active()) break
                report(State.UNREACHABLE)
                pause(wait)
                wait = (wait * 2).coerceAtMost(LONGEST_WAIT)
            }
        }
        hub.close()
    }

    /** Asked again on every round until the owner has confirmed the key, then once for each connection. */
    private fun offer() {
        val key = approvalKey()
        if (key == null) {
            if (confirmed || known != NOTHING) { confirmed = false; known = NOTHING; changes(0) }
            offered = null
            return
        }
        if (confirmed && offered == key) return
        confirmed = try { hub.offer(key) } catch (_: HubConnection.Unsupported) { false }
        offered = key
        approver(confirmed)
    }

    private fun serve(question: HubConnection.Question) {
        val capability = READS[question.read]
        if (capability == null || !grant.permits(capability)) {
            hub.answer(question.id, "denied", "")
            return
        }
        val text = try { read(capability) } catch (_: RuntimeException) { null }
        // The owner may have stopped while this was being read.
        if (!grant.permits(capability)) return
        if (text != null) answered(capability)
        hub.answer(question.id, if (text == null) "failed" else "ok", text.orEmpty())
    }

    companion object {
        val READS = mapOf("battery" to Capability.BATTERY_STATUS, "storage" to Capability.STORAGE_SUMMARY,
            "device" to Capability.DEVICE_INFO, "background" to Capability.BACKGROUND_LIMITS)
        /** The hub's tag while no change waits. */
        const val NOTHING = "none"
        const val BETWEEN_CALLS = 250L
        const val APPROVAL_WAIT = 5_000L
        const val FIRST_WAIT = 5_000L
        const val LONGEST_WAIT = 60_000L
    }
}
