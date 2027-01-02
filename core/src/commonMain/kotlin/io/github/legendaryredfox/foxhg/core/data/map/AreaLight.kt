package io.github.legendaryredfox.foxhg.core.data.map

import io.github.legendaryredfox.foxhg.core.project.RomProject
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/**
 * The light an area is drawn with at one time of the day: up to four lights and the four colours the materials of the ground and the buildings
 * get from it. Colours are RGB555, directions say where the light goes (x east, y up, z south).
 */
data class AreaLight(val lights: List<Light?>, val diffuse: Int, val ambient: Int, val specular: Int, val emission: Int) {
    data class Light(val color: Int, val x: Double, val y: Double, val z: Double)

    /**
     * The colour (0xRRGGBB) the DS gives a corner with the normal ([x], [y], [z]) under the lights of [mask] (bit 0 the first one), with the
     * material colours [diffuse], [ambient], [specular] and [emission]. The shine is that of the game's own camera, wherever the picture is taken from.
     */
    fun shade(
        x: Double, y: Double, z: Double, mask: Int,
        diffuse: Int = this.diffuse, ambient: Int = this.ambient, specular: Int = this.specular, emission: Int = this.emission,
    ): Int {
        var out = 0
        for (shift in intArrayOf(0, 5, 10)) {
            fun part(color: Int) = (color shr shift and 31).toDouble()
            var level = part(emission)
            lights.forEachIndexed { i, light ->
                if (light == null || mask shr i and 1 == 0) return@forEachIndexed
                val facing = max(0.0, -(light.x * x + light.y * y + light.z * z))
                // halfway between the light and the line of sight
                val hy = light.y + SIGHT_Y
                val hz = light.z + SIGHT_Z
                val half = -(light.x * x + hy * y + hz * z)
                val shine = if (half <= 0) 0.0 else max(0.0, 2 * half * half / (light.x * light.x + hy * hy + hz * hz) - 1)
                level += part(light.color) * (part(ambient) + part(diffuse) * facing + part(specular) * shine) / 32
            }
            out = (out shl 8) or (min(31, level.toInt()) * 255 / 31) // the DS keeps 5 bits
        }
        return out
    }

    companion object {
        /** The tilt of the camera most maps use (0xDD62 as a part of a turn): 48.7 degrees down. */
        private const val TILT = 0x229E * 2 * 3.141592653589793 / 0x10000
        private val SIGHT_Y = -sin(TILT)
        private val SIGHT_Z = -cos(TILT)
    }
}

/**
 * A light file (`data/area00light.txt` and so on), plain text: for each part of the day the time it ends, four lights (on, red, green, blue
 * and the direction in 1/4096) and the diffuse, ambient, specular and emission colours, then `EOF`. Times count in steps of two seconds.
 */
class AreaLights private constructor(private val parts: List<Pair<Int, AreaLight>>) {
    /** The light at [seconds] after midnight: that of the first part that ends later, and the first one when there is none. */
    fun at(seconds: Int): AreaLight = (parts.firstOrNull { it.first > seconds / 2 } ?: parts.first()).second

    /** When each part of the day ends, in seconds after midnight. */
    val ends: List<Int> get() = parts.map { it.first * 2 }

    companion object {
        private const val LINES = 9

        /** The lights in [bytes], or null when it is not such a file. */
        fun parse(bytes: ByteArray): AreaLights? {
            val lines = bytes.decodeToString().lines().map(String::trim).filter(String::isNotEmpty).takeWhile { it != "EOF" }
                .map { line -> line.trimEnd(',').split(',').map { it.trim().toIntOrNull() ?: return null } }
            if (lines.isEmpty() || lines.size % LINES != 0) return null
            return AreaLights(
                lines.chunked(LINES).map { part ->
                    if (part[0].size != 1 || (1..4).any { part[it].size != 7 } || (5..8).any { part[it].size != 3 }) return null
                    val lights = part.subList(1, 5).map { l ->
                        if (l[0] == 0) null else AreaLight.Light(rgb(l[1], l[2], l[3]), direction(l[4]), direction(l[5]), direction(l[6]))
                    }
                    val (diffuse, ambient, specular, emission) = part.subList(5, 9).map { rgb(it[0], it[1], it[2]) }
                    part[0][0] to AreaLight(lights, diffuse, ambient, specular, emission)
                },
            )
        }

        /** The lights of areas with light type [type] (see [AreaData.light]); null when the project does not have the file. */
        fun load(project: RomProject, type: Int): AreaLights? = project.layout.areaLights.let { it.getOrNull(type) ?: it[1] }.let(project::read)?.let(::parse)

        /**
         * A part of a direction as the DS keeps it: 10 bits with a sign, so 4096 is not 1 but -1. The third light of the towns, (0, 0, 4096) in the
         * file, shines north on the windows that face the camera and lights them up at night.
         */
        private fun direction(value: Int): Double = (value shr 3 shl 22 shr 22) / 512.0

        private fun rgb(r: Int, g: Int, b: Int) = (r and 31) or ((g and 31) shl 5) or ((b and 31) shl 10)
    }
}
