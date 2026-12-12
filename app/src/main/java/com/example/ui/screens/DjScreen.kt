package com.example.ui.screens

import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.audio.SpectrumSnapshot
import com.example.audio.dj.DjState
import com.example.data.GraphicsQuality
import com.example.data.Track
import com.example.data.UserPreferences
import com.example.ui.components.DjVisualizer
import com.example.ui.components.MinimalSkipIcon
import com.example.ui.components.MorphingPlayPauseIcon
import com.example.ui.theme.LocalAppStrings
import com.example.ui.theme.LocalPlinthColors
import kotlinx.coroutines.flow.StateFlow

@Composable
fun DjScreen(
    state: DjState,
    starting: Boolean,
    canMix: Boolean,
    playing: Boolean,
    current: Track?,
    incoming: Track?,
    spectrum: StateFlow<SpectrumSnapshot>,
    blend: StateFlow<Float>,
    preferences: UserPreferences,
    onPlayPause: () -> Unit,
    onStop: () -> Unit,
    onNext: () -> Unit,
    onImport: () -> Unit,
    demos: Boolean = false,
) {
    val colors = LocalPlinthColors.current
    val secondary = androidx.compose.ui.graphics.lerp(colors.inkSecondary, colors.inkPrimary, 0.18f)
    val strings = LocalAppStrings.current
    val active = state.active
    val running = active && playing
    val lowPower = preferences.batterySaverMode || preferences.graphicsQuality == GraphicsQuality.LOW
    val motionOff = preferences.reducedMotion
    val fade = blend.collectAsStateWithLifecycle()
    val titleTrack by remember(current, incoming) {
        derivedStateOf { if (incoming != null && fade.value >= 0.5f) incoming else current }
    }
    val visual: @Composable () -> Unit = {
        DjVisualizer(
            track = current, incoming = incoming, playing = running,
            reducedMotion = motionOff, lowPower = lowPower, spectrum = spectrum, blend = blend,
            modifier = Modifier.sizeIn(maxWidth = 480.dp, maxHeight = 480.dp).aspectRatio(1f),
        )
    }
    val controls: @Composable (Boolean) -> Unit = { compact ->
        Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.fillMaxWidth()) {
            Crossfade(titleTrack, animationSpec = tween(if (motionOff) 0 else 260), label = "djMetadata") { track ->
                Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.fillMaxWidth()) {
                    Text(
                        text = when {
                            starting -> strings.djPreparing
                            active && track != null -> track.title
                            else -> strings.djStart
                        },
                        color = colors.inkPrimary,
                        style = if (compact) MaterialTheme.typography.headlineSmall else MaterialTheme.typography.headlineMedium,
                        maxLines = 1, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center,
                    )
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = when {
                            starting -> if (demos) strings.djDemo else strings.djHint
                            active -> track?.artist.orEmpty()
                            state.failed -> strings.djFailed
                            !canMix -> strings.djNeedMusic
                            demos -> strings.djDemo
                            else -> strings.djHint
                        },
                        color = secondary, style = MaterialTheme.typography.bodyLarge,
                        textAlign = TextAlign.Center, maxLines = 2, overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            Spacer(Modifier.height(if (compact) 14.dp else 30.dp))
            if (canMix || active || starting) {
                DjTransport(active, running, starting, preferences.hapticsEnabled, compact, onPlayPause, onStop, onNext)
            } else {
                TextButton(onClick = onImport, modifier = Modifier.testTag("dj_import")) { Text(strings.importAudio) }
            }
        }
    }

    BoxWithConstraints(Modifier.fillMaxSize().padding(horizontal = 22.dp).testTag("dj_screen")) {
        val wide = maxWidth > maxHeight && maxWidth > 460.dp
        val compact = maxHeight < 510.dp
        Column(Modifier.fillMaxSize()) {
            Row(
                modifier = Modifier.fillMaxWidth().height(if (compact) 44.dp else 70.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(strings.dj, style = MaterialTheme.typography.headlineMedium, color = colors.inkPrimary)
                if (demos && canMix && !starting && !active) {
                    TextButton(onClick = onImport, modifier = Modifier.testTag("dj_import")) { Text(strings.importAudio) }
                } else if (active) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                        Box(Modifier.size(7.dp).background(if (running) Color(0xFF00B699) else colors.inkMuted, CircleShape))
                        Text(
                            when {
                                !running -> strings.djPaused
                                incoming != null -> strings.djMixing
                                else -> strings.djPlaying
                            },
                            style = MaterialTheme.typography.labelLarge, color = secondary,
                            modifier = Modifier.testTag("dj_status"),
                        )
                    }
                }
            }
            if (wide) {
                Row(Modifier.weight(1f).padding(bottom = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.weight(1f), contentAlignment = Alignment.Center) { visual() }
                    Box(Modifier.weight(1f), contentAlignment = Alignment.Center) { controls(true) }
                }
            } else {
                Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) { visual() }
                Spacer(Modifier.height(if (compact) 8.dp else 20.dp))
                controls(compact)
                Spacer(Modifier.height(if (compact) 16.dp else (this@BoxWithConstraints.maxHeight * 0.07f).coerceAtMost(72.dp)))
            }
        }
    }
}

@Composable
private fun DjTransport(
    active: Boolean, playing: Boolean, starting: Boolean, haptics: Boolean, compact: Boolean,
    onPlayPause: () -> Unit, onStop: () -> Unit, onNext: () -> Unit,
) {
    val strings = LocalAppStrings.current
    val colors = LocalPlinthColors.current
    val feedback = LocalHapticFeedback.current
    fun Modifier.action(label: String, tag: String, onTap: () -> Unit) =
        testTag(tag).semantics { contentDescription = label }.clip(CircleShape).clickable(role = Role.Button) {
            if (haptics) feedback.performHapticFeedback(HapticFeedbackType.LongPress)
            onTap()
        }
    val side = Modifier.size(54.dp).background(colors.capsuleBg.copy(alpha = 0.66f), CircleShape)
        .border(1.dp, colors.hairline, CircleShape)
    val mainSize = if (compact) 76.dp else 92.dp
    val ring = Brush.sweepGradient(listOf(Color(0xFF6C60F5), Color(0xFF03BFBB), Color(0xFFC6ADFF), Color(0xFF6C60F5)))
    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(if (compact) 12.dp else 24.dp),
        ) {
            if (active || starting) {
                Box(side.action(strings.djStop, "dj_stop", onStop), contentAlignment = Alignment.Center) {
                    Box(Modifier.size(15.dp).background(colors.inkPrimary, RoundedCornerShape(4.dp)))
                }
            }
            val label = if (!active) strings.djStart else if (playing) strings.pause else strings.play
            Box(
                modifier = Modifier.size(mainSize).border(2.dp, ring, CircleShape)
                    .then(if (starting) Modifier else Modifier.action(label, "dj_play", onPlayPause))
                    .padding(6.dp).background(colors.inkPrimary, CircleShape),
                contentAlignment = Alignment.Center,
            ) {
                if (starting) {
                    CircularProgressIndicator(Modifier.size(24.dp), color = colors.canvasTop, strokeWidth = 2.dp)
                } else {
                    MorphingPlayPauseIcon(playing, colors.canvasTop, Modifier.size(34.dp))
                }
            }
            if (active && !starting) {
                Box(side.action(strings.djNext, "dj_next", onNext), contentAlignment = Alignment.Center) {
                    MinimalSkipIcon(true, colors.inkPrimary, Modifier.size(28.dp))
                }
            } else if (starting) {
                Spacer(Modifier.size(54.dp))
            }
        }
    }
}
