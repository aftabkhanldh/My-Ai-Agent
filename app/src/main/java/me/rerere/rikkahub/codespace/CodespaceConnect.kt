package me.rerere.rikkahub.codespace

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.BufferedSink
import okio.source
import org.json.JSONObject
import java.io.IOException
import java.io.InputStream
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.PrivateKey
import java.security.spec.MGF1ParameterSpec
import java.util.concurrent.TimeUnit
import javax.crypto.Cipher
import javax.crypto.spec.OAEPParameterSpec
import javax.crypto.spec.PSource

data class BridgeEndpoint(val url: String, val token: String)
class BridgeException(val status: Int, message: String) : IOException(message)

/** RSA key that never leaves the Android Keystore. The public half is committed to .ruak/pairing.pub. */
object PairingKeys {
    const val ALIAS = "ruak_bridge_pairing"
    private const val STORE = "AndroidKeyStore"

    private fun keyStore() = KeyStore.getInstance(STORE).apply { load(null) }

    fun ensureKeyPair(): KeyStore {
        val store = keyStore()
        if (!store.containsAlias(ALIAS)) {
            KeyPairGenerator.getInstance(KeyProperties.KEY_ALGORITHM_RSA, STORE).apply {
                initialize(
                    KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                        .setKeySize(2048)
                        .setDigests(KeyProperties.DIGEST_SHA256, KeyProperties.DIGEST_SHA1)
                        .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_RSA_OAEP)
                        .build()
                )
            }.generateKeyPair()
        }
        return keyStore()
    }

    fun publicKeyPem(): String {
        val der = ensureKeyPair().getCertificate(ALIAS).publicKey.encoded
        val body = Base64.encodeToString(der, Base64.NO_WRAP).chunked(64).joinToString("\n")
        return "-----BEGIN PUBLIC KEY-----\n$body\n-----END PUBLIC KEY-----\n"
    }

    /** Encrypts with the exact RSA-OAEP(SHA-256, MGF1-SHA1) spec used by ruak_bridge.py. */
    fun encryptForTest(plaintext: ByteArray): String {
        val pub = ensureKeyPair().getCertificate(ALIAS).publicKey
        val cipher = Cipher.getInstance("RSA/ECB/OAEPWithSHA-256AndMGF1Padding")
        cipher.init(
            Cipher.ENCRYPT_MODE,
            pub,
            OAEPParameterSpec("SHA-256", "MGF1", MGF1ParameterSpec.SHA1, PSource.PSpecified.DEFAULT),
        )
        return Base64.encodeToString(cipher.doFinal(plaintext), Base64.NO_WRAP)
    }

    fun decrypt(base64: String): ByteArray {
        val key = keyStore().getKey(ALIAS, null) as? PrivateKey
            ?: throw IllegalStateException("Pairing key missing. Run 'Set up bridge' first.")
        val cipher = Cipher.getInstance("RSA/ECB/OAEPWithSHA-256AndMGF1Padding")
        cipher.init(
            Cipher.DECRYPT_MODE,
            key,
            OAEPParameterSpec("SHA-256", "MGF1", MGF1ParameterSpec.SHA1, PSource.PSpecified.DEFAULT),
        )
        return cipher.doFinal(Base64.decode(base64, Base64.DEFAULT))
    }
}

