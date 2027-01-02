package io.github.legendaryredfox.foxhg.core.data.map

import io.github.legendaryredfox.foxhg.core.FoxErrorCode
import io.github.legendaryredfox.foxhg.core.FoxResult
import io.github.legendaryredfox.foxhg.core.foxErr
import io.github.legendaryredfox.foxhg.core.putU16
import io.github.legendaryredfox.foxhg.core.putU32
import io.github.legendaryredfox.foxhg.core.u16
import io.github.legendaryredfox.foxhg.core.u32
import kotlin.math.abs

/** A corner of a plate: [x] and [z] in 16.16 fixed point, tiles from the middle of the map (z grows to the south). */
data class BdhcPoint(val x: Int, val z: Int) {
    val tileX: Double get() = x / 65536.0
    val tileZ: Double get() = z / 65536.0
}

/** The direction a plate faces (its normal), in 4096ths: [x] and [z] across the map and [up] (4096 for a flat plate). */
data class BdhcSlope(val x: Int, val up: Int, val z: Int)

/**
 * A rectangle of walkable ground: two corner points (indices into [Bdhc.points]), a slope and a height (indices into
 * [Bdhc.slopes] and [Bdhc.heights]).
 */
data class BdhcPlate(val corner1: Int, val corner2: Int, val slope: Int, val height: Int)

/** One row of the lookup grid, which ends in the south at [z] (16.16, tiles) and starts where the one before ends: the plates in [Bdhc.plateIndices] from [first] on, [count] of them. */
data class BdhcStripe(val z: Int, val count: Int, val first: Int)

/**
 * BDHC: the walking surface of a map, the last section of a map file. Plates are rectangles that lie in a plane; stripes are a lookup grid so the
 * game finds the plates under a point without scanning all of them. Where plates lie over each other, like on a bridge, the game takes the one
 * nearest to the height the walker has. [surface] has the plates in a form to work with, and [of] makes the whole section from them.
 *
 * Layout: `BDHC`, u16 points, slopes, heights, plates, stripes, plate indices; then 8 byte points (s32 x, s32 z),
 * 12 byte slopes (s32 x, up, z), s32 heights (16.16, the distance of the plane: **negated**, a flat plate of height -1.0 is ground at y = 1.0), 8 byte
 * plates (4 x u16), 8 byte stripes (s32 z, u16 count, u16 first) and u16 plate indices. Every map of HeartGold parses and
 * writes back byte for byte.
 */
