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
}
