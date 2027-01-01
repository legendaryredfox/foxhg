package io.github.legendaryredfox.foxhg.core.graphics

import io.github.legendaryredfox.foxhg.core.FoxResult
import io.github.legendaryredfox.foxhg.core.data.event.EventFile
import io.github.legendaryredfox.foxhg.core.data.map.Areas
import io.github.legendaryredfox.foxhg.core.data.map.Building
import io.github.legendaryredfox.foxhg.core.data.map.Collision
import io.github.legendaryredfox.foxhg.core.data.map.FixedPos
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
    /** A tile of the map: whether the building blocks it, and the tile type it gets (null: the one it has). A [hidden] one is behind the building, not under it. */
    data class Tile(val x: Int, val y: Int, val type: Int?, val blocked: Boolean, val hidden: Boolean = false)

    /** The [tiles] a building needs, those outside its map left out, and how many buildings of the original game say so (0: its shape does). */
    class Under(val tiles: List<Tile>, val examples: Int) {
        /** The tiles of [file] among them that are a way in, or become one when the tiles are blocked: where the building needs its warps. */
        fun doors(file: MapFile): List<Pair<Int, Int>> =
            tiles.filter { if (it.type != null) TileTypes.info(it.type).isWayIn(it.blocked) else TileTypes.info(file.type(it.x, it.y)).passage }.map { it.x to it.y }
    }

    /** A map [file] with a building moved, and where its tiles went, by where they were: what stands on them, like the warp of a door, goes along. */
    class Moved(val file: MapFile, val tiles: Map<Pair<Int, Int>, Pair<Int, Int>>) {
        /** [events] with the warps and signs on the tiles taken along, for a map whose corner is at tile ([left], [top]) of its matrix. */
        fun along(events: EventFile, left: Int, top: Int): EventFile {
            fun went(x: Int, y: Int) = tiles[x - left to y - top]?.let { (tx, ty) -> left + tx to top + ty }?.takeIf { it.first >= 0 && it.second >= 0 } ?: (x to y)
            return events.copy(
                warps = events.warps.map { w -> went(w.x, w.y).let { (x, y) -> w.copy(x = x, y = y) } },
                spawnables = events.spawnables.map { s -> went(s.x, s.y).let { (x, y) -> s.copy(x = x, y = y) } },
            )
        }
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

    /**
     * Map file [map], [file] now, with building [index] put where [to] is and its tiles moved along: the ones under it that are blocked or a
     * way in. The door of a house is a building too and goes along ([partsOf]). A building that does not have its tiles yet, like one that was
     * only just added, moves alone. Tiles another building needs too stay as they are, and so do the ones behind it that are part of a longer wall.
     */
    fun move(map: Int, file: MapFile, index: Int, to: Building): Moved {
        val from = file.buildings[index]
        val parts = partsOf(map, file.buildings, index)
        val others = file.buildings.flatMapIndexed { i, b -> if (i == index || i in parts) emptyList() else under(map, b).tiles.map { it.x to it.y } }.toSet()
        val under = under(map, from).tiles.filter { (it.x to it.y) !in others }
        fun isSet(t: Tile) = !isOpenGround(file, t.x, t.y)
        val has = under.filter(::isSet)
        val dx = snapped(to.x.value) - snapped(from.x.value)
        val dy = snapped(to.z.value) - snapped(from.z.value)
        val alone = dx == 0.0 && dy == 0.0 || has.size * 2 <= under.size
        val placed = file.withBuildings(file.buildings.mapIndexed { i, b ->
            when {
                i == index -> to
                i in parts && !alone -> b.copy(x = FixedPos.of(b.x.value + to.x.value - from.x.value), z = FixedPos.of(b.z.value + to.z.value - from.z.value))
                else -> b
            }
        })
        if (alone) return Moved(placed, emptyMap())

        val behind = has.filter { it.hidden }.mapTo(HashSet()) { it.x to it.y }
        fun inWall(t: Tile): Boolean {
            var y = t.y
            while (t.x to y in behind) y--
            return t.hidden && y >= 0 && !isOpenGround(file, t.x, y)
        }
        val freed = free(placed, has.filterNot(::inWall))

        // By whole tiles the tiles go as they are, painted doors included; on another half the building covers others.
        val whole = dx % 1 == 0.0 && dy % 1 == 0.0
        val stepX = floor(dx).toInt()
        val stepY = floor(dy).toInt()
        val asItWas = if (whole) has.associateBy { it.x to it.y } else emptyMap()
        val opened = if (whole) under.filterNot(::isSet).mapTo(HashSet()) { it.x to it.y } else emptySet()
        val result = under(map, to).tiles.fold(freed) { m, t ->
            val was = t.x - stepX to t.y - stepY
            when {
                was in asItWas -> m.withTile(t.x, t.y, file.type(was.first, was.second), file.collision(was.first, was.second))
                was in opened -> m
                else -> block(m, listOf(t))
            }
        }

        val steps = has.filterNot { it.hidden }.associateTo(HashMap()) { (it.x to it.y) to (it.x + stepX to it.y + stepY) }
        if (!whole) {
            val before = has.filter { TileTypes.info(file.type(it.x, it.y)).passage }
            val after = under(map, to).tiles.filter { TileTypes.info(result.type(it.x, it.y)).passage }
            if (before.size == after.size) before.zip(after) { a, b -> steps[a.x to a.y] = b.x to b.y }
        }
        return Moved(result, steps)
    }

    /**
     * The [buildings] that are a part of building [index], by their place in the list: smaller and inside its outline, like the door of a house.
     * Something with a tile of its own beside the building, like a sign post, is none.
     */
    fun partsOf(map: Int, buildings: List<Building>, index: Int): Set<Int> {
        val whole = outline(map, buildings[index]) ?: return emptySet()
        val inside = buildings.indices.filter { i -> i != index && outline(map, buildings[i])?.let { it.area * 2 < whole.area && whole.holds(it) } == true }.ifEmpty { return emptySet() }
        val tiles = under(map, buildings[index]).tiles.mapTo(HashSet()) { it.x to it.y }
        return inside.filterTo(HashSet()) { i -> under(map, buildings[i]).tiles.all { it.x to it.y in tiles } }
    }

    /** The rectangle a building covers, in tiles from the map's centre. */
    private class Outline(val left: Float, val top: Float, val right: Float, val bottom: Float) {
        val area get() = (right - left) * (bottom - top)
        fun holds(o: Outline) = o.left > left - MARGIN && o.top > top - MARGIN && o.right < right + MARGIN && o.bottom < bottom + MARGIN
    }

    private fun outline(map: Int, b: Building): Outline? {
        var found: Outline? = null
        for (mesh in scenes.buildingMeshes(map, b)) for (o in mesh.vertices.indices step 5) {
            val x = mesh.vertices[o] + mesh.offsetX
            val y = mesh.vertices[o + 2] + mesh.offsetZ
            found = found?.let { Outline(min(it.left, x), min(it.top, y), max(it.right, x), max(it.bottom, y)) } ?: Outline(x, y, x, y)
        }
        return found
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
                .mapIndexed { i, seen -> seen.filter { it.second }.map { it.first }.let { Tile(x, top - 1 - i, most(it, it.size), true, hidden = true) } }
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

        /** How far in tiles a part may stick out of its building: a door stands a little before the wall. */
        const val MARGIN = 0.5f

        /** Up to this height in tiles a thing lies on the ground and can be walked on. */
        const val FLAT = 0.3f

        /** A position from the map's centre as one from its corner, on the nearest half tile. */
        fun snapped(position: Double): Double = floor(position * 2 + 0.5) / 2 + MapFile.SIZE / 2
    }
}
