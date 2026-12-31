package me.rerere.rikkahub.agentv2

import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class AgentHooksTest {
    @get:Rule
    val folder = TemporaryFolder()

    private fun json(text: String) = Json.parseToJsonElement(text)

    @Test
    fun `secret in new repo content is blocked`() {
        val args = json("""{"files":[{"path":"a.kt","content":"val k = \"AKIAIOSFODNN7ABCDEFG\""}]}""")
        assertNotNull(AgentHooks.pre("github_batch_commit", args))
    }

    @Test
    fun `removing an old secret is allowed`() {
        val args = json("""{"edits":[{"old_text":"AKIAIOSFODNN7ABCDEFG","new_text":"env"}]}""")
        assertNull(AgentHooks.pre("github_patch_file", args))
    }

    @Test
    fun `no-verify is blocked`() {
        assertNotNull(AgentHooks.pre("shell_exec", json("""{"cmd":"git commit --no-verify -m x"}""")))
        assertNull(AgentHooks.pre("shell_exec", json("""{"cmd":"git commit -m x"}""")))
    }

    @Test
    fun `failed command gets a self-heal note`() {
        assertNotNull(AgentHooks.post("run_terminal", json("{}"), "exit_code=1\nboom"))
        assertNull(AgentHooks.post("run_terminal", json("{}"), "exit_code=0\nok"))
    }

    @Test
    fun `repeating a lesson raises its confidence and survives reload`() {
        val file = File(folder.root, "i.json")
        InstinctStore(file).save("build fails", "run gradle", "global")
        InstinctStore(file).save("Build fails", "run gradle --stacktrace", "global")
        val all = InstinctStore(file).all()
        assertEquals(1, all.size)
        assertEquals("run gradle --stacktrace", all[0].action)
        assertTrue(all[0].confidence > 0.6f)
    }

    @Test
    fun `lessons of another repo are not injected`() {
        val store = InstinctStore(File(folder.root, "j.json"))
        store.save("t", "a", "me/one")
        assertTrue(store.relevant("me/two").isEmpty())
        assertEquals(1, store.forget("t"))
    }
}
