package io.github.legendaryredfox.foxhg.core.graphics

import io.github.legendaryredfox.foxhg.core.FoxErrorCode
import io.github.legendaryredfox.foxhg.core.FoxResult
import io.github.legendaryredfox.foxhg.core.data.map.Areas
import io.github.legendaryredfox.foxhg.core.data.map.MapFile
import io.github.legendaryredfox.foxhg.core.data.map.MapUsages
import io.github.legendaryredfox.foxhg.core.foxErr
import io.github.legendaryredfox.foxhg.core.game.GameLayout
import io.github.legendaryredfox.foxhg.core.narc.Narc
import io.github.legendaryredfox.foxhg.core.project.RomProject

/** The archives with the textures of the 3D maps. */
enum class TextureArchive(val path: (GameLayout) -> String) {
    /** The ground of the maps: one file per texture set, picked by the area data. */
    TILESETS({ it.mapTextures }),

    /**
     * The buildings: one file per building set, picked by the area data too. The model files hold the same textures again, but the game does not use
     * those.
     */
    BUILDINGS({ it.buildingTextures }),
}

/** The texture files of one [archive] of a project: which palette each texture is drawn with, and writing a changed file back. */
class TextureFiles private constructor(private val project: RomProject, val archive: TextureArchive, private var narc: Narc, private val original: Narc?) {
    private val path: String get() = archive.path(project.layout)
    private val textures = HashMap<Int, Nsbtx?>()
    private val pairs = HashMap<Int, Map<String, String?>>()

    val count: Int get() = narc.files.size

    /** The textures of file [index]; null when it has none. */
    fun textures(index: Int): Nsbtx? = textures.getOrPut(index) { narc.files.getOrNull(index)?.let { (Nsbtx.parse(it) as? FoxResult.Ok)?.value } }

    fun isEdited(index: Int): Boolean = original != null && !narc.files[index].contentEquals(original.files.getOrNull(index))

    private val usages: MapUsages by lazy { MapUsages(project) }
    private val areas: Areas by lazy { Areas(project, usages) }
    private val headers = HashMap<Int, List<Int>>()
    private val maps: List<ByteArray> by lazy { files(project.layout.maps) }

    private val outdoorModels: List<ByteArray> by lazy { files(project.layout.buildingModels) }
    private val indoorModels: List<ByteArray> by lazy { files(project.layout.indoorBuildingModels) }

    private fun files(path: String): List<ByteArray> = project.read(path)?.let { (Narc.parse(it) as? FoxResult.Ok)?.value }?.files ?: emptyList()

    /** The headers of the maps drawn with file [index], in order. */
    fun headersOf(index: Int): List<Int> = headers.getOrPut(index) {
        areas.headersWhere { (if (archive == TextureArchive.TILESETS) it.mapTextures else it.buildingSet) == index }
    }

    /** The palette name of each texture of file [index] that a model draws, as its material says. */
    private fun modelPairs(index: Int): Map<String, String?> = pairs.getOrPut(index) {
        val models = when (archive) {
            TextureArchive.BUILDINGS -> (if (areas.outdoorBySet[index] == false) indoorModels else outdoorModels).let { all -> areas.modelsOf(index).mapNotNull(all::getOrNull) }
            TextureArchive.TILESETS -> headersOf(index).toSet().let { headers ->
                maps.indices.filter { m -> usages.of(m).any { it.header in headers } }.mapNotNull { (MapFile.SPEC.parse(maps[it]) as? FoxResult.Ok)?.value?.model }
            }
        }
        val out = LinkedHashMap<String, String?>()
        for (bytes in models) for (m in (Nsbmd.parse(bytes) as? FoxResult.Ok)?.value?.materials.orEmpty()) m.textureName?.let { out.putIfAbsent(it, m.paletteName) }
        out
    }

    /** The palette [texture] of file [index] is drawn with: the one of the model that uses it, else the one with a matching name, else the first. */
    fun paletteOf(index: Int, texture: Int): Int {
        val file = textures(index) ?: return 0
        val named = modelPairs(index)[file.names[texture]]?.let(file.palettesByName::indexOf)?.takeIf { it >= 0 }
        return named ?: file.paletteByName(texture) ?: 0
    }

    /** The other textures of file [index] that are drawn with the colours of [palette]: they change when the palette does. */
    fun paletteUsers(index: Int, texture: Int, palette: Int): List<Int> {
        val file = textures(index) ?: return emptyList()
        return file.names.indices.filter { it != texture && file.drawsWith(it, paletteOf(index, it), palette) }
    }

    /** Replaces a texture of file [index] (see [Nsbtx.replace]) and writes the archive to the project. */
    fun replace(index: Int, texture: Int, palette: Int, image: RgbaImage, keepPalette: Boolean): FoxResult<Nsbtx.Replaced> {
        val file = textures(index) ?: return foxErr(FoxErrorCode.ROM_HAS_NO, "$path/$index")
        val replaced = when (val r = file.replace(texture, palette, image, keepPalette)) {
            is FoxResult.Ok -> r.value
            is FoxResult.Err -> return r
        }
        return when (val w = store(index, replaced.bytes)) {
            is FoxResult.Ok -> FoxResult.Ok(replaced)
            is FoxResult.Err -> w
        }
    }

    /** Puts back the ROM's own file [index]. */
    fun revert(index: Int): FoxResult<Unit> = original?.files?.getOrNull(index)?.let { store(index, it) } ?: foxErr(FoxErrorCode.ROM_HAS_NO, "$path/$index")

    private fun store(index: Int, bytes: ByteArray): FoxResult<Unit> {
        val next = Narc(narc.files.toMutableList().also { it[index] = bytes }, narc.nameTable)
        val written = project.write(path, next.toBytes())
        if (written is FoxResult.Ok) {
            narc = next
            textures.remove(index)
        }
        return written
    }

    companion object {
        fun load(project: RomProject, archive: TextureArchive): FoxResult<TextureFiles> {
            val path = archive.path(project.layout)
            val bytes = project.read(path) ?: return foxErr(FoxErrorCode.ROM_HAS_NO, path)
            return when (val n = Narc.parse(bytes)) {
                is FoxResult.Ok -> FoxResult.Ok(TextureFiles(project, archive, n.value, project.rom.read(path)?.let { (Narc.parse(it) as? FoxResult.Ok)?.value }))
                is FoxResult.Err -> FoxResult.Err("$path: ${n.message}")
            }
        }
    }
}
