package io.github.legendaryredfox.foxhg.core.graphics

import io.github.legendaryredfox.foxhg.core.FoxResult
import io.github.legendaryredfox.foxhg.core.TestRoms
import io.github.legendaryredfox.foxhg.core.data.map.AreaLights
import io.github.legendaryredfox.foxhg.core.data.map.Areas
import io.github.legendaryredfox.foxhg.core.data.map.MapUsages
import io.github.legendaryredfox.foxhg.core.data.matrix.GameMatrix
import io.github.legendaryredfox.foxhg.core.narc.Narc
import io.github.legendaryredfox.foxhg.core.nds.FileRomSource
import io.github.legendaryredfox.foxhg.core.project.RomProject
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** [MapAnimations] and the files it reads, and what [MapScenes] makes of them, on the ROM. */
class MapAnimationsRealRomTest {
    private fun withProject(test: (RomProject) -> Unit) {
        val rom = TestRoms.heartGoldEnglish
        if (!Files.exists(rom)) return println("SKIPPED: no ROM at $rom")
        FileRomSource(rom).use { test((RomProject.open(it) as FoxResult.Ok).value) }
    }

    private fun files(project: RomProject, path: String) = (Narc.parse(project.read(path)!!) as FoxResult.Ok).value.files

    @Test
    fun everyTextureAnimationOfTheMapsIsRead() = withProject { project ->
        val kinds = files(project, project.layout.buildingAnimations).groupBy { it.decodeToString(0, 4) }
        assertEquals(mapOf("BTA0" to 99, "BTP0" to 79, "BCA0" to 85, "BMA0" to 10), kinds.mapValues { it.value.size })
        for (file in kinds.getValue("BTA0") + files(project, project.layout.groundMotions)) {
            val motion = (Nsbta.parse(file) as FoxResult.Ok).value
            for (entry in motion.entries) for (frame in 0 until motion.frames) entry.at(frame).let { m -> assertTrue(listOf(m.ss, m.st, m.ts, m.tt).all { it in -1.01..1.01 }, entry.name) }
        }
        for (file in kinds.getValue("BTP0")) {
            val pattern = (Nsbtp.parse(file) as FoxResult.Ok).value
            for (entry in pattern.entries) {
                assertEquals(0, entry.keys.first().start, entry.name)
                assertTrue(entry.keys.zipWithNext().all { (a, b) -> a.start < b.start } && entry.keys.last().start < pattern.frames, entry.name)
                assertTrue(entry.keys.all { it.texture.isNotEmpty() && it.palette != null }, entry.name)
            }
        }
    }

    @Test
    fun everyAnimationOfPartsAndColoursIsRead() = withProject { project ->
        val kinds = files(project, project.layout.buildingAnimations).groupBy { it.decodeToString(0, 4) }
        for ((i, file) in kinds.getValue("BCA0").withIndex()) {
            val parts = (Nsbca.parse(file) as FoxResult.Ok).value
            for (node in 0 until 16) for (frame in 0 until parts.frames) parts.at(node, Joint.STILL, frame).let { joint ->
                val r = joint.rotation
                for (a in 0..2) for (b in a..2) {
                    val product = (0..2).sumOf { r[a * 3 + it] * r[b * 3 + it] }
                    assertEquals(if (a == b) 1.0 else 0.0, product, 0.02, "file $i node $node frame $frame: the axes are square to each other")
                }
                assertTrue(joint.scale.all { it in 0.0..8.0 } && joint.translation.all { it in -4096.0..4096.0 }, "file $i node $node frame $frame")
            }
        }
        val material = Nsbmd.Material("m", null, null, false, false, false, false, 31, 0, 0, 0, 0, 0, false)
        for (file in kinds.getValue("BMA0")) {
            val colors = (Nsbma.parse(file) as FoxResult.Ok).value
            for (entry in colors.entries) {
                val all = (0 until colors.frames).map { entry.at(it, material) }
                assertTrue(all.map { it.alpha }.distinct().size > 1 || all.map { it.emission }.distinct().size > 1 || colors.entries.size > 1, "${entry.name} changes")
                assertTrue(all.all { it.alpha in 0..31 && it.diffuse in 0..0x7FFF })
            }
        }
    }

