package io.github.legendaryredfox.foxhg.core.data

import io.github.legendaryredfox.foxhg.core.FoxResult
import io.github.legendaryredfox.foxhg.core.TestRoms
import io.github.legendaryredfox.foxhg.core.data.map.Areas
import io.github.legendaryredfox.foxhg.core.data.map.Building
import io.github.legendaryredfox.foxhg.core.data.map.Collision
import io.github.legendaryredfox.foxhg.core.data.map.FixedPos
import io.github.legendaryredfox.foxhg.core.data.map.MapFile
import io.github.legendaryredfox.foxhg.core.data.map.TileTypes
import io.github.legendaryredfox.foxhg.core.graphics.BuildingTiles
import io.github.legendaryredfox.foxhg.core.graphics.MapScenes
import io.github.legendaryredfox.foxhg.core.nds.FileRomSource
import io.github.legendaryredfox.foxhg.core.project.RomProject
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The tiles under a building, compared with those the maps of the game have. */
class BuildingTilesRealRomTest {
    private fun withTiles(block: (RomProject, MapScenes, BuildingTiles) -> Unit) {
        val rom = TestRoms.heartGoldEnglish
        if (!Files.exists(rom)) return println("SKIPPED: no ROM at $rom")
        FileRomSource(rom).use { source ->
            val project = (RomProject.open(source) as FoxResult.Ok).value
            val scenes = MapScenes(project)
            block(project, scenes, BuildingTiles(project, scenes))
        }
    }

    private fun blocked(m: MapFile, x: Int, y: Int) = Collision.isBlocked(m.collision(x, y))

    private val house = 22L
    private val door = 105

    /** House [house] of New Bark Town, which many towns have. */
    private fun houseOn(m: MapFile) = m.buildings.first { it.modelId == house }

    @Test
    fun theTilesAreThoseOfTheGame() = withTiles { project, scenes, tiles ->
        val areas = Areas(project)
        var right = 0
        var wrong = 0
        var doors = 0
        scenes.maps.forEachIndexed { i, m ->
            val loaded = areas.modelsOfMap(i) ?: return@forEachIndexed
            for (b in m.buildings) {
                if (b.modelId.toInt() !in loaded) continue
                val under = tiles.under(i, b)
                assertTrue(under.examples > 0, "the building is an example itself")
                for (t in under.tiles) if (t.blocked) { if (blocked(m, t.x, t.y)) right++ else wrong++ }
                doors += under.tiles.count { t -> t.type == door && m.type(t.x, t.y) == door }
            }
        }
        println("$right of ${right + wrong} tiles blocked as in the game, $doors doors")
        assertTrue(right > 10_000 && wrong * 25 < right, "$right right, $wrong wrong")
        assertTrue(doors > 100, "$doors")
    }

    @Test
    fun aHousePutInAnOpenPlaceGetsItsWallsAndItsDoorAndGivesTheGroundBack() = withTiles { _, scenes, tiles ->
        val m = scenes.maps[0]
        val original = houseOn(m)
        // The same tiles around it as in New Bark Town, on a map without anything else.
        val open = MapFile(m.sound, ByteArray(MapFile.PERMISSION_BYTES) { if (it % 2 == 0) 2 else 0 }, emptyList(), m.model, m.bdhc)
        val moved = original.copy(x = FixedPos.of(original.x.value - 10), z = FixedPos.of(original.z.value - 5))
        val here = tiles.under(0, original)
        val there = tiles.under(0, moved)
        assertEquals(here.tiles.map { it.copy(x = it.x - 10, y = it.y - 5) }, there.tiles, "the tiles go with the building")
        assertTrue(there.examples > 1, "${there.examples}")
        val built = tiles.block(open, there.tiles)
        val shut = (0 until 32 * 32).filter { blocked(built, it % 32, it / 32) }
        assertEquals(there.tiles.count { it.blocked }, shut.size)
        assertTrue(shut.size in 20..24, "${shut.size}")
        assertEquals(1, shut.count { built.type(it % 32, it / 32) == door })
        assertEquals(listOf(door), there.doors(open).map { (x, y) -> built.type(x, y) }, "its door is where it needs a warp")
        assertEquals(open, tiles.free(built, there.tiles), "the ground around it, grass here, comes back")
        assertEquals(open, tiles.free(open, there.tiles), "nothing to free")
    }

