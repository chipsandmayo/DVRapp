package com.chipsandmayo.dvrapp.net

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.InetSocketAddress
import java.net.Socket
import java.security.KeyStore
import java.security.MessageDigest
import java.security.cert.CertificateException
import java.security.cert.X509Certificate
import java.time.Instant
import java.util.concurrent.TimeUnit
import javax.net.ssl.HostnameVerifier
import javax.net.ssl.HttpsURLConnection
import javax.net.ssl.SNIHostName
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLSocket
import javax.net.ssl.TrustManagerFactory
import javax.net.ssl.X509TrustManager

data class Camera(val id: String, val name: String, val dvr: String, val live: Boolean, val recording: Boolean, val armed: Boolean, val moving: Boolean, val message: String?,
    /** Whether this camera has motion alerts that can be turned on and off, and what they're set to. */
    val switchable: Boolean, val alertsOn: Boolean, val offSince: Long?, val offBy: String?,
    /** The same for recording, which can be paused on any camera that records. */
    val pausable: Boolean, val paused: Boolean, val pausedSince: Long?, val pausedBy: String?)
data class Person(val name: String, val admin: Boolean, val recordings: Boolean, val alerts: Boolean, val canSwitch: Boolean, val canPause: Boolean)
data class Status(val person: Person, val cameras: List<Camera>)
data class Clip(val file: String, val start: Long, val seconds: Double, val inProgress: Boolean) { val end get() = start + (seconds * 1000).toLong() }

/** Something the server said no to. The message can be shown as it is. */
class ServerException(val status: Int, message: String) : IOException(message)
class NotReachable : IOException("Can't reach the server.")

/**
 * Talks to CameraDVR Server.
 *
 * The connection is always encrypted. The server is accepted if its certificate is a normal, recognised one
 * for its address, or if it's the exact one that was confirmed when the server was added.
 */
class ServerClient(private val addresses: List<String>, private val fingerprint: String?) {
    @Volatile var token: String? = null
    @Volatile var address: String? = null
        private set

    private val trust = object : X509TrustManager {
        override fun checkServerTrusted(chain: Array<X509Certificate>, authType: String) {
            if (!isKnown(chain[0])) system.checkServerTrusted(chain, authType)
        }
        override fun checkClientTrusted(chain: Array<X509Certificate>, authType: String): Unit = throw CertificateException()
        override fun getAcceptedIssuers(): Array<X509Certificate> = system.acceptedIssuers
    }

    private fun isKnown(certificate: X509Certificate) = fingerprint != null && sha256(certificate) == fingerprint

