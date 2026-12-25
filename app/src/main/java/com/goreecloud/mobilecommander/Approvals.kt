package com.goreecloud.mobilecommander

import android.app.Activity
import android.content.Context
import android.hardware.biometrics.BiometricManager.Authenticators
import android.hardware.biometrics.BiometricPrompt
import android.os.CancellationSignal
import android.os.Handler
import android.os.Looper
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyPermanentlyInvalidatedException
import android.security.keystore.KeyProperties
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import java.io.IOException
import java.security.GeneralSecurityException
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.PrivateKey
import java.security.Signature
import java.security.spec.ECGenParameterSpec
import java.time.Instant
import java.time.temporal.ChronoUnit
import java.util.concurrent.Executors

/** What an approver's phone can ask its hub. The hub only carries this; Commander checks every decision. */
internal interface ApprovalHub {
    /** [denyKeys] says that the hub passes on what a [DenyKey] signed. */
    class Waiting(val device: String, val changes: List<String>, val denyKeys: Boolean = false)
    /** [denyKeys] says that Commander accepts what a [DenyKey] signed. */
    class Statement(val text: String, val denyKeys: Boolean = false)
    /** The computer with the change gave this reason for saying no. */
    class Refused(val reason: String) : IOException()
    /** The hub answers, but the computer with the change does not. */
    class Away : IOException()
    fun changes(): Waiting
    fun statement(change: String): Statement
    /** Null when the contents are larger than [most]. */
    fun contents(change: String, part: String, most: Int): ByteArray?
    fun decide(change: String, decision: ChangeRequest.Decision, until: String, signature: String, deny: DenyKey?)
}

/** A key that can only turn changes down, with the approval key's signature for it. Both are public data. */
internal class DenyKey(val key: String, val vouched: String) {
    companion object {
        /** What the approval key signs. The first line differs from every change, so neither can stand in for the other. */
        fun vouch(key: String) = "GoreeCloud Commander deny key 1\nkey: $key\n"
    }
}

/** A second key, only for decisions. Android lets it sign once for each fingerprint or screen lock. */
internal interface ApprovalKeys {
    fun create(): ByteArray
    fun publicKey(): ByteArray?
    fun delete()
    /** [text] is made after the owner has proved who they are, so its time limit starts then. */
    fun sign(activity: Activity, title: String, detail: String?, text: () -> String, done: (Result) -> Unit)
    /** Makes the key that needs an unlocked phone but no fingerprint, and returns its public half. */
    fun createDeny(): ByteArray
    fun denyKey(): ByteArray?
    fun deleteDeny()
    /** Null when the key is gone or the phone is locked. */
    fun signDeny(text: String): ByteArray?

    sealed interface Result {
        class Signed(val text: String, val signature: ByteArray) : Result
        data object Cancelled : Result
        /** The key no longer works, for example because the screen lock was removed. */
        data object Lost : Result
    }
}

internal class AndroidApprovalKeys : ApprovalKeys {
    private fun store() = KeyStore.getInstance(STORE).apply { load(null) }