    @Test
    fun aBuildingUnlikeAnyOfTheGameGoesByItsShape() = withTiles { _, scenes, tiles ->
        val original = houseOn(scenes.maps[0])
        val shape = tiles.under(0, original.copy(scaleX = 2 * Building.ONE, scaleZ = 2 * Building.ONE))
        assertEquals(0, shape.examples)
        assertTrue(shape.tiles.size > 2.5 * tiles.under(0, original).tiles.size, "${shape.tiles.size}")
        for (t in shape.tiles) { assertNull(t.type); assertTrue(t.blocked) }
        assertTrue(tiles.under(0, original.copy(x = FixedPos.of(400.0))).tiles.isEmpty(), "none outside the map")
        assertTrue(tiles.under(0, original.copy(x = FixedPos.of(-16.0))).tiles.all { it.x in 0..31 })
        assertTrue(tiles.under(0, original.copy(modelId = 9999)).tiles.isEmpty(), "no such model")
    }

    @Test
    fun editsOfTheUserAreNoExamples() = withTiles { project, scenes, tiles ->
        val before = tiles.under(0, houseOn(scenes.maps[0])).tiles
        val maps = (MapFile.load(project) as FoxResult.Ok).value
        val open = maps.records.map { m -> if (m.buildings.any { it.modelId == house }) MapFile(m.sound, ByteArray(MapFile.PERMISSION_BYTES), m.buildings, m.model, m.bdhc) else m }
        assertTrue(maps.withAll(open).save(project) is FoxResult.Ok)
        val again = MapScenes(project)
        assertEquals(before, BuildingTiles(project, again).under(0, houseOn(again.maps[0])).tiles)
        assertTrue(TileTypes.info(door).passage)
    }

    private fun Building.by(dx: Double, dy: Double) = copy(x = FixedPos.of(x.value + dx), z = FixedPos.of(z.value + dy))

    /** House [house] with its tiles on a map without anything else, ten tiles to the left of where New Bark Town has it. */
    private fun alone(scenes: MapScenes, tiles: BuildingTiles): MapFile {
        val m = scenes.maps[0]
        val b = houseOn(m).by(-10.0, -5.0)
        return tiles.block(MapFile(m.sound, ByteArray(MapFile.PERMISSION_BYTES) { if (it % 2 == 0) 2 else 0 }, listOf(b), m.model, m.bdhc), tiles.under(0, b).tiles)
    }

    @Test
    fun theTilesOfAMovedBuildingGoAlong() = withTiles { _, scenes, tiles ->
        val open = alone(scenes, tiles)
        val b = open.buildings.single()
        val under = tiles.under(0, b).tiles
        val way = under.single { it.type == door }
        for ((dx, dy) in listOf(4.0 to 3.0, 1.0 to 0.0, 0.0 to -1.0)) {
            val moved = tiles.move(0, open, 0, b.by(dx, dy))
            val there = tiles.block(tiles.free(open.withBuildings(listOf(b.by(dx, dy))), under), tiles.under(0, b.by(dx, dy)).tiles)
            assertEquals(there, moved.file, "$dx, $dy")
            assertEquals(way.x + dx.toInt() to way.y + dy.toInt(), moved.tiles[way.x to way.y])
            assertEquals(open, tiles.move(0, moved.file, 0, b).file, "and back")
        }
        // A wall tile the user opened stays open, and a tile with a type of its own keeps it.
        val wall = under.first { it.blocked && it.type != door }
        val changed = open.withTile(wall.x, wall.y, 2, 0).withTile(way.x, way.y, 110, Collision.BLOCKED)
        val kept = tiles.move(0, changed, 0, b.by(6.0, 5.0)).file
        assertTrue(!blocked(kept, wall.x + 6, wall.y + 5))
        assertEquals(110, kept.type(way.x + 6, way.y + 5))
        // Half a tile further the building covers other tiles.
        val half = tiles.move(0, open, 0, b.by(2.5, 0.0))
        assertTrue((0 until 32 * 32).count { blocked(half.file, it % 32, it / 32) } >= 15)
        assertTrue(under.filter { it.x < tiles.under(0, b.by(2.5, 0.0)).tiles.minOf { t -> t.x } }.all { !blocked(half.file, it.x, it.y) })
    }

