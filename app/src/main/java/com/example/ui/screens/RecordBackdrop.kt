package com.example.ui.screens

import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import com.example.ui.theme.LocalPlinthColors

/** An edge-to-edge sleeve with local contrast for the status bar, song metadata and controls. */
@Composable
internal fun RecordBackdrop(image: ImageBitmap?, fadeMs: Int) {
    val palette = LocalPlinthColors.current
    val dark = palette.isDark
    val paper = if (dark) Color(0xFF06080C) else Color(0xFFFFFEFC)
    val shade = lerp(paper, palette.accent, if (dark) .15f else .08f)
    Box(Modifier.fillMaxSize()) {
        Canvas(Modifier.fillMaxSize()) {
            drawRect(Brush.linearGradient(listOf(palette.plinthTop, palette.accent, palette.warmBrass)))
            drawRect(Brush.radialGradient(
                listOf(palette.warmBrass, Color.Transparent),
                center = Offset(size.width * .06f, size.height * .32f), radius = size.width * .74f,
            ))
        }
        Crossfade(
            targetState = image,
            animationSpec = tween(fadeMs),
            label = "albumBackground",
        ) { cover ->
            if (cover != null) {
                Image(
                    bitmap = cover, contentDescription = null,
                    contentScale = ContentScale.Crop, filterQuality = FilterQuality.Medium,
                    modifier = Modifier.fillMaxSize().testTag("record_background"),
                )
            }
        }
        Canvas(Modifier.fillMaxSize()) {
            drawRect(Brush.verticalGradient(
                0f to shade.copy(alpha = .83f),
                .09f to shade.copy(alpha = .43f),
                .23f to shade.copy(alpha = .10f),
                .45f to shade.copy(alpha = .10f),
                .59f to shade.copy(alpha = .70f),
                .69f to shade.copy(alpha = .73f),
                .83f to shade.copy(alpha = .39f),
                1f to shade.copy(alpha = .86f),
            ))
            drawRect(Brush.radialGradient(
                listOf(shade.copy(alpha = .42f), shade.copy(alpha = 0f)),
                center = Offset(size.width * .5f, size.height * .65f), radius = size.width * .56f,
            ))
        }
    }
}
