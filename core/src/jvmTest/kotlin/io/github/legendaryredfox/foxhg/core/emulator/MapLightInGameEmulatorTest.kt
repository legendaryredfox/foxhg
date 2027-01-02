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

/** The colours of a map in our 3D view are those of the game: the same view from the game's camera at the same time of the day. */
class MapLightInGameEmulatorTest {
    @Test
    fun theViewOfATownHasTheColoursOfTheGame() {
        if (!available() || !EmulatorSaves.available("cherrygrove")) return
        val work = Files.createTempDirectory("foxhg-light")
        try {
            val rom = MartInGame.build(work, "light.nds") {}
            val footer = (SaveFile.parse(Files.readAllBytes(EmulatorSaves.cached("cherrygrove"))) as FoxResult.Ok).value.dsvFooter!!
            FileRomSource(rom).use { source ->
                val project = (RomProject.open(source) as FoxResult.Ok).value
                val (map, cell) = MapUsages(project).cellsOf(NEW_BARK).first()
                val save = (NewSave.create("FOX", 0, Location(NEW_BARK, -1, cell.x * 32 + X, cell.y * 32 + Z, 0), version = EmulatorSupport.saveVersion) as FoxResult.Ok).value
                val saves = Files.createDirectories(work.resolve("saves"))
                Files.write(saves.resolve("light.dsv"), save.bytes + footer)
                Files.createDirectories(MartInGame.shotDir)
                val (game, times) = EmulatorDriver(rom, saves).use { emu ->
                    emu.run("s1500,START,s200,A*3,s400,A,s500,B,s60")
                    val before = LocalTime.now().toSecondOfDay()
                    emu.step(4)
                    emu.savePicture(MartInGame.shotDir.resolve("light-game.png"))
                    emu.screenshot()!! to listOf(before, LocalTime.now().toSecondOfDay()).distinct()
                }
                val scenes = MapScenes(project)
                val ground = scenes.heightGrid(map)[Z * 32 + X].toDouble()
                val camera = Camera3d(0.0, TILT, DISTANCE, X - 15.5, ground, Z - 15.5, FIELD)
                fun same(time: Int, shot: String): Double {
                    val ours = scenes.render3d(map, camera, WIDTH, HEIGHT, time = time)!!.image
                    val picture = BufferedImage(WIDTH, HEIGHT, BufferedImage.TYPE_INT_ARGB).also { it.setRGB(0, 0, WIDTH, HEIGHT, ours.argb, 0, WIDTH) }
                    ImageIO.write(picture, "png", MartInGame.shotDir.resolve(shot).toFile())
                    return alike(game, ours.argb)
                }
                // the light can change in the moment between the two times; people are not in our picture and the windmills stand still
                val now = times.maxOf { same(it, "light-ours.png") }
                val other = same((times[0] + 12 * 3600) % (24 * 3600), "light-other.png")
                println("light at ${LocalTime.ofSecondOfDay(times[0].toLong())}: $now of the pixels as in the game, twelve hours later $other")
                assertTrue(now > 0.75, "$now of the pixels have the colour of the game")
                assertTrue(other < 0.5, "in the light of another time it is $other")
            }
        } finally {
            work.toFile().deleteRecursively()
        }
    }

    /** The part of the pixels that are nearly the same in both pictures. */
    private fun alike(game: BufferedImage, ours: IntArray): Double = (0 until WIDTH * HEIGHT).count { i ->
        val a = game.getRGB(i % WIDTH, i / WIDTH)
        listOf(0, 8, 16).all { abs((a shr it and 0xFF) - (ours[i] shr it and 0xFF)) <= 20 }
    } / (WIDTH * HEIGHT).toDouble()

    private companion object {
        const val NEW_BARK = 60
        /** A tile in the middle of the town, with nothing of the next maps in view. */
        const val X = 15
        const val Z = 15
        const val WIDTH = 256
        const val HEIGHT = 192

        // the first camera of the game (ov01_02206478 in the decompilation)
        const val TILT = 0x229E * 2 * PI / 0x10000
        const val DISTANCE = 0x29AEC1 / 4096.0 / 16
        const val FIELD = 0x05C1 * 2 * 2 * PI / 0x10000
    }
}