    @Test
    fun aBuildingWithoutItsTilesMovesAlone() = withTiles { _, scenes, tiles ->
        val open = alone(scenes, tiles)
        val b = open.buildings.single()
        val free = tiles.free(open, tiles.under(0, b).tiles)
        val moved = tiles.move(0, free, 0, b.by(3.0, 3.0))
        assertEquals(free.withBuildings(listOf(b.by(3.0, 3.0))), moved.file)
        assertTrue(moved.tiles.isEmpty())
        val turned = b.copy(y = FixedPos.of(2.0))
        assertEquals(open.withBuildings(listOf(turned)), tiles.move(0, open, 0, turned).file, "higher is not elsewhere")
    }

    @Test
    fun aBuildingComesBackWholeFromTheEdgeOfTheMap() = withTiles { _, scenes, tiles ->
        val open = alone(scenes, tiles)
        val b = open.buildings.single()
        val left = b.copy(x = FixedPos.of(-16.0 + (b.x.value + 16) % 1))
        val edge = tiles.move(0, open, 0, left)
        assertTrue((0 until 32 * 32).count { blocked(edge.file, it % 32, it / 32) } < tiles.under(0, b).tiles.count { it.blocked }, "a part is outside")
        assertEquals(open, tiles.move(0, edge.file, 0, b).file)
    }

    @Test
    fun noOtherBuildingOfTheGameLosesItsTiles() = withTiles { project, scenes, tiles ->
        val areas = Areas(project)
        var moves = 0
        var opened = 0
        var walls = 0
        scenes.maps.forEachIndexed { i, m ->
            val loaded = areas.modelsOfMap(i) ?: return@forEachIndexed
            if (i % 5 != 0) return@forEachIndexed
            val under = m.buildings.map { tiles.under(i, it).tiles }
            m.buildings.forEachIndexed { k, b ->
                if (b.modelId.toInt() !in loaded || b.x.value !in -12.0..12.0) return@forEachIndexed
                val moved = tiles.move(i, m, k, b.by(1.0, 0.0))
                if (moved.tiles.isEmpty()) return@forEachIndexed
                moves++
                val parts = tiles.partsOf(i, m.buildings, k)
                for ((o, others) in under.withIndex()) if (o != k && o !in parts) for (t in others) if (blocked(m, t.x, t.y)) assertTrue(blocked(moved.file, t.x, t.y), "map $i, building $k took a tile of $o")
                val mine = under[k].map { it.x to it.y }.toSet()
                val next = tiles.under(i, b.by(1.0, 0.0)).tiles.map { it.x to it.y }.toSet()
                for (y in 0 until 32) for (x in 0 until 32) {
                    if (x to y !in mine && x to y !in next) assertEquals(m.type(x, y) to m.collision(x, y), moved.file.type(x, y) to moved.file.collision(x, y), "map $i, building $k: a tile it has nothing to do with")
                    if (blocked(m, x, y) && !blocked(moved.file, x, y)) opened++
                }
                walls += under[k].count { it.hidden && blocked(m, it.x, it.y) && blocked(moved.file, it.x, it.y) && (it.x to it.y) !in next }
            }
        }
        println("$moves buildings moved, $opened tiles opened, $walls behind them left shut")
        assertTrue(moves > 100, "$moves")
    }