/** GitHub REST calls for Codespace lifecycle and bridge beacon discovery. [pat] comes from existing SecretCipher store. */
class CodespacesApi(
    private val http: OkHttpClient,
    private val pat: () -> String,
    private val apiBaseUrl: String = "https://api.github.com",
) {
    private val jsonMediaType = "application/json; charset=utf-8".toMediaType()
    private val errorJson = kotlinx.serialization.json.Json { ignoreUnknownKeys = true }
    internal fun encSeg(v: String): String = java.net.URLEncoder.encode(v.trim(), "UTF-8").replace("+", "%20")

    internal fun request(path: String): Request.Builder {
        val base = me.rerere.rikkahub.data.github.GitHubApiClient.normalizeApiBaseUrl(apiBaseUrl)
        val token = me.rerere.rikkahub.data.github.GitHubApiClient.sanitizeToken(pat())
        require(token.isNotEmpty()) { "Sign in to GitHub first in Settings → GitHub." }
        return Request.Builder()
            .url("$base$path")
            .header("Authorization", "Bearer $token")
            .header("Accept", "application/vnd.github+json")
            .header("X-GitHub-Api-Version", "2022-11-28")
            .header("User-Agent", "RUAK-AGENT-Android")
    }

    internal fun buildPostRequest(path: String, jsonBody: String = "{}"): Request.Builder =
        request(path).post(jsonBody.toRequestBody(jsonMediaType))

    private suspend fun call(builder: Request.Builder): JSONObject = withContext(Dispatchers.IO) {
        val req = builder.build()
        http.newCall(req).execute().use { response ->
            val body = response.body.string()
            if (!response.isSuccessful) {
                throw BridgeException(response.code, hint(response.code, body, req.url.encodedPath))
            }
            if (body.isBlank()) JSONObject() else JSONObject(body)
        }
    }

    internal fun hint(code: Int, body: String, path: String = ""): String {
        val apiMsg = me.rerere.rikkahub.data.github.GitHubApiClient.extractGitHubErrorDetails(body, errorJson)
        val guidance = when (code) {
            400 -> "Bad request — check repo, branch, codespace name, or API URL."
            401 -> "GitHub token rejected."
            402 -> "Codespaces billing/quota limit reached."
            403 -> "Token lacks the 'codespace' scope (classic) or 'Codespaces: Read & write' (fine-grained)."
            404 -> "Not found (or token cannot see it)."
            else -> ""
        }
        val combined = buildList {
            if (!apiMsg.isNullOrBlank()) add(apiMsg)
            if (guidance.isNotBlank()) add(guidance)
            if (apiMsg.isNullOrBlank() && path.isNotBlank()) add("path=$path")
        }.joinToString(" — ").ifBlank { "GitHub API request failed (HTTP $code)" }
        val redacted = me.rerere.common.security.SensitiveDataRedactor.redactText(combined) ?: combined
        return "HTTP $code: $redacted"
    }

    suspend fun list() = call(request("/user/codespaces?per_page=30")).getJSONArray("codespaces")
    suspend fun get(name: String) = call(request("/user/codespaces/${encSeg(name)}"))
    suspend fun start(name: String) = call(buildPostRequest("/user/codespaces/${encSeg(name)}/start", "{}"))
    suspend fun stop(name: String) = call(buildPostRequest("/user/codespaces/${encSeg(name)}/stop", "{}"))
    suspend fun create(owner: String, repo: String, branch: String) = call(
        buildPostRequest(
            "/repos/${encSeg(owner)}/${encSeg(repo)}/codespaces",
            JSONObject().put("ref", branch.trim()).put("idle_timeout_minutes", 120).toString(),
        )
    )

    /** Reads refs/ruak/beacon/<codespace>; returns null until the bridge has published. */
    suspend fun discover(
        owner: String,
        repo: String,
        codespace: String,
        notOlderThanEpochSec: Long = 0,
        urlOverride: String = "",
    ): BridgeEndpoint? {
        val ref = try {
            call(request("/repos/${encSeg(owner)}/${encSeg(repo)}/git/ref/ruak/beacon/${encSeg(codespace)}"))
        } catch (e: BridgeException) {
            if (e.status == 404) return null else throw e
        }
        val sha = ref.getJSONObject("object").getString("sha")
        val message = JSONObject(call(request("/repos/${encSeg(owner)}/${encSeg(repo)}/git/commits/${encSeg(sha)}")).getString("message"))
        if (message.getString("codespace") != codespace || message.getLong("ts") < notOlderThanEpochSec) return null
        val secret = JSONObject(String(PairingKeys.decrypt(message.getString("enc")), Charsets.UTF_8))
        val discoveredUrl = urlOverride.trim().ifBlank { secret.getString("u") }
        require(discoveredUrl.startsWith("https://")) { "Refusing non-HTTPS bridge URL" }
        return BridgeEndpoint(discoveredUrl, secret.getString("t"))
    }

    /** Start (if needed) and wait until the bridge answers /healthz. */
    suspend fun startAndConnect(
        owner: String,
        repo: String,
        name: String,
        http: OkHttpClient,
        urlOverride: String = "",
        existingToken: String = "",
        progress: (String) -> Unit,
    ): Pair<BridgeEndpoint, BridgeClient> {
        val override = urlOverride.trim()
        if (override.isNotBlank() && existingToken.isNotBlank()) {
            require(override.startsWith("https://")) { "Bridge override URL must use https://" }
            val ep = BridgeEndpoint(override, existingToken)
            val client = BridgeClient(http, ep)
            if (client.healthy()) return ep to client
        }
        if (get(name).optString("state") != "Available") {
            progress("Starting Codespace...")
            start(name)
        }
        for (attempt in 1..200) {
            val state = get(name).optString("state")
            if (state == "Available") {
                val endpoint = discover(owner, repo, name, urlOverride = override)
                if (endpoint != null) {
                    val client = BridgeClient(http, endpoint)
                    if (client.healthy()) return endpoint to client
                }
                progress("Codespace is up; waiting for bridge ($attempt)...")
            } else {
                progress("Codespace: $state")
            }
            delay(3000)
        }
        throw BridgeException(
            504,
            "Bridge did not come online. Run 'bash .ruak/bridge/setup_ruak_bridge.sh logs' in the Codespace to check why."
        )
    }
}

