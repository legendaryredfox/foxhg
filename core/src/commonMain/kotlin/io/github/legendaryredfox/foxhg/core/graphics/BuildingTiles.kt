package io.github.legendaryredfox.foxhg.core.graphics

import io.github.legendaryredfox.foxhg.core.FoxResult
import io.github.legendaryredfox.foxhg.core.data.map.Areas
import io.github.legendaryredfox.foxhg.core.data.map.Building
import io.github.legendaryredfox.foxhg.core.data.map.Collision
import io.github.legendaryredfox.foxhg.core.data.map.MapFile
import io.github.legendaryredfox.foxhg.core.data.map.TileTypes
import io.github.legendaryredfox.foxhg.core.narc.Narc
import io.github.legendaryredfox.foxhg.core.project.RomProject
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min

/**
 * The tiles that belong to a building. A building is only a picture to the game: what stops the player, and where a door is, is in the
 * tiles. The best source for them is the original game, which has most models on several maps with the same tiles under them; a model
 * that no original map has in the same place on its tiles is judged by its shape.
 */
class BuildingTiles(private val project: RomProject, private val scenes: MapScenes) {
    /** A tile of the map: whether the building blocks it, and the tile type it gets (null: the one it has). */
    data class Tile(val x: Int, val y: Int, val type: Int?, val blocked: Boolean)

    /** The [tiles] a building needs, those outside its map left out, and how many buildings of the original game say so (0: its shape does). */
    class Under(val tiles: List<Tile>, val examples: Int) {
        /** The tiles of [file] among them that are a way in, or become one when the tiles are blocked: where the building needs its warps. */
        fun doors(file: MapFile): List<Pair<Int, Int>> =
            tiles.filter { if (it.type != null) !it.blocked && TileTypes.info(it.type).passage else TileTypes.info(file.type(it.x, it.y)).passage }.map { it.x to it.y }
    }

    private class Original(val outdoor: Boolean, val permissions: ByteArray, val buildings: List<Building>)

    /** An original building with the wanted model; ([x], [y]) is the tile the others are counted from. */
    private class Example(private val permissions: ByteArray, val x: Int, val y: Int) {
        /** The type of a tile and whether it is blocked; null outside the map. */
        fun tile(dx: Int, dy: Int): Pair<Int, Boolean>? {
            if (x + dx !in 0 until MapFile.SIZE || y + dy !in 0 until MapFile.SIZE) return null
            val at = ((y + dy) * MapFile.SIZE + x + dx) * 2
            return (permissions[at].toInt() and 0xFF) to Collision.isBlocked(permissions[at + 1].toInt())
        }
    }

    private class Pattern(val tiles: List<Tile>, val examples: Int)

    private data class PatternKey(val outdoor: Boolean, val model: Long, val halfX: Boolean, val halfY: Boolean)

    private val patterns = HashMap<PatternKey, Pattern?>()

    /** The maps of the unedited game: what was changed since must not count as an example. */
    private val originals: Map<Int, Original> by lazy {
        val areas = Areas(project)
        val files = project.rom.read(project.layout.maps)?.let { (Narc.parse(it) as? FoxResult.Ok)?.value }?.files ?: emptyList()
        val found = LinkedHashMap<Int, Original>()
        files.forEachIndexed { i, bytes ->
            val outdoor = areas.ofMap(i)?.outdoor ?: return@forEachIndexed
            val map = (MapFile.parse(bytes) as? FoxResult.Ok)?.value ?: return@forEachIndexed
            if (map.buildings.isNotEmpty()) found[i] = Original(outdoor, map.permissions, map.buildings)
        }
        found
    }

    /** The tiles building [b] needs where it stands on map file [map]. */
    fun under(map: Int, b: Building): Under {
        val x = snapped(b.x.value)
        val y = snapped(b.z.value)
        val pattern = if (asMade(b)) patterns.getOrPut(PatternKey(scenes.isOutdoor(map), b.modelId, x % 1 != 0.0, y % 1 != 0.0)) { learn(map, b.modelId, x, y) } else null
        val tiles = pattern?.tiles?.map { it.copy(x = it.x + floor(x).toInt(), y = it.y + floor(y).toInt()) }
            ?: cover(map, b).filterValues { it.solid * 2 >= SAMPLES }.keys.map { (tx, ty) -> Tile(tx, ty, null, true) }
        return Under(tiles.filter { it.x in 0 until MapFile.SIZE && it.y in 0 until MapFile.SIZE }.sortedWith(compareBy({ it.y }, { it.x })), pattern?.examples ?: 0)
    }