    @Test
    fun theDoorIsAPartOfItsHouse() = withTiles { project, scenes, tiles ->
        // New Bark Town: the lab, the player's house and the two others, each with its door.
        val town = scenes.maps[0].buildings
        for ((house, door) in listOf(0 to 1, 7 to 8, 9 to 10, 11 to 12)) assertTrue(door in tiles.partsOf(0, town, house), "$door of $house")
        assertEquals(setOf(0, 7, 9, 11), town.indices.filter { tiles.partsOf(0, town, it).isNotEmpty() }.toSet())

        val areas = Areas(project)
        val parts = ArrayList<String>()
        scenes.maps.forEachIndexed { i, m ->
            val loaded = areas.modelsOfMap(i)?.takeIf { scenes.isOutdoor(i) } ?: return@forEachIndexed
            for (k in m.buildings.indices) if (m.buildings[k].modelId.toInt() in loaded) tiles.partsOf(i, m.buildings, k).mapNotNullTo(parts) { scenes.buildingModelName(i, m.buildings[it].modelId.toInt()) }
        }
        val doors = parts.count { Regex("do?o?r").containsMatchIn(it) }
        println("$doors of ${parts.size} parts are doors; the others: ${(parts.filterNot { Regex("do?o?r").containsMatchIn(it) }).groupingBy { it }.eachCount()}")
        assertTrue(doors > 70 && doors * 10 > parts.size * 7, "$doors of ${parts.size}")
    }

    @Test
    fun theDoorGoesAlongWithItsHouse() = withTiles { _, scenes, tiles ->
        val m = scenes.maps[0]
        val moved = tiles.move(0, m, 9, m.buildings[9].by(-3.0, 2.0)).file.buildings
        for ((i, b) in m.buildings.withIndex()) {
            val by = if (i == 9 || i == 10) -3.0 to 2.0 else 0.0 to 0.0
            assertEquals(by, moved[i].x.value - b.x.value to moved[i].z.value - b.z.value, "building $i")
        }
        val back = tiles.move(0, tiles.move(0, m, 9, m.buildings[9].by(1.0, 3.0)).file, 9, m.buildings[9]).file
        assertEquals(m.buildings, back.buildings)
        for (y in 0 until 32) for (x in 0 until 32) assertEquals(m.type(x, y) to blocked(m, x, y), back.type(x, y) to blocked(back, x, y), "tile $x, $y")
        // A copy beside it has no tiles of its own yet and does not take the door of the first.
        val copy = m.withBuildings(m.buildings + m.buildings[9].by(1.0, 1.0))
        val at = copy.buildings.lastIndex
        assertEquals(copy.withBuildings(m.buildings + m.buildings[9].by(5.0, 5.0)), tiles.move(0, copy, at, m.buildings[9].by(5.0, 5.0)).file)
    }

    private fun MapFile.sameTilesAs(o: MapFile, except: Set<Pair<Int, Int>> = emptySet()) {
        for (y in 0 until 32) for (x in 0 until 32) if (x to y !in except) assertEquals(o.type(x, y) to o.collision(x, y), type(x, y) to collision(x, y), "tile $x, $y")
    }

    @Test
    fun aRemovedHouseTakesItsDoorAndTilesAway() = withTiles { _, scenes, tiles ->
        val open = alone(scenes, tiles)
        val under = tiles.under(0, open.buildings.single()).tiles
        val removed = tiles.remove(0, open, 0)
        assertEquals(MapFile(open.sound, ByteArray(MapFile.PERMISSION_BYTES) { if (it % 2 == 0) 2 else 0 }, emptyList(), open.model, open.bdhc), removed.file)
        assertTrue(under.single { it.type == door }.let { it.x to it.y } in removed.tiles)

        val m = scenes.maps[0]
        val town = tiles.remove(0, m, 9)
        assertEquals(m.buildings.filterIndexed { i, _ -> i != 9 && i != 10 }, town.file.buildings)
        val mine = tiles.under(0, m.buildings[9]).tiles.mapTo(HashSet()) { it.x to it.y }
        town.file.sameTilesAs(m, mine)
        assertTrue(town.tiles.isNotEmpty() && town.tiles.all { (x, y) -> x to y in mine && !blocked(town.file, x, y) })

        // Without tiles of its own it goes alone, and nothing on the map is its.
        val copy = m.withBuildings(m.buildings + m.buildings[9].by(1.0, 1.0))
        val back = tiles.remove(0, copy, copy.buildings.lastIndex)
        assertEquals(m, back.file)
        assertTrue(back.tiles.isEmpty())
    }

