package io.github.legendaryredfox.foxhg.app

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.click
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.performScrollTo
import io.github.legendaryredfox.foxhg.core.FoxResult
import io.github.legendaryredfox.foxhg.core.data.event.EventFile
import io.github.legendaryredfox.foxhg.core.data.event.EventKind
import io.github.legendaryredfox.foxhg.core.data.map.MapUsages
import io.github.legendaryredfox.foxhg.core.graphics.Camera3d
import io.github.legendaryredfox.foxhg.core.graphics.MapScenes
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Events and collision drawn over the 3D view: the markers are where the model says, and clicking one selects the event. Skips without the ROM. */
@OptIn(ExperimentalTestApi::class)
class Map3dOverlayUiEndToEndTest {
    @Test
    fun theMarkersSitOnTheEventsAndClickingOneSelectsIt() = withHeartGoldApp(height = 1100) { _, project ->
        val scenes = MapScenes(project)
        val usage = MapUsages(project).of(0).first()
        val events = (EventFile.load(project) as FoxResult.Ok).value.records[MapUsages(project).headers[usage.header].eventFile]
        val picture = scenes.render3d(0, Camera3d(), 640, 400)!!
        val markers = eventMarkers(picture, events, usage, scenes.heightGrid(0))
        assertTrue(markers.any { it.kind == EventKind.OVERWORLD }, "some NPCs of New Bark Town are in view")
        assertTrue(markers.any { it.kind == EventKind.WARP }, "and some warps")
        // every marker belongs to an event of this map's cell and none lies outside the picture
        assertTrue(markers.all { it.x in 0.0..640.0 && it.y in 0.0..400.0 })
        val npc = markers.first { it.kind == EventKind.OVERWORLD }

        open("Maps")
        onNodeWithTag("map3d").performScrollTo()
        waitUntil(timeoutMillis = 30_000) {
            onNodeWithTag("map3d").performScrollTo().performMouseInput { click(Offset(npc.x.toFloat(), npc.y.toFloat())) }
            onAllNodesWithText("Object ${npc.index + 1} of", substring = true).fetchSemanticsNodes().isNotEmpty()
        }
        assertEquals(1, onAllNodesWithText("Object ${npc.index + 1} of ${events.overworlds.size}").fetchSemanticsNodes().size, "the clicked object is the selected event")
    }

    @Test
    fun theOverlayChipsToggleWithoutBreakingTheView() = withHeartGoldApp(height = 1100) { _, _ ->
        open("Maps")
        onNodeWithTag("map3d").performScrollTo()
        tap(onNodeWithTag("chip:3D collision"))
        tap(onNodeWithTag("chip:3D surface"))
        tap(onNodeWithTag("chip:3D events"))
        tap(onNodeWithTag("chip:3D collision"))
        onNodeWithTag("map3d").performScrollTo()
        waitForIdle()
    }

    @Test
    fun theLightOfTheNightIsInTheViewAndInTheExportedFile() = withHeartGoldApp(height = 1100) { _, _ ->
        val dir = tempDir("foxhg-glb")
        open("Maps")
        fun brightness(): Double = onNodeWithTag("map3d").performScrollTo().captureToImage().toPixelMap().let { p ->
            var sum = 0.0
            for (y in p.height / 3 until p.height) for (x in 0 until p.width) sum += p[x, y].let { it.red + it.green + it.blue }
            sum / (p.width * (p.height - p.height / 3))
        }
        fun export(name: String): ByteArray {
            withChoosers(file = { _, _, _ -> dir.resolve(name) }) { tap(onNodeWithTag("export-glb")) }
            return java.nio.file.Files.readAllBytes(dir.resolve(name))
        }
        onNodeWithTag("map3d").performScrollTo()
        waitUntil(timeoutMillis = 30_000) { brightness() > 1.2 }
        val day = brightness()
        val exported = export("day.glb")
        tap(onNodeWithTag("light:22"))
        waitUntil(timeoutMillis = 30_000) { brightness() < day * 0.8 }
        assertTrue(!exported.contentEquals(export("night.glb")), "the file has the light of the view")
        tap(onNodeWithTag("light:12"))
        waitUntil(timeoutMillis = 30_000) { kotlin.math.abs(brightness() - day) < 0.02 }
        assertTrue(exported.contentEquals(export("again.glb")))
    }

