package io.github.legendaryredfox.foxhg.core.graphics

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertSame

class TextureMatrixTest {
    private fun TextureMatrix.apply(s: Double, t: Double) = ss * s + st * t + s1 to ts * s + tt * t + t1

    private fun assertAt(expected: Pair<Double, Double>, actual: Pair<Double, Double>) {
        assertEquals(expected.first, actual.first, 1e-9)
        assertEquals(expected.second, actual.second, 1e-9)
    }

    @Test
    fun aMoveCountsInTexturesAndGoesAgainstSAndAlongT() {
        val m = TextureMatrix.of(1.0, 1.0, 0.0, 1.0, 0.25, 0.5)
        assertAt(0.35 to 0.7, m.apply(0.6, 0.2))
        assertAt(0.6 to 0.2, TextureMatrix.of(1.0, 1.0, 0.0, 1.0, 0.0, 0.0).apply(0.6, 0.2))
    }

    @Test
    fun aTurnKeepsTheMiddleOfTheTexture() {
        val quarter = TextureMatrix.of(1.0, 1.0, 1.0, 0.0, 0.0, 0.0)
        assertAt(0.5 to 0.5, quarter.apply(0.5, 0.5))
        assertAt(0.0 to 1.0, quarter.apply(0.0, 0.0))
    }

    @Test
    fun aScaleKeepsTheLowerLeftCorner() {
        val half = TextureMatrix.of(0.5, 0.5, 0.0, 1.0, 0.0, 0.0)
        assertAt(0.0 to 1.0, half.apply(0.0, 1.0))
        assertAt(0.5 to 0.5, half.apply(1.0, 0.0))
    }

    @Test
    fun anotherPictureOnAMeshKeepsItsTexelsInPlace() {
        val mesh = Mesh3d(RgbaImage(8, 8, IntArray(64)), FloatArray(15) { it / 2f }, true, true, false, false)
        assertSame(mesh, mesh.textured(mesh.image, null))
        val wide = mesh.textured(RgbaImage(16, 8, IntArray(128)), null)
        assertEquals(mesh.vertices[3] / 2, wide.vertices[3])
        assertEquals(mesh.vertices[4], wide.vertices[4])
        assertEquals(mesh.vertices[0], wide.vertices[0])
    }
}