    /** [file] with [tiles] blocked, and with the doors and the like among them. */
    fun block(file: MapFile, tiles: List<Tile>): MapFile = tiles.fold(file) { m, t -> m.withTile(t.x, t.y, t.type, if (t.blocked) Collision.BLOCKED else 0) }

    /** [file] with [tiles] open again: those that are blocked or a way in become what most of the open tiles around them are. */
    fun free(file: MapFile, tiles: List<Tile>): MapFile {
        val own = tiles.mapTo(HashSet()) { it.x to it.y }
        val around = own.flatMap { (x, y) -> (-1..1).flatMap { dy -> (-1..1).map { dx -> x + dx to y + dy } } }.toSet() - own
        val ground = around.filter { (x, y) -> x in 0 until MapFile.SIZE && y in 0 until MapFile.SIZE && isOpenGround(file, x, y) }
            .groupingBy { (x, y) -> file.type(x, y) to file.collision(x, y) }.eachCount().maxByOrNull { it.value }?.key ?: (0 to 0)
        return own.filterNot { (x, y) -> isOpenGround(file, x, y) }.fold(file) { m, (x, y) -> m.withTile(x, y, ground.first, ground.second) }
    }

    private fun isOpenGround(file: MapFile, x: Int, y: Int) = !Collision.isBlocked(file.collision(x, y)) && !TileTypes.info(file.type(x, y)).passage

    /** Whether [b] has the size and direction the buildings of the original game have, so their tiles fit it. */
    private fun asMade(b: Building) = b.scaleX == Building.ONE && b.scaleY == Building.ONE && b.scaleZ == Building.ONE &&
        !(scenes.turnsBuildings && (b.rotationX or b.rotationY or b.rotationZ) and 0xFFFF != 0L)

    /** What most of the original buildings with model [model] that stand on their tiles like one at ([x], [y]) have under them; null without any. */
    private fun learn(map: Int, model: Long, x: Double, y: Double): Pattern? {
        class Votes { var all = 0; val blocked = ArrayList<Int>(); val passages = ArrayList<Int>() }
        val votes = HashMap<Pair<Int, Int>, Votes>()
        val examples = ArrayList<Example>()
        val outdoor = scenes.isOutdoor(map)
        for ((other, original) in originals) for (b in original.buildings) {
            if (original.outdoor != outdoor || b.modelId != model || !asMade(b)) continue
            val bx = snapped(b.x.value)
            val by = snapped(b.z.value)
            if (bx.mod(1.0) != x.mod(1.0) || by.mod(1.0) != y.mod(1.0)) continue
            val example = Example(original.permissions, floor(bx).toInt(), floor(by).toInt())
            examples += example
            for ((tile, cover) in cover(other, b)) {
                val (tx, ty) = tile
                if (cover.any * 4 < SAMPLES || tx !in 0 until MapFile.SIZE || ty !in 0 until MapFile.SIZE) continue
                val at = tx - example.x to ty - example.y
                val (type, blocked) = example.tile(at.first, at.second) ?: continue
                val vote = votes.getOrPut(at) { Votes() }
                vote.all++
                if (blocked) vote.blocked += type else if (TileTypes.info(type).passage) vote.passages += type
            }
        }
        if (examples.isEmpty()) return null
        val tiles = votes.mapNotNull { (tile, v) ->
            when {
                v.blocked.size * 2 > v.all -> Tile(tile.first, tile.second, most(v.blocked, v.blocked.size), true)
                else -> most(v.passages, v.all)?.let { Tile(tile.first, tile.second, it, false) }
            }
        }
        return Pattern(tiles + behind(votes.keys, tiles, examples), examples.size)
    }

