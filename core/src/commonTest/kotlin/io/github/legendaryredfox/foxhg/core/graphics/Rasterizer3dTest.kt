package io.github.legendaryredfox.foxhg.core.graphics

import kotlin.test.Test
import kotlin.test.assertEquals

class Rasterizer3dTest {
    /** A level square of 8 tiles at height [y] in one colour. */
    private fun square(y: Float, argb: Int, tag: Int, opacity: Float = 1f): Mesh3d {
        val corners = listOf(-4f to -4f, 4f to -4f, 4f to 4f, -4f to -4f, 4f to 4f, -4f to 4f)
        val vertices = corners.flatMap { (x, z) -> listOf(x, y, z, 0f, 0f) }.toFloatArray()
        val material = Nsbmd.Material("m", null, null, false, false, false, false, 31, 0, 0, 0, 0, 0, false)
        return Mesh3d(RgbaImage(1, 1, intArrayOf(argb)), vertices, false, false, false, false, tag = tag, shading = Shading(IntArray(6) { 0x7FFF }, FloatArray(18), material, null, false), opacity = opacity)
    }

    private fun middle(vararg meshes: Mesh3d) = Rasterizer3d.render(meshes.toList(), Camera3d(distance = 20.0), 21, 21).let { it.image.argb[10 * 21 + 10] to it.tagAt(10, 10) }

    private val white = 0xFFFFFFFF.toInt()
    private val black = 0xFF000000.toInt()

    @Test
    fun aShadowDarkensWhatIsUnderItAndIsNotPicked() {
        val ground = square(0f, white, tag = 1)
        assertEquals(white to 1, middle(ground))
        val (color, tag) = middle(square(1f, black, tag = 2, opacity = 0.4f), ground)
        assertEquals(0xFF999999.toInt() to 1, color to tag)
        assertEquals(white to 1, middle(square(-1f, black, tag = 2, opacity = 0.4f), ground), "one under the ground is not seen")
    }

    @Test
    fun shadowsThatOverlapAreOneShadow() {
        val ground = square(0f, white, tag = 1)
        assertEquals(0xFF999999.toInt(), middle(ground, square(1f, black, 2, 0.4f), square(2f, black, 3, 0.4f)).first)
    }

    @Test
    fun withNothingBehindItStaysTranslucentAndCanBePicked() {
        assertEquals(0x66000000 to 2, middle(square(1f, black, 2, 0.4f)))
    }

    @Test
    fun texelsOfATranslucentTextureAreBlended() {
        assertEquals(0xFF7F7F7F.toInt(), middle(square(0f, white, 1), square(1f, 0x80000000.toInt(), 2)).first)
        assertEquals(white, middle(square(0f, white, 1), square(1f, 0, 2)).first)
    }
}
