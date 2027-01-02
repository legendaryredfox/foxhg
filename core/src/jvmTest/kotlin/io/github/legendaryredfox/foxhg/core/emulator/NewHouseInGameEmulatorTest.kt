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

/** A house of New Bark Town somewhere else, as dragged in the editor: its door, tiles and warp came along, and no way in or out was changed. */
class MovedHouseInGameEmulatorTest {
    @Test
    fun thePlayerEntersAndLeavesAHouseThatWasMoved() = HouseInTheTown.check("moved-house", newDoor = false, move = true, town = HouseInTheTown.NEW_BARK)
}

/** A house of New Bark Town copied with the button of the editor, and a warp at the door of the copy: that door is a real one too. */
class CopiedHouseInGameEmulatorTest {
    @Test
    fun thePlayerEntersAndLeavesACopiedHouse() = HouseInTheTown.check("copied-house", newDoor = true, copy = true, town = HouseInTheTown.NEW_BARK)
}

private object HouseInTheTown {
    /** The map header of a town with room for a second house, and nothing in the first one that stops the player. */
    private const val TOWN = 59

    /** A town where the door of a house is a building of its own, as in most. */
    const val NEW_BARK = 60

    fun check(shot: String, newDoor: Boolean, own: Boolean = false, move: Boolean = false, copy: Boolean = false, town: Int = TOWN) {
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
                val townEvents = events.records[eventFiles[town]]

                fun open(m: MapFile, x: Int, y: Int) = x in 0 until MapFile.SIZE && y in 0 until MapFile.SIZE && !Collision.isBlocked(m.collision(x, y)) && TileTypes.info(m.type(x, y)).let { !it.passage && !it.surfable }
                // A house of the town with a door and a warp on it, and a place for another one where everything is open ground.
                val place = usages.cellsOf(town).firstNotNullOf { (map, cell) ->
                    val m = maps.records[map]
                    m.buildings.withIndex().filter { it.value.modelId.toInt() in Areas(project).modelsOfMap(map)!! }.firstNotNullOfOrNull { (number, b) ->
                        val door = tiles.under(map, b).doors(m).singleOrNull() ?: return@firstNotNullOfOrNull null
                        val warp = townEvents.warps.indexOfFirst { it.x == cell.x * 32 + door.first && it.y == cell.y * 32 + door.second }
                        // The house with a sign post as well is the player's own, where the story starts.
                        if (warp < 0 || (move || copy) && tiles.partsOf(map, m.buildings, number).size != 1) return@firstNotNullOfOrNull null
                        (-31..31).flatMap { dy -> (-31..31).map { dx -> dx to dy } }.sortedBy { (dx, dy) -> dx * dx + dy * dy }.firstNotNullOfOrNull { (dx, dy) ->
                            val moved = b.copy(x = FixedPos.of(b.x.value + dx), z = FixedPos.of(b.z.value + dy))
                            val under = tiles.under(map, moved)
                            val way = under.doors(m).singleOrNull()
                            if (way == null || under.tiles.size != tiles.under(map, b).tiles.size || !under.tiles.all { open(m, it.x, it.y) }) null
                            else if ((1..3).any { !open(m, way.first, way.second + it) || townEvents.at(cell.x * 32 + way.first, cell.y * 32 + way.second + it).isNotEmpty() }) null
                            else Placed(map, cell.x * 32, cell.y * 32, warp, number, moved, under, way)
                        }
                    }
                }
                val m = maps.records[place.map]
                if (move) {
                    val moved = tiles.move(place.map, m, place.number, place.building)
                    check(maps.with(place.map, moved.file).save(project) is FoxResult.Ok)
                    val along = moved.along(townEvents, place.left, place.top)
                    check(events.with(eventFiles[town], along).save(project) is FoxResult.Ok)
                    index = place.warp
                    at = along.warps[index].let { it.x to it.y }
                    check(at == place.left + place.door.first to place.top + place.door.second) { "the warp is at the door: $at" }
                    house = along.warps[index].let { it.header to it.anchor }
                    println("$shot: model ${place.building.modelId} with parts ${tiles.partsOf(place.map, m.buildings, place.number)} from ${townEvents.warps[index].let { it.x to it.y }} to $at")
                    return@build
                }
                val copied = if (copy) tiles.duplicate(place.map, m, place.number) { x, y -> townEvents.at(place.left + x, place.top + y).isNotEmpty() } else null
                val built = copied?.file ?: tiles.block(m.withBuildings(m.buildings + place.building), place.under.tiles)
                check(!built.permissions.contentEquals(m.permissions)) { "the new house has tiles" }
                check(maps.with(place.map, built).save(project) is FoxResult.Ok)

                val door = copied?.let { tiles.under(place.map, built.buildings[it.index]).doors(built).single() } ?: place.door
                val x = place.left + door.first
                val y = place.top + door.second
                val old = townEvents.warps[place.warp]
                val added = townEvents.added(EventKind.WARP, x, y).let { f -> f.copy(warps = f.warps.dropLast(1) + old.copy(x = x, y = y)) }
                val links = WarpLinks(eventFiles, events.records.toMutableList().also { it[eventFiles[town]] = added })
                val shared = if (own) events.records.toMutableList().also { it[eventFiles[town]] = added } else links.changeArrival(old) { it.toLastDoor() }
                check(events.withAll(shared).save(project) is FoxResult.Ok)
                val interior = if (own) (OwnInterior.give(project, town, added.warps.lastIndex) as FoxResult.Ok).value.header else old.header
                if (own) check(interior == usages.headers.size) { "the new map is the one after the last" }
                index = if (newDoor) added.warps.lastIndex else place.warp
                at = added.warps[index].let { it.x to it.y }
                house = (if (newDoor) interior else old.header) to old.anchor
                println("$shot: model ${place.building.modelId} on map ${place.map}, warp $index at $at to header $house")
            }
            val footer = (SaveFile.parse(Files.readAllBytes(EmulatorSaves.cached("cherrygrove"))) as FoxResult.Ok).value.dsvFooter!!
            val save = (NewSave.create("FOX", 0, Location(town, -1, at.first, at.second + 2, 0), version = EmulatorSupport.saveVersion) as FoxResult.Ok).value
            val saves = work.resolve("saves")
            Files.createDirectories(saves)
            Files.write(saves.resolve("house.dsv"), save.bytes + footer)
            EmulatorDriver(rom, saves).use { emu ->
                Files.createDirectories(MartInGame.shotDir)
                emu.run("s1500,START,s200,A*3,s400,A,s500,B,s60")
                emu.savePicture(MartInGame.shotDir.resolve("$shot-outside.png"))
                emu.run("UP:16*3,s400")
                emu.savePicture(MartInGame.shotDir.resolve("$shot-inside.png"))
                assertTrue(emu.stands(house, town to index), "inside $house")
                emu.run("DOWN:16*3,s500")
                emu.savePicture(MartInGame.shotDir.resolve("$shot-back.png"))
                assertTrue(emu.stands(town to index, house), "back in the town at warp $index")
            }
        } finally {
            work.toFile().deleteRecursively()
        }
    }

    private class Placed(val map: Int, val left: Int, val top: Int, val warp: Int, val number: Int, val building: Building, val under: BuildingTiles.Under, val door: Pair<Int, Int>)

    /**
     * Whether the player stands where warp [here] leads out, having come in by warp [from] (each a map header and a warp number): the game keeps
     * its current place and after it the last warp used, five 32-bit words each.
     */
    private fun EmulatorDriver.stands(here: Pair<Int, Int>, from: Pair<Int, Int>): Boolean =
        findU16s(listOf(here.first, 0, here.second, 0)).any { readU32(it + Location.SIZE) == from.first.toLong() && readU32(it + Location.SIZE + 4) == from.second.toLong() }
}
