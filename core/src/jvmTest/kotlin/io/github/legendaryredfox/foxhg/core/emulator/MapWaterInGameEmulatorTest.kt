package io.github.legendaryredfox.foxhg.core.emulator

import io.github.legendaryredfox.foxhg.core.FoxResult
import io.github.legendaryredfox.foxhg.core.graphics.GroundPictures
import io.github.legendaryredfox.foxhg.core.graphics.RgbaImage
import io.github.legendaryredfox.foxhg.core.graphics.TextureArchive
import io.github.legendaryredfox.foxhg.core.graphics.TextureFiles
import io.github.legendaryredfox.foxhg.core.project.RomProject
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** The water of our 3D view moves like that of the game: the same way and as fast. */
class MapWaterInGameEmulatorTest {
    @Test
    fun theWaterMovesLikeInTheGame() = WaterOfTheTown.check("water")
}

/** Pictures of the water that were replaced are those the game shows, in the same order. */
class ReplacedWaterInGameEmulatorTest {
    @Test
    fun theGameShowsTheNewPictures() = WaterOfTheTown.check("new-water", edited = true) { project ->
        val tilesets = (TextureFiles.load(project, TextureArchive.TILESETS) as FoxResult.Ok).value
        val ground = (GroundPictures.load(project, tilesets) as FoxResult.Ok).value
        val sea = ground.names.indexOf("sea_on")
        val tileset = ground.tilesetsWith(sea).first()
        for (i in 0 until ground.pictures(sea)!!.textureCount) {
            // a square of the brightest colour that goes to the right from picture to picture
            val old = ground.image(sea, i, tileset)!!
            val bright = old.argb.maxBy { (it shr 16 and 0xFF) + (it shr 8 and 0xFF) }
            val new = RgbaImage(old.width, old.height, IntArray(old.argb.size) { at -> if (at % old.width in i * 4 until i * 4 + 10 && at / old.width in 8 until 20) bright else old.argb[at] })
            check(ground.replace(sea, i, tileset, new) is FoxResult.Ok)
        }
    }
}

private object WaterOfTheTown {
    fun check(name: String, edited: Boolean = false, edit: (RomProject) -> Unit = {}) = TownView.open(name, X, Z, edit) { town ->
        val game = town.game(SHOTS, FRAMES)
        val ours = List(PERIOD) { tick -> town.ours(tick) }
        val water = ours[0].indices.filter { i -> ours.any { it[i] != ours[0][i] } && ours[0][i] ushr 24 == 0xFF }
        assertTrue(water.size > 500, "${water.size} pixels of water")
        val found = game.map { shot -> ours.indices.map { it to TownView.same(shot, ours[it], water) }.maxBy { it.second } }
        found.forEachIndexed { i, (tick, _) -> town.save(ours[tick], i) }
        println("$name: ${water.size} pixels, tick and part that is the same: $found")
        assertTrue(found.all { it.second > 0.8 }, "the water looks like in the game at some tick: $found")
        if (!edited) {
            // the speed is measured on all shots together: a single one can look a little more like a tick next to its own
            val speeds = (1..FRAMES).associateWith { step -> TownView.start(game, ours, step, water).second }
            println("$name: ticks between shots and how well all shots fit: ${speeds.mapValues { it.value.average() }}")
            val (step, fits) = speeds.maxBy { it.value.sum() }
            assertEquals(FRAMES / 2, step, "$FRAMES frames are ${FRAMES / 2} ticks")
            assertTrue(fits.all { it > 0.8 }, "every shot fits at its own tick: $fits")
            return@open
        }
        // where the new pictures look different, the game looks like them and not like the old ones
        val (start, _) = TownView.start(game, ours, FRAMES / 2, water)
        for ((i, shot) in game.withIndex()) {
            val tick = (start + i * FRAMES / 2) % PERIOD
            val old = town.before(tick)
            val changed = water.filter { !TownView.alike(old[it], ours[tick][it], 30) }
            val (new, was) = TownView.same(shot, ours[tick], changed) to TownView.same(shot, old, changed)
            println("$name $i: tick $tick, ${changed.size} pixels changed, as the new pictures $new, as the old ones $was")
            assertTrue(changed.size > 100 && new > 0.8 && was < 0.3, "picture $i: $new, $was")
        }
    }

    /** On the path to the water in the east of the town. */
    private const val X = 25
    private const val Z = 15
    private const val SHOTS = 6
    private const val FRAMES = 20

    /** Ticks after which pictures (108) and motion (360) of the water start together again. */
    private const val PERIOD = 1080
}