    @Test
    fun aCopiedHouseStandsInAFreePlaceWithADoorAndTilesOfItsOwn() = withTiles { _, scenes, tiles ->
        val m = scenes.maps[0]
        val made = tiles.duplicate(0, m, 9)
        assertEquals(m.buildings.size, made.index)
        assertEquals(m.buildings, made.file.buildings.take(m.buildings.size), "the others stay")
        val added = made.file.buildings.drop(m.buildings.size)
        assertEquals(listOf(m.buildings[9].modelId, m.buildings[10].modelId), added.map { it.modelId })
        val dx = added[0].x.value - m.buildings[9].x.value
        val dy = added[0].z.value - m.buildings[9].z.value
        assertEquals(added, listOf(9, 10).map { m.buildings[it].by(dx, dy) })
        println("the copy is $dx, $dy from the first")
        assertTrue(!made.file.permissions.contentEquals(m.permissions), "there is room in New Bark Town")
        val there = tiles.under(0, added[0])
        val own = there.tiles.mapTo(HashSet()) { it.x to it.y }
        made.file.sameTilesAs(m, own)
        for (t in there.tiles) assertEquals(blocked(m, t.x - dx.toInt(), t.y - dy.toInt()), blocked(made.file, t.x, t.y), "as under the first: $t")
        for (t in there.tiles) assertTrue(!blocked(m, t.x, t.y), "it was open ground")
        assertEquals(1, there.doors(made.file).size)
        assertEquals(setOf(made.index + 1), tiles.partsOf(0, made.file.buildings, made.index))
        assertEquals(m.buildings, tiles.remove(0, made.file, made.index).file.buildings, "the copy can go again")

        val second = tiles.duplicate(0, m, 9) { x, y -> x to y in own }
        assertTrue(second.file.buildings[second.index] != added[0], "not on a tile that is taken")
    }

    @Test
    fun aCopyWithoutRoomStandsBesideTheFirstAndKeepsItsDoor() = withTiles { _, scenes, tiles ->
        val m = scenes.maps[0]
        val made = tiles.duplicate(0, m, 9) { _, _ -> true }
        made.file.sameTilesAs(m)
        val added = made.file.buildings.drop(m.buildings.size)
        assertEquals(2, added.size)
        val to = added[0].by(0.0, 2.0)
        val moved = tiles.move(0, made.file, made.index, to).file.buildings
        assertEquals(m.buildings + to + added[1].by(0.0, 2.0), moved, "its door goes with it, the other doors stay")
        // A full list takes the house without its door.
        val full = m.withBuildings(m.buildings + List(Building.MAX - 1 - m.buildings.size) { m.buildings[2] })
        assertEquals(Building.MAX, tiles.duplicate(0, full, 9).file.buildings.size)
    }

    @Test
    fun noCopyTouchesWhatIsThere() = withTiles { project, scenes, tiles ->
        val areas = Areas(project)
        var settled = 0
        var beside = 0
        scenes.maps.forEachIndexed { i, m ->
            val loaded = areas.modelsOfMap(i) ?: return@forEachIndexed
            if (i % 5 != 0 || m.buildings.size > Building.MAX - 4) return@forEachIndexed
            m.buildings.forEachIndexed { k, b ->
                if (b.modelId.toInt() !in loaded) return@forEachIndexed
                val made = tiles.duplicate(i, m, k)
                assertEquals(m.buildings, made.file.buildings.take(m.buildings.size))
                if (made.file.permissions.contentEquals(m.permissions)) { beside++; return@forEachIndexed }
                settled++
                for (y in 0 until 32) for (x in 0 until 32) if (m.type(x, y) != made.file.type(x, y) || m.collision(x, y) != made.file.collision(x, y)) {
                    assertTrue(!blocked(m, x, y) && !TileTypes.info(m.type(x, y)).passage, "map $i, building $k: tile $x, $y was not open")
                }
            }
        }
        println("$settled copies with tiles, $beside without")
        assertTrue(settled > 100, "$settled")
    }
}
