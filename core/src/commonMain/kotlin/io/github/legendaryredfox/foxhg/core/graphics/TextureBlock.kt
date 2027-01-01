package io.github.legendaryredfox.foxhg.core.graphics

import io.github.legendaryredfox.foxhg.core.FoxErrorCode
import io.github.legendaryredfox.foxhg.core.FoxResult
import io.github.legendaryredfox.foxhg.core.ascii
import io.github.legendaryredfox.foxhg.core.foxErr
import io.github.legendaryredfox.foxhg.core.parsing
import io.github.legendaryredfox.foxhg.core.putAscii
import io.github.legendaryredfox.foxhg.core.putU16
import io.github.legendaryredfox.foxhg.core.putU32
import io.github.legendaryredfox.foxhg.core.u16
import io.github.legendaryredfox.foxhg.core.u32
import io.github.legendaryredfox.foxhg.core.u8

/**
 * The TEX0 block of a texture file or model in its parts, to put textures into it; [Nsbtx] is the one that decodes the pictures. An entry
 * points into [textureData] or [paletteData], where two of them can share bytes.
 */
class TextureBlock private constructor(
    private val textures: List<Texture>,
    private val palettes: List<Palette>,
    private val textureData: ByteArray,
    private val paletteData: ByteArray,
) {
    /** [image] is the texture image parameter of the DS without the offset (repeat, size, format), [extra] the second word of the entry. */
    private class Texture(val name: String, val offset: Int, val image: Int, val extra: Long) {
        val format: Int get() = image shr 10 and 7
        val pixels: Int get() = (8 shl (image shr 4 and 7)) * (8 shl (image shr 7 and 7))
        val size: Int get() = pixels * Nsbtx.bitsOf(format) / 8
    }

    /** [flag] is 1 for a palette of 4 colours; the game can only place the others at a multiple of 16 bytes. */
    private class Palette(val name: String, val offset: Int, val flag: Int)

    val textureNames: List<String> get() = textures.map { it.name }
    val paletteNames: List<String> get() = palettes.map { it.name }

    /** The texture memory the block takes in the game, and the palette memory. */
    val textureBytes: Int get() = textureData.size
    val paletteBytes: Int get() = paletteData.size

    /** Whether everything a model with these [materials] is drawn with is here. */
    fun covers(materials: List<Nsbmd.Material>): Boolean {
        val pictures = textureNames.toSet()
        val colors = paletteNames.toSet()
        return materials.all { (it.textureName ?: return@all true) in pictures && (it.paletteName ?: return@all true) in colors }
    }

    /**
     * This block with the textures and palettes that [materials] name and it does not have yet, taken from [source]. A name that is
     * here already stays as it is, because the game finds both by their name alone.
     */
    fun with(source: TextureBlock, materials: List<Nsbmd.Material>): FoxResult<TextureBlock> {
        var pictures = textureData
        var colors = paletteData
        val newTextures = ArrayList(textures)
        val newPalettes = ArrayList(palettes)
        for (name in materials.mapNotNull { it.textureName }.distinct()) {
            if (newTextures.any { it.name == name }) continue
            val t = source.textures.firstOrNull { it.name == name } ?: return foxErr(FoxErrorCode.TEXTURE_MISSING, name)
            if (t.size == 0) return foxErr(FoxErrorCode.TEXTURE_FORMAT, t.format)
            newTextures += Texture(name, pictures.size, t.image, t.extra)
            pictures = (pictures + source.textureData.copyOfRange(t.offset, t.offset + t.size)).padded(8)
        }
        for (name in materials.mapNotNull { it.paletteName }.distinct()) {
            if (newPalettes.any { it.name == name }) continue
            val p = source.palettes.firstOrNull { it.name == name } ?: return foxErr(FoxErrorCode.TEXTURE_MISSING, name)
            // A few textures use more colours than their palette has: those that come next have to come along.
            val used = materials.filter { it.paletteName == name }.mapNotNull { m -> source.textures.firstOrNull { it.name == m.textureName } }.maxOfOrNull(source::colorsUsed) ?: 0
            val end = source.palettes.map { it.offset }.filter { it > p.offset }.minOrNull() ?: source.paletteData.size
            val length = maxOf(end - p.offset, used * 2).coerceAtMost(source.paletteData.size - p.offset)
            colors = colors.padded(16)
            newPalettes += Palette(name, colors.size, p.flag)
            colors = (colors + source.paletteData.copyOfRange(p.offset, p.offset + length)).padded(16)
        }
        if (newTextures.size > 0xFF || newPalettes.size > 0xFF || pictures.size / 8 > 0xFFFF || colors.size / 8 > 0xFFFF) return foxErr(FoxErrorCode.TEXTURE_SET_FULL)
        return FoxResult.Ok(TextureBlock(newTextures, newPalettes, pictures, colors))
    }

    /**
     * This block without the textures and palettes that the materials [gone] name and none of [kept] does, and without the bytes only they
     * had. What is here under a name that no material has stays.
     */
    fun without(gone: List<Nsbmd.Material>, kept: List<Nsbmd.Material>): TextureBlock {
        val noTextures = gone.mapNotNullTo(HashSet()) { it.textureName } - kept.mapNotNullTo(HashSet()) { it.textureName }
        val noPalettes = gone.mapNotNullTo(HashSet()) { it.paletteName } - kept.mapNotNullTo(HashSet()) { it.paletteName }
        val (oldTextures, newTextures) = textures.partition { it.name in noTextures }
        val (oldPalettes, newPalettes) = palettes.partition { it.name in noPalettes }

        /** The colours of [p] up to the next palette, and those after it that a texture drawn with it uses too. */
        fun colors(p: Palette, materials: List<Nsbmd.Material>): IntRange {
            val end = palettes.map { it.offset }.filter { it > p.offset }.minOrNull() ?: paletteData.size
            val used = materials.filter { it.paletteName == p.name }.mapNotNull { m -> textures.firstOrNull { it.name == m.textureName } }.maxOfOrNull(::colorsUsed) ?: 0
            return p.offset until maxOf(end, p.offset + used * 2).coerceAtMost(paletteData.size)
        }
        fun pixels(t: Texture) = t.offset until (if (t.size == 0) textureData.size else t.offset + t.size)
        val pictures = Cut(textureData, oldTextures.map(::pixels), newTextures.map(::pixels), 8)
        val colors = Cut(paletteData, oldPalettes.map { p -> p.offset until (palettes.map { it.offset }.filter { it > p.offset }.minOrNull() ?: paletteData.size) }, newPalettes.map { colors(it, kept) }, 16)
        return TextureBlock(
            newTextures.map { Texture(it.name, pictures.moved(it.offset), it.image, it.extra) }, newPalettes.map { Palette(it.name, colors.moved(it.offset), it.flag) },
            pictures.left, colors.left,
        )
    }

    /** [data] without the whole units of [unit] bytes that lie in a range of [gone] and touch none of [kept]. */
    private class Cut(data: ByteArray, gone: List<IntRange>, kept: List<IntRange>, private val unit: Int) {
        private val stays = BooleanArray((data.size + unit - 1) / unit) { true }.also { stays ->
            for (r in gone) for (i in (r.first + unit - 1) / unit until (if (r.last + 1 == data.size) stays.size else (r.last + 1) / unit)) stays[i] = false
            for (r in kept) if (!r.isEmpty()) for (i in r.first / unit..r.last / unit) stays[i] = true
        }

        /** How many units are left before each. */
        private val before = stays.runningFold(0) { n, stay -> if (stay) n + 1 else n }

        val left: ByteArray = stays.indices.filter { stays[it] }.fold(ArrayList<IntRange>()) { parts, i ->
            val last = parts.lastOrNull()
            if (last != null && last.last + 1 == i) parts[parts.size - 1] = last.first..i else parts += i..i
            parts
        }.map { data.copyOfRange(it.first * unit, minOf(data.size, (it.last + 1) * unit)) }.fold(ByteArray(0), ByteArray::plus)

        fun moved(offset: Int): Int = before[offset / unit] * unit + offset % unit
    }

    /** The textures of [materials] that this block and [other] both have, with other pixels or another size. */
    fun differing(other: TextureBlock, materials: List<Nsbmd.Material>): List<String> = materials.mapNotNull { it.textureName }.distinct().filter { name ->
        val mine = textures.firstOrNull { it.name == name } ?: return@filter false
        val its = other.textures.firstOrNull { it.name == name } ?: return@filter false
        mine.image != its.image || !textureData.copyOfRange(mine.offset, mine.offset + mine.size).contentEquals(other.textureData.copyOfRange(its.offset, its.offset + its.size))
    }

    /** One more than the highest colour the pixels of [t] point at. */
    private fun colorsUsed(t: Texture): Int {
        val bits = Nsbtx.bitsOf(t.format)
        val colors = Nsbtx.colorsOf(t.format)
        if (colors == 0) return 0
        return 1 + (0 until t.pixels).maxOf { i -> (textureData.u8(t.offset + i * bits / 8) shr i * bits % 8) and colors - 1 }
    }

    /** The block as it is stored. */
    fun toBytes(): ByteArray {
        val textureList = NitroDictionary.write(textureNames, 8) { i, out, at ->
            out.putU16(at, textures[i].offset / 8)
            out.putU16(at + 2, textures[i].image)
            out.putU32(at + 4, textures[i].extra)
        }
        val paletteList = NitroDictionary.write(paletteNames, 4) { i, out, at ->
            out.putU16(at, palettes[i].offset / 8)
            out.putU16(at + 2, palettes[i].flag)
        }
        val head = ByteArray(HEAD)
        val texturesAt = HEAD + textureList.size + paletteList.size
        val palettesAt = texturesAt + textureData.size
        head.putAscii(0, "TEX0")
        head.putU32(4, (palettesAt + paletteData.size).toLong())
        head.putU16(0x0C, textureData.size / 8)
        head.putU16(0x0E, HEAD)
        head.putU32(0x14, texturesAt.toLong())
        // The parts for compressed textures: none, so they are empty where the palettes start.
        head.putU16(0x1E, HEAD)
        head.putU32(0x24, palettesAt.toLong())
        head.putU32(0x28, palettesAt.toLong())
        head.putU16(0x30, paletteData.size / 8)
        head.putU16(0x32, if (palettes.any { it.flag and 1 != 0 }) 0x8000 else 0)
        head.putU16(0x34, HEAD + textureList.size)
        head.putU32(0x38, palettesAt.toLong())
        return head + textureList + paletteList + textureData + paletteData
    }

    /** A texture file (BTX0) with this block alone. */
    fun toFile(): ByteArray {
        val block = toBytes()
        val head = ByteArray(FILE_HEAD)
        head.putAscii(0, "BTX0")
        head.putU32(4, 0x0001FEFF)
        head.putU32(8, (FILE_HEAD + block.size).toLong())
        head.putU16(0x0C, 0x10)
        head.putU16(0x0E, 1)
        head.putU32(0x10, FILE_HEAD.toLong())
        return head + block
    }

    companion object {
        private const val HEAD = 0x3C
        private const val FILE_HEAD = 0x14

        /** No textures and no palettes. */
        val EMPTY = TextureBlock(emptyList(), emptyList(), ByteArray(0), ByteArray(0))

        /** Where the TEX0 block of a texture file or model starts, or -1 when it has none. */
        private fun find(bytes: ByteArray): Int {
            if (bytes.size < FILE_HEAD || bytes.ascii(0, 4).let { it != "BTX0" && it != "BMD0" }) return -1
            return (0 until bytes.u16(0xE)).map { bytes.u32(0x10 + it * 4).toInt() }.firstOrNull { it + HEAD <= bytes.size && bytes.ascii(it, 4) == "TEX0" } ?: -1
        }

        /** The TEX0 block of [bytes] as it is stored there, or null when the file has none. */
        fun bytesOf(bytes: ByteArray): ByteArray? = find(bytes).takeIf { it >= 0 }?.let { bytes.copyOfRange(it, minOf(bytes.size.toLong(), it + bytes.u32(it + 4)).toInt()) }

        fun parse(bytes: ByteArray): FoxResult<TextureBlock> = parsing("The texture file") {
            val b = bytesOf(bytes) ?: return@parsing FoxResult.Err("The file has no TEX0 block")
            if (b.u16(0x1C) != 0) return@parsing foxErr(FoxErrorCode.TEXTURE_FORMAT, 5)
            val textures = NitroDictionary.read(b, b.u16(0x0E)).map { (name, at) -> Texture(name, b.u16(at) * 8, b.u16(at + 2), b.u32(at + 4)) }
            val palettes = NitroDictionary.read(b, b.u16(0x34)).map { (name, at) -> Palette(name, b.u16(at) * 8, b.u16(at + 2)) }
            val pictures = b.u32(0x14).toInt()
            val colors = b.u32(0x38).toInt()
            FoxResult.Ok(
                TextureBlock(
                    textures, palettes, b.copyOfRange(pictures, pictures + b.u16(0x0C) * 8), b.copyOfRange(colors, colors + b.u16(0x30) * 8),
                ),
            )
        }

        private fun ByteArray.padded(to: Int): ByteArray = if (size % to == 0) this else copyOf((size + to - 1) / to * to)
    }
}
