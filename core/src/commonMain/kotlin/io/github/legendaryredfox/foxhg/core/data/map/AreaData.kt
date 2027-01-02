package io.github.legendaryredfox.foxhg.core.data.map

import io.github.legendaryredfox.foxhg.core.FoxResult
import io.github.legendaryredfox.foxhg.core.data.mapheader.MapHeader
import io.github.legendaryredfox.foxhg.core.narc.Narc
import io.github.legendaryredfox.foxhg.core.project.RomProject
import io.github.legendaryredfox.foxhg.core.u16

/**
 * What the maps of an area are drawn with (8 bytes). [buildingSet] picks both the list of the building models the area loads and their
 * textures, [mapTextures] the textures of the ground, and [outdoor] says which of the two archives the model ids belong to. [light] picks the
 * light file (see [AreaLights]); with 0 the models keep the colours of their own materials under it.
 */
data class AreaData(val buildingSet: Int, val mapTextures: Int, val textureAnimation: Int, val outdoor: Boolean, val light: Int) {
    companion object {
        const val SIZE = 8

        /** The area data in [bytes], or null when it is too short. */
        fun parse(bytes: ByteArray): AreaData? =
            if (bytes.size < SIZE) null else AreaData(bytes.u16(0), bytes.u16(2), bytes.u16(4), bytes[6].toInt() != 0, bytes[7].toInt() and 0xFF)
    }
}

/** The areas of a project and the building models each of them loads. */
class Areas(project: RomProject, private val usages: MapUsages = MapUsages(project)) {
    private fun files(project: RomProject, path: String): List<ByteArray> = project.read(path)?.let { (Narc.parse(it) as? FoxResult.Ok)?.value }?.files ?: emptyList()

    private val areas: List<AreaData?> = files(project, project.layout.areaData).map(AreaData::parse)

    /** Per building set: a count, then the ids of the models. */
    private val models: List<Set<Int>> = files(project, project.layout.areaBuildings).map { b ->
        if (b.size < 2) emptySet() else (0 until minOf(b.u16(0), b.size / 2 - 1)).mapTo(LinkedHashSet()) { b.u16(2 + it * 2) }
    }

    fun of(header: MapHeader): AreaData? = areas.getOrNull(header.areaData)

    /** The area map file [map] is shown with: that of the first cell that uses it. Null for a map no matrix has. */
    fun ofMap(map: Int): AreaData? = usages.of(map).firstOrNull()?.let { usages.headers.getOrNull(it.header) }?.let(::of)

    /** The areas of all cells that use map file [map]. */
    fun allOfMap(map: Int): List<AreaData> = usages.of(map).mapNotNull { usages.headers.getOrNull(it.header)?.let(::of) }.distinct()

    /** The building models of building set [set], in the order the game loads them. */
    fun modelsOf(set: Int): Set<Int> = models.getOrNull(set) ?: emptySet()

    /**
     * The building models that exist wherever map file [map] is used; null when no matrix has it. The game puts model 0 in the place of
     * a building whose model its area did not load.
     */
    fun modelsOfMap(map: Int): Set<Int>? = allOfMap(map).map { modelsOf(it.buildingSet) }.reduceOrNull { a, b -> a intersect b }

    /** The map files that are drawn with one of the building sets [sets] somewhere. */
    fun mapsWith(sets: Set<Int>): Set<Int> = usages.maps.filterTo(LinkedHashSet()) { map -> allOfMap(map).any { it.buildingSet in sets } }

    /**
     * The building models the areas of map file [map] load that stand on none of the maps that load them, by the [buildings] of each map
     * file. The original game has such models too. Model 0 is not among them, because the game loads it in any case.
     */
    fun unusedModels(map: Int, buildings: List<List<Building>>): Set<Int> {
        val unused = LinkedHashSet<Int>()
        val used = HashSet<Int>()
        for (set in allOfMap(map).mapTo(LinkedHashSet()) { it.buildingSet }) {
            val standing = mapsWith(setOf(set)).flatMapTo(HashSet()) { m -> buildings.getOrNull(m)?.map { it.modelId.toInt() } ?: emptyList() }
            for (id in modelsOf(set)) (if (id in standing) used else unused) += id
        }
        return unused.filterTo(LinkedHashSet()) { it != 0 && it !in used }
    }

    /** Outdoor or indoor models, by building set; a set no area uses is missing. */
    val outdoorBySet: Map<Int, Boolean> = areas.filterNotNull().associate { it.buildingSet to it.outdoor }

    /** The map headers of the areas that [chosen] accepts, in order. */
    fun headersWhere(chosen: (AreaData) -> Boolean): List<Int> = usages.headers.indices.filter { h -> of(usages.headers[h])?.let(chosen) == true }
}
