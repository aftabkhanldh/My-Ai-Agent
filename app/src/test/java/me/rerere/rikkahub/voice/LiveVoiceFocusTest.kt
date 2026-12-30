package me.rerere.rikkahub.voice

import android.media.AudioManager
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LiveVoiceFocusTest {
    @Test
    fun transientAndDuckFocusChangesNeverSelfPauseLiveMode() {
        assertFalse(
            LiveVoiceEngine.shouldPauseForAudioFocusChange(
                change = AudioManager.AUDIOFOCUS_LOSS_TRANSIENT,
                nowElapsedMs = 10_000L,
                ignoreFocusLossUntilMs = 0L,
                currentState = LiveState.LISTENING,
            )
        )
        assertFalse(
            LiveVoiceEngine.shouldPauseForAudioFocusChange(
                change = AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK,
                nowElapsedMs = 10_000L,
                ignoreFocusLossUntilMs = 0L,
                currentState = LiveState.SPEAKING,
            )
        )
    }

    @Test
    fun permanentLossIgnoredDuringSelfAudioGraceWindowThenPausesAfterward() {
        assertFalse(
            LiveVoiceEngine.shouldPauseForAudioFocusChange(
                change = AudioManager.AUDIOFOCUS_LOSS,
                nowElapsedMs = 1_500L,
                ignoreFocusLossUntilMs = 1_800L,
                currentState = LiveState.LISTENING,
            )
        )
        assertTrue(
            LiveVoiceEngine.shouldPauseForAudioFocusChange(
                change = AudioManager.AUDIOFOCUS_LOSS,
                nowElapsedMs = 1_800L,
                ignoreFocusLossUntilMs = 1_800L,
                currentState = LiveState.LISTENING,
            )
        )
    }

    @Test
    fun ignoresFocusChangesWhenAlreadyOffOrPaused() {
        assertFalse(
            LiveVoiceEngine.shouldPauseForAudioFocusChange(
                change = AudioManager.AUDIOFOCUS_LOSS,
                nowElapsedMs = 50_000L,
                ignoreFocusLossUntilMs = 0L,
                currentState = LiveState.OFF,
            )
        )
        assertFalse(
            LiveVoiceEngine.shouldPauseForAudioFocusChange(
                change = AudioManager.AUDIOFOCUS_LOSS,
                nowElapsedMs = 50_000L,
                ignoreFocusLossUntilMs = 0L,
                currentState = LiveState.PAUSED,
            )
        )
    }
}
