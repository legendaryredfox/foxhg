package io.github.legendaryredfox.foxhg.core.graphics

import kotlin.math.sqrt

/**
 * Where a part of a model stands: its corners are scaled by [scale], turned by [turn] (a quaternion: x, y, z, w) and moved by [move], in tiles. [skew] is how
 * far that is from the place the model gives it, which can lean when it is scaled and then turned; 0 when it does not.
 */
class PartPlace(val move: DoubleArray, val turn: DoubleArray, val scale: DoubleArray, val skew: Double) {
    fun isLike(other: PartPlace): Boolean = near(move, other.move) && near(scale, other.scale) &&
        kotlin.math.abs(turn.indices.sumOf { turn[it] * other.turn[it] }) > 1 - 1e-9

    private fun near(a: DoubleArray, b: DoubleArray) = a.indices.all { kotlin.math.abs(a[it] - b[it]) < 1e-5 }

    companion object {
        /** The turn that takes x, y and z to the directions in [axes], one after the other. */
        internal fun quaternion(axes: DoubleArray): DoubleArray {
            fun m(row: Int, column: Int) = axes[column * 3 + row]
            val trace = m(0, 0) + m(1, 1) + m(2, 2)
            val q = if (trace > 0) doubleArrayOf(m(2, 1) - m(1, 2), m(0, 2) - m(2, 0), m(1, 0) - m(0, 1), trace + 1)
            else {
                val i = (0..2).maxBy { m(it, it) }
                val j = (i + 1) % 3
                val k = (i + 2) % 3
                DoubleArray(4).also {
                    it[i] = 1 + m(i, i) - m(j, j) - m(k, k)
                    it[j] = m(j, i) + m(i, j)
                    it[k] = m(k, i) + m(i, k)
                    it[3] = m(k, j) - m(j, k)
                }
            }
            val length = sqrt(q.sumOf { it * it })
            return DoubleArray(4) { q[it] / length }
        }
    }
}

/**
 * What holds each corner of a part of a model: up to [EACH] numbers of [places] and [backs] in [bone] with their part of 1 in [share]. A back is the
 * matrix (12 numbers, in model units) from the model as it was made to the node; null where the corners are made for the node. Nearly all parts
 * have one place for all corners; skins have more.
 */
class Bones(val places: List<Int>, val backs: List<DoubleArray?>, val bone: IntArray, val share: FloatArray) {
    /** The one place that holds all corners, or null for a skin. */
    val single: Int? get() = places.singleOrNull()?.takeIf { backs[0] == null }

    companion object {
        const val EACH = 4
    }
}
