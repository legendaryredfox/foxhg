package io.github.legendaryredfox.foxhg.core.data

import io.github.legendaryredfox.foxhg.core.FoxResult
import io.github.legendaryredfox.foxhg.core.TestRoms
import io.github.legendaryredfox.foxhg.core.data.map.Areas
import io.github.legendaryredfox.foxhg.core.data.map.Building
import io.github.legendaryredfox.foxhg.core.data.map.MapFile
import io.github.legendaryredfox.foxhg.core.data.map.MapUsages
import io.github.legendaryredfox.foxhg.core.graphics.Camera3d
import io.github.legendaryredfox.foxhg.core.graphics.MapScenes
import io.github.legendaryredfox.foxhg.core.graphics.Mesh3d
import io.github.legendaryredfox.foxhg.core.graphics.Nsbmd
import io.github.legendaryredfox.foxhg.core.graphics.Nsbtx
import io.github.legendaryredfox.foxhg.core.graphics.RgbaImage
import io.github.legendaryredfox.foxhg.core.narc.Narc
import io.github.legendaryredfox.foxhg.core.nds.FileRomSource
import io.github.legendaryredfox.foxhg.core.patch.dspre.DsprePatches
import io.github.legendaryredfox.foxhg.core.project.RomProject
import java.nio.file.Files
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/** The buildings of the maps as the game draws them: which models and textures an area has, and the scale and rotation of a building. */
class AreaBuildingsRealRomTest {
    private fun <T> FoxResult<T>.ok(): T = when (this) {
        is FoxResult.Ok -> value
        is FoxResult.Err -> error(message)
    }

    private fun withProject(block: (RomProject) -> Unit) {
        val rom = TestRoms.heartGoldEnglish
        if (!Files.exists(rom)) return println("SKIPPED: no ROM at $rom")
        FileRomSource(rom).use { block(RomProject.open(it).ok()) }
    }

    @Test
    fun everyBuildingOfTheGameIsOneItsAreaLoads() = withProject { project ->
        val areas = Areas(project)
        val maps = MapFile.load(project).ok().records
        var checked = 0
        val missing = ArrayList<String>()
        maps.forEachIndexed { i, map ->
            assertTrue(map.buildings.size <= Building.MAX, "map $i has ${map.buildings.size} buildings")
            val loaded = areas.modelsOfMap(i) ?: return@forEachIndexed
            for (b in map.buildings) {
                assertEquals(listOf(Building.ONE, Building.ONE, Building.ONE, 0L, 0L, 0L), listOf(b.scaleX, b.scaleY, b.scaleZ, b.rotationX, b.rotationY, b.rotationZ), "map $i")
                assertTrue(b.unused.all { it == 0 }, "map $i")
                checked++
                if (b.modelId.toInt() !in loaded) missing += "map $i model ${b.modelId}"
            }
        }
        println("BUILDINGS: $checked checked, not loaded: $missing")
        assertTrue(checked > 2000 && missing.size * 100 < checked, "$missing")
    }

    @Test
    fun theTextureSetOfAnAreaHasTheTexturesOfAllItsModels() = withProject { project ->
        val areas = Areas(project)
        fun files(path: String) = Narc.parse(project.read(path)!!).ok().files
        val outdoor = files(project.layout.buildingModels)
        val indoor = files(project.layout.indoorBuildingModels)
        val sets = files(project.layout.buildingTextures)
        assertEquals(listOf(340, 222, 104), listOf(outdoor.size, indoor.size, sets.size))
        var materials = 0
        for ((set, isOutdoor) in areas.outdoorBySet) {
            val models = areas.modelsOf(set).takeIf { it.isNotEmpty() && it != setOf(0) } ?: continue
            val textures = Nsbtx.parse(sets[set]).ok()
            for (id in models) for (m in Nsbmd.parse((if (isOutdoor) outdoor else indoor)[id]).ok().materials) {
                m.textureName?.let { assertTrue(textures.textureIndex(it) >= 0, "set $set model $id texture $it"); materials++ }
                m.paletteName?.let { assertTrue(it in textures.palettesByName, "set $set model $id palette $it") }
            }
        }
        assertTrue(materials > 3000, "$materials")
    }

