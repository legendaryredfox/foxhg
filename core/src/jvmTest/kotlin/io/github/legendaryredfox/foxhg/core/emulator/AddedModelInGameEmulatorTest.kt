package io.github.legendaryredfox.foxhg.core.emulator

import io.github.legendaryredfox.foxhg.core.FoxResult
import io.github.legendaryredfox.foxhg.core.data.map.AreaModels
import io.github.legendaryredfox.foxhg.core.data.map.Areas
import io.github.legendaryredfox.foxhg.core.data.map.Building
import io.github.legendaryredfox.foxhg.core.data.map.FixedPos
import io.github.legendaryredfox.foxhg.core.data.map.MapFile
import io.github.legendaryredfox.foxhg.core.data.map.MapUsages
import io.github.legendaryredfox.foxhg.core.emulator.EmulatorSupport.available
import io.github.legendaryredfox.foxhg.core.graphics.BuildingTiles
import io.github.legendaryredfox.foxhg.core.graphics.MapScenes
import io.github.legendaryredfox.foxhg.core.graphics.Nsbmd
import io.github.legendaryredfox.foxhg.core.graphics.RgbaImage
import io.github.legendaryredfox.foxhg.core.graphics.TextureArchive
import io.github.legendaryredfox.foxhg.core.graphics.TextureFiles
import io.github.legendaryredfox.foxhg.core.narc.Narc
import io.github.legendaryredfox.foxhg.core.patch.dspre.DsprePatches
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertTrue

/** A bed, which no shop has, put into the shop of Cherrygrove City. */
class AddedModelInGameEmulatorTest {
    @Test
    fun theGameDrawsAModelItsAreaWasGiven() = BedInTheShop.check("added-model.png") { (pixels, _, width) -> assertTrue(pixels in 200..800 && width in 20..33, "$pixels magenta pixels, $width wide") }
}

/** The same bed twice as wide and long. */
class ScaledModelInGameEmulatorTest {
    @Test
    fun theGameDrawsABuildingAtItsScale() = BedInTheShop.check("added-model-scaled.png", scale = 2.0) { (pixels, _, width) -> assertTrue(pixels > 1200 && width in 40..66, "$pixels magenta pixels, $width wide") }
}

/** The bed turned a quarter: it lies across the room. The game only does that with the building rotation patch. */
class TurnedModelInGameEmulatorTest {
    @Test
    fun theGameTurnsABuildingWithThePatch() = BedInTheShop.check("added-model-turned.png", turn = 90.0) { (pixels, _, width) -> assertTrue(pixels > 300 && width in 35..50, "$pixels magenta pixels, $width wide") }
}

/** The bed again, in an area that loads only what stands on its maps: the models no map has are taken out with their textures. */
class RemovedModelsInGameEmulatorTest {
    @Test
    fun theGameDrawsTheShopWithoutTheModelsNoMapHas() = BedInTheShop.check("removed-models.png", tidy = true) { (pixels, _, width) -> assertTrue(pixels in 200..800 && width in 20..33, "$pixels magenta pixels, $width wide") }
}

/** The bed in the way of the player, with the tiles under it blocked: the player walks up to it and no further. */
class BlockedModelInGameEmulatorTest {
    @Test
    fun thePlayerStopsAtTheTilesUnderABuilding() = BedInTheShop.check("added-model-blocked.png", x = -11.0, blocked = true, walk = BedInTheShop.WALK) { (_, top, _) -> assertTrue(top in 80..105, "the bed is below the player: $top") }
}

/** The same bed and the same steps without the tiles: the player walks through it. */
class OpenModelInGameEmulatorTest {
    @Test
    fun thePlayerWalksThroughABuildingWithoutThem() = BedInTheShop.check("added-model-open.png", x = -11.0, walk = BedInTheShop.WALK) { (_, top, _) -> assertTrue(top in 10..50, "the bed is above the player: $top") }
}

/**
 * Adds the model to the area of the shop, paints the textures that came with it magenta and looks for them in the game's picture (in
 * build/emulator-shots): how many pixels, where they start from the top, and how wide they lie.
 */
private object BedInTheShop {
    /** From the counter to the row of the bed, and down through where it stands. */
    const val WALK = "RIGHT:16*4,s20,DOWN:16*5,s30"
    private const val SHOP = 68
    private const val BED = 17
    private const val MAGENTA = 0xFFFF00FF.toInt()

