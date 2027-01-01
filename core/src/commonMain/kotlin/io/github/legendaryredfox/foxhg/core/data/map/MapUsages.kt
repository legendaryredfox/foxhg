package io.github.legendaryredfox.foxhg.core.data.map

import io.github.legendaryredfox.foxhg.core.FoxResult
import io.github.legendaryredfox.foxhg.core.data.mapheader.MapHeader
import io.github.legendaryredfox.foxhg.core.data.mapheader.MapHeaderTable
import io.github.legendaryredfox.foxhg.core.data.matrix.GameMatrix
import io.github.legendaryredfox.foxhg.core.project.RomProject

/** A map file as used by an area: the cell (x, y) of [matrix], whose own map header is [header]. */
data class MapUsage(val header: Int, val matrix: Int, val x: Int, val y: Int)

/**
 * Where each map file is used. A cell has its own header when its matrix stores headers per cell (outdoor areas);
 * otherwise it belongs to every header whose matrix it is: all Pokemon Centers share one, each with events of its own.
 * A map file can be used several times (a house interior copied around).
 */
class MapUsages(project: RomProject) {
    val headers: List<MapHeader> = (MapHeaderTable.load(project) as? FoxResult.Ok)?.value ?: emptyList()
    private val byMap = HashMap<Int, MutableList<MapUsage>>()
    private val byHeader = HashMap<Int, Int>()

    init {
        val matrices = (GameMatrix.load(project) as? FoxResult.Ok)?.value?.records ?: emptyList()
        val matrixOwners = headers.indices.groupBy { headers[it].matrix }
        matrices.forEachIndexed { mi, m ->
            for (y in 0 until m.height) for (x in 0 until m.width) {
                val map = m.map(x, y)
                if (map == GameMatrix.EMPTY) continue
                for (header in m.header(x, y)?.let(::listOf) ?: matrixOwners[mi] ?: continue) {
                    byMap.getOrPut(map) { ArrayList() } += MapUsage(header, mi, x, y)
                    byHeader.putIfAbsent(header, map)
                }
            }
        }
    }

    /** The map files that some matrix has, in order. */
    val maps: List<Int> get() = byMap.keys.sorted()

    fun of(map: Int): List<MapUsage> = byMap[map] ?: emptyList()

    /** Every cell that uses [header], with its map file, in the order of the map files. */
    fun cellsOf(header: Int): List<Pair<Int, MapUsage>> = byMap.keys.sorted().flatMap { map -> of(map).filter { it.header == header }.map { map to it } }

    /** The map file shown for [header]: the first cell that uses the header. Null when no cell does. */
    fun mapOf(header: Int): Int? = byHeader[header]
}
