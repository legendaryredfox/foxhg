package io.github.legendaryredfox.foxhg.core.emulator

import io.github.legendaryredfox.foxhg.core.FoxResult
import io.github.legendaryredfox.foxhg.core.data.event.EventFile
import io.github.legendaryredfox.foxhg.core.data.event.EventKind
import io.github.legendaryredfox.foxhg.core.data.event.OwnInterior
import io.github.legendaryredfox.foxhg.core.data.event.WarpLinks
import io.github.legendaryredfox.foxhg.core.data.map.Areas
import io.github.legendaryredfox.foxhg.core.data.map.Building
import io.github.legendaryredfox.foxhg.core.data.map.Collision
import io.github.legendaryredfox.foxhg.core.data.map.FixedPos
import io.github.legendaryredfox.foxhg.core.data.map.MapFile
import io.github.legendaryredfox.foxhg.core.data.map.MapUsages
import io.github.legendaryredfox.foxhg.core.data.map.TileTypes
import io.github.legendaryredfox.foxhg.core.emulator.EmulatorSupport.available
import io.github.legendaryredfox.foxhg.core.graphics.BuildingTiles
import io.github.legendaryredfox.foxhg.core.graphics.MapScenes
import io.github.legendaryredfox.foxhg.core.save.Location
import io.github.legendaryredfox.foxhg.core.save.NewSave
import io.github.legendaryredfox.foxhg.core.save.SaveFile
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertTrue

/** A second house in a town with the interior of one that is there: the player goes in and comes out at the new door. */
class NewHouseInGameEmulatorTest {
    @Test
    fun thePlayerEntersAndLeavesANewHouse() = HouseInTheTown.check("new-house", newDoor = true)
}

/** The same ROM and the house that was there before: its door still leads in and out of the interior the two share now. */
class SharedHouseInGameEmulatorTest {
    @Test
    fun theOldHouseKeepsItsDoor() = HouseInTheTown.check("shared-house", newDoor = false)
}

/** The second house with an interior of its own: the player stands in a map the game did not have, and comes out at the new door. */
class OwnInteriorInGameEmulatorTest {
    @Test
    fun thePlayerEntersAndLeavesAMapThatWasAdded() = HouseInTheTown.check("own-interior", newDoor = true, own = true)
}

/** The same ROM and the first house: its interior is still the original one. */
class FirstInteriorInGameEmulatorTest {
    @Test
    fun theOldHouseKeepsItsInterior() = HouseInTheTown.check("first-interior", newDoor = false, own = true)
}

private object HouseInTheTown {
    /** The map header of a town with room for a second house, and nothing in the first one that stops the player. */
    private const val TOWN = 59