    override fun create(): ByteArray {
        delete()
        return KeyPairGenerator.getInstance(KeyProperties.KEY_ALGORITHM_EC, STORE).apply {
            initialize(KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_SIGN)
                .setAlgorithmParameterSpec(ECGenParameterSpec("secp256r1"))
                .setDigests(KeyProperties.DIGEST_SHA256)
                .setUserAuthenticationRequired(true)
                .setUserAuthenticationParameters(0, KeyProperties.AUTH_BIOMETRIC_STRONG or KeyProperties.AUTH_DEVICE_CREDENTIAL)
                .setUnlockedDeviceRequired(true).build())
        }.generateKeyPair().public.encoded
    }

    override fun publicKey(): ByteArray? = store().getCertificate(ALIAS)?.publicKey?.encoded
    override fun delete() { store().run { if (containsAlias(ALIAS)) deleteEntry(ALIAS) } }

    override fun createDeny(): ByteArray {
        deleteDeny()
        return KeyPairGenerator.getInstance(KeyProperties.KEY_ALGORITHM_EC, STORE).apply {
            initialize(KeyGenParameterSpec.Builder(DENY_ALIAS, KeyProperties.PURPOSE_SIGN)
                .setAlgorithmParameterSpec(ECGenParameterSpec("secp256r1"))
                .setDigests(KeyProperties.DIGEST_SHA256).setUnlockedDeviceRequired(true).build())
        }.generateKeyPair().public.encoded
    }
    override fun denyKey(): ByteArray? = store().getCertificate(DENY_ALIAS)?.publicKey?.encoded
    override fun deleteDeny() { store().run { if (containsAlias(DENY_ALIAS)) deleteEntry(DENY_ALIAS) } }
    override fun signDeny(text: String): ByteArray? = try {
        Signature.getInstance("SHA256withECDSA").run {
            initSign(store().getKey(DENY_ALIAS, null) as? PrivateKey ?: return null)
            update(text.toByteArray())
            sign()
        }
    } catch (_: GeneralSecurityException) { null }

    override fun sign(activity: Activity, title: String, detail: String?, text: () -> String, done: (ApprovalKeys.Result) -> Unit) {
        val signature = try {
            Signature.getInstance("SHA256withECDSA").apply { initSign(store().getKey(ALIAS, null) as? PrivateKey ?: return done(ApprovalKeys.Result.Lost)) }
        } catch (_: KeyPermanentlyInvalidatedException) { return done(ApprovalKeys.Result.Lost)
        } catch (_: GeneralSecurityException) { return done(ApprovalKeys.Result.Lost) }
        BiometricPrompt.Builder(activity).setTitle(title).apply { if (detail != null) setDescription(detail) }
            .setAllowedAuthenticators(Authenticators.BIOMETRIC_STRONG or Authenticators.DEVICE_CREDENTIAL)
            .setConfirmationRequired(true).build()
            .authenticate(BiometricPrompt.CryptoObject(signature), CancellationSignal(), activity.mainExecutor,
                object : BiometricPrompt.AuthenticationCallback() {
                    override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                        val ready = result.cryptoObject?.signature ?: return done(ApprovalKeys.Result.Cancelled)
                        val words = text()
                        done(try {
                            ready.update(words.toByteArray())
                            ApprovalKeys.Result.Signed(words, ready.sign())
                        } catch (_: GeneralSecurityException) { ApprovalKeys.Result.Cancelled })
                    }
                    override fun onAuthenticationError(code: Int, message: CharSequence?) = done(ApprovalKeys.Result.Cancelled)
                })
    }

    private companion object {
        const val STORE = "AndroidKeyStore"
        const val ALIAS = "mobile_commander_approval_v1"
        const val DENY_ALIAS = "mobile_commander_deny_v1"
    }
}

/** What the approval page shows. */
internal sealed interface ApprovalPage {
    data object Loading : ApprovalPage
    data object Empty : ApprovalPage
    /** Nothing could be loaded. The owner can try again. */
    class Unreachable(val computer: Boolean) : ApprovalPage
    /** The text to sign is not one this app understands completely, or the contents do not match it. */
    class Unsafe(val altered: Boolean) : ApprovalPage
    class Ready(val request: ChangeRequest, val device: String, val more: Int, val content: Content, val denyKeys: Boolean = false) : ApprovalPage
    class Done(val decision: ChangeRequest.Decision, val name: String, val more: Boolean) : ApprovalPage
    /** The answer got lost, so nobody can say from here whether the change was made. */
    class Unsure(val name: String) : ApprovalPage
    class Refused(val reason: String) : ApprovalPage
    data object KeyLost : ApprovalPage

