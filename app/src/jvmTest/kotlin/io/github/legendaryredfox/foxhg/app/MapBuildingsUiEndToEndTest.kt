package io.github.legendaryredfox.foxhg.app

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.click
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextReplacement
import io.github.legendaryredfox.foxhg.core.FoxResult
import io.github.legendaryredfox.foxhg.core.data.map.MapFile
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Editing the buildings of a map in the 3D view and the building list, through the widgets. Skips without the ROM. */
@OptIn(ExperimentalTestApi::class)
class MapBuildingsUiEndToEndTest {
    private fun buildings(project: io.github.legendaryredfox.foxhg.core.project.RomProject) = (MapFile.load(project) as FoxResult.Ok).value.records[0].buildings

    @Test
    fun selectingEditingAddingAndRemovingBuildingsInTheList() = withHeartGoldApp(height = 1100) { model, project ->
        val before = buildings(project)
        open("Maps")
        onNodeWithTag("building:2").performScrollTo().performClick()
        waitForIdle()
        onNodeWithTag("decimal:X").performScrollTo().performTextReplacement("3.5")
        waitForIdle()
        assertEquals(3.5, buildings(project)[2].x.value, "the typed position is written into the map")
        assertEquals(before[2].z, buildings(project)[2].z, "only X changed")
        onNodeWithTag("number:Model").performScrollTo().performTextReplacement("26")
        waitForIdle()
        assertEquals(26L, buildings(project)[2].modelId)

        tap(onNodeWithText("Duplicate building"))
        assertEquals(before.size + 1, buildings(project).size)
        tap(onNodeWithText("Remove building"))
        assertEquals(before.size, buildings(project).size)
        tap(onNodeWithText("Add building"))
        assertEquals(before.size + 1, buildings(project).size)

        model.undo()
        waitForIdle()
        assertEquals(before.size, buildings(project).size, "undo takes the added building away again")
    }

    @Test
    fun clickingTheGroundIn3dMovesTheSelectedBuilding() = withHeartGoldApp(height = 1100) { _, project ->
        val before = buildings(project)
        open("Maps")
        onNodeWithTag("building:2").performScrollTo().performClick()
        tap(onNodeWithTag("chip:Move here"))
        waitUntil(timeoutMillis = 30_000) {
            // The view renders in the background; a click before the picture exists does nothing, so click until it lands.
            onNodeWithTag("map3d").performScrollTo().performMouseInput { click(Offset(320f, 250f)) }
            buildings(project)[2].let { it.x != before[2].x || it.z != before[2].z }
        }
        val moved = buildings(project)[2]
        assertTrue(kotlin.math.abs(moved.x.value) < 12 && kotlin.math.abs(moved.z.value) < 12, "it moved to the ground that was clicked: ${moved.x.value}, ${moved.z.value}")
        assertEquals(before[2].y, moved.y, "the height stays")
    }