    fun check(shot: String, newDoor: Boolean, own: Boolean = false) {
        if (!available() || !EmulatorSaves.available("cherrygrove")) return
        val work = Files.createTempDirectory("foxhg-house")
        try {
            var at = 0 to 0
            var index = -1
            var house = 0 to 0
            val rom = MartInGame.build(work, "house.nds") { project ->
                val usages = MapUsages(project)
                val scenes = MapScenes(project)
                val tiles = BuildingTiles(project, scenes)
                val maps = (MapFile.load(project) as FoxResult.Ok).value
                val events = (EventFile.load(project) as FoxResult.Ok).value
                val eventFiles = usages.headers.map { it.eventFile }
                val town = events.records[eventFiles[TOWN]]

                fun open(m: MapFile, x: Int, y: Int) = x in 0 until MapFile.SIZE && y in 0 until MapFile.SIZE && !Collision.isBlocked(m.collision(x, y)) && TileTypes.info(m.type(x, y)).let { !it.passage && !it.surfable }
                // A house of the town with a door and a warp on it, and a place for another one where everything is open ground.
                val place = usages.cellsOf(TOWN).firstNotNullOf { (map, cell) ->
                    val m = maps.records[map]
                    m.buildings.filter { it.modelId.toInt() in Areas(project).modelsOfMap(map)!! }.firstNotNullOfOrNull { b ->
                        val door = tiles.under(map, b).doors(m).singleOrNull() ?: return@firstNotNullOfOrNull null
                        val warp = town.warps.indexOfFirst { it.x == cell.x * 32 + door.first && it.y == cell.y * 32 + door.second }
                        if (warp < 0) return@firstNotNullOfOrNull null
                        (-31..31).flatMap { dy -> (-31..31).map { dx -> dx to dy } }.sortedBy { (dx, dy) -> dx * dx + dy * dy }.firstNotNullOfOrNull { (dx, dy) ->
                            val moved = b.copy(x = FixedPos.of(b.x.value + dx), z = FixedPos.of(b.z.value + dy))
                            val under = tiles.under(map, moved)
                            val way = under.doors(m).singleOrNull()
                            if (way == null || under.tiles.size != tiles.under(map, b).tiles.size || !under.tiles.all { open(m, it.x, it.y) }) null
                            else if ((1..3).any { !open(m, way.first, way.second + it) || town.at(cell.x * 32 + way.first, cell.y * 32 + way.second + it).isNotEmpty() }) null
                            else Placed(map, cell.x * 32, cell.y * 32, warp, moved, under, way)
                        }
                    }
                }
                val m = maps.records[place.map]
                check(maps.with(place.map, tiles.block(m.withBuildings(m.buildings + place.building), place.under.tiles)).save(project) is FoxResult.Ok)

                val x = place.left + place.door.first
                val y = place.top + place.door.second
                val old = town.warps[place.warp]
                val added = town.added(EventKind.WARP, x, y).let { f -> f.copy(warps = f.warps.dropLast(1) + old.copy(x = x, y = y)) }
                val links = WarpLinks(eventFiles, events.records.toMutableList().also { it[eventFiles[TOWN]] = added })
                val shared = if (own) events.records.toMutableList().also { it[eventFiles[TOWN]] = added } else links.changeArrival(old) { it.toLastDoor() }
                check(events.withAll(shared).save(project) is FoxResult.Ok)
                val interior = if (own) (OwnInterior.give(project, TOWN, added.warps.lastIndex) as FoxResult.Ok).value.header else old.header
                if (own) check(interior == usages.headers.size) { "the new map is the one after the last" }
                index = if (newDoor) added.warps.lastIndex else place.warp
                at = added.warps[index].let { it.x to it.y }
                house = (if (newDoor) interior else old.header) to old.anchor
                println("$shot: model ${place.building.modelId} on map ${place.map}, warp $index at $at to header $house")
            }
            val footer = (SaveFile.parse(Files.readAllBytes(EmulatorSaves.cached("cherrygrove"))) as FoxResult.Ok).value.dsvFooter!!
            val save = (NewSave.create("FOX", 0, Location(TOWN, -1, at.first, at.second + 2, 0)) as FoxResult.Ok).value
            val saves = work.resolve("saves")
            Files.createDirectories(saves)
            Files.write(saves.resolve("house.dsv"), save.bytes + footer)
            EmulatorDriver(rom, saves).use { emu ->
                Files.createDirectories(MartInGame.shotDir)
                emu.run("s1500,START,s200,A*3,s400,A,s500,B,s60")
                emu.savePicture(MartInGame.shotDir.resolve("$shot-outside.png"))
                emu.run("UP:16*3,s400")
                emu.savePicture(MartInGame.shotDir.resolve("$shot-inside.png"))
                assertTrue(emu.stands(house, TOWN to index), "inside $house")
                emu.run("DOWN:16*3,s500")
                emu.savePicture(MartInGame.shotDir.resolve("$shot-back.png"))
                assertTrue(emu.stands(TOWN to index, house), "back in the town at warp $index")
            }
        } finally {
            work.toFile().deleteRecursively()
        }
    }

    private class Placed(val map: Int, val left: Int, val top: Int, val warp: Int, val building: Building, val under: BuildingTiles.Under, val door: Pair<Int, Int>)

    /**
     * Whether the player stands where warp [here] leads out, having come in by warp [from] (each a map header and a warp number): the game keeps
     * its current place and after it the last warp used, five 32-bit words each.
     */
    private fun EmulatorDriver.stands(here: Pair<Int, Int>, from: Pair<Int, Int>): Boolean =
        findU16s(listOf(here.first, 0, here.second, 0)).any { readU32(it + Location.SIZE) == from.first.toLong() && readU32(it + Location.SIZE + 4) == from.second.toLong() }
}
