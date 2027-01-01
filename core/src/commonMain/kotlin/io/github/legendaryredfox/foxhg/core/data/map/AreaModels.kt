package io.github.legendaryredfox.foxhg.core.data.map

import io.github.legendaryredfox.foxhg.core.FoxErrorCode
import io.github.legendaryredfox.foxhg.core.FoxResult
import io.github.legendaryredfox.foxhg.core.foxErr
import io.github.legendaryredfox.foxhg.core.graphics.Nsbmd
import io.github.legendaryredfox.foxhg.core.graphics.TextureBlock
import io.github.legendaryredfox.foxhg.core.narc.Narc
import io.github.legendaryredfox.foxhg.core.project.RomProject
import io.github.legendaryredfox.foxhg.core.putU16
import io.github.legendaryredfox.foxhg.core.u16

/**
 * What an area puts in the memory of the game: the building models it loads and their file size, and the textures and palettes of its
 * ground and its buildings together.
 */
data class AreaLoad(val models: Int, val modelBytes: Int, val textureBytes: Int, val paletteBytes: Int) {
    /** Whether this is more than [other] in something the game has to find room for. */
    fun exceeds(other: AreaLoad): Boolean = modelBytes > other.modelBytes || textureBytes > other.textureBytes || paletteBytes > other.paletteBytes

    /** The larger of the two in each. */
    fun max(other: AreaLoad): AreaLoad =
        AreaLoad(maxOf(models, other.models), maxOf(modelBytes, other.modelBytes), maxOf(textureBytes, other.textureBytes), maxOf(paletteBytes, other.paletteBytes))
}

/**
 * Changes which building models an area loads: a new one goes into its list, and the textures it needs into the texture file of its buildings;
 * one that stands nowhere can go again, with the textures only it had.
 */
class AreaModels(private val project: RomProject) {
    private val areas = Areas(project)

    /**
     * What came of [add]. [shared] are textures the area already had under the name the model uses and that look different from the
     * model's own: it is drawn with those. [headers] are the maps that load the model now.
     */
    class Added(val shared: List<String>, val headers: List<Int>, val load: AreaLoad)

    /** Makes every area that map file [map] is used in load building model [model]. Areas that share their buildings with others change those too. */
    fun add(map: Int, model: Int): FoxResult<Added> = project.atomically {
        val wanted = areas.allOfMap(map).filter { model !in areas.modelsOf(it.buildingSet) }.distinctBy { it.buildingSet }
        if (wanted.isEmpty()) return@atomically foxErr(FoxErrorCode.ROM_HAS_NO, "${project.layout.areaBuildings}/$map")
        val shared = LinkedHashSet<String>()
        for (area in wanted) when (val r = addTo(area, model)) {
            is FoxResult.Ok -> shared += r.value
            is FoxResult.Err -> return@atomically r
        }
        val sets = wanted.mapTo(HashSet()) { it.buildingSet }
        FoxResult.Ok(Added(shared.toList(), areas.headersWhere { it.buildingSet in sets }, wanted.map { load(it) }.reduce(AreaLoad::max)))
    }

    private fun addTo(area: AreaData, model: Int): FoxResult<List<String>> {
        val layout = project.layout
        val lists = narc(layout.areaBuildings) ?: return foxErr(FoxErrorCode.ROM_HAS_NO, layout.areaBuildings)
        val sets = narc(layout.buildingTextures) ?: return foxErr(FoxErrorCode.ROM_HAS_NO, layout.buildingTextures)
        val list = lists.files.getOrNull(area.buildingSet)?.takeIf { it.size >= 2 } ?: return foxErr(FoxErrorCode.ROM_HAS_NO, "${layout.areaBuildings}/${area.buildingSet}")
        val file = sets.files.getOrNull(area.buildingSet) ?: return foxErr(FoxErrorCode.ROM_HAS_NO, "${layout.buildingTextures}/${area.buildingSet}")
        val modelPath = if (area.outdoor) layout.buildingModels else layout.indoorBuildingModels
        val bytes = narc(modelPath)?.files?.getOrNull(model) ?: return foxErr(FoxErrorCode.ROM_HAS_NO, "$modelPath/$model")
        val materials = when (val m = Nsbmd.parse(bytes)) {
            is FoxResult.Ok -> m.value.materials
            is FoxResult.Err -> return m
        }
        val before = areas.modelsOf(area.buildingSet)
        // The game loads model 0 by itself when the list does not have it.
        val most = if (0 in before || model == 0) MAX_MODELS else MAX_MODELS - 1
        if (before.size >= most) return foxErr(FoxErrorCode.AREA_MODELS_FULL, most)

        // An area without buildings has a file of a few bytes.
        val old = if (file.size < SMALLEST_BLOCK) TextureBlock.EMPTY else when (val t = TextureBlock.parse(file)) {
            is FoxResult.Ok -> t.value
            is FoxResult.Err -> return t
        }
        // Another area that has the model shows it as the game draws it; the textures in the model file are the next best.
        val source = areas.outdoorBySet.asSequence().filter { (set, outdoor) -> outdoor == area.outdoor && model in areas.modelsOf(set) }
            .mapNotNull { (set, _) -> sets.files.getOrNull(set)?.let { (TextureBlock.parse(it) as? FoxResult.Ok)?.value } }.firstOrNull { it.covers(materials) }
            ?: (TextureBlock.parse(bytes) as? FoxResult.Ok)?.value?.takeIf { it.covers(materials) }
            ?: if (old.covers(materials)) old else return foxErr(FoxErrorCode.MODEL_NO_TEXTURES, model)
        val new = when (val n = old.with(source, materials)) {
            is FoxResult.Ok -> n.value
            is FoxResult.Err -> return n
        }
        (write(area.buildingSet, lists, before + model, sets, new.toFile()) as? FoxResult.Err)?.let { return it }
        return FoxResult.Ok(old.differing(source, materials))
    }

