package io.github.legendaryredfox.foxhg.core.emulator

import io.github.legendaryredfox.foxhg.core.FoxResult
import io.github.legendaryredfox.foxhg.core.data.map.MapUsages
import io.github.legendaryredfox.foxhg.core.emulator.EmulatorSupport.available
import io.github.legendaryredfox.foxhg.core.graphics.Camera3d
import io.github.legendaryredfox.foxhg.core.graphics.MapScenes
import io.github.legendaryredfox.foxhg.core.nds.FileRomSource
import io.github.legendaryredfox.foxhg.core.project.RomProject
import io.github.legendaryredfox.foxhg.core.save.Location
import io.github.legendaryredfox.foxhg.core.save.NewSave
import io.github.legendaryredfox.foxhg.core.save.SaveFile
import java.awt.image.BufferedImage
import java.nio.file.Files
import java.time.LocalTime
import javax.imageio.ImageIO
import kotlin.math.PI
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertTrue

/** The water of our 3D view moves like that of the game: the same way and as fast. */
class MapWaterInGameEmulatorTest {
    @Test
    fun theWaterMovesLikeInTheGame() {
        if (!available() || !EmulatorSaves.available("cherrygrove")) return
        val work = Files.createTempDirectory("foxhg-water")
        try {
            val rom = MartInGame.build(work, "water.nds") {}
            val footer = (SaveFile.parse(Files.readAllBytes(EmulatorSaves.cached("cherrygrove"))) as FoxResult.Ok).value.dsvFooter!!
            FileRomSource(rom).use { source ->
                val project = (RomProject.open(source) as FoxResult.Ok).value
                val (map, cell) = MapUsages(project).cellsOf(NEW_BARK).first()
                val save = (NewSave.create("FOX", 0, Location(NEW_BARK, -1, cell.x * 32 + X, cell.y * 32 + Z, 0)) as FoxResult.Ok).value
                val saves = Files.createDirectories(work.resolve("saves"))
                Files.write(saves.resolve("water.dsv"), save.bytes + footer)
                Files.createDirectories(MartInGame.shotDir)
                val game = EmulatorDriver(rom, saves).use { emu ->
                    emu.run("s1500,START,s200,A*3,s400,A,s500,B,s60")
                    List(SHOTS) { i ->
                        emu.step(FRAMES)
                        emu.savePicture(MartInGame.shotDir.resolve("water-game-$i.png"))
                        emu.screenshot()!!
                    }
                }
                val scenes = MapScenes(project)
                val ground = scenes.heightGrid(map)[Z * 32 + X].toDouble()
                val camera = Camera3d(0.0, TILT, DISTANCE, X - 15.5 - 0.05, ground - 0.03, Z - 15.5 - 0.06, FIELD) // the game's picture is about a pixel off ours
                val time = LocalTime.now().toSecondOfDay()
                val ours = List(PERIOD) { tick -> scenes.render3d(map, camera, WIDTH, HEIGHT, time = time, tick = tick)!!.image.argb }
                val water = (0 until WIDTH * HEIGHT).filter { i -> ours.any { it[i] != ours[0][i] } && ours[0][i] ushr 24 == 0xFF }
                assertTrue(water.size > 500, "${water.size} pixels of water")
                val found = game.map { shot ->
                    ours.indices.map { tick -> tick to water.count { i -> alike(shot.getRGB(i % WIDTH, i / WIDTH), ours[tick][i]) } / water.size.toDouble() }.maxBy { it.second }
                }
                found.forEachIndexed { i, (tick, _) ->
                    val picture = BufferedImage(WIDTH, HEIGHT, BufferedImage.TYPE_INT_ARGB).also { it.setRGB(0, 0, WIDTH, HEIGHT, ours[tick], 0, WIDTH) }
                    ImageIO.write(picture, "png", MartInGame.shotDir.resolve("water-ours-$i.png").toFile())
                }
                println("water: ${water.size} pixels, tick and part that is the same: $found")
                assertTrue(found.all { it.second > 0.8 }, "the water looks like in the game at some tick: $found")
                val steps = found.zipWithNext { a, b -> (b.first - a.first).mod(MOTION) }
                assertTrue(steps.all { abs(it - FRAMES / 2) <= 1 }, "$FRAMES frames are ${FRAMES / 2} ticks: $steps")
            }
        } finally {
            work.toFile().deleteRecursively()
        }
    }

    private fun alike(a: Int, b: Int) = listOf(0, 8, 16).all { abs((a shr it and 0xFF) - (b shr it and 0xFF)) <= 20 }

    private companion object {
        const val NEW_BARK = 60
        /** On the path to the water in the east of the town. */
        const val X = 25
        const val Z = 15
        const val WIDTH = 256
        const val HEIGHT = 192
        const val SHOTS = 6
        const val FRAMES = 20
        /** Ticks after which pictures (108) and motion (360) of the water start together again. */
        const val PERIOD = 1080
        const val MOTION = 360

        // the first camera of the game, as in MapLightInGameEmulatorTest
        const val TILT = 0x229E * 2 * PI / 0x10000
        const val DISTANCE = 0x29AEC1 / 4096.0 / 16
        const val FIELD = 0x05C1 * 2 * 2 * PI / 0x10000
    }
}
