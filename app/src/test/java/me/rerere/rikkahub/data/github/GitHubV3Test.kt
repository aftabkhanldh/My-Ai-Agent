package me.rerere.rikkahub.data.github

import me.rerere.rikkahub.ui.components.nav.RuakTab
import me.rerere.rikkahub.ui.pages.setting.components.OpenAICompatUrlHelper
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class GitHubV3Test {
    @Test
    fun stagingStoreCarryOverMovesEditsAcrossBranches() {
        val store = GitHubStagingStore()
        store.stageCreate("conv-1", "aftabkhanldh/AR11", "feat/a", "src/Player.kt", "class Player")
        store.stageEdit("conv-1", "aftabkhanldh/AR11", "feat/a", "README.md", "old", "new", "sha1")

        val moved = store.carryOver("conv-1", "aftabkhanldh/AR11", "feat/a", "feat/b")
        assertEquals(2, moved)
        assertTrue(store.getChanges("conv-1", "aftabkhanldh/AR11", "feat/a").isEmpty())
        assertEquals(
            listOf("README.md", "src/Player.kt"),
            store.getChanges("conv-1", "aftabkhanldh/AR11", "feat/b").map { it.path },
        )
    }

    @Test
    fun openAICompatUrlHelperNormalizesAndParsesModels() {
        assertEquals("http://192.168.1.5:11434/v1/models", OpenAICompatUrlHelper.modelsUrl("http://192.168.1.5:11434/v1/"))
        assertEquals(
            "https://api.example.com/v1/chat/completions",
            OpenAICompatUrlHelper.chatUrl("https://api.example.com/v1/", ""),
        )
        assertEquals(
            "https://api.example.com/v1/custom/chat",
            OpenAICompatUrlHelper.chatUrl("https://api.example.com/v1", "custom/chat"),
        )

        val openAiJson = """{"object":"list","data":[{"id":"llama3.2"},{"id":"qwen/qwen3.8-max:free"},{"id":"llama3.2"}]}"""
        assertEquals(
            listOf("llama3.2", "qwen/qwen3.8-max:free"),
            OpenAICompatUrlHelper.parseModelIds(openAiJson),
        )
        val arrayJson = """[{"name":"phi-4"},{"id":"gemma-3"}]"""
        assertEquals(
            listOf("phi-4", "gemma-3"),
            OpenAICompatUrlHelper.parseModelIds(arrayJson),
        )
    }

    @Test
    fun ruakBottomBarIncludesFiveTabsWithAntigravity() {
        val labels = RuakTab.entries.map { it.label }
        assertEquals(listOf("Chat", "GitHub", "Antigravity", "Agents", "Settings"), labels)
    }
}
