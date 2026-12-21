package eu.frigo.farmafacile.presentation.theme

import androidx.compose.ui.graphics.Color
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow

/**
 * Verifies mathematically that every Light and Dark color pair in [ExtendedColors]
 * meets WCAG 2.1 AA contrast ratio (>= 4.5:1) for normal text.
 */
class ContrastRatioTest {

    @Test
    fun `all light ExtendedColors pairs meet WCAG AA contrast ratio`() {
        assertWcagAa("Light expired", LightExtendedColors.expiredText, LightExtendedColors.expiredContainer)
        assertWcagAa("Light critical", LightExtendedColors.criticalText, LightExtendedColors.criticalContainer)
        assertWcagAa("Light warning", LightExtendedColors.warningText, LightExtendedColors.warningContainer)
        assertWcagAa("Light good", LightExtendedColors.goodText, LightExtendedColors.goodContainer)
    }

    @Test
    fun `all dark ExtendedColors pairs meet WCAG AA contrast ratio`() {
        assertWcagAa("Dark expired", DarkExtendedColors.expiredText, DarkExtendedColors.expiredContainer)
        assertWcagAa("Dark critical", DarkExtendedColors.criticalText, DarkExtendedColors.criticalContainer)
        assertWcagAa("Dark warning", DarkExtendedColors.warningText, DarkExtendedColors.warningContainer)
        assertWcagAa("Dark good", DarkExtendedColors.goodText, DarkExtendedColors.goodContainer)
    }

    private fun assertWcagAa(label: String, fg: Color, bg: Color) {
        val ratio = contrastRatio(fg, bg)
        assertTrue("$label contrast ratio is %.2f:1 (expected >= 4.5:1)".format(ratio), ratio >= 4.5)
    }

    private fun contrastRatio(c1: Color, c2: Color): Double {
        val l1 = relativeLuminance(c1)
        val l2 = relativeLuminance(c2)
        val lighter = max(l1, l2)
        val darker = min(l1, l2)
        return (lighter + 0.05) / (darker + 0.05)
    }

    private fun relativeLuminance(color: Color): Double {
        fun channel(v: Float): Double {
            val d = v.toDouble()
            return if (d <= 0.03928) d / 12.92 else ((d + 0.055) / 1.055).pow(2.4)
        }
        return 0.2126 * channel(color.red) + 0.7152 * channel(color.green) + 0.0722 * channel(color.blue)
    }
}