class Bdhc(
    val points: List<BdhcPoint>,
    val slopes: List<BdhcSlope>,
    /** 16.16 fixed point, as stored (so the ground height is the negative). */
    val heights: List<Int>,
    val plates: List<BdhcPlate>,
    val stripes: List<BdhcStripe>,
    val plateIndices: List<Int>,
) {
    /** The plates, each with its own sides and plane. */
    val surface: List<SurfacePlate> by lazy {
        plates.map { SurfacePlate(points[it.corner1].x, points[it.corner1].z, points[it.corner2].x, points[it.corner2].z, slopes[it.slope], heights[it.height]) }
    }

    /** The number of the plate a walker at ([x], [z]) stands on who is at the height [y], or null when there is none. */
    fun plateAt(x: Double, z: Double, y: Double): Int? =
        surface.indices.filter { surface[it].contains(x, z) && surface[it].heightAt(x, z) != null }.minByOrNull { abs(surface[it].heightAt(x, z)!! - y) }

    private val size: Int get() = HEADER + points.size * 8 + slopes.size * 12 + heights.size * 4 + plates.size * 8 + stripes.size * 8 + plateIndices.size * 2

    fun toBytes(): ByteArray {
        val out = ByteArray(size)
        "BDHC".encodeToByteArray().copyInto(out)
        out.putU16(4, points.size); out.putU16(6, slopes.size); out.putU16(8, heights.size)
        out.putU16(10, plates.size); out.putU16(12, stripes.size); out.putU16(14, plateIndices.size)
        var p = HEADER
        for (pt in points) { out.putU32(p, pt.x.toLong() and 0xFFFFFFFFL); out.putU32(p + 4, pt.z.toLong() and 0xFFFFFFFFL); p += 8 }
        for (s in slopes) { for ((i, v) in listOf(s.x, s.up, s.z).withIndex()) out.putU32(p + i * 4, v.toLong() and 0xFFFFFFFFL); p += 12 }
        for (h in heights) { out.putU32(p, h.toLong() and 0xFFFFFFFFL); p += 4 }
        for (pl in plates) { out.putU16(p, pl.corner1); out.putU16(p + 2, pl.corner2); out.putU16(p + 4, pl.slope); out.putU16(p + 6, pl.height); p += 8 }
        for (st in stripes) { out.putU32(p, st.z.toLong() and 0xFFFFFFFFL); out.putU16(p + 4, st.count); out.putU16(p + 6, st.first); p += 8 }
        for (i in plateIndices) { out.putU16(p, i); p += 2 }
        return out
    }

    companion object {
        private const val HEADER = 16

        /** The game has this much room for the section. */
        const val MAX_BYTES = 0x9000

        /**
         * The section for these plates, laid out like those of the game: what several plates share is stored once, in the order of the plates, and a
         * stripe ends at every north or south side there is but the first, with all plates that reach into it or start at its end.
         */
        fun of(surface: List<SurfacePlate>): FoxResult<Bdhc> {
            surface.indexOfFirst { it.west > it.east || it.north > it.south }.let { if (it >= 0) return FoxResult.Err("The sides of plate $it are the wrong way round") }
            val points = LinkedHashMap<BdhcPoint, Int>()
            val slopes = LinkedHashMap<BdhcSlope, Int>()
            val heights = LinkedHashMap<Int, Int>()
            fun <T> LinkedHashMap<T, Int>.number(value: T) = getOrPut(value) { size }
            val plates = surface.map { BdhcPlate(points.number(BdhcPoint(it.west, it.north)), points.number(BdhcPoint(it.east, it.south)), slopes.number(it.normal), heights.number(it.distance)) }
            val sides = surface.flatMap { listOf(it.north, it.south) }.distinct().sorted()
            val indices = ArrayList<Int>()
            val stripes = sides.zipWithNext { from, to ->
                val first = indices.size
                surface.forEachIndexed { i, p -> if (p.north <= to && p.south > from) indices += i }
                BdhcStripe(to, indices.size - first, first)
            }
            val made = Bdhc(points.keys.toList(), slopes.keys.toList(), heights.keys.toList(), plates, stripes, indices)
            val size = made.size
            return if (size > MAX_BYTES) foxErr(FoxErrorCode.SURFACE_TOO_BIG, size, MAX_BYTES) else FoxResult.Ok(made)
        }

        fun parse(b: ByteArray): FoxResult<Bdhc> {
            if (b.size < HEADER || b.decodeToString(0, 4) != "BDHC") return FoxResult.Err("Not a BDHC section")
            val nPoints = b.u16(4); val nSlopes = b.u16(6); val nHeights = b.u16(8)
            val nPlates = b.u16(10); val nStripes = b.u16(12); val nIndices = b.u16(14)
            val expected = HEADER + nPoints * 8 + nSlopes * 12 + nHeights * 4 + nPlates * 8 + nStripes * 8 + nIndices * 2
            if (expected != b.size) return FoxResult.Err("BDHC: the counts say $expected bytes, the section has ${b.size}")
            var p = HEADER
            fun s32(at: Int) = b.u32(at).toInt()
            val points = (0 until nPoints).map { BdhcPoint(s32(p + it * 8), s32(p + it * 8 + 4)) }.also { p += nPoints * 8 }
            val slopes = (0 until nSlopes).map { BdhcSlope(s32(p + it * 12), s32(p + it * 12 + 4), s32(p + it * 12 + 8)) }.also { p += nSlopes * 12 }
            val heights = (0 until nHeights).map { s32(p + it * 4) }.also { p += nHeights * 4 }
            val plates = (0 until nPlates).map { BdhcPlate(b.u16(p + it * 8), b.u16(p + it * 8 + 2), b.u16(p + it * 8 + 4), b.u16(p + it * 8 + 6)) }.also { p += nPlates * 8 }
            val stripes = (0 until nStripes).map { BdhcStripe(s32(p + it * 8), b.u16(p + it * 8 + 4), b.u16(p + it * 8 + 6)) }.also { p += nStripes * 8 }
            val indices = (0 until nIndices).map { b.u16(p + it * 2) }
            return FoxResult.Ok(Bdhc(points, slopes, heights, plates, stripes, indices))
        }
    }
}
