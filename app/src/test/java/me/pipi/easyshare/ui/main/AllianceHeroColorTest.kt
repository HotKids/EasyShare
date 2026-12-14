package me.pipi.easyshare.ui.main

import org.junit.Assert.assertArrayEquals
import org.junit.Test

class AllianceHeroColorTest {
    private val themeColor = 0xFF705682.toInt()

    @Test
    fun lightAnimationEdgesStayWithinThePaperShadingRange() {
        val edge = animation(false, 53f, 53f, 53f)
        assertArrayEquals(floatArrayOf(89f, 63f, 107f, 255f), edge, 0.0001f)
    }

    @Test
    fun lightAnimationUsesThemeColor() {
        assertArrayEquals(
            floatArrayOf(112f, 86f, 130f, 255f),
            animation(false, 255f, 255f, 255f),
            0.0001f,
        )
    }

    @Test
    fun darkAnimationUsesItsOwnBaseTone() {
        assertArrayEquals(
            floatArrayOf(112f, 86f, 130f, 255f),
            animation(true, 42f, 45f, 46f),
            0.0001f,
        )
    }

    @Test
    fun animationDetailsStayDistinct() {
        assertArrayEquals(
            floatArrayOf(97f, 71f, 115f, 255f),
            animation(false, 240f, 240f, 240f),
            0.0001f,
        )
        assertArrayEquals(
            floatArrayOf(132f, 106f, 150f, 255f),
            animation(true, 62f, 65f, 66f),
            0.0001f,
        )
    }

    @Test
    fun illustrationAccentUsesThemeColor() {
        assertArrayEquals(
            floatArrayOf(112f, 86f, 130f, 255f),
            transform(heroIllustrationColorMatrix(themeColor), 244f, 103f, 88f),
            0.0001f,
        )
    }

    @Test
    fun neutralPhoneSurfacesStayUnchanged() {
        assertArrayEquals(
            floatArrayOf(219f, 219f, 223f, 255f),
            transform(heroIllustrationColorMatrix(themeColor), 219f, 219f, 223f),
            0.0001f,
        )
    }

    @Test
    fun bothFiltersKeepOriginalTransparency() {
        for (matrix in listOf(
            heroIllustrationColorMatrix(themeColor),
            *heroAnimationColorMatrices(themeColor, false).toTypedArray(),
            *heroAnimationColorMatrices(themeColor, true).toTypedArray(),
        )) {
            assertArrayEquals(
                floatArrayOf(0f, 0f, 0f, 1f, 0f),
                matrix.copyOfRange(15, 20),
                0f,
            )
        }
    }

    private fun animation(dark: Boolean, red: Float, green: Float, blue: Float): FloatArray =
        heroAnimationColorMatrices(themeColor, dark).fold(floatArrayOf(red, green, blue, 255f)) { pixel, matrix ->
            transform(matrix, pixel[0], pixel[1], pixel[2])
        }

    private fun transform(matrix: FloatArray, red: Float, green: Float, blue: Float): FloatArray {
        val input = floatArrayOf(red, green, blue, 255f)
        return FloatArray(4) { row ->
            (input.indices.sumOf { column ->
                (input[column] * matrix[row * 5 + column]).toDouble()
            }.toFloat() + matrix[row * 5 + 4]).coerceIn(0f, 255f)
        }
    }
}