    @Test
    fun theSailsOfAWindmillTurnAndItsPoleStands() = withProject { project ->
        val model = (Nsbmd.parse(files(project, project.layout.buildingModels)[WINDMILL]) as FoxResult.Ok).value
        val parts = MapAnimations(project).ofBuilding(true, WINDMILL).always.single().parts!!
        fun poses(frame: Int) = model.posed(parts, frame).map { it.triangles }
        val moved = poses(0).zip(poses(60)).count { (a, b) -> !a.contentEquals(b) }
        assertTrue(moved in 1 until model.shapes.size, "$moved of ${model.shapes.size} parts move")
        val scenes = MapScenes(project)
        val map = MapUsages(project).cellsOf(NEW_BARK).first().first
        val sails = scenes.maps[map].buildings.indexOfFirst { it.modelId.toInt() == WINDMILL }
        fun standing(tick: Int) = scenes.scene(map, tick = tick)!!.filter { it.tag == sails }.map { it.vertices.toList() }
        assertTrue(standing(0) != standing(60))
        assertEquals(standing(0), standing(parts.frames), "it starts again")
    }

    @Test
    fun theWindowsOfTheTownsAreLitAtNight() = withProject { project ->
        val lights = AreaLights.load(project, 1)!!
        val third = 4
        fun red(hour: Int, z: Double) = lights.at(hour * 3600).shade(0.0, 0.0, z, third) shr 16
        assertTrue(red(22, 1.0) > red(22, -1.0) + 30, "the third light shines on what faces the camera")
        assertTrue(red(22, 1.0) > red(12, 1.0), "more at night than at noon")
    }

    @Test
    fun aMatrixIsShownInFullNearbyAndFlattenedFarAway() = withProject { project ->
        val scenes = MapScenes(project)
        val matrix = (GameMatrix.load(project) as FoxResult.Ok).value.records[0]
        val tag = matrix.maps.indexOfFirst { it == MapUsages(project).cellsOf(NEW_BARK).first().first }
        val (x, y, z) = scenes.placeOf(matrix, tag % matrix.width, tag / matrix.width)
        fun camera(distance: Double) = Camera3d(distance = distance, targetX = x.toDouble(), targetY = y.toDouble(), targetZ = z.toDouble(), reach = 2000.0)
        val near = scenes.matrixView(matrix, camera(38.0), 1.6, near = 120.0)
        assertTrue(near.complete && near.meshes.count { it.tag == tag } > 20, "the map in front has all its parts")
        assertEquals(tag, Rasterizer3d.render(near.meshes, camera(38.0), 320, 200).tagAt(160, 100))
        val far = scenes.matrixView(matrix, camera(900.0), 1.6, near = 120.0)
        assertTrue(far.meshes.map { it.tag }.distinct().size > 150, "most of the region is in view")
        assertEquals(1, far.meshes.count { it.tag == tag }, "a map far away is one picture")
        assertTrue(!MapScenes(project).matrixView(matrix, camera(900.0), 1.6, near = 120.0) { false }.complete, "without time nothing is made")
    }

    @Test
    fun theMotionsOfTheGroundFitTheMaterialsInTheirPlaces() = withProject { project ->
        val animations = MapAnimations(project)
        val areas = Areas(project)
        var checked = 0
        for ((i, map) in MapScenes(project).maps.withIndex()) {
            val motion = areas.ofMap(i)?.let { animations.groundMotion(it.textureAnimation) } ?: continue
            val materials = (Nsbmd.parse(map.model) as FoxResult.Ok).value.materials
            // the game goes by the place alone; the maps of the game keep to the names of the file there
            if (materials.firstOrNull()?.name != motion.entries[0].name) continue
            assertEquals(motion.entries.map { it.name }, materials.take(motion.entries.size).map { it.name }, "map $i")
            checked++
        }
        assertTrue(checked > 380, "$checked maps")
    }

