package com.example.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowLeft
import androidx.compose.material.icons.outlined.FavoriteBorder
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.R
import com.example.audio.FeedbackEvent
import com.example.audio.PlinthFeedback
import com.example.audio.SpectrumSnapshot
import com.example.data.GraphicsQuality
import com.example.data.RepeatMode
import com.example.data.Track
import com.example.ui.components.LiveAudioVisualizerSection
import com.example.ui.components.MinimalSkipIcon
import com.example.ui.components.MorphingPlayPauseIcon
import com.example.ui.components.PlinthIcons
import com.example.ui.components.TactileCapsuleButton
import com.example.ui.components.TactileRoundButton
import com.example.ui.components.TurntableDeck
import com.example.ui.theme.DigitalMonoFontFamily
import com.example.ui.theme.RecordColors
import com.example.ui.theme.forRecord
import com.example.ui.theme.LocalAppStrings
import com.example.ui.theme.LocalPlinthColors
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.viewmodel.formatDuration
import kotlinx.coroutines.flow.StateFlow
import kotlin.math.roundToInt

@Composable
fun NowPlayingScreen(
    track: Track,
    isPlaying: Boolean,
    positionMs: Long,
    durationMs: Long,
    volume: Float,
    shuffleEnabled: Boolean,
    repeatMode: RepeatMode,
    isFavorite: Boolean,
    sleepTimerRemainingMs: Long,
    spectrumFlow: StateFlow<SpectrumSnapshot>,
    trackChangeNonce: Int,
    trackChangeDirection: Int,
    hapticsEnabled: Boolean,
    graphicsQuality: GraphicsQuality,
    batterySaverMode: Boolean,
    reducedMotion: Boolean,
    onBack: () -> Unit,
    onTogglePlayPause: () -> Unit,
    onPrevious: () -> Unit,
    onNext: () -> Unit,
    onSeekTo: (Long) -> Unit,
    onScrubDeltaMs: (Long) -> Unit,
    onToggleShuffle: () -> Unit,
    onCycleRepeat: () -> Unit,
    onToggleFavorite: () -> Unit,
    onVolumeChange: (Float) -> Unit,
    onOpenQueue: () -> Unit,
    onOpenEqualizer: () -> Unit,
    onOpenAddToPlaylist: () -> Unit,
    onOpenSettings: () -> Unit,
    modifier: Modifier = Modifier,
    positionMsFlow: StateFlow<Long>? = null,
) {
    val artwork = rememberPlayerArtwork(track)
    val theme = LocalPlinthColors.current
    val fadeMs = if (reducedMotion || batterySaverMode) 0 else 480
    val body by animateColorAsState(artwork.colors.body, tween(fadeMs), label = "recordBody")
    val highlight by animateColorAsState(artwork.colors.highlight, tween(fadeMs), label = "recordHighlight")
    val palette = remember(theme, body, highlight) { theme.forRecord(RecordColors(body, highlight)) }
    val playColors = remember(palette) {
        palette.copy(
            buttonTop = lerp(palette.accent, Color.White, .24f),
            buttonBottom = lerp(palette.accent, Color.Black, .28f),
            buttonPressedTop = lerp(palette.accent, Color.Black, .32f),
            buttonPressedBottom = palette.accent,
            inkPrimary = if (palette.accent.luminance() > .35f) Color(0xFF10131A) else Color.White,
        )
    }
    val strings = LocalAppStrings.current
    var menuExpanded by remember { mutableStateOf(false) }
    var showVolumeStrip by remember { mutableStateOf(false) }

    BackHandler(onBack = onBack)

    val safeDuration = durationMs.coerceAtLeast(1L)
    val fallbackProgress = (positionMs.toFloat() / safeDuration.toFloat()).coerceIn(0f, 1f)

    CompositionLocalProvider(LocalPlinthColors provides palette) {
        Box(modifier = modifier.fillMaxSize().background(palette.canvasBottom)) {
            RecordBackdrop(artwork.backdrop, fadeMs)
            BoxWithConstraints(
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .widthIn(max = 560.dp)
                    .fillMaxSize()
                    .statusBarsPadding()
                    .navigationBarsPadding(),
            ) {
                // Two equal buttons beside the 78dp dial, two 16dp gaps and 24dp side insets.
                val skipWidth = ((maxWidth - 158.dp) / 2f).coerceIn(48.dp, 90.dp)
                val compact = maxHeight < 580.dp
                val column = if (compact) {
                    Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).heightIn(min = 610.dp)
                } else Modifier.fillMaxSize()
                Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = column) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 18.dp, vertical = 5.dp),
                    ) {
                        IconButton(
                            onClick = {
                                PlinthFeedback.trigger(FeedbackEvent.TAP_SUBTLE)
                                onBack()
                            },
                            modifier = Modifier
                                .size(48.dp)
                                .background(palette.capsuleBg.copy(alpha = .52f), CircleShape)
                                .testTag("now_playing_back_button"),
                        ) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowLeft,
                                contentDescription = stringResource(R.string.cd_back),
                                tint = palette.inkPrimary,
                                modifier = Modifier.size(28.dp),
                            )
                        }

                        if (sleepTimerRemainingMs > 0L) {
                            Text(
                                text = strings.timerRemaining(formatDuration(sleepTimerRemainingMs)),
                                style = MaterialTheme.typography.labelMedium.copy(
                                    fontFamily = DigitalMonoFontFamily,
                                    letterSpacing = 1.0.sp,
                                ),
                                color = palette.inkSecondary,
                            )
                        } else {
                            Spacer(modifier = Modifier.width(48.dp))
                        }

                        Box {
                            IconButton(
                                onClick = {
                                    PlinthFeedback.trigger(FeedbackEvent.TAP_SUBTLE)
                                    menuExpanded = true
                                },
                                modifier = Modifier
                                    .size(48.dp)
                                    .background(palette.capsuleBg.copy(alpha = .52f), CircleShape)
                                    .testTag("now_playing_menu_button"),
                            ) {
                                Icon(
                                    imageVector = PlinthIcons.MoreHoriz,
                                    contentDescription = stringResource(R.string.cd_menu),
                                    tint = palette.inkPrimary,
                                    modifier = Modifier.size(24.dp),
                                )
                            }

                            DropdownMenu(
                                expanded = menuExpanded,
                                onDismissRequest = { menuExpanded = false },
                                containerColor = palette.capsuleBg,
                            ) {
                                DropdownMenuItem(
                                    text = { Text(strings.addToPlaylist, color = palette.inkPrimary) },
                                    onClick = {
                                        PlinthFeedback.trigger(FeedbackEvent.CONFIRM)
                                        menuExpanded = false
                                        onOpenAddToPlaylist()
                                    },
                                )
                                DropdownMenuItem(
                                    text = { Text(strings.equalizer, color = palette.inkPrimary) },
                                    onClick = {
                                        PlinthFeedback.trigger(FeedbackEvent.TAP_SUBTLE)
                                        menuExpanded = false
                                        onOpenEqualizer()
                                    },
                                )
                                DropdownMenuItem(
                                    text = { Text(strings.queue, color = palette.inkPrimary) },
                                    onClick = {
                                        PlinthFeedback.trigger(FeedbackEvent.TAP_SUBTLE)
                                        menuExpanded = false
                                        onOpenQueue()
                                    },
                                )
                                DropdownMenuItem(
                                    text = { Text(strings.settings, color = palette.inkPrimary) },
                                    onClick = {
                                        PlinthFeedback.trigger(FeedbackEvent.TAP_SUBTLE)
                                        menuExpanded = false
                                        onOpenSettings()
                                    },
                                )
                            }
                        }
                    }

                    // Top-Down Industrial Turntable Deck (quantized progress updates avoid unnecessary deck recompositions)
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier
                            .fillMaxWidth()
                            .then(if (compact) Modifier.height(236.dp) else Modifier.weight(1f))
                            .padding(horizontal = 9.dp),
                    ) {
                        NowPlayingTurntableSlot(
                            artwork = artwork.label,
                            isPlaying = isPlaying,
                            fallbackProgress = fallbackProgress,
                            positionMsFlow = positionMsFlow,
                            safeDuration = safeDuration,
                            volume = volume,
                            trackChangeNonce = trackChangeNonce,
                            trackChangeDirection = trackChangeDirection,
                            graphicsQuality = graphicsQuality,
                            batterySaverMode = batterySaverMode,
                            reducedMotion = reducedMotion,
                            onTogglePlayPause = onTogglePlayPause,
                            onScrubDeltaMs = onScrubDeltaMs,
                            onVolumeChange = onVolumeChange,
                        )
                    }

                    Spacer(modifier = Modifier.height(6.dp))

                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 28.dp),
                    ) {
                        Text(
                            text = track.title,
                            style = MaterialTheme.typography.headlineSmall.copy(
                                fontWeight = FontWeight.Bold,
                                fontSize = 24.sp,
                                letterSpacing = (-0.3).sp,
                            ),
                            color = palette.inkPrimary,
                            textAlign = TextAlign.Center,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.testTag("now_playing_title"),
                        )
                        Spacer(modifier = Modifier.height(3.dp))
                        Text(
                            text = track.artist,
                            style = MaterialTheme.typography.bodyMedium.copy(
                                fontSize = 15.sp,
                                fontWeight = FontWeight.Medium,
                            ),
                            color = palette.inkSecondary,
                            textAlign = TextAlign.Center,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.testTag("now_playing_artist"),
                        )
                    }

                    Spacer(modifier = Modifier.height(16.dp))

                    LiveAudioVisualizerSection(
                        spectrumFlow = spectrumFlow,
                        isPlaying = isPlaying,
                        positionMs = positionMs,
                        durationMs = durationMs,
                        onSeekTo = onSeekTo,
                        onOpenEqualizer = onOpenEqualizer,
                        positionMsFlow = positionMsFlow,
                    )

                    Spacer(modifier = Modifier.height(10.dp))

                    // Optional collapsible tactile hardware volume slider
                    AnimatedVisibility(
                        visible = showVolumeStrip,
                        enter = fadeIn(),
                        exit = fadeOut(),
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 32.dp, vertical = 4.dp)
                                .clip(RoundedCornerShape(18.dp))
                                .background(palette.capsuleBg.copy(alpha = 0.85f))
                                .border(1.dp, palette.hairline, RoundedCornerShape(18.dp))
                                .padding(horizontal = 14.dp, vertical = 2.dp),
                        ) {
                            Icon(
                                imageVector = PlinthIcons.VolumeUp,
                                contentDescription = strings.volume,
                                tint = palette.inkSecondary,
                                modifier = Modifier.size(18.dp),
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Slider(
                                value = volume,
                                onValueChange = { next ->
                                    val stepBefore = (volume * 20f).roundToInt()
                                    val stepAfter = (next * 20f).roundToInt()
                                    if (stepBefore != stepAfter) {
                                        PlinthFeedback.triggerSliderDetent(stepAfter == 0 || stepAfter == 10 || stepAfter == 20)
                                    }
                                    onVolumeChange(next)
                                },
                                colors = SliderDefaults.colors(
                                    thumbColor = palette.inkPrimary,
                                    activeTrackColor = palette.inkPrimary,
                                    inactiveTrackColor = palette.hairline,
                                ),
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("volume_slider"),
                            )
                        }
                    }

                    // Primary 3D Physical Hardware Transport Row
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterHorizontally),
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 24.dp),
                    ) {
                        // Left Capsule Switch: Previous Track
                        TactileCapsuleButton(
                            onClick = onPrevious,
                            contentDescription = stringResource(R.string.cd_previous),
                            cornerRadius = 26.dp,
                            hapticsEnabled = hapticsEnabled,
                            feedbackEvent = FeedbackEvent.SKIP_METALLIC,
                            modifier = Modifier
                                .width(skipWidth)
                                .height(52.dp)
                                .testTag("btn_previous"),
                        ) {
                            MinimalSkipIcon(
                                isNext = false,
                                tint = palette.inkPrimary,
                                modifier = Modifier
                                    .size(18.dp)
                                    .testTag("icon_previous"),
                            )
                        }

                        CompositionLocalProvider(LocalPlinthColors provides playColors) {
                            TactileRoundButton(
                                onClick = onTogglePlayPause,
                                contentDescription = stringResource(if (isPlaying) R.string.cd_pause else R.string.cd_play),
                                size = 78.dp,
                                hapticsEnabled = hapticsEnabled,
                                active = isPlaying,
                                feedbackEvent = FeedbackEvent.PLAY_PAUSE,
                                modifier = Modifier.testTag("btn_play_pause"),
                            ) {
                                MorphingPlayPauseIcon(
                                    isPlaying = isPlaying,
                                    tint = playColors.inkPrimary,
                                    modifier = Modifier.size(26.dp),
                                )
                            }
                        }

                        // Right Capsule Switch: Next Track
                        TactileCapsuleButton(
                            onClick = onNext,
                            contentDescription = stringResource(R.string.cd_next),
                            cornerRadius = 26.dp,
                            hapticsEnabled = hapticsEnabled,
                            feedbackEvent = FeedbackEvent.SKIP_METALLIC,
                            modifier = Modifier
                                .width(skipWidth)
                                .height(52.dp)
                                .testTag("btn_next"),
                        ) {
                            MinimalSkipIcon(
                                isNext = true,
                                tint = palette.inkPrimary,
                                modifier = Modifier
                                    .size(18.dp)
                                    .testTag("icon_next"),
                            )
                        }
                    }

                    Spacer(modifier = Modifier.height(10.dp))

                    // Secondary Minimal Controls Row (Shuffle, Favorite, Volume, Queue, Repeat — all 48dp targets)
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceEvenly,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 24.dp, vertical = 6.dp),
                    ) {
                        IconButton(
                            onClick = {
                                PlinthFeedback.trigger(FeedbackEvent.TOGGLE_STATE)
                                onToggleShuffle()
                            },
                            modifier = Modifier
                                .size(48.dp)
                                .testTag("btn_shuffle"),
                        ) {
                            Icon(
                                imageVector = PlinthIcons.Shuffle,
                                contentDescription = stringResource(R.string.cd_shuffle),
                                tint = if (shuffleEnabled) palette.inkPrimary else palette.inkMuted,
                                modifier = Modifier.size(21.dp),
                            )
                        }

                        IconButton(
                            onClick = {
                                PlinthFeedback.trigger(FeedbackEvent.TOGGLE_STATE)
                                onToggleFavorite()
                            },
                            modifier = Modifier
                                .size(48.dp)
                                .testTag("btn_favorite"),
                        ) {
                            Icon(
                                imageVector = if (isFavorite) Icons.Rounded.Favorite else Icons.Outlined.FavoriteBorder,
                                contentDescription = stringResource(R.string.cd_favorite),
                                tint = if (isFavorite) palette.favoriteRed else palette.inkMuted,
                                modifier = Modifier.size(21.dp),
                            )
                        }

                        IconButton(
                            onClick = {
                                PlinthFeedback.trigger(FeedbackEvent.TAP_SUBTLE)
                                showVolumeStrip = !showVolumeStrip
                            },
                            modifier = Modifier
                                .size(48.dp)
                                .testTag("btn_volume"),
                        ) {
                            Icon(
                                imageVector = PlinthIcons.VolumeUp,
                                contentDescription = stringResource(R.string.cd_volume),
                                tint = if (showVolumeStrip) palette.inkPrimary else palette.inkMuted,
                                modifier = Modifier.size(21.dp),
                            )
                        }

                        IconButton(
                            onClick = {
                                PlinthFeedback.trigger(FeedbackEvent.TAP_SUBTLE)
                                onOpenQueue()
                            },
                            modifier = Modifier
                                .size(48.dp)
                                .testTag("btn_queue"),
                        ) {
                            Icon(
                                imageVector = PlinthIcons.QueueMusic,
                                contentDescription = stringResource(R.string.cd_queue),
                                tint = palette.inkMuted,
                                modifier = Modifier.size(22.dp),
                            )
                        }

                        IconButton(
                            onClick = {
                                PlinthFeedback.trigger(FeedbackEvent.TOGGLE_STATE)
                                onCycleRepeat()
                            },
                            modifier = Modifier
                                .size(48.dp)
                                .testTag("btn_repeat"),
                        ) {
                            Icon(
                                imageVector = if (repeatMode == RepeatMode.ONE) PlinthIcons.RepeatOne else PlinthIcons.Repeat,
                                contentDescription = stringResource(R.string.cd_repeat),
                                tint = if (repeatMode != RepeatMode.OFF) palette.inkPrimary else palette.inkMuted,
                                modifier = Modifier.size(21.dp),
                            )
                        }
                    }

                    Spacer(modifier = Modifier.height(6.dp))
                }
            }
        }
    }
}

