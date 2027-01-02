package io.github.legendaryredfox.foxhg.core.emulator

import io.github.legendaryredfox.foxhg.core.FoxResult
import io.github.legendaryredfox.foxhg.core.data.map.Bdhc
import io.github.legendaryredfox.foxhg.core.data.map.MapFile
import io.github.legendaryredfox.foxhg.core.data.map.MapUsages
import io.github.legendaryredfox.foxhg.core.data.map.SurfacePlate
import io.github.legendaryredfox.foxhg.core.emulator.EmulatorSupport.available
import io.github.legendaryredfox.foxhg.core.graphics.Camera3d
import io.github.legendaryredfox.foxhg.core.graphics.MapScenes
import io.github.legendaryredfox.foxhg.core.nds.FileRomSource
import io.github.legendaryredfox.foxhg.core.project.RomProject
import io.github.legendaryredfox.foxhg.core.save.Location
import io.github.legendaryredfox.foxhg.core.save.NewSave
import io.github.legendaryredfox.foxhg.core.save.SaveFile
import java.nio.file.Files
import java.time.LocalTime
import kotlin.math.PI
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * An edited walking surface in the game: New Bark Town gets one slope from end to end instead of its ground, and the player, whom the camera
 * follows, has to be at the height [SurfacePlate.heightAt] says, also after some steps down the slope.
 */
class EditedSurfaceInGameEmulatorTest {
    @Test
    fun thePlayerWalksAtTheHeightOfAnEditedSlope() {
        if (!available() || !EmulatorSaves.available("cherrygrove")) return
        val work = Files.createTempDirectory("foxhg-surface")
        try {
            val slope = SurfacePlate.flat(-16.0, -16.0, 16.0, 16.0, 0.0).raised(height = 5.0, riseSouth = -8.0)
            val rom = MartInGame.build(work, "surface.nds") { project ->
                val map = MapUsages(project).cellsOf(NEW_BARK).first().first
                val files = (MapFile.load(project) as FoxResult.Ok).value
                val edited = files.records[map].withSurface((Bdhc.of(listOf(slope)) as FoxResult.Ok).value)
                check(files.with(map, edited).save(project) !is FoxResult.Err)
            }
            val footer = (SaveFile.parse(Files.readAllBytes(EmulatorSaves.cached("cherrygrove"))) as FoxResult.Ok).value.dsvFooter!!
            FileRomSource(rom).use { source ->
                val project = (RomProject.open(source) as FoxResult.Ok).value
                val (map, cell) = MapUsages(project).cellsOf(NEW_BARK).first()
                val save = (NewSave.create("FOX", 0, Location(NEW_BARK, -1, cell.x * 32 + X, cell.y * 32 + Z, 0), version = EmulatorSupport.saveVersion) as FoxResult.Ok).value
                val saves = Files.createDirectories(work.resolve("saves"))
                Files.write(saves.resolve("surface.dsv"), save.bytes + footer)
                Files.createDirectories(MartInGame.shotDir)
                val scenes = MapScenes(project)
                EmulatorDriver(rom, saves).use { emu ->
                    /** The row of tiles and the height where the camera of the game is, from its picture. */
                    fun place(rows: IntRange): Pair<Int, Double> {
                        val game = emu.screenshot()!!
                        val time = LocalTime.now().toSecondOfDay()
                        fun alike(z: Int, height: Double): Double {
                            val ours = scenes.render3d(map, Camera3d(0.0, TILT, DISTANCE, X - 15.55, height - 0.03, z - 15.56, FIELD), WIDTH, HEIGHT, time = time)!!.image.argb
                            return (0 until WIDTH * HEIGHT).count { i -> val a = game.getRGB(i % WIDTH, i / WIDTH); listOf(0, 8, 16).all { abs((a shr it and 0xFF) - (ours[i] shr it and 0xFF)) <= 20 } } / (WIDTH * HEIGHT).toDouble()
                        }
                        val all = rows.flatMap { z -> (0..40).map { z to it / 4.0 } }.associateWith { (z, height) -> alike(z, height) }
                        return all.maxBy { it.value }.key.also { println("the game's camera is at row and height $it (${all[it]} alike), the slope there at ${slope.heightAt(X - 15.5, it.first - 15.5)}") }
                    }
                    emu.run("s1500,START,s200,A*3,s400,A,s500,B,s60")
                    emu.savePicture(MartInGame.shotDir.resolve("surface-before.png"))
                    val (_, first) = place(Z..Z)
                    assertTrue(abs(first - slope.heightAt(X - 15.5, Z - 15.5)!!) < 0.3, "at the start the player is at $first")
                    emu.run("DOWN:16*4,s30")
                    emu.savePicture(MartInGame.shotDir.resolve("surface-after.png"))
                    val (row, height) = place(Z..Z + 5)
                    assertTrue(row > Z + 1 && abs(height - slope.heightAt(X - 15.5, row - 15.5)!!) < 0.3, "down the slope the player is in row $row at $height")
                }
            }
        } finally {
            work.toFile().deleteRecursively()
        }
    }

    private companion object {
        const val NEW_BARK = 60
        const val X = 15
        const val Z = 15
        const val WIDTH = 256
        const val HEIGHT = 192
        const val TILT = 0x229E * 2 * PI / 0x10000
        const val DISTANCE = 0x29AEC1 / 4096.0 / 16
        const val FIELD = 0x05C1 * 2 * 2 * PI / 0x10000
    }
}
