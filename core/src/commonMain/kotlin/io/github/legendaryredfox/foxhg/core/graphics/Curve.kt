package io.github.legendaryredfox.foxhg.core.graphics

import io.github.legendaryredfox.foxhg.core.u16
import io.github.legendaryredfox.foxhg.core.u32

/**
 * A number of an animation that changes from frame to frame: one of [values] per frame, or a single one that stays. With a [step] of 2 or 4 only
 * every second or fourth frame up to frame [last] has its own, and those between are on the way from one to the next.
 */
internal class Curve(private val values: DoubleArray, private val step: Int = 1, private val last: Int = 0) {
    fun at(frame: Int): Double {
        if (values.size == 1) return values[0]
        if (step == 1) return values[frame]
        if (frame >= last) return values[last / step + frame - last]
        val from = values[frame / step]
        return from + (values[frame / step + 1] - from) * (frame % step) / step
    }

    /** How the numbers of a curve are stored, from the word in front of them: bits 16-28 the last frame of the steps, bits 30 and 31 the steps. */
    class Layout(info: Long, private val frames: Int, last: Int = (info shr 16 and 0x1FFF).toInt()) {
        private val step = when ((info shr 30).toInt() and 3) { 0 -> 1; 1 -> 2; else -> 4 }
        private val last = last / step * step
        private val count = if (step == 1) frames else this.last / step + frames - this.last

        /** The curve of the numbers [read] finds for 0, 1, 2 and so on. */
        fun curve(read: (Int) -> Double) = Curve(DoubleArray(count) { read(it) }, step, last)
    }

    companion object {
        private const val ONE = 4096.0

        fun constant(value: Double) = Curve(doubleArrayOf(value))

        /** A fixed point number of 16 bits. */
        fun small(b: ByteArray, at: Int): Double = b.u16(at).toShort() / ONE

        /** A fixed point number of 32 bits. */
        fun whole(b: ByteArray, at: Int): Double = b.u32(at).toInt() / ONE
    }
}
