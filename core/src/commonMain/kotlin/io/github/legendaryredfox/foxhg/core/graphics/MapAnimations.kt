package io.github.legendaryredfox.foxhg.core.graphics

import io.github.legendaryredfox.foxhg.core.FoxResult
import io.github.legendaryredfox.foxhg.core.narc.Narc
import io.github.legendaryredfox.foxhg.core.project.RomProject
import io.github.legendaryredfox.foxhg.core.u16
import io.github.legendaryredfox.foxhg.core.u32
import io.github.legendaryredfox.foxhg.core.u8

/**
 * What moves on the maps by itself, counted in ticks of the field, 30 a second. The ground has textures that change their picture ([groundFrames]) and
 * others that are moved ([groundMotion]); a building model has animations of its own ([ofBuilding]). Only textures: parts of a model that turn, like
 * the windmills, and materials that change their colour stay as they are.
 */
class MapAnimations(project: RomProject) {
    private val motions = files(project, project.layout.groundMotions)
    private val animations = files(project, project.layout.buildingAnimations)
    private val outdoorLists = files(project, project.layout.buildingAnimationLists)
    private val indoorLists = files(project, project.layout.indoorBuildingAnimationLists)
    private val read = HashMap<Int, Animation?>()
    private val motionRead = HashMap<Int, Nsbta?>()

    /** Ground textures that change their picture, by name. */
    val groundFrames: Map<String, GroundFrames> = files(project, project.layout.groundTextureFrames).let { files -> files.firstOrNull()?.let { GroundFrames.read(it, files.drop(1)) } ?: emptyMap() }

    /** An animation of a building model: [motion] or [pattern]. */
    class Animation(val motion: Nsbta?, val pattern: Nsbtp?) {
        val frames: Int get() = motion?.frames ?: pattern!!.frames
    }

    /** What a building model does: [always], and one of [byTime] depending on the part of the day (see [partOfDay]). */
    class OfBuilding(val always: List<Animation>, val byTime: List<Animation?>) {
        val isEmpty: Boolean get() = always.isEmpty() && byTime.all { it == null }
    }

    /** The motion file the area data names; its entry i moves the texture of material i of every ground model, whatever their names are. Null for none. */
    fun groundMotion(index: Int): Nsbta? = motionRead.getOrPut(index) { motions.getOrNull(index)?.let { (Nsbta.parse(it) as? FoxResult.Ok)?.value } }

    /**
     * The texture animations of building model [model]. Left out are those a script or the player starts, like opening doors, which the game
     * marks with other flags.
     */
    fun ofBuilding(outdoor: Boolean, model: Int): OfBuilding {
        val list = (if (outdoor) outdoorLists else indoorLists).getOrNull(model)?.takeIf { it.size >= LIST_SIZE && it[0].toInt() != 0 } ?: return NONE
        val ids = (0 until SLOTS).map { list.u32(8 + it * 4).toInt() }.takeWhile { it >= 0 }
        return when (list.u8(1)) {
            ALWAYS -> OfBuilding(ids.mapNotNull(::animation), emptyList())
            BY_TIME -> if (ids.size == SLOTS) OfBuilding(emptyList(), ids.map(::animation)) else NONE
            else -> NONE
        }
    }

    private fun animation(id: Int): Animation? = read.getOrPut(id) {
        val bytes = animations.getOrNull(id) ?: return@getOrPut null
        val motion = (Nsbta.parse(bytes) as? FoxResult.Ok)?.value
        val pattern = (Nsbtp.parse(bytes) as? FoxResult.Ok)?.value
        if (motion == null && pattern == null) null else Animation(motion, pattern)
    }

    companion object {
        const val TICKS_PER_SECOND = 30
        private const val LIST_SIZE = 24
        private const val SLOTS = 4
        private const val ALWAYS = 0
        private const val BY_TIME = 8
        private val NONE = OfBuilding(emptyList(), emptyList())

        /** The part of the day at [time] (seconds after midnight) that [OfBuilding.byTime] counts by: 0 morning, 1 day, 2 evening, 3 night. */
        fun partOfDay(time: Int): Int = when (time / 3600) { in 4..9 -> 0; in 10..16 -> 1; in 17..19 -> 2; else -> 3 }

        private fun files(project: RomProject, path: String): List<ByteArray> = project.read(path)?.let { (Narc.parse(it) as? FoxResult.Ok)?.value }?.files ?: emptyList()
    }
}

/** The pictures of a ground texture that changes: the game copies the pixels of texture `i` of [pictures] over it, its palette stays. */
class GroundFrames private constructor(val pictures: Nsbtx, private val steps: List<Pair<Int, Int>>) {
    /** Ticks until it starts again. */
    val ticks: Int = steps.sumOf { it.second }

    /** The texture of [pictures] shown at [tick]. */
    fun at(tick: Int): Int {
        var left = tick.mod(ticks)
        for ((picture, length) in steps) { if (left < length) return picture; left -= length }
        return steps.last().first
    }

    companion object {
        private const val ENTRY = 52
        private const val NAME = 16
        private const val STEPS = 18
        private const val END = 0xFF

        /** The list of textures in [table] (a count, then a name and up to 18 pairs of picture and ticks each), with the pictures of texture i in file i of [files]. */
        internal fun read(table: ByteArray, files: List<ByteArray>): Map<String, GroundFrames> {
            val out = LinkedHashMap<String, GroundFrames>()
            for (i in 0 until minOf(table.u16(0), files.size, (table.size - 4) / ENTRY)) {
                val at = 4 + i * ENTRY
                val pictures = (Nsbtx.parse(files[i]) as? FoxResult.Ok)?.value ?: continue
                val steps = (0 until STEPS).map { table.u8(at + NAME + it * 2) to table.u8(at + NAME + it * 2 + 1) }.takeWhile { it.first != END }
                if (steps.sumOf { it.second } == 0 || steps.any { it.first >= pictures.textureCount }) continue
                out[table.decodeToString(at, at + NAME).substringBefore('\u0000')] = GroundFrames(pictures, steps)
            }
            return out
        }
    }
}
