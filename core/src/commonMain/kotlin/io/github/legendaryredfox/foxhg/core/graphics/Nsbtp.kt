package io.github.legendaryredfox.foxhg.core.graphics

import io.github.legendaryredfox.foxhg.core.FoxResult
import io.github.legendaryredfox.foxhg.core.parsing
import io.github.legendaryredfox.foxhg.core.u16
import io.github.legendaryredfox.foxhg.core.u32
import io.github.legendaryredfox.foxhg.core.u8

/** NSBTP / BTP0: materials that change their texture from one frame to another, like a screen or a lit window. Only the first animation is read. */
class Nsbtp private constructor(val frames: Int, val entries: List<Entry>) {
    /** From frame [start] on the material has this texture and palette. */
    class Key(val start: Int, val texture: String, val palette: String?)

    /** What the material called [name] shows. */
    class Entry(val name: String, val keys: List<Key>) {
        fun at(frame: Int): Key = keys.lastOrNull { it.start <= frame } ?: keys.first()
    }

    companion object {
        private const val NAME = 16

        fun parse(bytes: ByteArray): FoxResult<Nsbtp> = parsing("The texture pattern") {
            val animation = Nsbta.firstAnimation(bytes, "BTP0", "PAT0") ?: return@parsing FoxResult.Err("Not an NSBTP file")
            fun names(count: Int, offset: Int) = List(count) { i ->
                val at = animation + bytes.u16(offset) + i * NAME
                bytes.decodeToString(at, at + NAME).substringBefore('\u0000')
            }
            val textures = names(bytes.u8(animation + 6), animation + 8)
            val palettes = names(bytes.u8(animation + 7), animation + 10)
            val entries = NitroDictionary.read(bytes, animation + 12).map { (name, at) ->
                val keys = animation + bytes.u16(at + 6)
                Entry(name, List(bytes.u32(at).toInt()) { i -> (keys + i * 4).let { Key(bytes.u16(it), textures[bytes.u8(it + 2)], palettes.getOrNull(bytes.u8(it + 3))) } })
            }
            if (bytes.u16(animation + 4) == 0 || entries.any { it.keys.isEmpty() }) return@parsing FoxResult.Err("The NSBTP file has no frames")
            FoxResult.Ok(Nsbtp(bytes.u16(animation + 4), entries))
        }
    }
}
