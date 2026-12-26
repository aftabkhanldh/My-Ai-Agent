package me.rerere.rikkahub.data.github

import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class GitHubCoreTest {
    @Test
    fun `branch guard blocks main master trunk and custom default branch`() {
        assertTrue(GitHubBranchGuard.isProtectedBranch("main"))
        assertTrue(GitHubBranchGuard.isProtectedBranch("MASTER"))
        assertTrue(GitHubBranchGuard.isProtectedBranch("trunk"))
        assertTrue(GitHubBranchGuard.isProtectedBranch("develop", repoDefaultBranch = "develop"))
        assertFalse(GitHubBranchGuard.isProtectedBranch("ai-coder/fix-login", repoDefaultBranch = "main"))
    }

    @Test
    fun `branch guard blocks direct commits on protected or invalid branches`() {
        val mainCheck = GitHubBranchGuard.checkCommitAllowed("main", repoDefaultBranch = "main")
        assertTrue(mainCheck is GitHubBranchGuard.CheckResult.Blocked)

        val remoteProtected = GitHubBranchGuard.checkCommitAllowed(
            targetBranch = "release/v1",
            repoDefaultBranch = "main",
            isBranchProtectedOnRemote = true,
        )
        assertTrue(remoteProtected is GitHubBranchGuard.CheckResult.Blocked)

        val badName = GitHubBranchGuard.checkCommitAllowed("bad branch..name")
        assertTrue(badName is GitHubBranchGuard.CheckResult.Blocked)

        val ok = GitHubBranchGuard.checkCommitAllowed("ai-coder/fix-ci-1", repoDefaultBranch = "main")
        assertTrue(ok is GitHubBranchGuard.CheckResult.Allowed)
    }

    @Test
    fun `secret scanner detects leaked tokens without echoing raw value`() {
        val fakePat = "ghp_" + "A1b2C3d4E5f6G7h8I9j0K1l2"
        val findings = GitHubSecretScanner.scanContent("config.env", "GITHUB_TOKEN=$fakePat\n")
        assertEquals(1, findings.size)
        assertEquals("GitHub Token", findings[0].ruleName)
        assertEquals(1, findings[0].lineNumber)
        assertFalse(findings[0].redactedPreview.contains(fakePat))

        val fakeAws = "AKIA" + "IOSFODNN7EXAMPLE"
        val awsFindings = GitHubSecretScanner.scanContent("aws.properties", "key=$fakeAws")
        assertTrue(awsFindings.any { it.ruleName == "AWS Access Key ID" })

        val safeFindings = GitHubSecretScanner.scanContent(
            "README.md",
            """api_key = "your_placeholder_key_here"""",
        )
        assertTrue(safeFindings.isEmpty())
    }

    @Test
    fun `staging store tracks edits creates deletes and computes unified diff stats`() {
        val store = GitHubStagingStore()
        val cid = "conv-1"
        val repo = "aftab/demo"
        val branch = "ai-coder/test"

        val created = store.stageCreate(cid, repo, branch, "src/Hello.kt", "fun main() {\n    println(\"hi\")\n}\n")
        assertEquals(GitHubChangeType.CREATE, created.changeType)
        assertTrue(created.additions >= 3)

        val edited = store.stageEdit(
            conversationId = cid,
            repoFullName = repo,
            branch = branch,
            path = "src/App.kt",
            originalContent = "val x = 1\nval y = 2\n",
            newContent = "val x = 1\nval y = 3\nval z = 4\n",
            baseSha = "sha-app",
        )
        assertEquals(GitHubChangeType.EDIT, edited.changeType)
        assertEquals(2, edited.additions)
        assertEquals(1, edited.deletions)
        assertTrue(edited.unifiedDiff.contains("-val y = 2"))
        assertTrue(edited.unifiedDiff.contains("+val y = 3"))

        // Re-editing keeps original base content and sha
        val reEdited = store.stageEdit(cid, repo, branch, "src/App.kt", "ignored", "val x = 1\nval y = 2\n", "other")
        assertEquals("sha-app", reEdited.baseSha)

        store.stageDelete(cid, repo, branch, "old.txt", "line1\nline2\n", "sha-old")
        val all = store.getChanges(cid, repo, branch)
        assertEquals(3, all.size)

        // Deleting a newly staged file removes it completely from staged changes
        store.stageDelete(cid, repo, branch, "src/Hello.kt", "", null)
        assertEquals(2, store.getChanges(cid, repo, branch).size)
        assertNull(store.getChange(cid, repo, branch, "src/Hello.kt"))

        val totals = store.totalStats(store.getChanges(cid, repo, branch))
        assertTrue(totals.deletions >= 2)
    }

    @Test
    fun `git tree payload sets sha null for deletes and blob sha for edits`() {
        val changes = listOf(
            GitHubStagedChange("a.kt", GitHubChangeType.EDIT, "old", "new", "s1", "", 1, 1),
            GitHubStagedChange("b.kt", GitHubChangeType.DELETE, "old", "", "s2", "", 0, 1),
        )
        val payload = GitHubApiClient.buildGitTreePayload("base-tree", changes, mapOf("a.kt" to "blob-a"))
        assertEquals("base-tree", payload["base_tree"]?.jsonPrimitive?.content)
        val entries = payload["tree"]?.jsonArray!!
        assertEquals(2, entries.size)
        assertEquals("blob-a", entries[0].jsonObject["sha"]?.jsonPrimitive?.content)
        assertEquals(JsonNull, entries[1].jsonObject["sha"])
    }

    @Test
    fun `repo ref parser handles valid and invalid names`() {
        val ref = GitHubRepoRef.parse("aftabkhanldh/My-Ai-Agent")
        assertNotNull(ref)
        assertEquals("aftabkhanldh", ref?.owner)
        assertEquals("My-Ai-Agent", ref?.repo)
        assertNull(GitHubRepoRef.parse("invalid"))
        assertNull(GitHubRepoRef.parse("a/b/c"))
        assertNull(GitHubRepoRef.parse(""))
    }

    @Test
    fun `log prioritizer retains error lines when truncating long logs`() {
        val client = GitHubApiClient(OkHttpClient())
        val lines = (1..300).map { i ->
            if (i == 42) "##[error]Compilation failed in Foo.kt:12" else "info line $i padding padding padding"
        }
        val filtered = client.prioritizeErrorLines(lines.joinToString("\n"), maxChars = 1500)
        assertTrue(filtered.contains("Compilation failed in Foo.kt:12"))
    }
}
