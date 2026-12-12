package com.example.ui.theme

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

class RecordColorsTest {
    @Test fun keepsDistinctWarmAndCoolColorsInsteadOfAveraging() {
        val result = sampleRecordColors(IntArray(100) { if (it < 65) 0xffee4a12.toInt() else 0xff1378cc.toInt() })
        assertTrue(result.body.red > result.body.blue + .4f)
        assertTrue(result.highlight.blue > result.highlight.red + .4f)
    }

    @Test fun transparentPaddingCannotTintTheDeck() {
        val teal = 0xff24cda4.toInt()
        val result = sampleRecordColors(IntArray(100) { if (it < 90) 0x00ff0000 else teal })
        assertEquals(sampleRecordColors(IntArray(10) { teal }), result)
    }

    @Test fun neutralOrMissingArtHasAStableFallback() {
        for (pixels in listOf(intArrayOf(), intArrayOf(0), intArrayOf(-1), intArrayOf(0xff111111.toInt()))) {
            val result = sampleRecordColors(pixels)
            assertTrue(abs(result.body.red - result.body.blue) < .12f)
        }
        assertEquals(RecordColors.fallback("album"), RecordColors.fallback("album"))
        assertNotEquals(RecordColors.fallback("album"), RecordColors.fallback("other"))
    }

    @Test fun keepsTextReadableAcrossSaturatedCoversInBothThemes() {
        for (base in listOf(LightPlinthPalette, DarkPlinthPalette)) {
            for (hue in 0..345 step 15) {
                val palette = base.forRecord(RecordColors(Color.hsl(hue.toFloat(), .9f, .45f), Color.Yellow))
                for (color in listOf(palette.inkPrimary, palette.inkSecondary)) {
                    val l1 = color.luminance() + .05f
                    val l2 = palette.capsuleBg.luminance() + .05f
                    assertTrue(maxOf(l1, l2) / minOf(l1, l2) >= 4.5f)
                }
            }
        }
    }
}