    sealed interface Content {
        /** Moving, creating a folder or removing: the names say everything. */
        data object None : Content
        class Text(val difference: Difference) : Content
        class NotText(val before: Int?, val after: Int) : Content
        /** Too much to look through on a phone. It can only be turned down here. */
        data object TooLarge : Content
    }
}

/** Loads one waiting change and checks it. Runs away from the main thread. */
internal object ApprovalDesk {
    const val MOST_BYTES = 1 shl 20
    const val LIFE_SECONDS = 120L

    fun load(hub: ApprovalHub): ApprovalPage {
        val waiting = hub.changes()
        // The oldest first, in the order in which they were asked for.
        val change = waiting.changes.lastOrNull() ?: return ApprovalPage.Empty
        val statement = hub.statement(change)
        val request = ChangeRequest.parse(statement.text, change) ?: return ApprovalPage.Unsafe(altered = false)
        val content = when (request.action) {
            ChangeRequest.Action.EDIT, ChangeRequest.Action.CREATE -> {
                val before = part(hub, request, "before", request.before)
                val after = part(hub, request, "after", request.after)
                when {
                    before is Part.Altered || after is Part.Altered -> return ApprovalPage.Unsafe(altered = true)
                    before is Part.TooLarge || after is Part.TooLarge -> ApprovalPage.Content.TooLarge
                    else -> compare((before as? Part.Checked)?.data, (after as Part.Checked).data)
                }
            }
            else -> ApprovalPage.Content.None
        }
        return ApprovalPage.Ready(request, waiting.device, waiting.changes.size - 1, content, waiting.denyKeys && statement.denyKeys)
    }

    private fun compare(before: ByteArray?, after: ByteArray): ApprovalPage.Content {
        val difference = Difference.of(before ?: ByteArray(0), after)
        return when {
            difference != null -> ApprovalPage.Content.Text(difference)
            Difference.isText(before ?: ByteArray(0)) && Difference.isText(after) -> ApprovalPage.Content.TooLarge
            else -> ApprovalPage.Content.NotText(before?.size, after.size)
        }
    }

    private sealed interface Part {
        data object Missing : Part
        data object Altered : Part
        data object TooLarge : Part
        class Checked(val data: ByteArray) : Part
    }

    private fun part(hub: ApprovalHub, request: ChangeRequest, name: String, hash: String?): Part {
        if (hash == null) return Part.Missing
        val data = hub.contents(request.change, name, MOST_BYTES) ?: return Part.TooLarge
        return if (sha256(data) == hash) Part.Checked(data) else Part.Altered
    }

    fun until(now: Instant): String = now.plusSeconds(LIFE_SECONDS).truncatedTo(ChronoUnit.SECONDS).toString()
}

/** The owner's side of approvals. Used on the main thread; only loading and sending happen elsewhere. */
internal class Approvals(private val app: Context) {
    enum class Setup { OFF, OFFERED, CONFIRMED }
    /** What became of the last decision. It is kept only until the app ends. */
    class Last(val outcome: Outcome, val name: String, val atMillis: Long)
    enum class Outcome { APPROVED, TURNED_DOWN, UNSURE, REFUSED }

    sealed interface Reply {
        class Signed(val decision: ChangeRequest.Decision, val until: String, val signature: ByteArray, val deny: DenyKey? = null) : Reply
        data object Cancelled : Reply
        data object Lost : Reply
    }

    val popup = ApprovalPopup(app, this)

    var keys: ApprovalKeys = AndroidApprovalKeys()
        internal set
    var setup by mutableStateOf(RemoteChoices(app).approvals)
        private set
    /** How many changes wait, as far as the hub has said. */
    var waiting by mutableIntStateOf(0)
        private set
    var page by mutableStateOf<ApprovalPage>(ApprovalPage.Empty)
        private set
    var busy by mutableStateOf(false)
        private set

    /** The approval key's signature for the deny key. Null while turning down still needs the fingerprint. */
    var vouched by mutableStateOf(RemoteChoices(app).denyVouched)
        private set
    /** Kept for the Access page. */
    var last by mutableStateOf<Last?>(null)
        private set

