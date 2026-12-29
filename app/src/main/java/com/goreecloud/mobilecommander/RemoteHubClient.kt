package com.goreecloud.mobilecommander

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.net.Proxy
import java.net.URL
import java.security.GeneralSecurityException
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.cert.CertificateException
import java.security.spec.ECGenParameterSpec
import javax.net.ssl.HttpsURLConnection
import javax.net.ssl.KeyManagerFactory
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLPeerUnverifiedException
import javax.net.ssl.SSLSocketFactory
import javax.net.ssl.TrustManagerFactory

/** This phone's own key for one hub. The private half stays in Android's key storage. */
internal interface RemoteKeys {
    /** Makes a new key and returns its public half. */
    fun create(): ByteArray
    fun publicKey(): ByteArray?
    fun delete()
    fun connect(hub: RemoteHub): HubConnection
    /** A connection of its own, because the other one is nearly always waiting for a question. */
    fun approvals(hub: RemoteHub): ApprovalHub
}

internal class AndroidRemoteKeys : RemoteKeys {
    private fun store() = KeyStore.getInstance(STORE).apply { load(null) }

    override fun create(): ByteArray {
        delete()
        return KeyPairGenerator.getInstance(KeyProperties.KEY_ALGORITHM_EC, STORE).apply {
            initialize(KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_SIGN)
                .setAlgorithmParameterSpec(ECGenParameterSpec("secp256r1"))
                // Android's TLS hashes the message itself, so it also asks the key to sign without a digest.
                .setDigests(KeyProperties.DIGEST_SHA256, KeyProperties.DIGEST_NONE).build())
        }.generateKeyPair().public.encoded
    }

    override fun publicKey(): ByteArray? = store().getCertificate(ALIAS)?.publicKey?.encoded
    override fun delete() { store().run { if (containsAlias(ALIAS)) deleteEntry(ALIAS) } }

    override fun connect(hub: RemoteHub): HubConnection = client(hub)
    override fun approvals(hub: RemoteHub): ApprovalHub = client(hub)

    private fun client(hub: RemoteHub): RemoteHubClient {
        val mine = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm()).apply { init(store(), null) }
        // Only this hub's certificate is trusted, not the certificates built into Android.
        val only = KeyStore.getInstance(KeyStore.getDefaultType()).apply {
            load(null)
            setCertificateEntry("hub", hub.certificate)
        }
        val theirs = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm()).apply { init(only) }
        val tls = SSLContext.getInstance("TLSv1.3").apply { init(mine.keyManagers, theirs.trustManagers, null) }
        return RemoteHubClient(hub.address, tls.socketFactory)
    }

    private companion object {
        const val STORE = "AndroidKeyStore"
        const val ALIAS = "mobile_commander_remote_v1"
    }
}

internal class RemoteHubClient(private val address: String, private val sockets: SSLSocketFactory) : HubConnection, ApprovalHub {
    @Volatile private var current: HttpsURLConnection? = null
    @Volatile private var closed = false

    override fun hello() { call("GET", "/v1/hello", null) }

    override fun next(known: String?): HubConnection.Message? =
        call("GET", if (known == null) "/v1/next" else "/v1/next?waiting=$known&merges=1&commands=1&web=1", null)?.let {
            read(it) {
                if (has("waiting")) HubConnection.Changes(getString("waiting").also(::plain), getInt("count").coerceIn(0, 100))
                else HubConnection.Question(getString("id"), getString("read"))
            }
        }

    override fun offer(key: String): Boolean =
        call("POST", "/v1/approval-key", JSONObject().put("key", key))?.let { read(it) { getBoolean("confirmed") } } ?: false

    override fun changes(): ApprovalHub.Waiting = read(ask("/v1/changes?merges=1&commands=1&web=1")) {
        fun names(of: JSONArray?) = (0 until (of?.length() ?: 0)).map { of!!.getString(it).also(::plain) }
        ApprovalHub.Waiting(visible(getString("device")).take(64), names(getJSONArray("changes")), optBoolean("deny_keys"), optBoolean("partial"),
            names(optJSONArray("running")))
    }

    override fun statement(change: String) = read(ask("/v1/changes/${plain(change)}")) { ApprovalHub.Statement(getString("statement"), optBoolean("deny_keys")) }

    override fun contents(change: String, part: String, most: Int): ByteArray? {
        val out = ByteArrayOutputStream()
        while (true) {
            val piece = ask("/v1/changes/${plain(change)}/$part?offset=${out.size()}")
            val (size, data, next) = read(piece) { Triple(getInt("size"), unhex(getString("hex")) ?: throw IOException("not hexadecimal"),
                if (isNull("next_offset")) null else getInt("next_offset")) }
            if (size > most) return null
            out.write(data)
            if (out.size() > most) throw IOException("too large")
            if (next == null) return out.toByteArray()
            if (data.isEmpty() || next != out.size()) throw IOException("out of order")
        }
    }