    @Test
    fun theWaterMovesOnlyWithTheAnimationOn() = withHeartGoldApp(height = 1100) { _, _ ->
        open("Maps")
        fun picture(): IntArray = onNodeWithTag("map3d").performScrollTo().captureToImage().toPixelMap().let { p -> IntArray(p.width * p.height) { p[it % p.width, it / p.width].toArgb() } }
        fun changes(from: IntArray): Int = picture().let { now -> from.indices.count { from[it] != now[it] } }
        waitUntil(timeoutMillis = 30_000) { picture().distinct().size > 500 }
        waitForIdle()
        val still = picture()
        Thread.sleep(500)
        assertEquals(0, changes(still), "nothing moves at first")
        tap(onNodeWithTag("chip:3D animation"))
        waitUntil(timeoutMillis = 30_000) { changes(still) > 200 }
        assertTrue(changes(still) < still.size / 4, "the land stays")
        tap(onNodeWithTag("chip:3D animation"))
        waitUntil(timeoutMillis = 30_000) { changes(still) == 0 }
    }

    @Test
    fun aDoorOpensStaysOpenAndCloses() = withHeartGoldApp(height = 1100) { _, _ ->
        val dir = tempDir("foxhg-glb")
        open("Maps")
        tap(onNodeWithTag("building:10")) // the door of a house
        fun picture(): IntArray = onNodeWithTag("map3d").performScrollTo().captureToImage().toPixelMap().let { p -> IntArray(p.width * p.height) { p[it % p.width, it / p.width].toArgb() } }
        fun settled(): IntArray {
            var last = picture()
            waitUntil(timeoutMillis = 30_000) { Thread.sleep(700); waitForIdle(); picture().let { now -> (now.contentEquals(last) && now.distinct().size > 500).also { last = now } } }
            return last
        }
        val closed = settled()
        tap(onNodeWithTag("play:0"))
        onNodeWithTag("play:0").assertIsOn()
        val open = settled()
        assertTrue(!open.contentEquals(closed), "it stays open")
        tap(onNodeWithTag("play:1"))
        onNodeWithTag("play:0").assertIsOff()
        val shut = settled()
        assertTrue(!shut.contentEquals(open), "it closes")
        tap(onNodeWithTag("play:1"))
        assertTrue(settled().contentEquals(closed), "and is as at the start")

        fun export(button: String, name: String): String {
            withChoosers(file = { _, _, _ -> dir.resolve(name) }) { tap(onNodeWithTag(button)) }
            return java.nio.file.Files.readAllBytes(dir.resolve(name)).decodeToString()
        }
        val door = export("export-building", "door.glb")
        assertTrue(" open\"" in door && " close\"" in door, "the file of the door has both animations")
        assertTrue("\"animations\"" !in export("export-glb", "still.glb"))
        tap(onNodeWithTag("chip:3D animation"))
        assertTrue("\"animations\"" in export("export-glb", "moving.glb"), "what moves in the view moves in the file")
    }

    @Test
    fun theSceneIsExportedAsAGlbFile() = withHeartGoldApp(height = 1100) { _, project ->
        val target = tempDir("foxhg-glb").resolve("map.glb")
        open("Maps")
        withChoosers(file = { _, _, extension -> assertEquals(".glb", extension); target }) { tap(onNodeWithTag("export-glb")) }
        onNodeWithTag("export-glb-status").assertTextEquals("Wrote map.glb")
        val bytes = java.nio.file.Files.readAllBytes(target)
        assertEquals("glTF", bytes.decodeToString(0, 4))
        val buildings = MapScenes(project).maps[0].buildings
        assertTrue(buildings.isNotEmpty() && "building 1 (model ${buildings[0].modelId})" in bytes.decodeToString(), "the buildings are named")
    }

    @Test
    fun aMatrixIsExportedAsOneGlbFileWithItsEditedCells() = withHeartGoldApp(height = 1400) { _, project ->
        val target = tempDir("foxhg-glb").resolve("matrix.glb")
        open("Matrices")
        clickFirstText("005")
        onNodeWithTag("number:Map file").typeNumber(0)
        waitForIdle()
        withChoosers(file = { _, _, extension -> assertEquals(".glb", extension); target }) { tap(onNodeWithTag("export-matrix")) }
        waitUntil(timeoutMillis = 30_000) { runCatching { onNodeWithTag("export-matrix-status").assertTextEquals("Wrote matrix.glb") }.isSuccess }
        val text = java.nio.file.Files.readAllBytes(target).decodeToString()
        assertEquals("glTF", text.take(4))
        val first = MapScenes(project).maps[0].buildings[0]
        assertTrue("cell 0,0 map 0 terrain" in text && "cell 0,0 map 0 building 1 (model ${first.modelId})" in text, "the map now in the cell is in the file")
    }
}