    private val main = Handler(Looper.getMainLooper())
    private val worker = Executors.newSingleThreadExecutor { Thread(it, "approvals").apply { isDaemon = true } }
    private var turn = 0
    private var redrawn = false

    fun code(): String? = try { keys.publicKey()?.let(::checkCode) } catch (_: Exception) { null }
    fun offer(): String? = if (setup == Setup.OFF) null else try { keys.publicKey()?.let(::hex) } catch (_: Exception) { null }

    /** False when Android cannot make such a key, which nearly always means there is no screen lock. */
    fun begin(): Boolean = try {
        keys.create()
        save(Setup.OFFERED)
        true
    } catch (_: Exception) { false } // Android's key storage reports faults with many exception types

    fun end() {
        endDeny()
        popup.clear()
        try { keys.delete() } catch (_: Exception) { }
        save(Setup.OFF)
        told(0)
        last = null
        turn++
        page = ApprovalPage.Empty
        busy = false
    }

    fun confirmed(yes: Boolean) { if (setup != Setup.OFF) save(if (yes) Setup.CONFIRMED else Setup.OFFERED) }
    fun told(count: Int) { waiting = count }

    // ---- Turning down with one tap ----

    fun endDeny() {
        try { keys.deleteDeny() } catch (_: Exception) { } // without the saved signature the key has no use
        RemoteChoices(app).denyVouched = null
        vouched = null
    }

    /** One fingerprint, once: the approval key vouches for a key that can only turn changes down. */
    fun beginDeny(activity: Activity, title: String, detail: String, done: (Reply?) -> Unit) {
        val key = try { hex(keys.createDeny()) } catch (_: Exception) { return done(Reply.Cancelled) } // key storage fails with many types
        keys.sign(activity, title, detail, { DenyKey.vouch(key) }) { result ->
            when (result) {
                is ApprovalKeys.Result.Signed -> {
                    vouched = hex(result.signature)
                    RemoteChoices(app).denyVouched = vouched
                    done(null)
                }
                ApprovalKeys.Result.Cancelled -> { endDeny(); done(Reply.Cancelled) }
                ApprovalKeys.Result.Lost -> { end(); done(Reply.Lost) }
            }
        }
    }

    private fun denyKey(): DenyKey? = try {
        vouched?.let { signature -> keys.denyKey()?.let { DenyKey(hex(it), signature) } }
    } catch (_: Exception) { null }

    /** Whether Deny needs no fingerprint for this request. */
    fun deniesAtOnce(shown: ApprovalPage.Ready) = shown.denyKeys && denyKey() != null

    private fun denied(shown: ApprovalPage.Ready): Reply? {
        val key = denyKey() ?: return null
        val until = ApprovalDesk.until(Instant.now())
        val signature = try { keys.signDeny(shown.request.signed(ChangeRequest.Decision.DISCARD, until)) } catch (_: Exception) { null }
        return signature?.let { Reply.Signed(ChangeRequest.Decision.DISCARD, until, it, key) }
    }

    /**
     * Gets one answer signed. A yes always takes the fingerprint. A no takes it only the first time, or when
     * the hub or Commander is too old for the deny key. Without an [activity] nothing can be asked.
     */
    fun answer(activity: Activity?, shown: ApprovalPage.Ready, decision: ChangeRequest.Decision, title: String, detail: String?, done: (Reply) -> Unit) {
        val quick = decision == ChangeRequest.Decision.DISCARD && shown.denyKeys
        if (quick) denied(shown)?.let { return done(it) }
        if (activity == null) return done(Reply.Cancelled)
        if (quick) return beginDeny(activity, title, app.getString(R.string.popup_deny_once)) { failed ->
            // A phone whose key storage cannot use the new key still has to be able to say no.
            (failed ?: denied(shown))?.let(done) ?: ask(activity, shown, decision, title, detail, done)
        }
        ask(activity, shown, decision, title, detail, done)
    }

