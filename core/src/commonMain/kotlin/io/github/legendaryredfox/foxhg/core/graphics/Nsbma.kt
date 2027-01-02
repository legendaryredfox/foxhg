package io.github.legendaryredfox.foxhg.core.graphics

import io.github.legendaryredfox.foxhg.core.FoxResult
import io.github.legendaryredfox.foxhg.core.parsing
import io.github.legendaryredfox.foxhg.core.u16
import io.github.legendaryredfox.foxhg.core.u32
import io.github.legendaryredfox.foxhg.core.u8
import kotlin.math.roundToInt

/** NSBMA / BMA0: materials that change their colours or how much shines through them, like a light that pulses. Only the first animation is read. */
class Nsbma private constructor(val frames: Int, val entries: List<Entry>) {
    /** What the material called [name] is in each frame. */
    class Entry internal constructor(val name: String, private val colors: List<List<Curve>>, private val alpha: Curve) {
        /** [material] in [frame], which is below [Nsbma.frames]. */
        fun at(frame: Int, material: Nsbmd.Material): Nsbmd.Material {
            fun color(i: Int) = colors[i].foldIndexed(0) { part, sum, curve -> sum or (curve.at(frame).roundToInt() shl part * 5) }
            return material.with(alpha.at(frame).roundToInt(), color(0), color(1), color(2), color(3))
        }
    }

    companion object {
        private const val CONSTANT = 0x20000000L
        private const val ALPHA = 4

        fun parse(bytes: ByteArray): FoxResult<Nsbma> = parsing("The animation of the colours") {
            val start = Nsbta.firstAnimation(bytes, "BMA0", "MAT0") ?: return@parsing FoxResult.Err("Not an NSBMA file")
            val frames = bytes.u16(start + 4)
            if (frames == 0) return@parsing FoxResult.Err("The NSBMA file has no frames")
            FoxResult.Ok(
                Nsbma(
                    frames,
                    NitroDictionary.read(bytes, start + 8).map { (name, at) ->
                        // diffuse, ambient, specular, emission and alpha: a word with a value or where the list of them is
                        fun curve(track: Int, part: (Int) -> Int): Curve {
                            val info = bytes.u32(at + track * 4)
                            val value = (info and 0xFFFF).toInt()
                            if (info and CONSTANT != 0L) return Curve.constant(part(value).toDouble())
                            return Curve.Layout(info, frames).curve { part(if (track == ALPHA) bytes.u8(start + value + it) else bytes.u16(start + value + it * 2)).toDouble() }
                        }
                        Entry(name, (0 until ALPHA).map { track -> List(3) { part -> curve(track) { it shr part * 5 and 31 } } }, curve(ALPHA) { it and 31 })
                    },
                ),
            )
        }
    }
}