    @Test
    fun theTexturesThatChangeAreInTheTilesetsInTheSameFormat() = withProject { project ->
        val frames = MapAnimations(project).groundFrames
        assertEquals(listOf("sea_on", "swave_p", "swave_un", "sea_rock", "sea_rock_m", "flower01", "flower02", "dsea_on", "r_sea_rock"), frames.keys.toList())
        assertEquals(6 * 18, frames.getValue("sea_on").ticks)
        assertEquals(listOf(0, 0, 1, 0, 2, 0), listOf(0, 17, 18, 36, 54, 72).map(frames.getValue("flower01")::at))
        val drawn = HashMap<String, Int>()
        for (file in files(project, project.layout.mapTextures)) {
            val tileset = (Nsbtx.parse(file) as? FoxResult.Ok)?.value ?: continue
            for ((name, f) in frames) {
                val texture = tileset.textureIndex(name).takeIf { it >= 0 } ?: continue
                val palette = tileset.paletteByName(texture)?.let { tileset.palettesByName[it] }
                for (k in 0 until f.pictures.textureCount) if (tileset.imageWithPixels(name, palette, f.pictures, k) != null) drawn.merge(name, 1, Int::plus)
            }
        }
        assertEquals(frames.keys, drawn.keys)
    }

    @Test
    fun aSceneMovesWithTheTicksAndStandsStillWithoutThem() = withProject { project ->
        val scenes = MapScenes(project)
        val map = MapUsages(project).cellsOf(NEW_BARK).first().first
        fun changed(a: List<Mesh3d>, b: List<Mesh3d>) = a.indices.filter { a[it].image !== b[it].image || !a[it].vertices.contentEquals(b[it].vertices) }
        val still = scenes.scene(map)!!
        assertEquals(emptyList(), changed(still, scenes.scene(map)!!))
        val moved = changed(still, scenes.scene(map, tick = 100)!!)
        val ground = still.indices.filter { still[it].tag < 0 }
        assertTrue(moved.count(ground::contains) in 1 until ground.size, "water moves and the land does not: ${moved.count(ground::contains)} of ${ground.size}, ${moved.size} of ${still.size}")
        assertTrue(changed(scenes.scene(map, tick = 100)!!, scenes.scene(map, tick = 101)!!).isNotEmpty())
        assertEquals(emptyList(), changed(still, scenes.scene(map)!!), "the still scene is as before")
    }

    @Test
    fun theTimeOfTheDayPicksTheTexturesOfSomeBuildings() = withProject { project ->
        val scenes = MapScenes(project)
        val map = scenes.maps.indices.first { i -> scenes.hasScene(i) && scenes.maps[i].buildings.any { it.modelId.toInt() == CITY_BUILDING } }
        fun pictures(hour: Int) = scenes.scene(map, time = hour * 3600)!!.filter { it.tag >= 0 }.map { it.image }
        assertEquals(pictures(12), pictures(16))
        assertEquals(pictures(21), pictures(2), "the night goes on after midnight")
        assertTrue(pictures(12).zip(pictures(21)).any { (day, night) -> day !== night })
        assertEquals(listOf(3, 0, 0, 1, 1, 2, 2, 3), listOf(3, 4, 9, 10, 16, 17, 19, 20).map { MapAnimations.partOfDay(it * 3600) })
    }

    private companion object {
        const val NEW_BARK = 60

        /** `wk_sp1`. */
        const val WINDMILL = 27
        /** `si_h01`, whose windows are lit in the evening. */
        const val CITY_BUILDING = 280
    }
}