    private fun ask(activity: Activity, shown: ApprovalPage.Ready, decision: ChangeRequest.Decision, title: String, detail: String?, done: (Reply) -> Unit) {
        var until = ""
        keys.sign(activity, title, detail, { until = ApprovalDesk.until(Instant.now()); shown.request.signed(decision, until) }) { result ->
            done(when (result) {
                is ApprovalKeys.Result.Signed -> Reply.Signed(decision, until, result.signature)
                ApprovalKeys.Result.Cancelled -> Reply.Cancelled
                ApprovalKeys.Result.Lost -> { end(); Reply.Lost }
            })
        }
    }

    private fun save(next: Setup) {
        RemoteChoices(app).approvals = next
        setup = next
    }

    fun remember(outcome: Outcome, name: String) {
        if (setup != Setup.OFF) last = Last(outcome, name, System.currentTimeMillis())
    }

    /** Turning the phone or changing to dark mode draws the page anew. What it said must not get lost. */
    fun open() {
        if (redrawn) redrawn = false else load()
    }

    fun load() {
        if (busy) return
        page = ApprovalPage.Loading
        work { hub -> ApprovalDesk.load(hub) }
    }

    fun close(redrawn: Boolean) {
        this.redrawn = redrawn
        if (busy || redrawn) return
        turn++
        page = ApprovalPage.Empty
    }

    /** Signs and sends exactly the request that is on the screen. */
    fun decide(activity: Activity, title: String, shown: ApprovalPage.Ready, decision: ChangeRequest.Decision) {
        if (busy || page !== shown) return
        if (decision == ChangeRequest.Decision.APPLY && shown.content is ApprovalPage.Content.TooLarge) return
        busy = true
        answer(activity, shown, decision, title, null) { reply ->
            busy = false
            when {
                reply is Reply.Lost -> page = ApprovalPage.KeyLost
                page !== shown -> Unit
                reply is Reply.Signed -> {
                    page = ApprovalPage.Loading
                    busy = true
                    // The Access page says it too, even if this page was left before the answer came.
                    work(lost = ApprovalPage.Unsure(shown.request.name), ended = { next ->
                        val name = shown.request.name
                        when (next) {
                            is ApprovalPage.Done -> {
                                remember(if (decision == ChangeRequest.Decision.APPLY) Outcome.APPROVED else Outcome.TURNED_DOWN, name)
                                popup.answered(shown.request.change)
                            }
                            is ApprovalPage.Unsure -> remember(Outcome.UNSURE, name)
                            is ApprovalPage.Refused -> remember(Outcome.REFUSED, name)
                            else -> Unit
                        }
                    }) { hub ->
                        hub.decide(shown.request.change, decision, reply.until, hex(reply.signature), reply.deny)
                        ApprovalPage.Done(decision, shown.request.name, shown.more > 0)
                    }
                }
            }
        }
    }

    /** [lost] is what to say when a request was sent and no answer came. */
    private fun work(lost: ApprovalPage? = null, ended: (ApprovalPage) -> Unit = {}, job: (ApprovalHub) -> ApprovalPage) {
        val mine = ++turn
        val remote = app.remote
        val hub = RemoteChoices(app).hub
        worker.execute {
            val next = try {
                if (hub == null) ApprovalPage.Unreachable(computer = false) else job(remote.keys.approvals(hub))
            } catch (e: ApprovalHub.Refused) { ApprovalPage.Refused(e.reason)
            } catch (_: ApprovalHub.Away) { lost ?: ApprovalPage.Unreachable(computer = true)
            } catch (_: Exception) { lost ?: ApprovalPage.Unreachable(computer = false) } // key storage and TLS fail with many types
            main.post {
                ended(next)
                if (mine == turn) { busy = false; page = next }
            }
        }
    }
}
