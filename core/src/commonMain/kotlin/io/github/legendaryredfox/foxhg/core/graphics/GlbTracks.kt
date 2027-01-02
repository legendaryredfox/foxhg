package io.github.legendaryredfox.foxhg.core.graphics

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.hypot
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/** The values of one thing that moves as glTF keeps them: [values] at [ticks], and between two of them either the first ([jumps]) or what lies between. */
internal class GlbTrack(val ticks: List<Int>, val values: List<DoubleArray>, val jumps: Boolean) {
    companion object {
        /**
         * The track of a value for each tick, without the ticks that follow from their neighbours. With [again] it starts over after the last one: it then goes
         * on to the first value when that is as near as the others are. A step of more than [leap] makes it jump all the way. With
         * [turns] the values are quaternions. With [periods] a value looks the same after a whole number of them.
         */
        fun of(all: List<DoubleArray>, again: Boolean, leap: Double = Double.MAX_VALUE, turns: Boolean = false, jumps: Boolean = false, periods: List<Double?>? = null): GlbTrack {
            val values = all.toMutableList()
            if (turns) for (i in 1 until values.size) if (dot(values[i - 1], values[i]) < 0) values[i] = negative(values[i])
            fun distance(a: DoubleArray, b: DoubleArray) = a.indices.maxOf { abs(a[it] - b[it]) }
            val widest = values.zipWithNext().maxOfOrNull { (a, b) -> distance(a, b) } ?: 0.0
            val steps = jumps || widest > leap
            if (again) {
                val first = all.first().let { a ->
                    if (turns && dot(values.last(), a) < 0) negative(a)
                    else if (periods != null) DoubleArray(a.size) { i -> periods[i]?.let { p -> a[i] - ((a[i] - values.last()[i]) / p).roundToInt() * p } ?: a[i] }
                    else a
                }
                values += if (!steps && distance(values.last(), first) <= widest * 3) first else values.last()
            }
            val kept = arrayListOf(0)
            if (steps) {
                for (i in 1 until values.size) if (distance(values[i], values[i - 1]) > NOTHING || i == values.lastIndex && again) kept += i
            } else {
                var from = 0
                while (from < values.lastIndex) {
                    var to = from + 1
                    while (to < values.lastIndex && (from + 1..to).all { k -> distance(values[k], between(values[from], values[to + 1], (k - from).toDouble() / (to + 1 - from), turns)) <= NOTHING }) to++
                    kept += to
                    from = to
                }
                if (!again && kept.size == 2 && distance(values[0], values[kept[1]]) <= NOTHING) kept.removeAt(1)
            }
            return GlbTrack(kept, kept.map(values::get), steps)
        }

        /** What lies at [part] of the way from [a] to [b], as a glTF viewer finds it. */
        fun between(a: DoubleArray, b: DoubleArray, part: Double, turns: Boolean): DoubleArray {
            val cosine = if (turns) abs(dot(a, b)) else 1.0
            val sign = if (turns && dot(a, b) < 0) -1.0 else 1.0
            if (cosine > 0.99999) return DoubleArray(a.size) { a[it] + (b[it] * sign - a[it]) * part }.also { if (turns) { val l = sqrt(dot(it, it)); for (k in it.indices) it[k] /= l } }
            val angle = acos(cosine)
            return DoubleArray(a.size) { (a[it] * sin(angle * (1 - part)) + b[it] * sign * sin(angle * part)) / sin(angle) }
        }

        private fun dot(a: DoubleArray, b: DoubleArray) = a.indices.sumOf { a[it] * b[it] }
        private fun negative(a: DoubleArray) = DoubleArray(a.size) { -a[it] }
        /** Small enough for the far end of a part that is a hundred tiles wide. */
        private const val NOTHING = 2e-5
    }
}

/**
 * A texture matrix as glTF has it (`KHR_texture_transform`): the coordinates are scaled, turned by [angle] and moved. [skew] is how far that is from
 * the matrix, which scales after it turned and so can lean; 0 when it does not.
 */
internal class TexturePlace(val moveS: Double, val moveT: Double, val angle: Double, val scaleS: Double, val scaleT: Double, val skew: Double) {
    companion object {
        fun of(m: TextureMatrix): TexturePlace {
            val across = hypot(m.ss, m.ts)
            val down = hypot(m.st, m.tt) * if (m.ss * m.tt - m.st * m.ts < 0) -1 else 1
            val angle = if (across > 0) kotlin.math.atan2(-m.ts, m.ss) else kotlin.math.atan2(m.st * down, m.tt * down)
            val skew = maxOf(abs(sin(angle) * down - m.st), abs(kotlin.math.cos(angle) * down - m.tt))
            return TexturePlace(m.s1, m.t1, angle, across, down, skew)
        }

        /** [values] with whole steps of [period] taken out of each, so none is more than half a period from the one before; a null period leaves them. */
        fun without(values: List<Double>, period: Double?): List<Double> {
            if (period == null) return values
            var last = values.first()
            return values.map { v -> (v - ((v - last) / period).roundToInt() * period).also { last = it } }
        }

        const val ROUND = 2 * PI
    }
}
