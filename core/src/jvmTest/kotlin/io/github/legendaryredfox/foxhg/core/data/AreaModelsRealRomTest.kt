package io.github.legendaryredfox.foxhg.core.data

import io.github.legendaryredfox.foxhg.core.FoxErrorCode
import io.github.legendaryredfox.foxhg.core.FoxResult
import io.github.legendaryredfox.foxhg.core.TestRoms
import io.github.legendaryredfox.foxhg.core.data.map.AreaModels
import io.github.legendaryredfox.foxhg.core.data.map.Areas
import io.github.legendaryredfox.foxhg.core.graphics.MapScenes
import io.github.legendaryredfox.foxhg.core.graphics.Nsbmd
import io.github.legendaryredfox.foxhg.core.graphics.Nsbtx
import io.github.legendaryredfox.foxhg.core.graphics.TextureBlock
import io.github.legendaryredfox.foxhg.core.narc.Narc
import io.github.legendaryredfox.foxhg.core.nds.FileRomSource
import io.github.legendaryredfox.foxhg.core.project.RomProject
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

/** Texture files written back as they were, and areas that are given more building models. */
class AreaModelsRealRomTest {
    private fun <T> FoxResult<T>.ok(): T = when (this) {
        is FoxResult.Ok -> value
        is FoxResult.Err -> error(message)
    }

    private fun withProject(block: (RomProject) -> Unit) {
        val rom = TestRoms.heartGoldEnglish
        if (!Files.exists(rom)) return println("SKIPPED: no ROM at $rom")
        FileRomSource(rom).use { block(RomProject.open(it).ok()) }
    }

    private fun RomProject.files(path: String) = Narc.parse(read(path)!!).ok().files

    @Test
    fun everyTextureFileOfTheMapsIsWrittenAsItWas() = withProject { project ->
        val layout = project.layout
        var files = 0
        for (path in listOf(layout.mapTextures, layout.buildingTextures, layout.buildingModels, layout.indoorBuildingModels)) project.files(path).forEachIndexed { i, bytes ->
            val stored = TextureBlock.bytesOf(bytes) ?: return@forEachIndexed
            val block = TextureBlock.parse(bytes).ok()
            assertContentEquals(stored, block.toBytes(), "$path/$i")
            if (bytes.decodeToString(0, 4) == "BTX0") assertContentEquals(bytes, block.toFile(), "$path/$i")
            files++
        }
        assertEquals(106 + 94 + 339 + 219, files)
    }

    @Test
    fun anAddedModelIsLoadedAndDrawnLikeInItsOwnArea() = withProject { project ->
        val areas = Areas(project)
        val loaded = areas.modelsOfMap(0)!!
        val set = areas.ofMap(0)!!.buildingSet
        val home = areas.outdoorBySet.filterValues { it }.keys
        val before = Nsbtx.parse(project.files(project.layout.buildingTextures)[set]).ok()
        val outdoor = project.files(project.layout.buildingModels)
        val added = (0 until 340).filter { it !in loaded && it != 271 }.filterIndexed { i, _ -> i % 20 == 0 }
        val scenes = MapScenes(project)
        fun pictures() = added.map { scenes.renderBuilding(0, it, 64, 64) }
        val own = pictures()
        for (id in added) {
            val r = AreaModels(project).add(0, id).ok()
            assertTrue(r.headers.isNotEmpty() && r.load.models > loaded.size)
        }
        assertEquals(loaded + added, Areas(project).modelsOfMap(0))
        assertEquals((loaded + added).toList(), Areas(project).modelsOf(set).toList(), "new ones go to the end")

        val after = Nsbtx.parse(project.files(project.layout.buildingTextures)[set]).ok()
        for (t in before.names.indices) assertContentEquals(before.image(t)!!.argb, after.image(t)!!.argb, "texture $t of the area")
        var compared = 0
        for (id in added) for (m in Nsbmd.parse(outdoor[id]).ok().materials) {
            val name = m.textureName ?: continue
            val source = home.first { id in areas.modelsOf(it) || it == home.last() }
            val original = Nsbtx.parse(project.files(project.layout.buildingTextures)[source]).ok().takeIf { it.textureIndex(name) >= 0 } ?: Nsbtx.parse(outdoor[id]).ok()
            assertContentEquals(original.image(name, m.paletteName)!!.argb, after.image(name, m.paletteName)!!.argb, "model $id texture $name")
            compared++
        }
        assertTrue(compared > 20, "$compared")
        // Before, the area had no textures for them and the pictures came from the model files. A model that is only an effect has none.
        scenes.refreshAreas()
        assertEquals(own, pictures())
        assertTrue(own.count { it != null } > 10)
    }

    @Test
    fun anAreaWithoutBuildingsGetsItsFirstOne() = withProject { project ->
        val areas = Areas(project)
        val map = (0 until 676).first { m -> areas.ofMap(m)?.let { areas.modelsOf(it.buildingSet).isEmpty() } == true }
        val area = areas.ofMap(map)!!
        val model = areas.outdoorBySet.filterValues { it == area.outdoor }.keys.flatMap(areas::modelsOf).first { it != 0 }
        AreaModels(project).add(map, model).ok()
        assertEquals(setOf(model), Areas(project).modelsOfMap(map))
        assertTrue(Nsbtx.parse(project.files(project.layout.buildingTextures)[area.buildingSet]).ok().textureCount > 0)
    }

    @Test
    fun undoTakesTheWholeModelAwayAndRefusalsChangeNothing() = withProject { project ->
        val loaded = Areas(project).modelsOfMap(0)!!
        val other = (1 until 340).first { it !in loaded }
        val adder = AreaModels(project)
        val vanilla = adder.load(Areas(project).ofMap(0)!!)
        assertFalse(vanilla.exceeds(adder.most(outdoor = true)))
        adder.add(0, other).ok()
        assertTrue(AreaModels(project).load(Areas(project).ofMap(0)!!).modelBytes > vanilla.modelBytes)
        project.undo()
        assertFalse(project.isDirty || project.canUndo, "one step")

        assertIs<FoxResult.Err>(AreaModels(project).add(0, 9999))
        assertIs<FoxResult.Err>(AreaModels(project).add(0, loaded.first()), "it is there already")
        assertFalse(project.isDirty)
        var refused: FoxResult.Err? = null
        for (id in 1 until 340) if (id !in loaded && id != 271) (AreaModels(project).add(0, id) as? FoxResult.Err)?.let { refused = it }.also { if (refused != null) break }
        assertEquals(FoxErrorCode.AREA_MODELS_FULL, refused!!.error?.code, refused!!.message)
    }
}