    /**
     * The tiles north of [tiles] that a high building hides from the camera: the game blocks up to two rows of them, so no one gets lost there.
     * Something else can stand there as well, so more than three quarters of at least two [examples] have to agree.
     */
    private fun behind(covered: Set<Pair<Int, Int>>, tiles: List<Tile>, examples: List<Example>): List<Tile> {
        if (examples.size < 2) return emptyList()
        return tiles.filter { it.blocked }.map { it.x }.distinct().flatMap { x ->
            val top = covered.filter { it.first == x }.minOf { it.second }
            (1..HIDDEN_ROWS).map { row -> examples.mapNotNull { it.tile(x, top - row) } }
                .takeWhile { seen -> seen.size >= 2 && seen.count { it.second } * 4 > seen.size * 3 }
                .mapIndexed { i, seen -> seen.filter { it.second }.map { it.first }.let { Tile(x, top - 1 - i, most(it, it.size), true) } }
        }
    }

    /** The number more than half of [of] votes in [types] are for, or null. */
    private fun most(types: List<Int>, of: Int): Int? = types.groupingBy { it }.eachCount().maxByOrNull { it.value }?.takeIf { it.value * 2 > of }?.key

    /** How many of the [SAMPLES] points of a tile have some of the building over them, and how many something that is not flat on the ground. */
    private class Cover { var any = 0; var solid = 0 }

    /** What building [b] of map file [map] covers seen from above, by tile; also tiles outside the map. */
    private fun cover(map: Int, b: Building): Map<Pair<Int, Int>, Cover> {
        val tops = HashMap<Pair<Int, Int>, Float>()
        for (mesh in scenes.buildingMeshes(map, b)) {
            val v = mesh.vertices
            for (t in 0 until v.size / 15) {
                val o = t * 15
                // In sample points from the map's corner; a point is in the middle of its small square.
                val x = FloatArray(3) { (v[o + it * 5] + mesh.offsetX + MapFile.SIZE / 2) * PER_TILE - 0.5f }
                val h = FloatArray(3) { v[o + it * 5 + 1] }
                val y = FloatArray(3) { (v[o + it * 5 + 2] + mesh.offsetZ + MapFile.SIZE / 2) * PER_TILE - 0.5f }
                val den = (y[1] - y[2]) * (x[0] - x[2]) + (x[2] - x[1]) * (y[0] - y[2])
                if (abs(den) < 1e-6f) continue
                for (py in range(y)) for (px in range(x)) {
                    val a = ((y[1] - y[2]) * (px - x[2]) + (x[2] - x[1]) * (py - y[2])) / den
                    val c = ((y[2] - y[0]) * (px - x[2]) + (x[0] - x[2]) * (py - y[2])) / den
                    val d = 1 - a - c
                    if (a < -1e-4f || c < -1e-4f || d < -1e-4f) continue
                    val height = a * h[0] + c * h[1] + d * h[2]
                    tops[px to py] = max(tops[px to py] ?: height, height)
                }
            }
        }
        val covers = HashMap<Pair<Int, Int>, Cover>()
        for ((point, top) in tops) covers.getOrPut(point.first.floorDiv(PER_TILE) to point.second.floorDiv(PER_TILE)) { Cover() }.let { it.any++; if (top > FLAT) it.solid++ }
        return covers
    }

    /** The sample points a triangle with corners at [at] can cover, up to one map beyond the edges. */
    private fun range(at: FloatArray): IntRange =
        max(-MapFile.SIZE * PER_TILE, ceil(min(at[0], min(at[1], at[2]))).toInt())..min(2 * MapFile.SIZE * PER_TILE - 1, floor(max(at[0], max(at[1], at[2]))).toInt())

    private companion object {
        const val PER_TILE = 8
        const val SAMPLES = PER_TILE * PER_TILE

        const val HIDDEN_ROWS = 2

        /** Up to this height in tiles a thing lies on the ground and can be walked on. */
        const val FLAT = 0.3f

        /** A position from the map's centre as one from its corner, on the nearest half tile. */
        fun snapped(position: Double): Double = floor(position * 2 + 0.5) / 2 + MapFile.SIZE / 2
    }
}