    override fun now(change: String): ApprovalHub.Now = read(ask("/v1/changes/${plain(change)}/now")) {
        val problems = getJSONArray("problems")
        // Only a merge has tests, and it always has some.
        val tests = if (MergeRequest.isMerge(change)) MergeTest.list(getJSONArray("tests")) ?: throw IOException("unknown test") else emptyList()
        ApprovalHub.Now(getBoolean("ready"), getBoolean("moved"), tests,
            (0 until problems.length()).map { visible(problems.getString(it)).take(300) })
    }

    override fun outcome(change: String): CommandOutcome = read(ask("/v1/changes/${plain(change)}/outcome")) {
        fun number(key: String) = if (isNull(key)) null else getInt(key)
        CommandOutcome(getString("state"), number("exit_code"), number("seconds"), if (isNull("note")) null else getString("note").take(300),
            getString("ending"), getBoolean("cut"))
    }

    override fun decide(change: String, decision: ChangeRequest.Decision, until: String, signature: String, deny: DenyKey?): Boolean? {
        val done = ask("/v1/decision", JSONObject().put("change", change).put("decision", decision.word).put("until", until).put("signature", signature)
            .apply { if (deny != null) put("deny_key", deny.key).put("vouched", deny.vouched) })
        val result = if (WebRequest.isWeb(change)) "checked" else "as_tested"
        return if (done.has(result) && !done.isNull(result)) read(done) { getBoolean(result) } else null
    }

    private fun ask(path: String, body: JSONObject? = null) =
        call(if (body == null) "GET" else "POST", path, body, MOST_CHANGE) ?: throw IOException("empty reply")

    private fun <T> read(from: JSONObject, take: JSONObject.() -> T): T =
        try { from.take() } catch (e: JSONException) { throw IOException(e) }

    /** Names from the hub go into an address, so they may hold only letters and digits. */
    private fun plain(name: String): String =
        name.also { if (it.isEmpty() || it.length > 32 || !it.all { c -> c in 'a'..'z' || c in '0'..'9' }) throw IOException("bad name") }

    override fun answer(id: String, status: String, text: String) {
        call("POST", "/v1/result", JSONObject().put("id", id).put("status", status).put("text", text.take(MOST)))
    }

    /** Ends a call that is waiting, from any thread. */
    override fun close() {
        closed = true
        current?.disconnect()
    }

    private fun call(method: String, path: String, body: JSONObject?, most: Int = MOST): JSONObject? {
        val approving = most != MOST
        val connection = URL("https://$address$path").openConnection(Proxy.NO_PROXY) as HttpsURLConnection
        current = connection
        try {
            if (closed) throw IOException("closed")
            connection.sslSocketFactory = sockets
            connection.requestMethod = method
            connection.instanceFollowRedirects = false
            connection.useCaches = false
            connection.connectTimeout = 15_000
            connection.readTimeout = 60_000
            if (body != null) {
                val data = body.toString().toByteArray()
                connection.doOutput = true
                connection.setRequestProperty("Content-Type", "application/json")
                connection.setFixedLengthStreamingMode(data.size)
                connection.outputStream.use { it.write(data) }
            }
            return when (connection.responseCode) {
                200 -> connection.inputStream.use { json(it, most) }
                204 -> null
                // The hub stopped waiting for an answer, or Commander said no to a decision.
                409 -> if (approving) throw ApprovalHub.Refused(visible((connection.errorStream ?: throw IOException("no reason")).use { json(it, MOST) }.optString("refused")).take(300)) else null
                404 -> throw HubConnection.Unsupported()
                502 -> throw ApprovalHub.Away()
                403 -> throw HubConnection.NotApproved()
                else -> throw IOException("unexpected reply")
            }
        } catch (e: IOException) {
            connection.disconnect()
            if (generateSequence<Throwable>(e) { it.cause }.take(8)
                    .any { it is CertificateException || it is SSLPeerUnverifiedException }) throw HubConnection.WrongHub()
            throw e
        } catch (e: GeneralSecurityException) {
            throw IOException(e)
        }
    }

    private fun json(input: InputStream, most: Int): JSONObject {
        val data = ByteArrayOutputStream()
        val piece = ByteArray(16_384)
        while (true) {
            val count = input.read(piece)
            if (count < 0) break
            data.write(piece, 0, count)
            if (data.size() > most) throw IOException("too large")
        }
        return try { JSONObject(data.toString("UTF-8")) } catch (e: JSONException) { throw IOException(e) }
    }

    private companion object {
        const val MOST = 4_096
        /** One piece of a file is at most 256 KiB, written in hexadecimal. */
        const val MOST_CHANGE = 600_000
    }
}
