package com.example.ui.components

import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.absoluteOffset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.AbsoluteAlignment
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.example.R
import com.example.audio.FeedbackEvent
import com.example.audio.PlinthFeedback
import com.example.data.GraphicsQuality
import com.example.ui.theme.LocalPlinthColors
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.hypot
import kotlin.math.roundToInt

/** Keep the animated disc and arm independent of the stationary lighting and machined chassis. */
@Composable
fun TurntableDeck(
    artwork: ImageBitmap?,
    isPlaying: Boolean,
    progressFraction: Float,
    volume: Float,
    trackChangeNonce: Int,
    trackChangeDirection: Int,
    graphicsQuality: GraphicsQuality,
    batterySaverMode: Boolean,
    reducedMotion: Boolean,
    onTogglePlayPause: () -> Unit,
    onScrubDeltaMs: (Long) -> Unit,
    onVolumeChange: (Float) -> Unit,
    modifier: Modifier = Modifier,
) {
    val palette = LocalPlinthColors.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val cdTurntableText = stringResource(R.string.cd_turntable)
    val cdPlayPause = if (isPlaying) stringResource(R.string.cd_pause) else stringResource(R.string.cd_play)
    val cdVolume = stringResource(R.string.cd_volume)

    val latestOnTogglePlay by rememberUpdatedState(onTogglePlayPause)
    val latestOnScrubDeltaMs by rememberUpdatedState(onScrubDeltaMs)
    val latestOnVolumeChange by rememberUpdatedState(onVolumeChange)
    val latestVolume by rememberUpdatedState(volume)

    var discAngleDeg by remember { mutableFloatStateOf(0f) }
    var isScrubbingVinyl by remember { mutableStateOf(false) }
    var swapSweepBoost by remember { mutableFloatStateOf(0f) }
    var lastHandledNonce by remember { mutableIntStateOf(trackChangeNonce) }
    var lastDetentDeg by remember { mutableFloatStateOf(0f) }

    val leftInteraction = remember { MutableInteractionSource() }
    val rightInteraction = remember { MutableInteractionSource() }
    val leftKnobPressed by leftInteraction.collectIsPressedAsState()
    val rightKnobPressed by rightInteraction.collectIsPressedAsState()

    // Subtle tonearm lift & return cue when skipping tracks
    LaunchedEffect(trackChangeNonce) {
        if (trackChangeNonce != lastHandledNonce) {
            lastHandledNonce = trackChangeNonce
            swapSweepBoost = if (trackChangeDirection >= 0) 1f else -1f
            kotlinx.coroutines.delay(240L)
            swapSweepBoost = 0f
        }
    }

    // 33⅓ RPM = 200 degrees/second. Pauses automatically when lifecycle leaves RESUMED while audio continues.
    LaunchedEffect(isPlaying, isScrubbingVinyl, batterySaverMode, reducedMotion, lifecycleOwner) {
        if (!isPlaying || isScrubbingVinyl) return@LaunchedEffect
        lifecycleOwner.lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            var lastNs = 0L
            while (true) {
                withFrameNanos { now ->
                    if (lastNs != 0L) {
                        val dt = ((now - lastNs) / 1_000_000_000f).coerceIn(0f, 0.05f)
                        val degPerSec = when {
                            reducedMotion -> 36f
                            batterySaverMode -> 140f
                            else -> 200f
                        }
                        discAngleDeg = (discAngleDeg + degPerSec * dt) % 360f
                    }
                    lastNs = now
                }
            }
        }
    }

    val targetArmAngleDeg = remember(progressFraction, swapSweepBoost) {
        val baseAngle = TurntableGeometrySpec.computeGrooveAngleDeg(progressFraction)
        if (abs(swapSweepBoost) > 0.5f) {
            baseAngle - 2.2f
        } else {
            baseAngle
        }
    }

    val armSweepDeg by animateFloatAsState(
        targetValue = targetArmAngleDeg,
        animationSpec = if (reducedMotion) {
            tween(durationMillis = 160)
        } else {
            spring(dampingRatio = 0.78f, stiffness = Spring.StiffnessMediumLow)
        },
        label = "tonearmSweep",
    )

    val isTonearmLifted = abs(swapSweepBoost) > 0.5f || (!isPlaying && !isScrubbingVinyl)
    val liftFraction by animateFloatAsState(
        targetValue = if (isTonearmLifted) 1f else 0f,
        animationSpec = tween(durationMillis = if (reducedMotion) 120 else 240),
        label = "tonearmLift",
    )

    val leftKnobScale by animateFloatAsState(
        targetValue = if (leftKnobPressed) 0.93f else 1f,
        animationSpec = spring(dampingRatio = 0.65f, stiffness = Spring.StiffnessMedium),
        label = "leftKnobScale",
    )
    val rightKnobScale by animateFloatAsState(
        targetValue = if (rightKnobPressed) 0.93f else 1f,
        animationSpec = spring(dampingRatio = 0.65f, stiffness = Spring.StiffnessMedium),
        label = "rightKnobScale",
    )

    val detailed = !batterySaverMode && graphicsQuality != GraphicsQuality.LOW

    BoxWithConstraints(
        contentAlignment = Alignment.Center,
        modifier = modifier
            .testTag("turntable_deck")
            .semantics { contentDescription = cdTurntableText },
    ) {
        val sideDp = minOf(maxWidth, maxHeight)

        val vinylBoxDp = sideDp * TurntableGeometrySpec.VINYL_ASSET_BOX_RATIO
        val vinylTopLeftX = sideDp * TurntableGeometrySpec.PLATTER_CX - vinylBoxDp / 2f
        val vinylTopLeftY = sideDp * TurntableGeometrySpec.PLATTER_CY - vinylBoxDp / 2f
        val labelDiaDp = sideDp * TurntableGeometrySpec.LABEL_TO_DECK_RATIO

        val leftKnobTapSize = maxOf(48.dp, sideDp * (TurntableGeometrySpec.LEFT_KNOB_R * 2.2f))
        val rightKnobTapSize = maxOf(48.dp, sideDp * (TurntableGeometrySpec.RIGHT_KNOB_R * 2.2f))

        Box(
            modifier = Modifier
                .size(sideDp)
                // Tap vinyl disc to toggle Play / Pause
                .pointerInput(Unit) {
                    detectTapGestures { offset ->
                        val side = minOf(size.width, size.height).toFloat().coerceAtLeast(1f)
                        val cx = side * TurntableGeometrySpec.PLATTER_CX
                        val cy = side * TurntableGeometrySpec.PLATTER_CY
                        val vinylR = side * TurntableGeometrySpec.VINYL_RADIUS_RATIO
                        if (hypot(offset.x - cx, offset.y - cy) <= vinylR * 1.04f) {
                            PlinthFeedback.trigger(FeedbackEvent.PLAY_PAUSE)
                            latestOnTogglePlay()
                        }
                    }
                }
                // Smooth rotational vinyl scratching
                .pointerInput(Unit) {
                    var lastTouchAngle = 0f
                    detectDragGestures(
                        onDragStart = { start ->
                            val side = minOf(size.width, size.height).toFloat().coerceAtLeast(1f)
                            val cx = side * TurntableGeometrySpec.PLATTER_CX
                            val cy = side * TurntableGeometrySpec.PLATTER_CY
                            val vinylR = side * TurntableGeometrySpec.VINYL_RADIUS_RATIO
                            if (hypot(start.x - cx, start.y - cy) <= vinylR * 1.06f) {
                                isScrubbingVinyl = true
                                lastTouchAngle = atan2(start.y - cy, start.x - cx)
                                lastDetentDeg = discAngleDeg
                            }
                        },
                        onDrag = { change, _ ->
                            if (!isScrubbingVinyl) return@detectDragGestures
                            change.consume()
                            val side = minOf(size.width, size.height).toFloat().coerceAtLeast(1f)
                            val cx = side * TurntableGeometrySpec.PLATTER_CX
                            val cy = side * TurntableGeometrySpec.PLATTER_CY
                            val angle = atan2(change.position.y - cy, change.position.x - cx)
                            var delta = angle - lastTouchAngle
                            if (delta > PI.toFloat()) delta -= (2.0 * PI).toFloat()
                            if (delta < -PI.toFloat()) delta += (2.0 * PI).toFloat()
                            lastTouchAngle = angle

                            val deltaDeg = Math.toDegrees(delta.toDouble()).toFloat()
                            discAngleDeg = (discAngleDeg + deltaDeg) % 360f
                            if (abs(discAngleDeg - lastDetentDeg) >= 24f) {
                                lastDetentDeg = discAngleDeg
                                PlinthFeedback.triggerSliderDetent(isMajorNotch = false)
                            }
                            val deltaMs = ((delta / (2.0 * PI)) * 5500.0).roundToInt().toLong()
                            if (deltaMs != 0L) latestOnScrubDeltaMs(deltaMs)
                        },
                        onDragEnd = { isScrubbingVinyl = false },
                        onDragCancel = { isScrubbingVinyl = false },
                    )
                },
        ) {
            // Isolate the stationary material from the disc's frame clock. Cache a hardware
            // layer for the expensive finish, and avoid that extra texture in low-power mode.
            val base = if (detailed) Modifier.graphicsLayer {
                compositingStrategy = CompositingStrategy.Offscreen
            } else Modifier
            Canvas(Modifier.fillMaxSize().then(base)) { drawRecordBase(palette, detailed) }
            Canvas(Modifier.fillMaxSize()) {
                drawRecordDials(palette, latestVolume, isPlaying, leftKnobScale, rightKnobScale)
            }

            val disc = Modifier.align(AbsoluteAlignment.TopLeft).absoluteOffset(vinylTopLeftX, vinylTopLeftY).size(vinylBoxDp)
            Image(
                painter = painterResource(R.drawable.img_turntable_vinyl),
                contentDescription = null, contentScale = ContentScale.FillBounds, modifier = disc,
            )
            Box(
                contentAlignment = Alignment.Center,
                modifier = disc.graphicsLayer { rotationZ = discAngleDeg },
            ) {
                Canvas(Modifier.fillMaxSize()) {
                    val radius = size.minDimension * .48f
                    repeat(if (detailed) 14 else 4) { i ->
                        val r = radius * (.42f + .041f * i)
                        drawArc(
                            Color.White.copy(alpha = .11f), i * 137.5f, 17f + 7f * (i % 4),
                            useCenter = false,
                            topLeft = center - Offset(r, r),
                            size = Size(2f * r, 2f * r),
                            style = Stroke(radius * .003f),
                        )
                    }
                }
                Crossfade(
                    targetState = artwork,
                    modifier = Modifier.size(labelDiaDp).clip(CircleShape),
                    animationSpec = tween(if (reducedMotion || batterySaverMode) 0 else 420),
                    label = "sleeve",
                ) { cover ->
                    if (cover != null) {
                        Image(
                            bitmap = cover, contentDescription = null,
                            contentScale = ContentScale.Crop,
                            filterQuality = FilterQuality.Medium,
                            modifier = Modifier.fillMaxSize().testTag("record_label"),
                        )
                    } else {
                        Canvas(Modifier.fillMaxSize()) {
                            drawCircle(Brush.linearGradient(listOf(palette.warmBrass, palette.accent)))
                            repeat(5) { i ->
                                drawCircle(
                                    Color.White.copy(alpha = .62f),
                                    size.minDimension * (.19f + i * .044f),
                                    center + Offset(-.12f, .08f) * size.minDimension,
                                    style = Stroke(size.minDimension * .013f),
                                )
                            }
                        }
                    }
                }
            }
            Canvas(disc) { drawDiscFinish(palette) }

            // The gesture areas are deliberately larger than the knobs.
            Box(
                modifier = Modifier
                    .align(AbsoluteAlignment.TopLeft)
                    .absoluteOffset(
                        x = sideDp * TurntableGeometrySpec.LEFT_KNOB_CX - leftKnobTapSize / 2f,
                        y = sideDp * TurntableGeometrySpec.LEFT_KNOB_CY - leftKnobTapSize / 2f,
                    )
                    .size(leftKnobTapSize)
                    .testTag("turntable_left_knob")
                    .clickable(
                        interactionSource = leftInteraction,
                        indication = null,
                        role = Role.Button,
                        onClickLabel = cdPlayPause,
                    ) {
                        PlinthFeedback.trigger(FeedbackEvent.PLAY_PAUSE)
                        latestOnTogglePlay()
                    }
                    .semantics { contentDescription = cdVolume }
                    .pointerInput(Unit) {
                        var startVol = latestVolume
                        var accY = 0f
                        detectDragGestures(
                            onDragStart = {
                                startVol = latestVolume
                                accY = 0f
                            },
                            onDrag = { change, dragAmount ->
                                change.consume()
                                accY += dragAmount.y
                                val nextVol = (startVol - accY / 160f).coerceIn(0f, 1f)
                                if ((nextVol * 20f).roundToInt() != (latestVolume * 20f).roundToInt()) {
                                    PlinthFeedback.triggerSliderDetent(isMajorNotch = false)
                                }
                                latestOnVolumeChange(nextVol)
                            },
                        )
                    },
            )

            Box(
                modifier = Modifier
                    .align(AbsoluteAlignment.TopLeft)
                    .absoluteOffset(
                        x = sideDp * TurntableGeometrySpec.RIGHT_KNOB_CX - rightKnobTapSize / 2f,
                        y = sideDp * TurntableGeometrySpec.RIGHT_KNOB_CY - rightKnobTapSize / 2f,
                    )
                    .size(rightKnobTapSize)
                    .testTag("turntable_right_knob")
                    .clickable(
                        interactionSource = rightInteraction,
                        indication = null,
                        role = Role.Button,
                        onClickLabel = cdPlayPause,
                    ) {
                        PlinthFeedback.trigger(FeedbackEvent.PLAY_PAUSE)
                        latestOnTogglePlay()
                    }
                    .semantics { contentDescription = cdPlayPause },
            )

            val pivot = TransformOrigin(TurntableGeometrySpec.PIVOT_CX, TurntableGeometrySpec.PIVOT_CY)
            Canvas(
                Modifier.fillMaxSize().graphicsLayer {
                    transformOrigin = pivot
                    rotationZ = armSweepDeg
                    translationX = size.width * (.007f + liftFraction * .009f)
                    translationY = size.height * (.011f + liftFraction * .011f)
                    alpha = 1f - .36f * liftFraction
                },
            ) { drawArmShadow() }
            Canvas(
                Modifier.fillMaxSize().graphicsLayer {
                    transformOrigin = pivot
                    rotationZ = armSweepDeg
                    scaleX = 1f + liftFraction * .014f
                    scaleY = scaleX
                },
            ) { drawPolishedArm(palette) }
        }
    }
}