class BridgeClient(base: OkHttpClient, val endpoint: BridgeEndpoint) {
    private val http = base.newBuilder()
        .readTimeout(930, TimeUnit.SECONDS)
        .pingInterval(20, TimeUnit.SECONDS)
        .build()

    private fun request(path: String) = Request.Builder()
        .url(endpoint.url.trimEnd('/') + path)
        .header("Authorization", "Bearer ${endpoint.token}")

    private fun parse(response: Response): JSONObject = response.use {
        val body = it.body.string()
        val json = runCatching { JSONObject(body) }.getOrElse { _ -> JSONObject().put("error", body.take(200)) }
        if (!it.isSuccessful) throw BridgeException(it.code, json.optString("error", "bridge error ${it.code}"))
        json
    }

    suspend fun healthy(): Boolean = withContext(Dispatchers.IO) {
        runCatching { http.newCall(request("/healthz").build()).execute().use { it.isSuccessful } }.getOrDefault(false)
    }

    suspend fun get(path: String): JSONObject = withContext(Dispatchers.IO) {
        parse(http.newCall(request(path).build()).execute())
    }

    /** POST is never auto-retried: a command may have run even if the response was lost. */
    suspend fun post(path: String, body: JSONObject): JSONObject = withContext(Dispatchers.IO) {
        parse(
            http.newCall(
                request(path).post(body.toString().toRequestBody("application/json".toMediaType())).build()
            ).execute()
        )
    }

    /** Streams an attachment without loading it into the Java heap. */
    suspend fun upload(path: String, length: Long, open: () -> InputStream, overwrite: Boolean): JSONObject =
        withContext(Dispatchers.IO) {
            val url = (endpoint.url.trimEnd('/') + "/api/fs/upload").toHttpUrl().newBuilder()
                .addQueryParameter("path", path)
                .addQueryParameter("overwrite", overwrite.toString())
                .build()
            val body = object : RequestBody() {
                override fun contentType() = "application/octet-stream".toMediaType()
                override fun contentLength() = length
                override fun isOneShot() = true
                override fun writeTo(sink: BufferedSink) {
                    open().source().use { sink.writeAll(it) }
                }
            }
            parse(http.newCall(request("/api/fs/upload").url(url).put(body).build()).execute())
        }

    fun terminal(session: String, cols: Int, rows: Int, listener: WebSocketListener): WebSocket =
        http.newWebSocket(request("/ws/pty/$session?mode=screen&cols=$cols&rows=$rows").build(), listener)
}
