package io.github.legendaryredfox.foxhg.core.graphics

import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * How a node of a model stands under its parent: its corners are scaled, turned and moved, in this order. The [rotation] has the directions of the
 * x, y and z axes one after the other.
 */
internal class Joint(val translation: DoubleArray, val scale: DoubleArray, val rotation: DoubleArray) {
    companion object {
        val STILL = Joint(DoubleArray(3), doubleArrayOf(1.0, 1.0, 1.0), doubleArrayOf(1.0, 0.0, 0.0, 0.0, 1.0, 0.0, 0.0, 0.0, 1.0))

        /**
         * A turn stored as two numbers: one cell ([flags] bits 0-3, row by row) is 1 or, with bit 4, -1, its row and column are 0 and the other four
         * cells are [a], [b], then [b] and [a] again with their signs changed by bits 5 and 6.
         */
        fun pivot(flags: Int, a: Double, b: Double): DoubleArray {
            val cell = flags and 0xF
            if (cell > 8) return STILL.rotation
            val rest = doubleArrayOf(a, b, if (flags and 0x20 != 0) -b else b, if (flags and 0x40 != 0) -a else a)
            var k = 0
            return DoubleArray(9) { i ->
                if (i == cell) { if (flags and 0x10 != 0) -1.0 else 1.0 }
                else if (i / 3 == cell / 3 || i % 3 == cell % 3) 0.0
                else rest[k++]
            }
        }
    }
}

/** A node in the space of its model: [corners] are three axes and a place, [normals] three axes without the scale, which does not turn the light. */
internal class Placement(private val corners: DoubleArray, private val normals: DoubleArray) {
    /** Where a node that hangs here stands. */
    fun under(joint: Joint): Placement {
        val out = DoubleArray(12)
        val turned = DoubleArray(9)
        for (row in 0..2) for (k in 0..2) {
            var corner = 0.0
            var normal = 0.0
            for (i in 0..2) {
                corner += joint.rotation[row * 3 + i] * corners[i * 3 + k]
                normal += joint.rotation[row * 3 + i] * normals[i * 3 + k]
            }
            out[row * 3 + k] = corner * joint.scale[row]
            turned[row * 3 + k] = normal
        }
        for (k in 0..2) out[9 + k] = corners[9 + k] + (0..2).sumOf { joint.translation[it] * corners[it * 3 + k] }
        return Placement(out, turned)
    }

    /** The same place, its front turned to the camera of the game; with [upright] only around the vertical axis. */
    fun facing(upright: Boolean): Placement {
        val tilt = if (upright) 0.0 else CAMERA_TILT
        val axes = doubleArrayOf(1.0, 0.0, 0.0, 0.0, cos(tilt), -sin(tilt), 0.0, sin(tilt), cos(tilt))
        return Placement(DoubleArray(12) { i -> if (i >= 9) corners[i] else axes[i] * length(i / 3) }, axes)
    }

    private fun length(row: Int) = sqrt((0..2).sumOf { corners[row * 3 + it] * corners[row * 3 + it] })

    /** Writes the corner ([x], [y], [z]) of the node to [out] as the model has it. */
    fun corner(x: Double, y: Double, z: Double, out: FloatArray, at: Int) {
        for (k in 0..2) out[at + k] = (x * corners[k] + y * corners[3 + k] + z * corners[6 + k] + corners[9 + k]).toFloat()
    }

    /** The place as a move, a turn and a scale, in tiles. */
    fun apart(): PartPlace {
        // a mirrored node turns the other way and has negative scales
        val mirror = if (normals[0] * (normals[4] * normals[8] - normals[5] * normals[7]) - normals[1] * (normals[3] * normals[8] - normals[5] * normals[6]) + normals[2] * (normals[3] * normals[7] - normals[4] * normals[6]) < 0) -1.0 else 1.0
        val axes = DoubleArray(9) { normals[it] * mirror / (0..2).sumOf { k -> normals[it / 3 * 3 + k] * normals[it / 3 * 3 + k] }.let { l -> if (l > 0) sqrt(l) else 1.0 } }
        val scale = DoubleArray(3) { row -> (0..2).sumOf { corners[row * 3 + it] * axes[row * 3 + it] } }
        val skew = (0 until 9).maxOf { kotlin.math.abs(corners[it] - scale[it / 3] * axes[it]) }
        return PartPlace(DoubleArray(3) { corners[9 + it] / 16 }, PartPlace.quaternion(axes), scale, skew)
    }

    fun normal(x: Double, y: Double, z: Double, out: FloatArray, at: Int) {
        for (k in 0..2) out[at + k] = (x * normals[k] + y * normals[3 + k] + z * normals[6 + k]).toFloat()
    }

    companion object {
        val ORIGIN = Placement(DoubleArray(12) { if (it < 9 && it % 4 == 0) 1.0 else 0.0 }, Joint.STILL.rotation)

        /** The tilt of the camera most maps use (0xDD62 as a part of a turn): 48.7 degrees down. */
        const val CAMERA_TILT = 0x229E * 2 * 3.141592653589793 / 0x10000

        /**
         * A skin that hangs on several nodes: each has a part (of 1), the matrix that takes the model in its first pose back to the node (12 numbers,
         * then 9 for the normals) and where the node is now.
         */
        fun mixed(parts: List<Triple<Double, DoubleArray, Placement>>): Placement {
            val out = DoubleArray(12)
            val turned = DoubleArray(9)
            for ((part, back, node) in parts) {
                for (row in 0..3) for (k in 0..2) {
                    for (i in 0..2) out[row * 3 + k] += part * back[row * 3 + i] * node.corners[i * 3 + k]
                    if (row == 3) out[9 + k] += part * node.corners[9 + k]
                    else for (i in 0..2) turned[row * 3 + k] += part * back[12 + row * 3 + i] * node.normals[i * 3 + k]
                }
            }
            return Placement(out, turned)
        }
    }
}
