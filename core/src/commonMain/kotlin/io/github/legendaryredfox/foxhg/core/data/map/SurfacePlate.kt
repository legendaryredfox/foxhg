package io.github.legendaryredfox.foxhg.core.data.map

import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * A rectangle of walkable ground, as [Bdhc] has it but on its own: its sides in 16.16 fixed point, tiles from the middle of the map (z grows to the
 * south), and the plane it lies in, whose [normal] n and [distance] d (16.16) give the height of a place as -(n.x * x + n.z * z + d) / n.up.
 */
data class SurfacePlate(val west: Int, val north: Int, val east: Int, val south: Int, val normal: BdhcSlope, val distance: Int) {
    private val middleX get() = (west / ONE + east / ONE) / 2
    private val middleZ get() = (north / ONE + south / ONE) / 2
    private val wide get() = (east.toDouble() - west) / ONE
    private val deep get() = (south.toDouble() - north) / ONE

    /** The height of the ground (tiles, y up) at ([x], [z]); null for a plate that stands upright. */
    fun heightAt(x: Double, z: Double): Double? = if (normal.up == 0) null else -((normal.x * x + normal.z * z) / UNIT + distance / ONE) * UNIT / normal.up

    /** Whether the place ([x], [z]) is on it; its sides belong to it. */
    fun contains(x: Double, z: Double): Boolean = x * ONE >= west && x * ONE <= east && z * ONE >= north && z * ONE <= south

    /** The height of its middle. */
    val height: Double? get() = heightAt(middleX, middleZ)

    /** How much higher its east side is than its west side. */
    val riseEast: Double get() = if (normal.up == 0) 0.0 else -normal.x * wide / normal.up

    /** How much higher its south side is than its north side. */
    val riseSouth: Double get() = if (normal.up == 0) 0.0 else -normal.z * deep / normal.up

    /** The plate with its sides elsewhere, in tiles. The places it still has keep their heights. */
    fun resized(west: Double = this.west / ONE, north: Double = this.north / ONE, east: Double = this.east / ONE, south: Double = this.south / ONE) =
        copy(west = fixed(west), north = fixed(north), east = fixed(east), south = fixed(south))

    /** The plate in another plane: [height] is that of its middle, [riseEast] and [riseSouth] are as above. */
    fun raised(height: Double = this.height ?: 0.0, riseEast: Double = this.riseEast, riseSouth: Double = this.riseSouth): SurfacePlate {
        val slopeX = if (wide == 0.0) 0.0 else riseEast / wide
        val slopeZ = if (deep == 0.0) 0.0 else riseSouth / deep
        val up = UNIT / sqrt(1 + slopeX * slopeX + slopeZ * slopeZ)
        val n = BdhcSlope((-slopeX * up).roundToInt(), up.roundToInt().coerceAtLeast(1), (-slopeZ * up).roundToInt())
        return copy(normal = n, distance = fixed(-(n.x * middleX + n.z * middleZ + n.up * height) / UNIT))
    }

    /**
     * The plate on the ground: [heights] has that of the middle of each tile of the map, row by row (see
     * [io.github.legendaryredfox.foxhg.core.graphics.MapScenes.heightGrid]). It becomes the plane nearest to the tiles below it, flat where they are
     * nearly so. Null when it has no whole tile of the map.
     */
    fun fitted(heights: FloatArray): SurfacePlate? {
        val half = MapFile.SIZE / 2
        val places = ArrayList<Triple<Double, Double, Double>>()
        for (tz in 0 until MapFile.SIZE) for (tx in 0 until MapFile.SIZE) {
            val x = tx - half + 0.5
            val z = tz - half + 0.5
            if (contains(x, z)) places += Triple(x - middleX, z - middleZ, heights[tz * MapFile.SIZE + tx].toDouble())
        }
        if (places.isEmpty()) return null
        val count = places.size
        val x = places.sumOf { it.first } / count
        val z = places.sumOf { it.second } / count
        val y = places.sumOf { it.third } / count
        // the tiles are a whole rectangle, so the slopes along x and z do not depend on each other
        fun slope(along: (Triple<Double, Double, Double>) -> Double): Double {
            val all = places.sumOf { along(it) * along(it) }
            val slope = if (all < 1e-9) 0.0 else places.sumOf { along(it) * (it.third - y) } / all
            return if (abs(slope) < FLAT) 0.0 else slope
        }
        val east = slope { it.first - x }
        val south = slope { it.second - z }
        return raised(y - x * east - z * south, east * wide, south * deep)
    }

    companion object {
        /** 1 in the numbers of places and heights, and in those of a normal. */
        private const val ONE = 65536.0
        private const val UNIT = 4096.0

        /** A slope of less than this is none. */
        private const val FLAT = 0.04

        private fun fixed(tiles: Double): Int = (tiles * ONE).roundToInt()

        /** A flat plate between these sides, in tiles, at [height]. */
        fun flat(west: Double, north: Double, east: Double, south: Double, height: Double) =
            SurfacePlate(fixed(west), fixed(north), fixed(east), fixed(south), BdhcSlope(0, UNIT.toInt(), 0), fixed(-height))
    }
}