    @Test
    fun clickingABuildingIn3dSelectsItAndTheModelBrowserChangesItsModel() = withHeartGoldApp(height = 1100) { _, project ->
        val before = buildings(project)
        // Find a pixel of the default view that shows a building, the way the view itself draws it.
        val picture = io.github.legendaryredfox.foxhg.core.graphics.MapScenes(project).render3d(0, io.github.legendaryredfox.foxhg.core.graphics.Camera3d(), 640, 400)!!
        val (px, py) = (0 until 400).flatMap { y -> (0 until 640).map { x -> x to y } }.first { (x, y) -> picture.tagAt(x, y) >= 0 }
        val building = picture.tagAt(px, py)
        open("Maps")
        waitUntil(timeoutMillis = 30_000) {
            onNodeWithTag("map3d").performScrollTo().performMouseInput { click(Offset(px.toFloat(), py.toFloat())) }
            onAllNodesWithTag("number:Model").fetchSemanticsNodes().isNotEmpty()
        }
        assertEquals(before[building].modelId.toString(), onNodeWithTag("number:Model").editableText(), "the clicked building is selected")

        tap(onNodeWithTag("browse-models"))
        onNodeWithTag("model-browser").performScrollToNode(androidx.compose.ui.test.hasTestTag("model:30"))
        onNodeWithTag("model:30").performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.OnClick)
        waitForIdle()
        assertEquals(30L, buildings(project)[building].modelId, "choosing a model in the browser changes the building")
        assertEquals("30", onNodeWithTag("number:Model").editableText())
    }

    @Test
    fun draggingTheSelectedBuildingIn3dMovesItInOneStep() = withHeartGoldApp(height = 1100) { model, project ->
        val before = buildings(project)
        val picture = io.github.legendaryredfox.foxhg.core.graphics.MapScenes(project).render3d(0, io.github.legendaryredfox.foxhg.core.graphics.Camera3d(), 640, 400)!!
        // The middle of the pixels that show the house, or a pixel near it that does.
        val index = before.indexOfFirst { it.modelId == 22L }
        val shown = (0 until 400).flatMap { y -> (0 until 640).map { x -> x to y } }.filter { (x, y) -> picture.tagAt(x, y) == index }
        val (px, py) = shown[shown.size / 2]
        open("Maps")
        onNodeWithTag("building:$index").performScrollTo().performClick()
        waitForIdle()
        waitUntil(timeoutMillis = 30_000) {
            // Until the first picture is there a drag turns the camera; that is reset before the next try.
            tap(onNodeWithTag("reset-view"))
            onNodeWithTag("map3d").performScrollTo().performMouseInput {
                moveTo(Offset(px.toFloat(), py.toFloat())); press()
                moveBy(Offset(20f, 0f)); moveBy(Offset(40f, 0f))
                release()
            }
            waitForIdle()
            buildings(project)[index] != before[index]
        }
        val moved = buildings(project)[index]
        assertTrue(moved.x.value - before[index].x.value in 1.0..8.0, "to the right: ${before[index].x.value} to ${moved.x.value}")
        assertEquals(before[index].z.value, moved.z.value, 0.51, "the camera looks north, so it stays on its row")
        assertEquals(0.0, moved.x.value * 2 % 1, "snapped to half tiles")
        assertEquals(before[index].y, moved.y)
        // The door is a building of its own, the one after the house; it goes along.
        assertEquals(moved.x.value - before[index].x.value, buildings(project)[index + 1].x.value - before[index + 1].x.value)
        assertEquals(before.filterIndexed { i, _ -> i !in index..index + 1 }, buildings(project).filterIndexed { i, _ -> i !in index..index + 1 })
        model.undo()
        waitForIdle()
        assertEquals(before, buildings(project), "one undo takes the whole drag back")
    }

    @Test
    fun aModelTheMapDoesNotLoadIsPointedOutAndScaleAndRotationAreFactorsAndDegrees() = withHeartGoldApp(height = 1100) { _, project ->
        val loaded = io.github.legendaryredfox.foxhg.core.data.map.Areas(project).modelsOfMap(0)!!
        val other = (1 until 340).first { it !in loaded }
        open("Maps")
        onNodeWithTag("building:2").performScrollTo().performClick()
        waitForIdle()
        assertEquals(0, onAllNodesWithTag("model-not-loaded").fetchSemanticsNodes().size)
        tap(onNodeWithTag("browse-models"))
        assertEquals(0, onAllNodesWithTag("model:$other").fetchSemanticsNodes().size, "only the models of the area are offered")
        tap(onNodeWithTag("chip:Only loaded"))
        onNodeWithTag("model-browser").performScrollToNode(androidx.compose.ui.test.hasTestTag("model:$other"))
        onNodeWithTag("model:$other").performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.OnClick)
        waitForIdle()
        onNodeWithTag("model-not-loaded").performScrollTo()
        onNodeWithTag("decimal:Rotation Y").performScrollTo().performTextReplacement("45.5")
        onNodeWithTag("decimal:Scale X").performScrollTo().performTextReplacement("1.5")
        waitForIdle()
        assertEquals("45.5", onNodeWithTag("decimal:Rotation Y").editableText())
        val b = buildings(project)[2]
        assertEquals(listOf(other.toLong(), 8283L, 0x1800L, 0x1000L), listOf(b.modelId, b.rotationY, b.scaleX, b.scaleY))
    }

    @Test
    fun theButtonMakesTheMapLoadTheModelInOneUndoStep() = withHeartGoldApp(height = 1100) { model, project ->
        fun loaded() = io.github.legendaryredfox.foxhg.core.data.map.Areas(project).modelsOfMap(0)!!
        val before = loaded()
        val other = (1 until 340).first { it !in before }
        open("Maps")
        onNodeWithTag("building:2").performScrollTo().performClick()
        waitForIdle()
        onNodeWithTag("number:Model").performScrollTo().performTextReplacement(other.toString())
        waitForIdle()
        tap(onNodeWithTag("load-model"))
        assertEquals(before + other, loaded())
        assertEquals(0, onAllNodesWithTag("model-not-loaded").fetchSemanticsNodes().size, "the warning is gone")
        onNodeWithTag("load-note").performScrollTo()
        tap(onNodeWithTag("browse-models"))
        onNodeWithTag("model-browser").performScrollToNode(androidx.compose.ui.test.hasTestTag("model:$other"))
        model.undo()
        waitForIdle()
        assertEquals(before, loaded(), "one undo takes the list and the textures back")
        assertEquals(other.toLong(), buildings(project)[2].modelId, "and leaves the building")
    }

    @Test
    fun theModelOfTheSelectedBuildingIsExportedAlone() = withHeartGoldApp(height = 1100) { model, project ->
        val target = tempDir("foxhg-glb").resolve("house.glb")
        val name = io.github.legendaryredfox.foxhg.core.graphics.MapScenes(project).buildingModelName(0, buildings(project)[0].modelId.toInt())!!
        open("Maps")
        tap(onNodeWithTag("building:0"))
        withChoosers(file = { _, _, extension -> assertEquals(".glb", extension); target }) { tap(onNodeWithTag("export-building")) }
        onNodeWithTag("export-building-status").assertTextEquals("Wrote house.glb")
        val text = java.nio.file.Files.readAllBytes(target).decodeToString()
        assertTrue(text.startsWith("glTF") && "\"$name\"" in text, "the node has the name of the model")
        assertTrue("terrain" !in text && "building 1" !in text, "and nothing else of the map is in the file")
        assertTrue(!model.canUndo, "an export changes nothing")
    }

    @Test
    fun aModelNoBuildingUsesIsTakenOutAgainInOneUndoStep() = withHeartGoldApp(height = 1100) { model, project ->
        fun loaded() = io.github.legendaryredfox.foxhg.core.data.map.Areas(project).modelsOfMap(0)!!
        val before = loaded()
        val textures = project.read(project.layout.buildingTextures)!!
        val other = (1 until 340).first { it !in before }
        open("Maps")
        onNodeWithTag("building:2").performScrollTo().performClick()
        waitForIdle()
        val own = buildings(project)[2].modelId
        onNodeWithTag("number:Model").performScrollTo().performTextReplacement(other.toString())
        waitForIdle()
        tap(onNodeWithTag("load-model"))
        tap(onNodeWithTag("unused-models"))
        assertEquals(0, onAllNodesWithTag("unused:$other").fetchSemanticsNodes().size, "the building stands there")
        onNodeWithTag("number:Model").performScrollTo().performTextReplacement(own.toString())
        waitForIdle()
        onNodeWithTag("unused-browser").performScrollTo().performScrollToNode(androidx.compose.ui.test.hasTestTag("unused:$other"))
        onNodeWithTag("unused:$other").performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.OnClick)
        waitForIdle()
        tap(onNodeWithTag("unload-model"))
        assertEquals(before, loaded())
        kotlin.test.assertContentEquals(textures, project.read(project.layout.buildingTextures), "the textures that came with it are gone")
        onNodeWithTag("unload-note").performScrollTo()
        assertEquals(0, onAllNodesWithTag("unused:$other").fetchSemanticsNodes().size)
        model.undo()
        waitForIdle()
        assertEquals(before + other, loaded(), "one step")
    }

    @Test
    fun theTilesUnderABuildingAreFreedBlockedAndUndone() = withHeartGoldApp(height = 1100) { model, project ->
        fun map() = (MapFile.load(project) as FoxResult.Ok).value.records[0]
        fun MapFile.shut() = (0 until 32 * 32).filter { io.github.legendaryredfox.foxhg.core.data.map.Collision.isBlocked(collision(it % 32, it / 32)) }.toSet()
        val before = map()
        val house = before.buildings.indexOfFirst { it.modelId == 22L }
        open("Maps")
        onNodeWithTag("building:$house").performScrollTo().performClick()
        waitUntil(timeoutMillis = 30_000) { onAllNodesWithTag("tiles-note").fetchSemanticsNodes().isNotEmpty() }
        tap(onNodeWithTag("free-tiles"))
        val freed = map()
        val walls = before.shut() - freed.shut()
        assertTrue(walls.size in 20..24 && (freed.shut() - before.shut()).isEmpty(), "${walls.size} tiles open")
        assertEquals(before.buildings, freed.buildings)
        tap(onNodeWithTag("block-tiles"))
        assertEquals(before.shut(), map().shut())
        val doors = { m: MapFile -> (0 until 32 * 32).filter { m.type(it % 32, it / 32) == 105 } }
        assertEquals(doors(before), doors(map()), "the door is back")
        assertTrue(doors(freed).size < doors(before).size)
        while (project.canUndo) model.undo()
        waitForIdle()
        assertEquals(before, map())
    }

    /** Drags the lab of New Bark Town, which has two doors, to the left, with the switch for its tiles on or off. */
    private fun dragHouse(along: Boolean) = withHeartGoldApp(height = 1100) { model, project ->
        fun map() = (MapFile.load(project) as FoxResult.Ok).value.records[0]
        fun events() = (io.github.legendaryredfox.foxhg.core.data.event.EventFile.load(project) as FoxResult.Ok).value.records
        val before = map()
        val eventsBefore = events()
        val usages = io.github.legendaryredfox.foxhg.core.data.map.MapUsages(project)
        val cell = usages.of(0).first()
        val file = usages.headers[cell.header].eventFile
        val picture = io.github.legendaryredfox.foxhg.core.graphics.MapScenes(project).render3d(0, io.github.legendaryredfox.foxhg.core.graphics.Camera3d(), 640, 400)!!
        val index = before.buildings.indexOfFirst { it.modelId == 21L }
        val shown = (0 until 400).flatMap { y -> (0 until 640).map { x -> x to y } }.filter { (x, y) -> picture.tagAt(x, y) == index }
        val (px, py) = shown[shown.size / 2]
        open("Maps")
        onNodeWithTag("building:$index").performScrollTo().performClick()
        tap(onNodeWithTag("chip:Snap"))
        tap(onNodeWithTag("chip:Snap"))
        if (!along) tap(onNodeWithTag("chip:Move along"))
        waitUntil(timeoutMillis = 30_000) { onAllNodesWithTag("tiles-note").fetchSemanticsNodes().isNotEmpty() }
        waitUntil(timeoutMillis = 30_000) {
            tap(onNodeWithTag("reset-view"))
            onNodeWithTag("map3d").performScrollTo().performMouseInput {
                moveTo(Offset(px.toFloat(), py.toFloat())); press()
                moveBy(Offset(-20f, 0f)); moveBy(Offset(-40f, 0f))
                release()
            }
            waitForIdle()
            map().buildings[index] != before.buildings[index]
        }
        val dx = map().buildings[index].x.value - before.buildings[index].x.value
        val dy = map().buildings[index].z.value - before.buildings[index].z.value
        println("moved by $dx, $dy; warps ${eventsBefore[file].warps.map { it.x to it.y }} to ${events()[file].warps.map { it.x to it.y }}")
        if (along) {
            val gone = eventsBefore[file].warps.indices.filter { eventsBefore[file].warps[it] != events()[file].warps[it] }
            assertEquals(2, gone.size, "the warps of the front and the side door went along")
            for (i in gone) {
                val (was, now) = eventsBefore[file].warps[i] to events()[file].warps[i]
                assertEquals(was.copy(x = now.x, y = now.y), now)
                assertEquals(dx, (now.x - was.x).toDouble(), 0.5)
                assertEquals(dy, (now.y - was.y).toDouble(), 0.5)
                assertTrue(io.github.legendaryredfox.foxhg.core.data.map.TileTypes.info(map().type(now.x % 32, now.y % 32)).passage, "the door is under the warp")
            }
            val (door, doorBefore) = map().buildings.single { it.modelId == 26L } to before.buildings.single { it.modelId == 26L }
            assertEquals(dx to dy, door.x.value - doorBefore.x.value to door.z.value - doorBefore.z.value, "the door itself")
            assertTrue(map().permissions.toList() != before.permissions.toList())
        } else {
            assertEquals(eventsBefore, events())
            assertEquals(before.buildings.filterIndexed { i, _ -> i != index }, map().buildings.filterIndexed { i, _ -> i != index })
            assertEquals(before.permissions.toList(), map().permissions.toList())
        }
        model.undo()
        waitForIdle()
        assertEquals(before, map(), "one undo takes back all of it")
        assertEquals(eventsBefore, events())
    }

    @Test
    fun aDraggedHouseTakesItsTilesAndDoorsAlong() = dragHouse(along = true)

    @Test
    fun withTheSwitchOffOnlyTheBuildingMoves() = dragHouse(along = false)

    /** Copies and removes a house of New Bark Town with its door, with the switch for its tiles on or off. */
    private fun copyAndRemoveHouse(along: Boolean) = withHeartGoldApp(height = 1100) { model, project ->
        fun map() = (MapFile.load(project) as FoxResult.Ok).value.records[0]
        fun events() = (io.github.legendaryredfox.foxhg.core.data.event.EventFile.load(project) as FoxResult.Ok).value.records
        val before = map()
        val eventsBefore = events()
        val usages = io.github.legendaryredfox.foxhg.core.data.map.MapUsages(project)
        val file = usages.headers[usages.of(0).first().header].eventFile
        val house = 9
        val parts = if (along) 2 else 1
        open("Maps")
        onNodeWithTag("building:$house").performScrollTo().performClick()
        if (!along) tap(onNodeWithTag("chip:Move along"))
        waitUntil(timeoutMillis = 30_000) { onAllNodesWithTag("tiles-note").fetchSemanticsNodes().isNotEmpty() }

        tap(onNodeWithText("Duplicate building"))
        assertEquals(before.buildings, map().buildings.take(before.buildings.size))
        assertEquals(before.buildings.size + parts, map().buildings.size)
        assertEquals(before.buildings[house].modelId, map().buildings[before.buildings.size].modelId)
        assertEquals(along, before.permissions.toList() != map().permissions.toList(), "the copy has tiles of its own")
        assertEquals(eventsBefore, events(), "a copy has no warp")
        model.undo()
        waitForIdle()
        assertEquals(before, map(), "one undo takes the copy back")

        waitLoaded()
        onNodeWithTag("building:$house").performScrollTo().performClick()
        waitForIdle()
        tap(onNodeWithText("Remove building"))
        assertEquals(before.buildings.filterIndexed { i, _ -> i !in house until house + parts }, map().buildings)
        if (along) {
            assertEquals(eventsBefore[file].warps.size - 1, events()[file].warps.size, "the warp of its door is gone")
            assertTrue(before.permissions.toList() != map().permissions.toList())
        } else {
            assertEquals(eventsBefore, events())
            assertEquals(before.permissions.toList(), map().permissions.toList())
        }
        model.undo()
        waitForIdle()
        assertEquals(before, map(), "one undo brings all of it back")
        assertEquals(eventsBefore, events())
    }

    @Test
    fun aHouseIsCopiedAndRemovedWithItsDoorAndTiles() = copyAndRemoveHouse(along = true)

    @Test
    fun withTheSwitchOffOnlyTheBuildingIsCopiedAndRemoved() = copyAndRemoveHouse(along = false)
}
