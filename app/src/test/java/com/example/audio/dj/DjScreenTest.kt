package com.example.audio.dj

import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.example.audio.SpectrumSnapshot
import com.example.data.Track
import com.example.data.UserPreferences
import com.example.ui.i18n.AppLanguage
import com.example.ui.screens.DjScreen
import com.example.ui.theme.PlinthTheme
import com.example.ui.theme.ThemeMode
import com.example.viewmodel.djPool
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class DjScreenTest {
    @get:Rule val compose = createComposeRule()
    private val a = Track("a", "باران", "هنرمند", "A", 140_000, "file:///a.wav")
    private val b = a.copy(id = "b", title = "دریا", contentUri = "content://media/audio/2")

    @Test fun prefersPersonalFilesAndRemovesDuplicateUris() {
        val demo = a.copy(id = "demo", isBuiltIn = true, contentUri = "file:///demo.wav")
        assertEquals(listOf(a, b), listOf(demo, a, b, b.copy(id = "copy")).djPool())
        assertEquals(listOf(demo), listOf(demo).djPool())
        assertEquals(listOf(a), listOf(a, demo).djPool())
    }

    @Test fun persianTransportFollowsActualBlend() {
        RuntimeEnvironment.setQualifiers("w360dp-h620dp-mdpi")
        val fade = MutableStateFlow(0f)
        val spectrum = MutableStateFlow(SpectrumSnapshot())
        val state = mutableStateOf(DjState(active = true, currentId = "a"))
        val calls = mutableListOf<String>()
        compose.setContent {
            PlinthTheme(ThemeMode.DARK, AppLanguage.FA) {
                DjScreen(
                    state.value, starting = false, canMix = true, playing = true, current = a,
                    incoming = if (state.value.incomingId != null) b else null,
                    spectrum = spectrum, blend = fade, preferences = UserPreferences(reducedMotion = true, hapticsEnabled = false),
                    onPlayPause = { calls.add("pause") }, onStop = { calls.add("stop") },
                    onNext = { calls.add("next"); state.value = state.value.copy(incomingId = "b") },
                    onImport = {},
                )
            }
        }
        compose.onNodeWithText(a.title).assertIsDisplayed()
        compose.onNodeWithContentDescription("میکس آهنگ بعدی").performClick()
        compose.runOnIdle { fade.value = 0.65f }
        compose.onNodeWithText(b.title).assertIsDisplayed()
        compose.onNodeWithTag("dj_play").performClick()
        compose.onNodeWithContentDescription("پایان میکس").performClick()
        assertEquals(listOf("next", "pause", "stop"), calls)
    }
}
