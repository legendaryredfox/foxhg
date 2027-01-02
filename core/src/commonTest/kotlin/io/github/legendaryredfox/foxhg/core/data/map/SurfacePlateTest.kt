package io.github.legendaryredfox.foxhg.core.data.map

import io.github.legendaryredfox.foxhg.core.FoxResult
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SurfacePlateTest {
    private fun near(expected: Double, actual: Double?) = assertTrue(actual != null && abs(expected - actual) < 0.01, "$expected expected, $actual found")

    @Test
    fun aRampHasTheHeightsItWasGiven() {
        val ramp = SurfacePlate.flat(-2.0, 0.0, 2.0, 4.0, 1.0).raised(height = 3.0, riseSouth = -4.0)
        near(3.0, ramp.height)
        near(5.0, ramp.heightAt(1.0, 0.0))
        near(1.0, ramp.heightAt(-1.0, 4.0))
        near(-4.0, ramp.riseSouth)
        near(0.0, ramp.riseEast)
        assertEquals(BdhcSlope(0, 2896, 2896), ramp.normal, "45 degrees, as the game stores them")
        val longer = ramp.resized(south = 6.0)
        near(1.0, longer.heightAt(0.0, 4.0))
        near(-6.0, longer.riseSouth)
        near(7.0, ramp.raised(height = 7.0).height)
        near(-4.0, ramp.raised(height = 7.0).riseSouth)
    }

    @Test
    fun aPlateIsFittedToTheGroundBelowIt() {
        val ground = FloatArray(32 * 32) { i -> val x = i % 32 - 15.5f; val z = i / 32 - 15.5f; 2 + 0.5f * x - 0.25f * z }
        val fitted = SurfacePlate.flat(-3.0, -5.0, 4.0, 2.0, 0.0).fitted(ground)!!
        near(2 + 0.5 * 2 - 0.25 * -1, fitted.heightAt(2.0, -1.0))
        near(3.5, fitted.riseEast)
        val flat = SurfacePlate.flat(-3.0, -5.0, 4.0, 2.0, 0.0).fitted(FloatArray(32 * 32) { 1.5f })!!
        assertEquals(SurfacePlate.flat(-3.0, -5.0, 4.0, 2.0, 1.5), flat)
        assertNull(SurfacePlate.flat(0.1, 0.1, 0.3, 0.3, 0.0).fitted(ground))
    }

    @Test
    fun theStripesNameEveryPlateThatReachesIntoThem() {
        val low = SurfacePlate.flat(-16.0, -16.0, 16.0, 16.0, 1.0)
        val bridge = SurfacePlate.flat(-4.0, -2.0, 4.0, 2.0, 3.0)
        val made = (Bdhc.of(listOf(low, bridge)) as FoxResult.Ok).value
        assertEquals(listOf(-2, 2, 16).map { it * 65536 }, made.stripes.map { it.z })
        assertEquals(listOf(0, 1, 0, 1, 0), made.plateIndices)
        assertEquals(listOf(low, bridge), (Bdhc.parse(made.toBytes()) as FoxResult.Ok).value.surface)
        assertEquals(1, made.plateAt(0.0, 0.0, 2.5))
        assertEquals(0, made.plateAt(0.0, 0.0, 1.4))
        assertNull(made.plateAt(20.0, 0.0, 0.0))
    }

    @Test
    fun aSurfaceTooBigForTheGameIsRefused() {
        val many = List(3000) { SurfacePlate.flat(-16.0, -16.0, 16.0, 16.0, it / 100.0) }
        assertTrue(Bdhc.of(many) is FoxResult.Err)
    }
}