    fun check(shot: String, scale: Double = 1.0, turn: Double = 0.0, x: Double = -9.0, blocked: Boolean = false, walk: String = "", tidy: Boolean = false, seen: (Triple<Int, Int, Int>) -> Unit) {
        if (!available() || !EmulatorSaves.available("cherrygrove")) return
        val work = Files.createTempDirectory("foxhg-model")
        try {
            val rom = MartInGame.build(work, "model.nds") { project ->
                val map = MapUsages(project).mapOf(SHOP)!!
                val area = Areas(project).ofMap(map)!!
                check(BED !in Areas(project).modelsOf(area.buildingSet))
                val had = (TextureFiles.load(project, TextureArchive.BUILDINGS) as FoxResult.Ok).value.textures(area.buildingSet)!!.names.toSet()
                (AreaModels(project).add(map, BED) as? FoxResult.Err)?.let { error(it.message) }

                val files = (TextureFiles.load(project, TextureArchive.BUILDINGS) as FoxResult.Ok).value
                val models = (Narc.parse(project.read(project.layout.indoorBuildingModels)!!) as FoxResult.Ok).value.files
                val names = (Nsbmd.parse(models[BED]) as FoxResult.Ok).value.materials.mapNotNull { it.textureName }.distinct() - had
                check(names.isNotEmpty()) { "the bed brings textures of its own" }
                for (name in names) {
                    val file = files.textures(area.buildingSet)!!
                    val t = file.textureIndex(name)
                    if (file.info(t).hasAlpha) continue
                    val image = RgbaImage(file.info(t).width, file.info(t).height, IntArray(file.info(t).width * file.info(t).height) { MAGENTA })
                    val r = files.replace(area.buildingSet, t, files.paletteOf(area.buildingSet, t), image, keepPalette = false)
                    check(r is FoxResult.Ok) { r.toString() }
                }
                if (turn != 0.0) for (p in listOf(DsprePatches.arm9Expansion, DsprePatches.buildingRotation)) check(p.apply(project) is FoxResult.Ok)
                val maps = (MapFile.load(project) as FoxResult.Ok).value
                val size = Building.scale(scale)
                val bed = Building(BED.toLong(), FixedPos.of(x), FixedPos.of(0.0), FixedPos.of(-8.0), 0, Building.rotation(turn), 0, size, Building.ONE, size, List(8) { 0 })
                val tiles = BuildingTiles(project, MapScenes(project))
                val room = maps.records[map].let { it.withBuildings(it.buildings + bed) }
                val done = if (blocked) tiles.block(room, tiles.under(map, bed).tiles) else room
                check(maps.with(map, done).save(project) is FoxResult.Ok)
                if (tidy) {
                    val before = AreaModels(project).load(area)
                    val unused = Areas(project).unusedModels(map, maps.with(map, done).records.map { it.buildings })
                    check(unused.isNotEmpty() && BED !in unused) { "$unused" }
                    for (id in unused) (AreaModels(project).remove(map, id) as? FoxResult.Err)?.let { error(it.message) }
                    println("taken out of the shop: $unused; $before, now ${AreaModels(project).load(area)}")
                }
            }
            val saves = work.resolve("saves")
            EmulatorSaves.install("cherrygrove", rom, saves)
            val count = EmulatorDriver(rom, saves).use { emu ->
                emu.run("s1500,START,s200,A*3,s400,A,s500,B,s60")
                Files.createDirectories(MartInGame.shotDir)
                emu.run(walk)
                emu.savePicture(MartInGame.shotDir.resolve(shot))
                val picture = emu.screenshot()!!
                val columns = (0 until picture.width).filter { x -> PaintedShop.magenta(picture.getSubimage(x, 0, 1, minOf(192, picture.height))) > 2 }
                val rows = (0 until minOf(192, picture.height)).filter { y -> PaintedShop.magenta(picture.getSubimage(0, y, picture.width, 1)) > 2 }
                Triple(PaintedShop.magenta(picture), rows.firstOrNull() ?: -1, (columns.lastOrNull() ?: 0) - (columns.firstOrNull() ?: 0) + 1)
            }
            println("$shot: magenta pixels, top edge and width $count")
            seen(count)
        } finally {
            work.toFile().deleteRecursively()
        }
    }
}
