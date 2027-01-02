package io.github.legendaryredfox.foxhg.core.graphics

import io.github.legendaryredfox.foxhg.core.FoxResult
import io.github.legendaryredfox.foxhg.core.parsing
import io.github.legendaryredfox.foxhg.core.u16
import io.github.legendaryredfox.foxhg.core.u32

/**
 * NSBTA / BTA0: textures that move over their faces, like water. Only the first animation of the file is read, as in the game. Each [Entry] is for
 * one material: a building's by its name, the ground's by its place in the list (see [MapAnimations]). Curves with a value only every second
 * or fourth frame, which the files of the maps do not have, are not read.
 */
class Nsbta private constructor(val frames: Int, val entries: List<Entry>) {
    /** One value, or one per frame. */
    private class Track(val values: DoubleArray) {
        fun at(frame: Int) = values[if (values.size == 1) 0 else frame]
    }

    class Entry private constructor(val name: String, private val tracks: List<Track>) {
        /** Where the texture lies in [frame], which is below [Nsbta.frames]. */
        fun at(frame: Int): TextureMatrix = tracks.map { it.at(frame) }.let { TextureMatrix.of(it[0], it[1], sin = it[2], cos = it[3], moveS = it[4], moveT = it[5]) }

        internal companion object {
            fun read(b: ByteArray, animation: Int, name: String, at: Int, frames: Int): Entry {
                // scale s, scale t, turn, move s, move t: each has its flags at +2 and a value or the offset of a list of them at +4
                val tracks = (0 until TRACKS).flatMap { k ->
                    val flags = b.u16(at + k * 8 + 2)
                    val value = at + k * 8 + 4
                    val constant = flags and CONSTANT != 0
                    require(constant || flags and STEPS == 0) { "$name has a curve with steps" }
                    val start = if (constant) value else animation + b.u32(value).toInt()
                    val count = if (constant) 1 else frames
                    fun small(offset: Int, stride: Int) = Track(DoubleArray(count) { b.u16(start + it * stride + offset).toShort() / ONE })
                    when {
                        k == TURN -> listOf(small(0, 4), small(2, 4))
                        flags and SMALL != 0 && !constant -> listOf(small(0, 2))
                        else -> listOf(Track(DoubleArray(count) { b.u32(start + it * 4).toInt() / ONE }))
                    }
                }
                return Entry(name, tracks)
            }
        }
    }

    companion object {
        private const val TRACKS = 5
        private const val TURN = 2
        private const val SMALL = 0x1000 // 16 bit numbers
        private const val CONSTANT = 0x2000
        private const val STEPS = 0xC000
        private const val ONE = 4096.0

        fun parse(bytes: ByteArray): FoxResult<Nsbta> = parsing("The texture animation") {
            val animation = firstAnimation(bytes, "BTA0", "SRT0") ?: return@parsing FoxResult.Err("Not an NSBTA file")
            val frames = bytes.u16(animation + 4)
            if (frames == 0) return@parsing FoxResult.Err("The NSBTA file has no frames")
            FoxResult.Ok(Nsbta(frames, NitroDictionary.read(bytes, animation + 8).map { (name, at) -> Entry.read(bytes, animation, name, at, frames) }))
        }

        /** Where the first animation of a file of kind [magic] starts, whose only block is a [block]; null when it is something else. */
        internal fun firstAnimation(bytes: ByteArray, magic: String, block: String): Int? {
            if (bytes.size < 0x14 || bytes.decodeToString(0, 4) != magic) return null
            val at = bytes.u32(0x10).toInt()
            if (bytes.decodeToString(at, at + 4) != block) return null
            return NitroDictionary.read(bytes, at + 8).firstOrNull()?.let { at + bytes.u32(it.second).toInt() }
        }
    }
}
