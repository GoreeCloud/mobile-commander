package com.goreecloud.mobilecommander

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import org.json.JSONException
import org.json.JSONObject
import java.io.IOException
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

    override fun connect(hub: RemoteHub): HubConnection {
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

internal class RemoteHubClient(private val address: String, private val sockets: SSLSocketFactory) : HubConnection {
    @Volatile private var current: HttpsURLConnection? = null
    @Volatile private var closed = false

    override fun hello() { call("GET", "/v1/hello", null) }

    override fun next(): HubConnection.Question? = call("GET", "/v1/next", null)?.let {
        try { HubConnection.Question(it.getString("id"), it.getString("read")) }
        catch (e: JSONException) { throw IOException(e) }
    }

    override fun answer(id: String, status: String, text: String) {
        call("POST", "/v1/result", JSONObject().put("id", id).put("status", status).put("text", text.take(MOST)))
    }

    /** Ends a call that is waiting, from any thread. */
    override fun close() {
        closed = true
        current?.disconnect()
    }

    private fun call(method: String, path: String, body: JSONObject?): JSONObject? {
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
                200 -> connection.inputStream.use { input ->
                    val data = ByteArray(MOST + 1)
                    var size = 0
                    while (size < data.size) {
                        val count = input.read(data, size, data.size - size)
                        if (count < 0) break
                        size += count
                    }
                    if (size > MOST) throw IOException("too large")
                    try { JSONObject(String(data, 0, size)) } catch (e: JSONException) { throw IOException(e) }
                }
                // 409: the hub stopped waiting for this answer.
                204, 409 -> null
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

    private companion object { const val MOST = 4_096 }
}