@Composable
private fun NowPlayingTurntableSlot(
    artwork: ImageBitmap?,
    isPlaying: Boolean,
    fallbackProgress: Float,
    positionMsFlow: StateFlow<Long>?,
    safeDuration: Long,
    volume: Float,
    trackChangeNonce: Int,
    trackChangeDirection: Int,
    graphicsQuality: GraphicsQuality,
    batterySaverMode: Boolean,
    reducedMotion: Boolean,
    onTogglePlayPause: () -> Unit,
    onScrubDeltaMs: (Long) -> Unit,
    onVolumeChange: (Float) -> Unit,
) {
    val livePos = positionMsFlow?.collectAsStateWithLifecycle()?.value
    val quantizedProgress = if (livePos != null) {
        val raw = (livePos.toFloat() / safeDuration.toFloat()).coerceIn(0f, 1f)
        (raw * 400f).roundToInt() / 400f
    } else {
        fallbackProgress
    }
    TurntableDeck(
        artwork = artwork,
        isPlaying = isPlaying,
        progressFraction = quantizedProgress,
        volume = volume,
        trackChangeNonce = trackChangeNonce,
        trackChangeDirection = trackChangeDirection,
        graphicsQuality = graphicsQuality,
        batterySaverMode = batterySaverMode,
        reducedMotion = reducedMotion,
        onTogglePlayPause = onTogglePlayPause,
        onScrubDeltaMs = onScrubDeltaMs,
        onVolumeChange = onVolumeChange,
        modifier = Modifier.fillMaxSize(),
    )
}
