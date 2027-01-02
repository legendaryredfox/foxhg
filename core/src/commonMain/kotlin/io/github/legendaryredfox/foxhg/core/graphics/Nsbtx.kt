package io.github.legendaryredfox.foxhg.core.graphics

import io.github.legendaryredfox.foxhg.core.FoxErrorCode
import io.github.legendaryredfox.foxhg.core.FoxResult
import io.github.legendaryredfox.foxhg.core.foxErr
import io.github.legendaryredfox.foxhg.core.parsing
import io.github.legendaryredfox.foxhg.core.putU16
import io.github.legendaryredfox.foxhg.core.u16
import io.github.legendaryredfox.foxhg.core.u32

/**
 * NSBTX / BTX0: the textures and palettes of a Nitro 3D model (overworld sprites, map tilesets). A BMD0 model file
 * with an embedded TEX0 block reads the same way. Textures are listed in the order of the file's name dictionary. Only the plain formats are decoded; the block-compressed 4x4 format (5) is not.
 */
class Nsbtx private constructor(
    private val bytes: ByteArray,
    private val textureData: Int,
    private val textures: List<Texture>,
    private val palettes: List<Int>,
    private val textureNames: List<String>,
    private val paletteNames: List<String>,
    /** Where the palette data ends in [bytes]. */
    private val paletteEnd: Int,
) {
    private class Texture(val offset: Int, val format: Int, val width: Int, val height: Int, val transparentZero: Boolean)

    val textureCount: Int get() = textures.size

    val names: List<String> get() = textureNames
    val palettesByName: List<String> get() = paletteNames

    /** What a texture can hold. [colors] is how many colours its format can use, 0 for direct colour. */
    class Info(val name: String, val width: Int, val height: Int, val format: Int, val colors: Int, val hasTransparentColor: Boolean, val hasAlpha: Boolean)

    fun info(texture: Int): Info = textures[texture].let {
        Info(textureNames[texture], it.width, it.height, it.format, colorsOf(it.format), it.transparentZero && it.format in 2..4, it.format == 1 || it.format == 6)
    }

    /**
     * The palette a texture is made for when no model says it: the one called like the texture with `_pl` behind it, else the one
     * with the same name, else the only one; null when it cannot be told.
     */
    fun paletteByName(texture: Int): Int? = listOf(textureNames[texture] + "_pl", textureNames[texture]).map(paletteNames::indexOf).firstOrNull { it >= 0 }
        ?: if (palettes.size == 1) 0 else null

    /**
     * Whether [texture], drawn with [its] palette, shows a colour that belongs to [palette]. Two palettes can be the same colours under
     * two names, and a few textures use more colours than their palette has, which are those of the next one.
     */
    fun drawsWith(texture: Int, its: Int, palette: Int): Boolean {
        val t = textures[texture]
        if (colorsOf(t.format) == 0 || palettes.isEmpty()) return false
        val from = palettes[its]
        val own = palettes[palette] until palettes[palette] + paletteSize(palette) * 2
        val bits = bitsOf(t.format)
        val start = textureData + t.offset
        val last = (0 until t.width * t.height).maxOf { i ->
            (bytes[start + i * bits / 8].toInt() and 0xFF shr i * bits % 8) and colorsOf(t.format) - 1
        }
        return from <= own.last && own.first <= from + last * 2
    }

    /** The other textures that are stored in the same bytes as [texture], so they change with it. */
    fun sharedWith(texture: Int): List<Int> {
        fun range(i: Int) = textures[i].let { it.offset until it.offset + it.width * it.height * bitsOf(it.format) / 8 }
        val own = range(texture)
        return textures.indices.filter { i -> i != texture && range(i).let { it.first <= own.last && own.first <= it.last } }
    }

    /** How many colours belong to [palette] alone: up to where the next one starts. */
    fun paletteSize(palette: Int): Int {
        val start = palettes[palette]
        return ((palettes.filter { it > start }.minOrNull() ?: paletteEnd) - start) / 2
    }

    /** A texture file with one texture replaced: the picture had [pictureColors] colours and [usedColors] are left of them. */
    class Replaced(val bytes: ByteArray, val pictureColors: Int, val usedColors: Int, val paletteChanged: Boolean)

    /**
     * The file with the picture of [texture] replaced by [image], which must have its size; nothing in the file moves. Colours are
     * rounded to those of the DS. When [palette] already holds them all it stays as it is. Otherwise its colours are replaced by those of
     * the picture, the nearest [paletteSize] of them if it has more, or with [keepPalette] each pixel takes the nearest colour the
     * palette has (the way to go when other textures use the palette too).
     */
    fun replace(texture: Int, palette: Int, image: RgbaImage, keepPalette: Boolean): FoxResult<Replaced> {
        val t = textures[texture]
        if (image.width != t.width || image.height != t.height) return foxErr(FoxErrorCode.TEXTURE_SIZE, t.width, t.height, image.width, image.height)
        val current = image(texture, palette) ?: return foxErr(FoxErrorCode.TEXTURE_FORMAT, t.format)
        val info = info(texture)
        val levels = when (t.format) { 1 -> 7; 6 -> 31; else -> 1 }
        fun level(argb: Int): Int = ((argb ushr 24) * levels + 127) / 255
        // The colour and opacity each pixel can have in this format: two pixels that are equal here are stored alike.
        fun key(argb: Int): Int = if (level(argb) == 0) TRANSPARENT else Nclr.to555(argb) or (level(argb) shl 16)
        val keys = IntArray(image.argb.size) { key(image.argb[it]) }
        val unchanged = BooleanArray(keys.size) { keys[it] == key(current.argb[it]) }
        val used = keys.filter { it != TRANSPARENT }.groupingBy { it and 0x7FFF }.eachCount()
        if (unchanged.all { it }) return FoxResult.Ok(Replaced(bytes.copyOf(), used.size, used.size, false))

        val holes = keys.count { it == TRANSPARENT }
        if (holes > 0 && t.format in 2..4 && !info.hasTransparentColor) return foxErr(FoxErrorCode.TEXTURE_TRANSPARENT, holes)

        val out = bytes.copyOf()
        val start = textureData + t.offset
        if (t.format == 7) {
            for (i in keys.indices) if (!unchanged[i]) out.putU16(start + i * 2, if (keys[i] == TRANSPARENT) 0 else keys[i] and 0x7FFF or 0x8000)
            return FoxResult.Ok(Replaced(out, used.size, used.size, false))
        }

        val paletteAt = palettes[palette]
        val first = if (info.hasTransparentColor) 1 else 0
        // Colours the decoder can reach, which can run into the next palette; only the palette's own ones are ever written.
        val readable = minOf(info.colors, (paletteEnd - paletteAt) / 2)
        var colors = (first until readable).map { bytes.u16(paletteAt + it * 2) and 0x7FFF }
        val rewrite = !keepPalette && !colors.containsAll(used.keys)
        if (rewrite) {
            val room = minOf(info.colors, paletteSize(palette)) - first
            colors = ColorReduction.reduce(used, room)
            colors.forEachIndexed { i, c -> out.putU16(paletteAt + (first + i) * 2, c) }
        }
        val indexOf = used.keys.associateWith { first + ColorReduction.nearest(it, colors) }
        val bits = bitsOf(t.format)
        for (i in keys.indices) {
            if (unchanged[i] && !rewrite) continue
            val index = if (keys[i] == TRANSPARENT) 0 else indexOf.getValue(keys[i] and 0x7FFF)
            val opacity = if (keys[i] == TRANSPARENT) 0 else keys[i] shr 16
            when (t.format) {
                1 -> out[start + i] = (index or (opacity shl 5)).toByte()
                6 -> out[start + i] = (index or (opacity shl 3)).toByte()
                4 -> out[start + i] = index.toByte()
                else -> {
                    val at = start + i * bits / 8
                    val shift = i * bits % 8
                    val mask = (1 shl bits) - 1 shl shift
                    out[at] = (out[at].toInt() and mask.inv() or (index shl shift)).toByte()
                }
            }
        }
        return FoxResult.Ok(Replaced(out, used.size, indexOf.values.distinct().size, rewrite))
    }

    fun textureIndex(name: String): Int = textureNames.indexOf(name)

    /** The texture called [name] with the palette called [paletteName] (or the first palette), as in a model's material. */
    fun image(name: String, paletteName: String?): RgbaImage? {
        val texture = textureNames.indexOf(name).takeIf { it >= 0 } ?: return null
        return image(texture, paletteNames.indexOf(paletteName).coerceAtLeast(0))
    }

    /**
     * The texture called [name] with the palette called [paletteName] after the pixels of texture [picture] of [from] were copied over its own;
     * null too when that one has another size or format.
     */
    fun imageWithPixels(name: String, paletteName: String?, from: Nsbtx, picture: Int): RgbaImage? {
        val own = textures.getOrNull(textureIndex(name)) ?: return null
        val other = from.textures.getOrNull(picture) ?: return null
        if (own.format != other.format || own.width != other.width || own.height != other.height) return null
        return image(own, paletteNames.indexOf(paletteName).coerceAtLeast(0), from.bytes, from.textureData + other.offset)
    }

    /** This file with the pixels of texture [texture] taken from texture [other] of [from], which has to have the same size and format. */
    internal fun withPixels(texture: Int, from: Nsbtx, other: Int): Nsbtx {
        val own = textures[texture]
        val new = from.textures[other]
        require(own.format == new.format && own.width == new.width && own.height == new.height)
        val out = bytes.copyOf()
        val start = from.textureData + new.offset
        from.bytes.copyInto(out, textureData + own.offset, start, start + own.width * own.height * bitsOf(own.format) / 8)
        return Nsbtx(out, textureData, textures, palettes, textureNames, paletteNames, paletteEnd)
    }

    fun toBytes(): ByteArray = bytes.copyOf()

    /** Texture [index] drawn with palette [palette] (0 when the file has fewer palettes); null if the format is not supported. */
    fun image(index: Int, palette: Int = 0): RgbaImage? = textures.getOrNull(index)?.let { image(it, palette, bytes, textureData + it.offset) }

    /** Texture [t] of this file, its pixels read from [source] at [start]. */
    private fun image(t: Texture, palette: Int, source: ByteArray, start: Int): RgbaImage? {
        // Direct colour (format 7) needs no palette, so a file without any still draws those.
        val paletteAt = palettes.getOrNull(palette) ?: palettes.firstOrNull() ?: if (t.format == 7) 0 else return null
        val pixels = t.width * t.height
        val bitsPerPixel = bitsOf(t.format).takeIf { it > 0 } ?: return null
        if (start < 0 || start.toLong() + pixels * bitsPerPixel / 8 > source.size) return null
        fun color(i: Int): Int = if (paletteAt + i * 2 + 2 <= bytes.size) Nclr.rgb555(bytes.u16(paletteAt + i * 2)) else 0
        val out = IntArray(pixels) { k ->
            when (t.format) {
                2 -> (source[start + k / 4].toInt() shr ((k % 4) * 2)) and 3
                3 -> (source[start + k / 2].toInt() shr ((k % 2) * 4)) and 15
                4 -> source[start + k].toInt() and 0xFF
                1 -> source[start + k].toInt() and 31 // colour index; alpha below
                6 -> source[start + k].toInt() and 7
                else -> source.u16(start + k * 2)
            }.let { v ->
                when (t.format) {
                    7 -> if (v and 0x8000 == 0) 0 else Nclr.rgb555(v)
                    1 -> color(v).withAlpha((source[start + k].toInt() and 0xFF) shr 5, 7)
                    6 -> color(v).withAlpha((source[start + k].toInt() and 0xFF) shr 3, 31)
                    else -> if (v == 0 && t.transparentZero) 0 else color(v)
                }
            }
        }
        return RgbaImage(t.width, t.height, out)
    }

    private fun Int.withAlpha(level: Int, max: Int): Int = if (level == 0) 0 else (this and 0xFFFFFF) or ((level * 255 / max) shl 24)

    companion object {
        /** No colour: a pixel that is not drawn. */
        private const val TRANSPARENT = -1

        /** Bits per pixel of a format, 0 for those that are not supported. */
        internal fun bitsOf(format: Int): Int = when (format) { 1, 4, 6 -> 8; 2 -> 2; 3 -> 4; 7 -> 16; else -> 0 }

        /** Colours a pixel of a format can choose from, 0 when it needs no palette. */
        internal fun colorsOf(format: Int): Int = when (format) { 1 -> 32; 2 -> 4; 3 -> 16; 4 -> 256; 6 -> 8; else -> 0 }

        private fun names(bytes: ByteArray, at: Int, count: Int): List<String> = (0 until count).map { i ->
            val start = at + i * 16
            if (start + 16 > bytes.size) "" else bytes.decodeToString(start, start + 16).substringBefore('\u0000')
        }

        fun parse(bytes: ByteArray): FoxResult<Nsbtx> = parsing("The texture file") { parseChecked(bytes) }

        private fun parseChecked(bytes: ByteArray): FoxResult<Nsbtx> {
            if (bytes.size < 0x14 || bytes.decodeToString(0, 4).let { it != "BTX0" && it != "BMD0" }) return FoxResult.Err("Not an NSBTX file")
            val blockCount = bytes.u16(0xE)
            var block = -1
            for (i in 0 until blockCount) {
                val at = bytes.u32(0x10 + i * 4).toInt()
                if (at + 0x40 <= bytes.size && bytes.decodeToString(at, at + 4) == "TEX0") block = at
            }
            if (block < 0) return FoxResult.Err("NSBTX has no TEX0 block")
            val textureData = block + bytes.u32(block + 0x14).toInt()
            val paletteDictionary = block + bytes.u32(block + 0x34).toInt()
            val paletteData = block + bytes.u32(block + 0x38).toInt()
            val textureCount = bytes[block + 0x3D].toInt() and 0xFF
            // A dictionary is a 16 byte head and 4 bytes per entry, then the entries.
            val entries = block + 0x3C + 0x10 + textureCount * 4
            if (entries + textureCount * 8 > bytes.size) return FoxResult.Err("NSBTX texture list is outside the file")
            val textures = (0 until textureCount).map { i ->
                val param = bytes.u16(entries + i * 8 + 2)
                Texture(
                    offset = bytes.u16(entries + i * 8) * 8,
                    format = (param shr 10) and 7,
                    width = 8 shl ((param shr 4) and 7),
                    height = 8 shl ((param shr 7) and 7),
                    transparentZero = (param shr 13) and 1 != 0,
                )
            }
            val paletteCount = bytes[paletteDictionary + 1].toInt() and 0xFF
            val paletteEntries = paletteDictionary + 0x10 + paletteCount * 4
            if (paletteEntries + paletteCount * 4 > bytes.size) return FoxResult.Err("NSBTX palette list is outside the file")
            val palettes = (0 until paletteCount).map { paletteData + bytes.u16(paletteEntries + it * 4) * 8 }
            val textureNames = names(bytes, entries + textureCount * 8, textureCount)
            val paletteNames = names(bytes, paletteEntries + paletteCount * 4, paletteCount)
            val paletteEnd = minOf(bytes.size, paletteData + bytes.u16(block + 0x30) * 8)
            return FoxResult.Ok(Nsbtx(bytes, textureData, textures, palettes, textureNames, paletteNames, paletteEnd))
        }
    }
}