    val http: OkHttpClient = OkHttpClient.Builder()
        .sslSocketFactory(SSLContext.getInstance("TLS").apply { init(null, arrayOf(trust), null) }.socketFactory, trust)
        .hostnameVerifier(HostnameVerifier { host, session ->
            isKnown(session.peerCertificates[0] as X509Certificate) || HttpsURLConnection.getDefaultHostnameVerifier().verify(host, session)
        })
        .followRedirects(false)
        .connectTimeout(4, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .pingInterval(15, TimeUnit.SECONDS)
        .build()

    /** Finds an address that works from here. The first one is usually for home, the second for elsewhere. */
    suspend fun findAddress(): String {
        for (a in addresses) {
            try { call("GET", "session", at = a); address = a; return a } catch (e: ServerException) { throw e } catch (e: IOException) { }
        }
        address = null
        throw NotReachable()
    }

    /** Forget which address worked, after changing between Wi-Fi and mobile data. */
    fun lookAgain() { address = null }

    fun url(path: String) = "https://${address ?: addresses.first()}/api/$path"

    private suspend fun call(method: String, path: String, body: JSONObject? = null, at: String? = null): String = withContext(Dispatchers.IO) {
        val request = Request.Builder().url(if (at != null) "https://$at/api/$path" else url(path))
            .method(method, body?.toString()?.toRequestBody(JSON) ?: if (method == "GET") null else ByteArray(0).toRequestBody())
        token?.let { request.header("Authorization", "Bearer $it") }
        http.newCall(request.build()).execute().use { r ->
            val text = r.body?.string() ?: ""
            if (!r.isSuccessful) throw ServerException(r.code, try { JSONObject(text).getString("error") } catch (e: Exception) { "The server had a problem (${r.code})." })
            text
        }
    }

    /** Makes a request, moving to another address if the current one has stopped working. */
    private suspend fun request(method: String, path: String, body: JSONObject? = null): String {
        if (address != null) {
            try { return call(method, path, body) } catch (e: ServerException) { throw e } catch (e: IOException) { if (method != "GET") { address = null; throw NotReachable() } }
        }
        findAddress()
        return try { call(method, path, body) } catch (e: ServerException) { throw e } catch (e: IOException) { throw NotReachable() }
    }

    suspend fun signIn(name: String, password: String) {
        token = null
        val reply = request("POST", "login", JSONObject().put("name", name).put("password", password).put("app", true))
        token = JSONObject(reply).getString("token")
    }

    suspend fun signOut() { try { request("POST", "logout") } catch (e: IOException) { } finally { token = null } }

    suspend fun status(): Status {
        val json = JSONObject(request("GET", "status"))
        val user = json.getJSONObject("user")
        val cameras = json.getJSONArray("cameras").objects().map {
            Camera(it.getString("id"), it.getString("name"), it.optString("dvr"), it.optString("state") == "live", it.optBoolean("recording"), it.optBoolean("armed"),
                it.optBoolean("moving"), if (it.isNull("message")) null else it.optString("message"),
                it.optBoolean("switchable"), it.optBoolean("alertsOn"), if (it.isNull("offSince")) null else Instant.parse(it.getString("offSince")).toEpochMilli(), if (it.isNull("offBy")) null else it.optString("offBy"),
                it.optBoolean("pausable"), it.optBoolean("paused"), if (it.isNull("pausedSince")) null else Instant.parse(it.getString("pausedSince")).toEpochMilli(), if (it.isNull("pausedBy")) null else it.optString("pausedBy"))
        }
        return Status(Person(user.getString("name"), user.optBoolean("admin"), user.optBoolean("recordings"), user.optBoolean("alerts"), user.optBoolean("canSwitch"), user.optBoolean("canPause")), cameras)
    }

    /** Turns motion alerts on or off, for one camera or for all of them. Returns once the DVR has confirmed it. */
    suspend fun setAlerts(on: Boolean, camera: String?) = flip("motion", on, camera)

    /** Starts recording again or pauses it, in the same way. */
    suspend fun setRecording(on: Boolean, camera: String?) = flip("recording", on, camera)

    private suspend fun flip(path: String, on: Boolean, camera: String?) {
        request("PUT", path, JSONObject().put("on", on).put("cameras", if (camera == null) JSONObject.NULL else JSONArray(listOf(camera))))
    }

    /** Recordings between two times, by camera. */
    suspend fun recordings(from: Long, to: Long): Map<String, List<Clip>> {
        val query = "https://x/".toHttpUrl().newBuilder().addQueryParameter("from", Instant.ofEpochMilli(from).toString()).addQueryParameter("to", Instant.ofEpochMilli(to).toString()).build().query
        return JSONArray(request("GET", "recordings?$query")).objects().associate { row ->
            row.getString("folder") to row.getJSONArray("files").objects().map {
                Clip(it.getString("file"), Instant.parse(it.getString("start")).toEpochMilli(), it.getDouble("seconds"), it.optBoolean("inProgress"))
            }
        }
    }

    fun openLive(camera: String, low: Boolean, listener: WebSocketListener): WebSocket =
        http.newWebSocket(Request.Builder().url(url("cameras/$camera/live?low=$low")).header("Authorization", "Bearer $token").build(), listener)

    /** The picture that goes with an alert, or null if there isn't one. */
    suspend fun picture(alert: Long): ByteArray? = withContext(Dispatchers.IO) {
        try { http.newCall(Request.Builder().url(url("alerts/$alert/picture")).header("Authorization", "Bearer $token").build()).execute().use { if (it.isSuccessful) it.body?.bytes() else null } }
        catch (e: IOException) { null }
    }

    /** Stays silent until something moves, so pings that would keep waking the phone are turned off. */
    fun openAlerts(after: Long?, listener: WebSocketListener): WebSocket =
        http.newBuilder().pingInterval(0, TimeUnit.SECONDS).build()
            .newWebSocket(Request.Builder().url(url("alerts/live" + if (after != null) "?after=$after" else "")).header("Authorization", "Bearer $token").build(), listener)

    companion object {
        private val JSON = "application/json".toMediaType()
        private val system: X509TrustManager by lazy {
            TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm()).apply { init(null as KeyStore?) }.trustManagers.filterIsInstance<X509TrustManager>().first()
        }

        private fun JSONArray.objects() = (0 until length()).map { getJSONObject(it) }
        fun sha256(certificate: X509Certificate) = MessageDigest.getInstance("SHA-256").digest(certificate.encoded).joinToString("") { "%02x".format(it) }

        /**
         * Looks at the certificate a server shows, without sending it anything.
         * Returns null if it's a recognised one for that address, and otherwise its fingerprint for the person to check.
         */
        suspend fun inspect(address: String): String? = withContext(Dispatchers.IO) {
            val host = address.substringBeforeLast(':').removePrefix("[").removeSuffix("]")
            var leaf: X509Certificate? = null
            var recognised = false
            val look = object : X509TrustManager {
                override fun checkServerTrusted(chain: Array<X509Certificate>, authType: String) {
                    leaf = chain[0]
                    recognised = try { system.checkServerTrusted(chain, authType); true } catch (e: CertificateException) { false }
                }
                override fun checkClientTrusted(chain: Array<X509Certificate>, authType: String): Unit = throw CertificateException()
                override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
            }
            Socket().use { plain ->
                plain.connect(InetSocketAddress(host, address.substringAfterLast(':').toInt()), 6000)
                plain.soTimeout = 6000
                val factory = SSLContext.getInstance("TLS").apply { init(null, arrayOf(look), null) }.socketFactory
                (factory.createSocket(plain, host, plain.port, true) as SSLSocket).use { tls ->
                    if (host.any { it.isLetter() } && ':' !in host) tls.sslParameters = tls.sslParameters.apply { serverNames = listOf(SNIHostName(host)) }
                    tls.startHandshake()
                    if (recognised && HttpsURLConnection.getDefaultHostnameVerifier().verify(host, tls.session)) return@withContext null
                }
            }
            sha256(leaf ?: throw IOException("No certificate"))
        }
    }
}
