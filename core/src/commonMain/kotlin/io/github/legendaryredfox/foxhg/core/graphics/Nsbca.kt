package io.github.legendaryredfox.foxhg.core.graphics

import io.github.legendaryredfox.foxhg.core.FoxResult
import io.github.legendaryredfox.foxhg.core.parsing
import io.github.legendaryredfox.foxhg.core.u16
import io.github.legendaryredfox.foxhg.core.u32
import kotlin.math.sqrt

/**
 * NSBCA / BCA0: parts of a model that move, turn or change their size, like the sails of a windmill. Only the first animation of the file is read.
 * It goes by the numbers of the nodes, so one file moves every model that is built alike. See [Nsbmd.posed].
 */
class Nsbca private constructor(val frames: Int, private val joints: Map<Int, Motion>) {
    /** The parts of a [Joint] in each frame; null for those the model keeps. */
    private class Motion(val translation: List<Curve>?, val rotation: ((Int) -> DoubleArray)?, val scale: List<Curve>?)

    /** Node number [node] in [frame], which is below [frames], when it is [base] in the model. */
    internal fun at(node: Int, base: Joint, frame: Int): Joint {
        val motion = joints[node] ?: return base
        fun three(curves: List<Curve>?, still: DoubleArray) = curves?.let { c -> DoubleArray(3) { c[it].at(frame) } } ?: still
        return Joint(three(motion.translation, base.translation), three(motion.scale, base.scale), motion.rotation?.invoke(frame) ?: base.rotation)
    }

    companion object {
        private const val NODES = 0x14
        private const val SMALL = 0x20000000L // 16 bit numbers
        private const val PIVOT = 0x8000 // a turn stored as two numbers

        fun parse(bytes: ByteArray): FoxResult<Nsbca> = parsing("The animation of the parts") {
            val start = Nsbta.firstAnimation(bytes, "BCA0", "JNT0") ?: return@parsing FoxResult.Err("Not an NSBCA file")
            val frames = bytes.u16(start + 4)
            if (frames == 0) return@parsing FoxResult.Err("The NSBCA file has no frames")
            FoxResult.Ok(Nsbca(frames, (0 until bytes.u16(start + 6)).associate { node(bytes, start, start + bytes.u16(start + NODES + it * 2), frames) }))
        }

        /**
         * The node at [at]: a word of flags, its number in the top byte, then what the flags leave. Bit 0: nothing moves. Place: bit 1 none, 2 that
         * of the model, 3-5 x, y, z stay. Turn: bit 6 none, 7 that of the model, 8 stays. Scale: bit 9 none, 10 that of the model, 11-13 x, y, z stay.
         */
        private fun node(b: ByteArray, start: Int, at: Int, frames: Int): Pair<Int, Motion> {
            val flags = b.u32(at).toInt()
            var p = at + 4
            fun next() = b.u32(p).also { p += 4 }
            fun has(bit: Int) = flags shr bit and 1 != 0
            val still = List(3) { Curve.constant(0.0) }
            val whole = List(3) { Curve.constant(1.0) }
            /** Three curves; a number of a scale has its inverse behind it. */
            fun three(firstBit: Int, each: Int) = List(3) { axis ->
                if (has(firstBit + axis)) { Curve.constant(Curve.whole(b, p)).also { p += 4 * each } }
                else {
                    val info = next()
                    val values = start + next().toInt()
                    Curve.Layout(info, frames).curve { if (info and SMALL != 0L) Curve.small(b, values + it * 2 * each) else Curve.whole(b, values + it * 4 * each) }
                }
            }
            if (has(0)) return (flags ushr 24) to Motion(still, { Joint.STILL.rotation }, whole)
            val translation = if (has(1)) still else if (has(2)) null else three(3, 1)
            val rotation: ((Int) -> DoubleArray)? = if (has(6)) { _ -> Joint.STILL.rotation } else if (has(7)) null else if (has(8)) turn(b, start, next().toInt() and 0xFFFF).let { r -> { _ -> r } } else {
                val info = next()
                val values = start + next().toInt()
                val turns = HashMap<Int, DoubleArray>()
                val cells = List(9) { cell -> Curve.Layout(info, frames).curve { i -> turns.getOrPut(i) { turn(b, start, b.u16(values + i * 2)) }[cell] } }
                val between = info shr 30 != 0L
                ({ frame -> DoubleArray(9) { cells[it].at(frame) }.also { if (between) straighten(it) } })
            }
            val scale = if (has(9)) whole else if (has(10)) null else three(11, 2)
            return (flags ushr 24) to Motion(translation, rotation, scale)
        }

        /** Turn number [index]: two numbers and where they go, or five that hold the first two axes, the last cell of the second in their lowest bits. */
        private fun turn(b: ByteArray, start: Int, index: Int): DoubleArray {
            if (index and PIVOT != 0) {
                val at = start + b.u32(start + 0xC).toInt() + (index and 0x7FFF) * 6
                return Joint.pivot(b.u16(at), Curve.small(b, at + 2), Curve.small(b, at + 4))
            }
            val at = start + b.u32(start + 0x10).toInt() + index * 10
            val words = List(5) { b.u16(at + it * 2).toShort().toInt() }
            val low = intArrayOf(4, 0, 1, 2, 3).fold(0) { sum, i -> sum shl 3 or (words[i] and 7) }
            val r = DoubleArray(9)
            for (i in 0..4) r[i] = (words[i] shr 3) / 4096.0
            r[5] = (low shl 19 shr 19) / 4096.0
            cross(r)
            return r
        }

        /** The third axis is square to the other two. */
        private fun cross(r: DoubleArray) {
            r[6] = r[1] * r[5] - r[2] * r[4]
            r[7] = r[2] * r[3] - r[0] * r[5]
            r[8] = r[0] * r[4] - r[1] * r[3]
        }

        private fun straighten(r: DoubleArray) {
            for (row in 0..1) {
                val length = sqrt((0..2).sumOf { r[row * 3 + it] * r[row * 3 + it] })
                if (length > 0) for (k in 0..2) r[row * 3 + k] /= length
            }
            cross(r)
        }
    }
}