    /** What came of [remove]: [headers] are the maps that do not load the model any more. */
    class Removed(val headers: List<Int>, val load: AreaLoad)

    /** The map files with building model [model] on them among those that share buildings with map file [map] and load it. */
    private fun usersOf(map: Int, model: Int, maps: List<MapFile>): List<Int> =
        areas.mapsWith(holders(map, model).mapTo(HashSet()) { it.buildingSet }).filter { m -> maps.getOrNull(m)?.buildings?.any { it.modelId == model.toLong() } == true }

    /** One area for each building set map file [map] is used with that loads [model]. */
    private fun holders(map: Int, model: Int): List<AreaData> = areas.allOfMap(map).filter { model in areas.modelsOf(it.buildingSet) }.distinctBy { it.buildingSet }

    /**
     * Makes the areas map file [map] is used in stop loading building model [model], and drops the textures that no other model of theirs
     * names. Refused while the model stands on a map that is drawn with the same buildings, where the game would show model 0.
     */
    fun remove(map: Int, model: Int): FoxResult<Removed> = project.atomically {
        if (model == 0) return@atomically foxErr(FoxErrorCode.AREA_MODEL_FIRST)
        val holders = holders(map, model)
        if (holders.isEmpty()) return@atomically foxErr(FoxErrorCode.ROM_HAS_NO, "${project.layout.areaBuildings}/$map")
        val maps = when (val m = MapFile.load(project)) {
            is FoxResult.Ok -> m.value.records
            is FoxResult.Err -> return@atomically m
        }
        val users = usersOf(map, model, maps)
        if (users.isNotEmpty()) return@atomically foxErr(FoxErrorCode.AREA_MODEL_USED, model, users.joinToString())
        for (area in holders) (removeFrom(area, model) as? FoxResult.Err)?.let { return@atomically it }
        val sets = holders.mapTo(HashSet()) { it.buildingSet }
        FoxResult.Ok(Removed(areas.headersWhere { it.buildingSet in sets }, holders.map { load(it) }.reduce(AreaLoad::max)))
    }

