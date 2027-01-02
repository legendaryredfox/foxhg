package io.github.legendaryredfox.foxhg.core.graphics

import io.github.legendaryredfox.foxhg.core.FoxErrorCode
import io.github.legendaryredfox.foxhg.core.FoxResult
import io.github.legendaryredfox.foxhg.core.foxErr
import io.github.legendaryredfox.foxhg.core.narc.Narc
import io.github.legendaryredfox.foxhg.core.project.RomProject

/**
 * The pictures of the ground textures that change by themselves, like the sea and the flowers ([GroundFrames]), to replace them. They have no colours
 * of their own: the game copies their pixels over those of the texture of that name in the tileset of the map, which also has the palette. So
 * the same pixels are seen in the colours of every tileset with that texture.
 */
class GroundPictures private constructor(private val project: RomProject, private var narc: Narc, private val original: Narc?, private val tilesets: TextureFiles) {
    private val path: String get() = project.layout.groundTextureFrames

    /** The textures by name, in the order of the files. */
    val names: List<String> = GroundFrames.names(narc.files[0]).take(narc.files.size - 1)
    private val files = arrayOfNulls<Nsbtx>(names.size)
    private val palettes = HashMap<Pair<Int, Int>, Pair<Int, Int>?>()

    /** The pictures of texture [index]; null when they cannot be read. */
    fun pictures(index: Int): Nsbtx? = files.getOrNull(index) ?: narc.files.getOrNull(index + 1)?.let { (Nsbtx.parse(it) as? FoxResult.Ok)?.value }?.also { files[index] = it }

    /** The order the pictures are shown in, as picture and ticks. */
    fun steps(index: Int): List<Pair<Int, Int>> = GroundFrames.read(narc.files[0], narc.files.drop(1))[names[index]]?.steps ?: emptyList()

    /** The tilesets that have texture [index] as the pictures need it, those of maps first. */
    fun tilesetsWith(index: Int): List<Int> = (0 until tilesets.count).filter { colors(index, it) != null && image(index, 0, it) != null }.sortedBy { tilesets.headersOf(it).isEmpty() }

    /** Where [tileset] has texture [index] and its palette. */
    private fun colors(index: Int, tileset: Int): Pair<Int, Int>? = palettes.getOrPut(index to tileset) {
        tilesets.textures(tileset)?.textureIndex(names[index])?.takeIf { it >= 0 }?.let { it to tilesets.paletteOf(tileset, it) }
    }

    /** Picture [picture] of texture [index] in the colours of [tileset]. */
    fun image(index: Int, picture: Int, tileset: Int): RgbaImage? {
        val colors = tilesets.textures(tileset) ?: return null
        return colors.imageWithPixels(names[index], colors.palettesByName.getOrNull(colors(index, tileset)?.second ?: return null), pictures(index) ?: return null, picture)
    }

    fun isEdited(index: Int): Boolean = original != null && !narc.files[index + 1].contentEquals(original.files.getOrNull(index + 1))

    /** Replaces picture [picture] of texture [index] by [image]: each pixel takes the nearest colour that [tileset] has for this texture. */
    fun replace(index: Int, picture: Int, tileset: Int, image: RgbaImage): FoxResult<Nsbtx.Replaced> {
        val file = pictures(index) ?: return foxErr(FoxErrorCode.ROM_HAS_NO, "$path/${index + 1}")
        val now = image(index, picture, tileset)
        val colors = tilesets.textures(tileset)
        val (texture, palette) = colors(index, tileset).takeIf { now != null } ?: return foxErr(FoxErrorCode.TEXTURE_MISSING, names[index])
        // the tileset with these pixels and then the new ones: its texture then has the bytes that belong in the file
        val before = colors!!.withPixels(texture, file, picture)
        val made = when (val r = before.replace(texture, palette, image, keepPalette = true)) {
            is FoxResult.Ok -> r.value
            is FoxResult.Err -> return r
        }
        val source = when (val r = Nsbtx.parse(made.bytes)) {
            is FoxResult.Ok -> r.value
            is FoxResult.Err -> return r
        }
        val next = file.withPixels(picture, source, texture)
        return when (val w = store(index, next.toBytes())) {
            is FoxResult.Ok -> FoxResult.Ok(made)
            is FoxResult.Err -> w
        }
    }

    /** Puts back the pictures texture [index] has in the ROM. */
    fun revert(index: Int): FoxResult<Unit> = original?.files?.getOrNull(index + 1)?.let { store(index, it) } ?: foxErr(FoxErrorCode.ROM_HAS_NO, "$path/${index + 1}")

    private fun store(index: Int, bytes: ByteArray): FoxResult<Unit> {
        val next = Narc(narc.files.toMutableList().also { it[index + 1] = bytes }, narc.nameTable)
        val written = project.write(path, next.toBytes())
        if (written is FoxResult.Ok) {
            narc = next
            files[index] = null
        }
        return written
    }

    companion object {
        /** The pictures of [project], seen in the colours of its [tilesets]. */
        fun load(project: RomProject, tilesets: TextureFiles): FoxResult<GroundPictures> {
            val path = project.layout.groundTextureFrames
            val bytes = project.read(path) ?: return foxErr(FoxErrorCode.ROM_HAS_NO, path)
            return when (val n = Narc.parse(bytes)) {
                is FoxResult.Ok -> if (n.value.files.isEmpty()) foxErr(FoxErrorCode.ROM_HAS_NO, path)
                else FoxResult.Ok(GroundPictures(project, n.value, project.rom.read(path)?.let { (Narc.parse(it) as? FoxResult.Ok)?.value }, tilesets))
                is FoxResult.Err -> FoxResult.Err("$path: ${n.message}")
            }
        }
    }
}
