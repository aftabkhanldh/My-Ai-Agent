package me.rerere.rikkahub.data.github

import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import me.rerere.rikkahub.codespace.CodespaceSetupService
import me.rerere.rikkahub.codespace.CodespacesApi
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.net.InetSocketAddress
import java.nio.charset.StandardCharsets

class GitHubAuthAndCodespaceTest {
    private lateinit var server: HttpServer
    private lateinit var baseUrl: String
    private val http = OkHttpClient()

    private val routes = LinkedHashMap<String, (HttpExchange) -> Unit>()
    private var lastMethod = ""
    private var lastPath = ""
    private var lastAuth = ""
    private var lastAccept = ""
    private var lastApiVersion = ""
    private var lastUserAgent = ""
    private var lastContentType = ""
    private var lastBody = ""

    @Before
    fun setUp() {
        routes.clear()
        server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/") { ex ->
            lastMethod = ex.requestMethod
            lastPath = ex.requestURI.rawPath
            lastAuth = ex.requestHeaders.getFirst("Authorization").orEmpty()
            lastAccept = ex.requestHeaders.getFirst("Accept").orEmpty()
            lastApiVersion = ex.requestHeaders.getFirst("X-GitHub-Api-Version").orEmpty()
            lastUserAgent = ex.requestHeaders.getFirst("User-Agent").orEmpty()
            lastContentType = ex.requestHeaders.getFirst("Content-Type").orEmpty()
            lastBody = ex.requestBody.readBytes().toString(StandardCharsets.UTF_8)
            val key = "${ex.requestMethod} ${ex.requestURI.path}"
            val handler = routes[key]
            if (handler != null) handler(ex)
            else respond(ex, 404, """{"message":"not found: $key"}""")
        }
        server.start()
        baseUrl = "http://127.0.0.1:${server.address.port}"
    }

    @After
    fun tearDown() {
        server.stop(0)
    }

    private fun respond(ex: HttpExchange, code: Int, body: String, type: String = "application/json") {
        val bytes = body.toByteArray(StandardCharsets.UTF_8)
        ex.responseHeaders.add("Content-Type", type)
        ex.responseHeaders.add("X-OAuth-Scopes", "repo, codespace, workflow")
        ex.sendResponseHeaders(code, bytes.size.toLong())
        ex.responseBody.use { it.write(bytes) }
    }

    @Test
    fun sanitizeTokenAndNormalizeBaseUrl() {
        assertEquals("ghp_abc123", GitHubApiClient.sanitizeToken("  Bearer ghp_abc123\n\u200B"))
        assertEquals("github_pat_xyz", GitHubApiClient.sanitizeToken("token github_pat_xyz\r\t"))
        assertEquals("https://api.github.com", GitHubApiClient.normalizeApiBaseUrl(""))
        assertEquals("https://api.github.com", GitHubApiClient.normalizeApiBaseUrl("api.github.com/"))
        assertEquals("http://localhost:8080", GitHubApiClient.normalizeApiBaseUrl("http://localhost:8080/"))
    }

    @Test
    fun verifyTokenSucceedsWithSanitizedTokenAndStandardHeaders() = runBlocking {
        routes["GET /user"] = { ex ->
            respond(ex, 200, """{"login":"aftab","name":"Aftab Khan","avatar_url":"https://example.com/a.png"}""")
        }
        val client = GitHubApiClient(http)
        val user = client.verifyToken("  Bearer ghp_test_12345 \n", baseUrl)
        assertEquals("aftab", user.login)
        assertEquals(listOf("repo", "codespace", "workflow"), user.scopes)
        assertEquals("Bearer ghp_test_12345", lastAuth)
        assertEquals("application/vnd.github+json", lastAccept)
        assertEquals("2022-11-28", lastApiVersion)
        assertEquals("RUAK-AGENT-Android", lastUserAgent)
    }

    @Test
    fun verifyTokenHttp400SurfacesExactJsonAndNonJsonErrors() = runBlocking {
        val client = GitHubApiClient(http)

        routes["GET /user"] = { ex ->
            respond(
                ex,
                400,
                """{"message":"Problems parsing request","errors":[{"field":"header","code":"invalid"}]}""",
            )
        }
        val jsonErr = runCatching { client.verifyToken("ghp_bad", baseUrl) }.exceptionOrNull()!!
        assertTrue(jsonErr.message!!.contains("HTTP 400"))
        assertTrue(jsonErr.message!!.contains("Problems parsing request"))
        assertTrue(jsonErr.message!!.contains("header: invalid"))

        routes["GET /user"] = { ex ->
            respond(ex, 400, "<html>Bad Request from proxy</html>", type = "text/html")
        }
        val htmlErr = runCatching { client.verifyToken("ghp_bad", baseUrl) }.exceptionOrNull()!!
        assertTrue(htmlErr.message!!.contains("HTTP 400"))
        assertTrue(htmlErr.message!!.contains("Bad Request from proxy"))
        assertFalse(htmlErr.message!!.contains("GitHub API request failed (HTTP 400)"))
    }

    @Test
    fun codespacesApiClientStartStopAndListUseValidJsonBodyAndHeaders() = runBlocking {
        val cfg = GitHubConfig(accessToken = "token ghp_cs_123", apiBaseUrl = baseUrl, login = "aftab")
        val client = CodespacesApiClient(http)

        routes["GET /user/codespaces"] = { ex ->
            respond(ex, 200, """{"codespaces":[{"id":1,"name":"cs-demo","state":"Shutdown","repository":{"full_name":"aftab/demo"}}]}""")
        }
        val list = client.listCodespaces(cfg).getOrThrow()
        assertEquals(1, list.size)
        assertEquals("cs-demo", list[0].name)

        routes["POST /user/codespaces/cs-demo/start"] = { ex ->
            respond(ex, 200, """{"id":1,"name":"cs-demo","state":"Starting","repository":{"full_name":"aftab/demo"}}""")
        }
        val started = client.startCodespace(cfg, "cs-demo").getOrThrow()
        assertEquals("Starting", started.state)
        assertEquals("POST", lastMethod)
        assertEquals("{}", lastBody)
        assertTrue(lastContentType.startsWith("application/json"))
        assertEquals("application/vnd.github+json", lastAccept)
        assertEquals("2022-11-28", lastApiVersion)

        routes["POST /user/codespaces/cs-demo/stop"] = { ex ->
            respond(ex, 400, """{"message":"Codespace is already stopped"}""")
        }
        val stopErr = client.stopCodespace(cfg, "cs-demo").exceptionOrNull()!!
        assertTrue(stopErr.message!!.contains("HTTP 400"))
        assertTrue(stopErr.message!!.contains("Codespace is already stopped"))
    }

    @Test
    fun codespacesApiNativePostRequestAndHintFormat() {
        val api = CodespacesApi(http = http, pat = { "  Bearer ghp_native_123  " }, apiBaseUrl = "$baseUrl/")
        val req = api.buildPostRequest("/user/codespaces/${api.encSeg("my space")}/start").build()
        assertEquals("POST", req.method)
        assertEquals("Bearer ghp_native_123", req.header("Authorization"))
        assertEquals("application/vnd.github+json", req.header("Accept"))
        assertEquals("2022-11-28", req.header("X-GitHub-Api-Version"))
        assertEquals("RUAK-AGENT-Android", req.header("User-Agent"))
        assertEquals("/user/codespaces/my%20space/start", req.url.encodedPath)
        assertTrue(req.body!!.contentType().toString().startsWith("application/json"))
        assertEquals(2L, req.body!!.contentLength())

        val hint400 = api.hint(400, """{"message":"Invalid ref specified"}""", "/user/codespaces/x/start")
        assertTrue(hint400.contains("HTTP 400"))
        assertTrue(hint400.contains("Invalid ref specified"))
        val hintRedacted = api.hint(400, """{"message":"bad token ghp_1234567890abcdefghijklmnopqrstuvwx"}""")
        assertFalse(hintRedacted.contains("ghp_1234567890abcdefghijklmnopqrstuvwx"))
    }

    @Test
    fun extractGitHubErrorDetailsHandlesErrorsArray() {
        val msg = GitHubApiClient.extractGitHubErrorDetails(
            """{"message":"Validation Failed","errors":["ref does not exist",{"message":"branch missing"}]}""",
            Json { ignoreUnknownKeys = true },
        )
        assertEquals("Validation Failed | ref does not exist; branch missing", msg)
    }

    @Test
    fun mergeDevcontainerJsonHandlesFreshJsoncAndObjectCommands() {
        val fresh = CodespaceSetupService.mergeDevcontainerJson(null)
        assertTrue(fresh.contains("setup_ruak_bridge.sh start"))
        assertTrue(fresh.contains("8787"))

        val jsonc = """
            {
              // Comment line
              "name": "demo",
              "forwardPorts": [3000,],
              "postStartCommand": {"setup": "echo hi",},
            }
        """.trimIndent()
        val merged = CodespaceSetupService.mergeDevcontainerJson(jsonc)
        assertTrue(merged.contains("3000"))
        assertTrue(merged.contains("8787"))
        assertTrue(merged.contains("ruak-bridge"))
        assertTrue(merged.contains("setup_ruak_bridge.sh start"))
    }
}