    @Test
    fun indoorMapsAreDrawnWithTheIndoorModels() = withProject { project ->
        val scenes = MapScenes(project)
        val areas = Areas(project)
        val maps = MapFile.load(project).ok().records
        val indoor = maps.indices.filter { areas.ofMap(it)?.outdoor == false && maps[it].buildings.isNotEmpty() }
        assertTrue(indoor.size > 100, "${indoor.size}")
        assertEquals(222, scenes.buildingModelCount(indoor[0]))
        assertEquals(340, scenes.buildingModelCount(0))
        assertEquals("bed_h01", scenes.buildingModelName(indoor[0], 17))
        assertEquals("wk_h01", scenes.buildingModelName(0, 22))
        assertTrue(scenes.renderBuilding(indoor[0], 17, 96, 96) != scenes.renderBuilding(0, 17, 96, 96), "the same number is another model outside")
        // Furniture stands inside the room: every indoor building of the first maps ends within the map.
        for (m in indoor.take(20)) for (mesh in scenes.scene(m)!!.filter { it.tag >= 0 }) for (i in 0 until mesh.vertices.size / 5) {
            assertTrue(abs(mesh.vertices[i * 5] + mesh.offsetX) < 24 && abs(mesh.vertices[i * 5 + 2] + mesh.offsetZ) < 24, "map $m building ${mesh.tag}")
        }
    }

    @Test
    fun scaleIsDrawnAndRotationOnlyWithThePatch() = withProject { project ->
        val house = MapFile.load(project).ok().records[0].buildings.first { it.modelId == 22L }
        fun spans(scenes: MapScenes, b: Building): List<Float> {
            val meshes = scenes.scene(0, listOf(b))!!.filter { it.tag == 0 }
            return (0..2).map { axis -> meshes.flatMap { m -> (0 until m.vertices.size / 5).map { m.vertices[it * 5 + axis] } }.let { it.max() - it.min() } }
        }
        val vanilla = MapScenes(project)
        val plain = spans(vanilla, house)
        val scaled = spans(vanilla, house.copy(scaleX = Building.scale(2.0), scaleY = Building.scale(0.5)))
        assertEquals(listOf(plain[0] * 2, plain[1] / 2, plain[2]), scaled)
        val quarter = house.copy(rotationY = Building.rotation(90.0))
        assertFalse(vanilla.turnsBuildings)
        assertEquals(plain, spans(vanilla, quarter), "the game ignores the rotation")

        DsprePatches.arm9Expansion.apply(project).ok()
        DsprePatches.buildingRotation.apply(project).ok()
        val patched = MapScenes(project)
        assertTrue(patched.turnsBuildings)
        val turned = spans(patched, quarter)
        assertTrue(abs(turned[0] - plain[2]) < 0.01 && abs(turned[2] - plain[0]) < 0.01 && turned[1] == plain[1], "$plain became $turned")
    }

    @Test
    fun aPointIsTurnedLikeTheGameDoesIt() {
        fun turned(rotation: LongArray, x: Float, y: Float, z: Float): List<Int> {
            val mesh = Mesh3d(RgbaImage(1, 1, IntArray(1)), FloatArray(15).also { it[0] = x; it[1] = y; it[2] = z }, false, false, false, false)
            return mesh.shaped(doubleArrayOf(1.0, 1.0, 1.0), rotation).vertices.take(3).map { Math.round(it) }
        }
        // The rows of the matrices of MTX_RotX33, MTX_RotY33 and MTX_RotZ33 for a quarter turn.
        assertEquals(listOf(0, 0, 1), turned(longArrayOf(0x4000, 0, 0), 0f, 1f, 0f))
        assertEquals(listOf(0, 0, -1), turned(longArrayOf(0, 0x4000, 0), 1f, 0f, 0f))
        assertEquals(listOf(0, 1, 0), turned(longArrayOf(0, 0, 0x4000), 1f, 0f, 0f))
        assertEquals(listOf(1, 0, 0), turned(longArrayOf(0x4000, 0x4000, 0), 0f, 1f, 0f), "x first, then y")
        for (d in listOf(0.0, 45.5, 90.0, 359.99)) assertTrue(abs(Building.degrees(Building.rotation(d)) - d) < 0.003)
        assertEquals(-1.5, Building.factor(Building.scale(-1.5)))
    }

    @Test
    fun aPicturePointIsFoundAgainAtItsLevel() = withProject { project ->
        val picture = MapScenes(project).render3d(0, Camera3d(yaw = 0.6, pitch = 0.7, distance = 30.0), 400, 300)!!
        for ((x, z) in listOf(0.0 to 0.0, 5.5 to -7.25, -9.0 to 3.0)) {
            val pixel = assertNotNull(picture.project(x, 1.5, z))
            val back = assertNotNull(picture.levelAt(pixel[0], pixel[1], 1.5))
            assertTrue(abs(back[0] - x) < 1e-3 && abs(back[1] - z) < 1e-3, "$x $z came back as ${back.toList()}")
        }
        assertEquals(null, picture.levelAt(200.0, 150.0, 100.0), "a level behind the camera")
    }

    @Test
    fun theFirstAreaIsReadAsTheHeaderSays() = withProject { project ->
        val header = MapUsages(project).headers[MapUsages(project).of(0).first().header]
        val area = Areas(project).of(header)!!
        assertTrue(area.outdoor && 22 in Areas(project).modelsOf(area.buildingSet), "New Bark Town has its houses: $area")
    }
}
