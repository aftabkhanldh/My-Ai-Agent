package me.rerere.rikkahub.data.github

import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.net.InetSocketAddress
import java.nio.charset.StandardCharsets
import java.util.Base64
import java.util.concurrent.atomic.AtomicInteger

class GitHubV2ExecutorTest {
    private lateinit var server: HttpServer
    private lateinit var baseUrl: String
    private lateinit var client: GitHubApiClient
    private lateinit var config: GitHubConfig
    private val repo = GitHubRepoRef("aftab", "demo")

    private val routes = LinkedHashMap<String, (HttpExchange) -> Unit>()

    @Before
    fun setUp() {
        routes.clear()
        server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/") { ex ->
            val key = "${ex.requestMethod} ${ex.requestURI.path}"
            val handler = routes[key] ?: routes.entries.firstOrNull { (k, _) ->
                val (m, prefix) = k.split(" ", limit = 2)
                m == ex.requestMethod && ex.requestURI.path == prefix
            }?.value
            if (handler != null) {
                handler(ex)
            } else {
                respond(ex, 404, """{"message":"not found: $key"}""")
            }
        }
        server.start()
        baseUrl = "http://127.0.0.1:${server.address.port}"
        client = GitHubApiClient(OkHttpClient())
        config = GitHubConfig(
            accessToken = "ghp_test_token",
            apiBaseUrl = baseUrl,
            activeRepo = repo.fullName,
            activeBranch = "feat/test",
            activeBaseBranch = "main",
        )
    }

    @After
    fun tearDown() {
        server.stop(0)
    }

    private fun respond(ex: HttpExchange, code: Int, body: String, contentType: String = "application/json") {
        val bytes = body.toByteArray(StandardCharsets.UTF_8)
        ex.responseHeaders.set("Content-Type", contentType)
        ex.sendResponseHeaders(code, if (code == 204) -1 else bytes.size.toLong())
        if (code != 204) {
            ex.responseBody.use { it.write(bytes) }
        }
        ex.close()
    }

    private fun readBody(ex: HttpExchange): String =
        ex.requestBody.bufferedReader(StandardCharsets.UTF_8).use { it.readText() }

    @Test
    fun getRepoTreeFiltersPrefixAndPreservesTruncatedFlag() = runBlocking {
        routes["GET /repos/aftab/demo/git/trees/feat/test"] = { ex ->
            respond(
                ex, 200,
                """
                {
                  "truncated": true,
                  "tree": [
                    {"path": "app", "type": "tree"},
                    {"path": "app/src/Main.kt", "type": "blob"},
                    {"path": "app/build.gradle.kts", "type": "blob"},
                    {"path": "README.md", "type": "blob"}
                  ]
                }
                """.trimIndent()
            )
        }
        val res = client.getRepoTree(config, repo, ref = "feat/test", pathPrefix = "app/", maxEntries = 10)
        assertTrue(res.truncated)
        assertEquals(listOf("app/src/Main.kt", "app/build.gradle.kts"), res.entries)
    }

    @Test
    fun readFileRangeReturnsNumberedLinesAndTotalLines() = runBlocking {
        routes["GET /repos/aftab/demo/contents/src/A.kt"] = { ex ->
            respond(ex, 200, "alpha\nbeta\ngamma\ndelta\nepsilon", "text/plain")
        }
        val res = client.readFileRange(config, repo, path = "src/A.kt", ref = "main", startLine = 2, endLine = 4)
        assertEquals(5, res.totalLines)
        assertEquals(2, res.startLine)
        assertEquals(4, res.endLine)
        assertEquals("2|beta\n3|gamma\n4|delta", res.content)
    }

    @Test
    fun patchFileRetriesOnceOn409Conflict() = runBlocking {
        val getCount = AtomicInteger(0)
        val putCount = AtomicInteger(0)
        routes["GET /repos/aftab/demo"] = { ex ->
            respond(ex, 200, """{"default_branch":"main"}""")
        }
        routes["GET /repos/aftab/demo/contents/a.txt"] = { ex ->
            val n = getCount.incrementAndGet()
            val text = if (n == 1) "hello world" else "hello world v2"
            val sha = if (n == 1) "sha1" else "sha2"
            val b64 = Base64.getEncoder().encodeToString(text.toByteArray(StandardCharsets.UTF_8))
            respond(ex, 200, """{"type":"file","sha":"$sha","size":${text.length},"content":"$b64","encoding":"base64"}""")
        }
        routes["PUT /repos/aftab/demo/contents/a.txt"] = { ex ->
            val body = readBody(ex)
            val attempt = putCount.incrementAndGet()
            if (attempt == 1) {
                assertTrue(body.contains(""""sha":"sha1""""))
                respond(ex, 409, """{"message":"conflict"}""")
            } else {
                assertTrue(body.contains(""""sha":"sha2""""))
                respond(ex, 200, """{"commit":{"sha":"abcdef1234567"}}""")
            }
        }
        val msg = client.patchFile(
            config = config,
            repo = repo,
            path = "a.txt",
            branch = "feat/test",
            edits = listOf(GitHubEdit("hello", "hi")),
            message = "Update greeting",
        )
        assertEquals(2, getCount.get())
        assertEquals(2, putCount.get())
        assertTrue(msg.contains("abcdef1"))
    }

    @Test
    fun batchCommitSupportsDeleteShaNullAndRetriesOnceOn422() = runBlocking {
        val refGetCount = AtomicInteger(0)
        val patchCount = AtomicInteger(0)
        val capturedTrees = mutableListOf<String>()

        routes["GET /repos/aftab/demo/git/ref/heads/feat/test"] = { ex ->
            val n = refGetCount.incrementAndGet()
            val sha = if (n == 1) "commit_old" else "commit_new"
            respond(ex, 200, """{"object":{"sha":"$sha"}}""")
        }
        routes["GET /repos/aftab/demo/git/commits/commit_old"] = { ex ->
            respond(ex, 200, """{"tree":{"sha":"tree_old"}}""")
        }
        routes["GET /repos/aftab/demo/git/commits/commit_new"] = { ex ->
            respond(ex, 200, """{"tree":{"sha":"tree_new"}}""")
        }
        routes["POST /repos/aftab/demo/git/blobs"] = { ex ->
            respond(ex, 201, """{"sha":"blob_123"}""")
        }
        routes["POST /repos/aftab/demo/git/trees"] = { ex ->
            capturedTrees += readBody(ex)
            respond(ex, 201, """{"sha":"tree_final"}""")
        }
        routes["POST /repos/aftab/demo/git/commits"] = { ex ->
            respond(ex, 201, """{"sha":"final_sha_999","html_url":"https://github.com/aftab/demo/commit/final_sha_999"}""")
        }
        routes["PATCH /repos/aftab/demo/git/refs/heads/feat/test"] = { ex ->
            val body = readBody(ex)
            assertTrue("Must never force push", body.contains(""""force":false"""))
            val attempt = patchCount.incrementAndGet()
            if (attempt == 1) {
                respond(ex, 422, """{"message":"Update is not a fast forward"}""")
            } else {
                respond(ex, 200, """{"object":{"sha":"final_sha_999"}}""")
            }
        }

        val res = client.batchCommit(
            config = config,
            repo = repo,
            branch = "feat/test",
            defaultBranch = "main",
            message = "Batch update",
            files = listOf(
                GitHubBatchFile(path = "new.txt", content = "content"),
                GitHubBatchFile(path = "old.txt", delete = true),
            ),
        )
        assertEquals(2, patchCount.get())
        assertEquals(2, refGetCount.get())
        assertTrue(capturedTrees.first().contains(""""sha":null"""))
        assertEquals("final_sha_999", res.commitSha)
    }

    @Test
    fun listTagsParsesNamesAndShas() = runBlocking {
        routes["GET /repos/aftab/demo/tags"] = { ex ->
            respond(
                ex, 200,
                """[{"name":"v0.1.0","commit":{"sha":"1111111"}},{"name":"v0.2.0","commit":{"sha":"2222222"}}]"""
            )
        }
        val tags = client.listTags(config, repo)
        assertEquals(listOf(GitHubTag("v0.1.0", "1111111"), GitHubTag("v0.2.0", "2222222")), tags)
    }

    @Test
    fun deleteBranchRefusesDefaultAndProtectedBranches() = runBlocking {
        routes["GET /repos/aftab/demo"] = { ex ->
            respond(ex, 200, """{"default_branch":"main"}""")
        }
        routes["GET /repos/aftab/demo/branches"] = { ex ->
            respond(ex, 200, """[{"name":"main","protected":true},{"name":"release","protected":true}]""")
        }
        var mainBlocked = false
        try {
            client.deleteBranch(config, repo, "main")
        } catch (_: SecurityException) {
            mainBlocked = true
        }
        assertTrue(mainBlocked)

        var protectedBlocked = false
        try {
            client.deleteBranch(config, repo, "release")
        } catch (_: SecurityException) {
            protectedBlocked = true
        }
        assertTrue(protectedBlocked)
    }

    @Test
    fun mergeBranchHandles201And204And409() = runBlocking {
        val code = AtomicInteger(201)
        routes["POST /repos/aftab/demo/merges"] = { ex ->
            when (code.get()) {
                201 -> respond(ex, 201, """{"sha":"merge_sha_abc"}""")
                204 -> respond(ex, 204, "")
                else -> respond(ex, 409, """{"message":"Merge conflict"}""")
            }
        }
        val r201 = client.mergeBranch(config, repo, "feat/a", "feat/b", "merge")
        assertTrue(r201.merged)
        assertEquals(201, r201.statusCode)
        assertEquals("merge_sha_abc", r201.sha)

        code.set(204)
        val r204 = client.mergeBranch(config, repo, "feat/a", "feat/b")
        assertFalse(r204.merged)
        assertEquals(204, r204.statusCode)

        code.set(409)
        val r409 = client.mergeBranch(config, repo, "feat/a", "feat/b")
        assertFalse(r409.merged)
        assertEquals(409, r409.statusCode)
        assertTrue(r409.message.contains("conflict", ignoreCase = true))
    }
}