    private fun removeFrom(area: AreaData, model: Int): FoxResult<Unit> {
        val layout = project.layout
        val lists = narc(layout.areaBuildings) ?: return foxErr(FoxErrorCode.ROM_HAS_NO, layout.areaBuildings)
        val sets = narc(layout.buildingTextures) ?: return foxErr(FoxErrorCode.ROM_HAS_NO, layout.buildingTextures)
        val file = sets.files.getOrNull(area.buildingSet) ?: return foxErr(FoxErrorCode.ROM_HAS_NO, "${layout.buildingTextures}/${area.buildingSet}")
        val modelPath = if (area.outdoor) layout.buildingModels else layout.indoorBuildingModels
        val models = narc(modelPath)?.files ?: return foxErr(FoxErrorCode.ROM_HAS_NO, modelPath)
        fun materials(id: Int): FoxResult<List<Nsbmd.Material>> = when (val m = Nsbmd.parse(models.getOrNull(id) ?: return foxErr(FoxErrorCode.ROM_HAS_NO, "$modelPath/$id"))) {
            is FoxResult.Ok -> FoxResult.Ok(m.value.materials)
            is FoxResult.Err -> m
        }
        val left = areas.modelsOf(area.buildingSet) - model
        val gone = when (val m = materials(model)) {
            is FoxResult.Ok -> m.value
            is FoxResult.Err -> return m
        }
        // The game draws model 0 with this set too when the list does not have it.
        val kept = (left + 0).flatMap { id ->
            when (val m = materials(id)) {
                is FoxResult.Ok -> m.value
                is FoxResult.Err -> return m
            }
        }
        val block = when (val t = if (file.size < SMALLEST_BLOCK) FoxResult.Ok(TextureBlock.EMPTY) else TextureBlock.parse(file)) {
            is FoxResult.Ok -> t.value.without(gone, kept)
            is FoxResult.Err -> return t
        }
        // The game has a file of a few bytes for an area without buildings.
        val textures = if (left.isEmpty() && block.textureNames.isEmpty()) sets.files.firstOrNull { it.size < SMALLEST_BLOCK } ?: block.toFile() else block.toFile()
        return write(area.buildingSet, lists, left, sets, textures)
    }

    /** Stores the list of [models] and the [textures] of building set [set]. */
    private fun write(set: Int, lists: Narc, models: Collection<Int>, sets: Narc, textures: ByteArray): FoxResult<Unit> {
        val list = ByteArray(2 + models.size * 2).also { out -> out.putU16(0, models.size); models.forEachIndexed { i, id -> out.putU16(2 + i * 2, id) } }
        for ((path, narc, content) in listOf(Triple(project.layout.areaBuildings, lists, list), Triple(project.layout.buildingTextures, sets, textures))) {
            val written = project.write(path, Narc(narc.files.toMutableList().also { it[set] = content }, narc.nameTable).toBytes())
            if (written is FoxResult.Err) return written
        }
        return FoxResult.Ok(Unit)
    }

    private fun narc(path: String): Narc? = project.read(path)?.let { (Narc.parse(it) as? FoxResult.Ok)?.value }

    /** What the game loads for [area], with the edits of the project. */
    fun load(area: AreaData): AreaLoad = loader(project::read)(area)

    /** The most that an area of the unedited game loads, indoors or outdoors: up to here it is known to fit. */
    fun most(outdoor: Boolean): AreaLoad {
        val load = loader(project.rom::read)
        return original(project.layout.areaData).mapNotNull(AreaData::parse).filter { it.outdoor == outdoor }.map(load).reduceOrNull(AreaLoad::max) ?: AreaLoad(0, 0, 0, 0)
    }

    private fun original(path: String): List<ByteArray> = project.rom.read(path)?.let { (Narc.parse(it) as? FoxResult.Ok)?.value }?.files ?: emptyList()

    private fun loader(read: (String) -> ByteArray?): (AreaData) -> AreaLoad {
        fun files(path: String): List<ByteArray> = read(path)?.let { (Narc.parse(it) as? FoxResult.Ok)?.value }?.files ?: emptyList()
        val lists = files(project.layout.areaBuildings)
        val outdoor = files(project.layout.buildingModels).map { it.size }
        val indoor = files(project.layout.indoorBuildingModels).map { it.size }
        val ground = files(project.layout.mapTextures)
        val buildings = files(project.layout.buildingTextures)
        val sizes = HashMap<ByteArray, Pair<Int, Int>>()
        fun size(file: ByteArray?): Pair<Int, Int> = if (file == null) 0 to 0 else sizes.getOrPut(file) {
            TextureBlock.bytesOf(file)?.let { it.u16(0x0C) * 8 to it.u16(0x30) * 8 } ?: (0 to 0)
        }
        return { area ->
            val ids = lists.getOrNull(area.buildingSet)?.takeIf { it.size >= 2 }?.let { l -> List(minOf(l.u16(0), l.size / 2 - 1)) { l.u16(2 + it * 2) } } ?: emptyList()
            val models = if (area.outdoor) outdoor else indoor
            val a = size(ground.getOrNull(area.mapTextures))
            val b = size(buildings.getOrNull(area.buildingSet))
            AreaLoad(ids.size, ids.sumOf { models.getOrNull(it) ?: 0 }, a.first + b.first, a.second + b.second)
        }
    }

    companion object {
        /** The game keeps room for this many loaded building models. */
        const val MAX_MODELS = 128

        /** A shorter texture file has no textures: that of an area without buildings. */
        private const val SMALLEST_BLOCK = 16
    }
}
