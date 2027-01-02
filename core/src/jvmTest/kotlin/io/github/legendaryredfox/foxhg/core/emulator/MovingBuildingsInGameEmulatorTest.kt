package io.github.legendaryredfox.foxhg.core.emulator

import io.github.legendaryredfox.foxhg.core.FoxResult
import io.github.legendaryredfox.foxhg.core.graphics.MapAnimations
import io.github.legendaryredfox.foxhg.core.u32
import io.github.legendaryredfox.foxhg.core.narc.Narc
import io.github.legendaryredfox.foxhg.core.project.RomProject
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** The windmills of New Bark Town turn in our 3D view as in the game. */
class WindmillInGameEmulatorTest {
    @Test
    fun theWindmillTurnsLikeInTheGame() = TownView.open("windmill", 25, 15) { town ->
        val period = town.scenes.startable(town.map, WINDMILL).always.maxOf { it.frames }
        val game = town.game(6, FRAMES)
        val ours = List(period) { tick -> town.ours(tick) }
        // the sails of the one beside the house in the south west; the wind also blows over the picture, but is thin
        val sails = ours[0].indices.filter { i -> i % TownView.WIDTH in 20..70 && i / TownView.WIDTH in 140..191 && ours.count { it[i] != ours[0][i] } > period / 50 }
        val (start, fits) = TownView.start(game, ours, FRAMES / 2, sails)
        fits.indices.forEach { town.save(ours[(start + it * FRAMES / 2) % period], it) }
        val best = game.map { shot -> ours.maxOf { TownView.same(shot, it, sails) } }
        val middle = game.map { shot -> ours.map { TownView.same(shot, it, sails) }.sorted()[period / 2] }
        println("windmill: ${sails.size} pixels, $period ticks, from tick $start the same $fits, at any tick $best, usually $middle")
        // the game draws a dark line around things, which we do not, so not all pixels can be the same
        assertTrue(sails.size > 100 && fits.indices.all { fits[it] > 0.6 && fits[it] > best[it] - 0.02 && fits[it] > middle[it] + 0.03 }, "$FRAMES frames are ${FRAMES / 2} ticks: $fits, $best, $middle")
    }

    private companion object {
        const val WINDMILL = 27
        const val FRAMES = 20
    }
}

/** A door opens in our 3D view as it does when the player walks in. */
class DoorInGameEmulatorTest {
    @Test
    fun theDoorOpensLikeInTheGame() = TownView.open("door", 18, 24) { town ->
        val door = 10
        assertTrue(town.scenes.startable(town.map, town.scenes.maps[town.map].buildings[door].modelId.toInt()).isDoor)
        val ours = List(FRAMES) { tick -> town.ours(0, mapOf(door to listOf(MapAnimations.Started(0, tick)))) }
        val leaf = ours[0].indices.filter { i -> ours.any { it[i] != ours[0][i] } }
        val game = town.game(40, 2, "UP:4")
        val found = game.map { shot -> ours.indices.map { it to TownView.same(shot, ours[it], leaf) }.maxBy { it.second } }
        ours.forEachIndexed { i, picture -> town.save(picture, i) }
        println("door: ${leaf.size} pixels, tick and part that is the same: $found")
        val opening = found.takeWhile { it.first < FRAMES - 1 }.map { it.first }
        assertTrue(opening.size >= 3, "it is seen while it opens: $opening")
        assertEquals(opening.indices.map { opening[0] + it }, opening, "2 frames are a tick")
        assertTrue(found.any { it.first == FRAMES - 1 && it.second > 0.95 }, "it stays open, seen when the player has gone in")
    }

    private companion object {
        const val FRAMES = 8
    }
}

/** Materials with alpha 0 are not drawn at all, neither by the game nor by us. */
class InvisibleMaterialInGameEmulatorTest {
    @Test
    fun theGameDoesNotDrawAlphaZero() = TownView.open("invisible", 18, 24, { project ->
        val path = project.layout.buildingModels
        val narc = (Narc.parse(project.read(path)!!) as FoxResult.Ok).value
        val files = narc.files.toMutableList().also { it[HOUSE] = withoutAlpha(it[HOUSE]) }
        check(project.write(path, Narc(files, narc.nameTable).toBytes()) is FoxResult.Ok)
    }) { town ->
        val ours = town.ours(0)
        val before = town.before(0)
        val shot = town.game(1, 2).single()
        town.save(ours, 0)
        // the player stands in front of it
        val house = ours.indices.filter { !TownView.alike(before[it], ours[it], 30) && !(it % TownView.WIDTH in 116..140 && it / TownView.WIDTH in 76..104) }
        val (without, with) = TownView.same(shot, ours, house) to TownView.same(shot, before, house)
        println("invisible: ${house.size} pixels, as without the house $without, as with it $with")
        assertTrue(house.size > 1000 && without > 0.85 && with < 0.2, "$without, $with")
    }

    private fun withoutAlpha(model: ByteArray): ByteArray {
        val out = model.copyOf()
        // each material has its polygon attributes and then the mask of the bits it sets
        val at = (4..model.size - 4 step 4).filter { model.u32(it) == 0x3F1FF8FFL }
        assertTrue(at.isNotEmpty())
        for (i in at) out[i - 2] = (out[i - 2].toInt() and 0xE0).toByte()
        return out
    }

    private companion object {
        const val HOUSE = 22
    }
}
