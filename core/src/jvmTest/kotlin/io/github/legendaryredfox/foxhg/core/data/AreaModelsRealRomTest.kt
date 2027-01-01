package io.github.legendaryredfox.foxhg.core.data

import io.github.legendaryredfox.foxhg.core.FoxErrorCode
import io.github.legendaryredfox.foxhg.core.FoxResult
import io.github.legendaryredfox.foxhg.core.TestRoms
import io.github.legendaryredfox.foxhg.core.data.map.AreaModels
import io.github.legendaryredfox.foxhg.core.data.map.Areas
import io.github.legendaryredfox.foxhg.core.data.map.MapFile
import io.github.legendaryredfox.foxhg.core.data.map.MapUsages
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

    private fun RomProject.buildings() = MapFile.load(this).ok().records.map { it.buildings }

    @Test
    fun anAddedModelThatIsTakenOutLeavesNoTrace() = withProject { project ->
        val layout = project.layout
        val lists = project.read(layout.areaBuildings)!!
        val textures = project.read(layout.buildingTextures)!!
        val areas = Areas(project)
        val buildings = project.buildings()
        // New Bark Town, a shop, and an area that has no buildings at all.
        val shop = MapUsages(project).mapOf(68)!!
        val empty = (0 until 676).first { m -> areas.ofMap(m)?.let { areas.modelsOf(it.buildingSet).isEmpty() } == true }
        for (map in listOf(0, shop, empty)) {
            val outdoor = areas.ofMap(map)!!.outdoor
            val loaded = areas.allOfMap(map).flatMap { areas.modelsOf(it.buildingSet) }.toSet()
            val home = areas.outdoorBySet.filterValues { it == outdoor }.keys.flatMap(areas::modelsOf).distinct().filter { it != 0 && it !in loaded }
            for (group in home.chunked(3).filterIndexed { i, _ -> i % 12 == 0 }) {
                for (id in group) AreaModels(project).add(map, id).ok()
                assertEquals(group.toSet(), Areas(project).unusedModels(map, buildings) intersect group.toSet())
                for (id in group.shuffled(kotlin.random.Random(id(group)))) {
                    val r = AreaModels(project).remove(map, id).ok()
                    assertTrue(r.headers.isNotEmpty())
                }
                assertContentEquals(lists, project.read(layout.areaBuildings), "lists of $map after $group")
                assertContentEquals(textures, project.read(layout.buildingTextures), "textures of $map after $group")
            }
        }
    }

    private fun id(group: List<Int>) = group.first()

    /** In every area of the game: the models that stay keep their pictures when one that stands nowhere goes. */
    @Test
    fun theOtherModelsLookTheSameWhenOneGoes() = withProject { project ->
        val buildings = project.buildings()
        var idle = 0
        var freed = 0
        for ((set, outdoor) in Areas(project).outdoorBySet) {
            // A map can be used with more than one set, so an earlier round may have changed this one.
            val areas = Areas(project)
            val map = areas.mapsWith(setOf(set)).firstOrNull() ?: continue
            if (areas.modelsOf(set).isEmpty()) continue
            val unused = areas.unusedModels(map, buildings) intersect areas.modelsOf(set)
            idle += unused.size
            val files = project.files(if (outdoor) project.layout.buildingModels else project.layout.indoorBuildingModels)
            fun pictures(ids: Collection<Int>): Map<Pair<String, String?>, Int?> {
                if (ids.isEmpty()) return emptyMap()
                val file = Nsbtx.parse(project.files(project.layout.buildingTextures)[set]).ok()
                return ids.flatMap { Nsbmd.parse(files[it]).ok().materials }.mapNotNull { m -> m.textureName?.let { it to m.paletteName } }.distinct()
                    .associateWith { (name, palette) -> file.image(name, palette)?.argb?.contentHashCode() }
            }
            val before = pictures(areas.modelsOf(set))
            val load = AreaModels(project).load(areas.ofMap(map)!!)
            val victims = unused.take(2)
            for (id in victims) AreaModels(project).remove(map, id).ok()
            if (victims.isEmpty()) continue
            val left = areas.modelsOf(set) - victims.toSet()
            assertEquals(left.toList(), Areas(project).modelsOf(set).toList(), "set $set")
            for ((name, picture) in pictures(left)) assertEquals(before[name], picture, "set $set, $name")
            val now = AreaModels(project).load(areas.ofMap(map)!!)
            assertTrue(!now.exceeds(load), "set $set")
            freed += load.textureBytes - now.textureBytes
        }
        println("models that stand on no map of their areas: $idle; texture bytes freed by taking out at most two of each: $freed")
        assertTrue(idle > 0 && freed > 0)
    }

    @Test
    fun aModelThatStandsSomewhereStays() = withProject { project ->
        val areas = Areas(project)
        val buildings = project.buildings()
        val placed = buildings[0].first { it.modelId != 0L }.modelId.toInt()
        // It stands on another map of the area only.
        val elsewhere = areas.modelsOfMap(0)!!.first { id -> id != 0 && buildings[0].none { it.modelId == id.toLong() } && id !in Areas(project).unusedModels(0, buildings) }
        for (id in listOf(placed, elsewhere)) assertEquals(FoxErrorCode.AREA_MODEL_USED, assertIs<FoxResult.Err>(AreaModels(project).remove(0, id)).error?.code)
        assertEquals(FoxErrorCode.AREA_MODEL_FIRST, assertIs<FoxResult.Err>(AreaModels(project).remove(0, 0)).error?.code)
        val absent = (1 until 340).first { it !in areas.modelsOfMap(0)!! }
        assertIs<FoxResult.Err>(AreaModels(project).remove(0, absent))
        assertFalse(project.isDirty)

        AreaModels(project).add(0, absent).ok()
        AreaModels(project).remove(0, absent).ok()
        project.undo()
        assertTrue(absent in Areas(project).modelsOfMap(0)!!, "one step")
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
