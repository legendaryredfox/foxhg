package io.github.legendaryredfox.foxhg.core.emulator

import io.github.legendaryredfox.foxhg.core.FoxResult
import io.github.legendaryredfox.foxhg.core.data.map.MapUsages
import io.github.legendaryredfox.foxhg.core.graphics.Camera3d
import io.github.legendaryredfox.foxhg.core.graphics.MapAnimations
import io.github.legendaryredfox.foxhg.core.graphics.MapScenes
import io.github.legendaryredfox.foxhg.core.graphics.Rasterizer3d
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

/** New Bark Town in the running game with the player on tile ([x], [z]), and our 3D view from where the game looks. */
class TownView(private val name: String, private val x: Int, private val z: Int, val project: RomProject, vanillaProject: RomProject, private val emu: EmulatorDriver) {
    val map: Int = MapUsages(project).cellsOf(NEW_BARK).first().first
    val scenes = MapScenes(project)
    private val camera = Camera3d(0.0, TILT, DISTANCE, x - 15.5 - 0.05, scenes.heightGrid(map)[z * 32 + x].toDouble() - 0.03, z - 15.5 - 0.06, FIELD) // the game's picture is about a pixel off ours
    private val vanilla = MapScenes(vanillaProject)
    private val time = LocalTime.now().toSecondOfDay()

    /** Runs [script] and then takes a picture every [frames] frames. */
    fun game(count: Int, frames: Int, script: String = ""): List<BufferedImage> {
        if (script.isNotEmpty()) emu.run(script)
        return List(count) { i ->
            emu.step(frames)
            emu.savePicture(MartInGame.shotDir.resolve("$name-game-$i.png"))
            emu.screenshot()!!
        }
    }

    /** Our picture at [tick] with the animations [started] by building. */
    fun ours(tick: Int?, started: Map<Int, List<MapAnimations.Started>> = emptyMap()): IntArray =
        Rasterizer3d.render(scenes.scene(map, time = time, tick = tick, started = started)!!, camera, WIDTH, HEIGHT).image.argb

    /** [ours] of the ROM without the edit. */
    fun before(tick: Int?): IntArray = Rasterizer3d.render(vanilla.scene(map, time = time, tick = tick)!!, camera, WIDTH, HEIGHT).image.argb

    fun save(picture: IntArray, number: Int) {
        val image = BufferedImage(WIDTH, HEIGHT, BufferedImage.TYPE_INT_ARGB).also { it.setRGB(0, 0, WIDTH, HEIGHT, picture, 0, WIDTH) }
        ImageIO.write(image, "png", MartInGame.shotDir.resolve("$name-ours-$number.png").toFile())
    }

    companion object {
        const val NEW_BARK = 60
        const val WIDTH = 256
        const val HEIGHT = 192

        // the first camera of the game, as in MapLightInGameEmulatorTest
        private const val TILT = 0x229E * 2 * PI / 0x10000
        private const val DISTANCE = 0x29AEC1 / 4096.0 / 16
        private const val FIELD = 0x05C1 * 2 * 2 * PI / 0x10000

        fun alike(a: Int, b: Int, by: Int = 20) = listOf(0, 8, 16).all { abs((a shr it and 0xFF) - (b shr it and 0xFF)) <= by }

        /** The part of [pixels] where [shot] has the colours of [picture]. */
        fun same(shot: BufferedImage, picture: IntArray, pixels: List<Int>): Double = pixels.count { alike(shot.getRGB(it % WIDTH, it / WIDTH), picture[it]) } / pixels.size.toDouble()

        /**
         * The tick of our pictures [ours], which start again after the last, that fits the first of [shots] when each next one is [step] ticks later,
         * and how well each of them fits there (see [same]). One picture of a thing with equal sails fits at several ticks, all of them only at one.
         */
        fun start(shots: List<BufferedImage>, ours: List<IntArray>, step: Int, pixels: List<Int>): Pair<Int, List<Double>> {
            val fits = shots.map { shot -> ours.map { same(shot, it, pixels) } }
            return ours.indices.map { from -> from to shots.indices.map { fits[it][(from + it * step) % ours.size] } }.maxBy { it.second.sum() }
        }

        /** Builds the ROM with [edit], stands the player on tile ([x], [z]) and runs [check]; skips without the ROM, the core or the save. */
        fun open(name: String, x: Int, z: Int, edit: (RomProject) -> Unit = {}, check: (TownView) -> Unit) {
            if (!EmulatorSupport.available() || !EmulatorSaves.available("cherrygrove")) return
            val work = Files.createTempDirectory("foxhg-$name")
            try {
                val rom = MartInGame.build(work, "$name.nds", edit)
                val footer = (SaveFile.parse(Files.readAllBytes(EmulatorSaves.cached("cherrygrove"))) as FoxResult.Ok).value.dsvFooter!!
                FileRomSource(EmulatorSupport.romPath).use { original -> FileRomSource(rom).use { source ->
                    val vanilla = (RomProject.open(original) as FoxResult.Ok).value
                    val project = (RomProject.open(source) as FoxResult.Ok).value
                    val cell = MapUsages(project).cellsOf(NEW_BARK).first().second
                    val save = (NewSave.create("FOX", 0, Location(NEW_BARK, -1, cell.x * 32 + x, cell.y * 32 + z, 0), version = EmulatorSupport.saveVersion) as FoxResult.Ok).value
                    val saves = Files.createDirectories(work.resolve("saves"))
                    Files.write(saves.resolve("$name.dsv"), save.bytes + footer)
                    Files.createDirectories(MartInGame.shotDir)
                    EmulatorDriver(rom, saves).use { emu ->
                        emu.run("s1500,START,s200,A*3,s400,A,s500,B,s60")
                        check(TownView(name, x, z, project, vanilla, emu))
                    }
                } }
            } finally {
                work.toFile().deleteRecursively()
            }
        }
    }
}
