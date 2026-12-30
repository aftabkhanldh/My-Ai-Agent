package me.rerere.rikkahub.data.datastore

import me.rerere.rikkahub.data.model.Assistant
import me.rerere.rikkahub.data.model.Avatar
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.uuid.Uuid

class Phase7BrandingMigrationTest {

    @Test
    fun `fresh defaults contain single RUAK AGENT assistant and Aftab Khan profile`() {
        assertEquals(1, DEFAULT_ASSISTANTS.size)
        val ruak = DEFAULT_ASSISTANTS.single()
        assertEquals(DEFAULT_ASSISTANT_ID, ruak.id)
        assertEquals(RUAK_AGENT_NAME, ruak.name)
        assertEquals(Avatar.Image(RUAK_LOGO_AVATAR_URI), ruak.avatar)
        assertTrue(ruak.useAssistantAvatar)
        assertTrue(ruak.systemPrompt.contains("RUAK AGENT"))
        assertTrue(ruak.systemPrompt.contains("GitHub"))

        val display = DisplaySetting()
        assertEquals(DEFAULT_USER_NICKNAME, display.userNickname)
        assertEquals(Avatar.Image(DEFAULT_USER_AVATAR_URI), display.userAvatar)
    }

    @Test
    fun `untouched blank primary assistant upgrades while keeping chosen model`() {
        val chosenModel = Uuid.random()
        val legacyPrimary = Assistant(
            id = DEFAULT_ASSISTANT_ID,
            name = "",
            avatar = Avatar.Dummy,
            systemPrompt = "",
            chatModelId = chosenModel,
        )
        val legacySecondary = Assistant(
            id = LEGACY_BLANK_ASSISTANT_ID,
            name = "",
            avatar = Avatar.Dummy,
            systemPrompt = LEGACY_BLANK_ASSISTANT_PROMPT,
        )

        val migrated = migrateLegacyAssistants(listOf(legacyPrimary, legacySecondary))

        assertEquals(1, migrated.size)
        val upgraded = migrated.single()
        assertEquals(DEFAULT_ASSISTANT_ID, upgraded.id)
        assertEquals(RUAK_AGENT_NAME, upgraded.name)
        assertEquals(Avatar.Image(RUAK_LOGO_AVATAR_URI), upgraded.avatar)
        assertEquals(chosenModel, upgraded.chatModelId)
    }

    @Test
    fun `user edited legacy assistant is never deleted or overwritten`() {
        val editedPrimary = Assistant(
            id = DEFAULT_ASSISTANT_ID,
            name = "My Custom Bot",
            avatar = Avatar.Dummy,
            systemPrompt = "",
        )
        val editedLegacy = Assistant(
            id = LEGACY_BLANK_ASSISTANT_ID,
            name = "",
            avatar = Avatar.Dummy,
            systemPrompt = "Always answer in Punjabi.",
        )

        val input = listOf(editedPrimary, editedLegacy)
        val migrated = migrateLegacyAssistants(input)

        assertSame(input, migrated)
        assertEquals(2, migrated.size)
        assertEquals("My Custom Bot", migrated[0].name)
        assertEquals("Always answer in Punjabi.", migrated[1].systemPrompt)
    }

    @Test
    fun `normalization fills blank user nickname and dummy avatar without overwriting custom values`() {
        val blankProfile = Settings(
            displaySetting = DisplaySetting(
                userNickname = "   ",
                userAvatar = Avatar.Dummy,
            )
        ).normalized()
        assertEquals(DEFAULT_USER_NICKNAME, blankProfile.displaySetting.userNickname)
        assertEquals(Avatar.Image(DEFAULT_USER_AVATAR_URI), blankProfile.displaySetting.userAvatar)

        val customAvatar = Avatar.Image("file:///custom/me.png")
        val customProfile = Settings(
            displaySetting = DisplaySetting(
                userNickname = "Custom Name",
                userAvatar = customAvatar,
            )
        ).normalized()
        assertEquals("Custom Name", customProfile.displaySetting.userNickname)
        assertEquals(customAvatar, customProfile.displaySetting.userAvatar)
    }

    @Test
    fun `normalization keeps list identity when assistants need no migration`() {
        val initial = Settings().normalized()
        assertSame(initial.assistants, migrateLegacyAssistants(initial.assistants))
        val after = initial.copy(titlePrompt = "updated").normalized()
        assertEquals(initial.assistants, after.assistants)
    }
}
