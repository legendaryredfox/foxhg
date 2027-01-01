package io.github.legendaryredfox.foxhg.app

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import io.github.legendaryredfox.foxhg.core.FoxResult
import io.github.legendaryredfox.foxhg.core.data.event.EventFile
import io.github.legendaryredfox.foxhg.core.data.map.MapFile
import io.github.legendaryredfox.foxhg.core.data.map.MapUsages
import io.github.legendaryredfox.foxhg.core.project.RomProject
import kotlin.test.Test
import kotlin.test.assertEquals

/** The warp of a new building's door and its way back, through the widgets of the Maps editor. Skips without the ROM. */
@OptIn(ExperimentalTestApi::class)
class DoorWarpUiEndToEndTest {
    private fun events(project: RomProject) = (EventFile.load(project) as FoxResult.Ok).value.records

    @Test
    fun aNewHouseGetsAWarpAtItsDoorAndTheExitServesBothHouses() = withHeartGoldApp(height = 1500) { model, project ->
        val house = 22L
        val buildings = { (MapFile.load(project) as FoxResult.Ok).value.records[0].buildings }
        val original = buildings().indexOfFirst { it.modelId == house }
        val usages = MapUsages(project)
        val town = usages.of(0).first().header
        val file = usages.headers[town].eventFile
        val before = events(project)

        open("Maps")
        onNodeWithTag("building:$original").performScrollTo().performClick()
        waitUntil(timeoutMillis = 30_000) { onAllNodesWithTag("tiles-note").fetchSemanticsNodes().isNotEmpty() }
        tap(onNodeWithTag("door-warp"))
        assertEquals(before, events(project), "the house of the game has its warp, it is only selected")
        onNodeWithTag("warp-way").performScrollTo().assertTextEquals("The player can come back the same way.")
        onNodeWithTag("warp-lead-back").assertIsNotEnabled()

        tap(onNodeWithText("Duplicate building"))
        val copy = buildings().indexOfLast { it.modelId == house }
        onNodeWithTag("decimal:X").performScrollTo().performTextReplacement((buildings()[original].x.value - 2).toString())
        waitForIdle()
        onNodeWithTag("decimal:Z").performScrollTo().performTextReplacement((buildings()[original].z.value + 4).toString())
        waitForIdle()
        assertEquals(buildings()[original].z.value + 4, buildings()[copy].z.value)
        waitUntil(timeoutMillis = 30_000) { onAllNodesWithTag("tiles-note").fetchSemanticsNodes().isNotEmpty() }
        tap(onNodeWithTag("door-warp"))
        val last = before[file].warps.last()
        val old = before[file].warps.first { w -> w.x / 32 == usages.of(0).first().x && events(project)[file].warps.last().let { it.x == w.x - 2 && it.y == w.y + 4 } }
        assertEquals(before[file].warps + last.copy(x = old.x - 2, y = old.y + 4), events(project)[file].warps, "one warp, at the door, leading where the last one does")
        onNodeWithTag("warp-way").performScrollTo().assertTextEquals("On the way back the player comes out at tile (${last.x % 32}, ${last.y % 32}) of this map, not here.")

        tap(onNodeWithTag("warp-lead-back"))
        val inside = usages.headers[last.header].eventFile
        assertEquals(town to before[file].warps.size, events(project)[inside].warps[last.anchor].let { it.header to it.anchor })
        onNodeWithTag("warp-way").assertTextEquals("The player can come back the same way.")
        model.undo()
        waitForIdle()
        assertEquals(before[inside], events(project)[inside], "one step back")
    }

    @Test
    fun theExitCanLeadBackToTheDoorUsedAndTheOtherSideIsShown() = withHeartGoldApp(height = 1500) { _, project ->
        val before = events(project)
        val usages = MapUsages(project)
        val file = usages.headers[usages.of(0).first().header].eventFile
        open("Maps")
        tap(onNodeWithTag("chip:Edit events"))
        tap(onNodeWithText("Add warp"))
        val last = before[file].warps.last()
        val inside = usages.headers[last.header].eventFile
        tap(onNodeWithTag("warp-any-door"))
        assertEquals(before[inside].warps[last.anchor].toLastDoor(), events(project)[inside].warps[last.anchor])
        onNodeWithTag("warp-way").performScrollTo().assertTextEquals("The player can come back the same way.")
        tap(onNodeWithTag("warp-show"))
        onNodeWithTag("warp-way").performScrollTo().assertTextEquals("Leads back to the door the player came in by.")
        onNodeWithTag("warp-show").assertIsNotEnabled()

        tap(onNodeWithText("Remove"))
        assertEquals(before[inside].warps.size - 1, events(project)[inside].warps.size)
    }

    @Test
    fun aDoorThatSharesAnInteriorGetsOneOfItsOwn() = withHeartGoldApp(height = 1500) { model, project ->
        val before = events(project)
        val usages = MapUsages(project)
        val town = usages.of(0).first().header
        val file = usages.headers[town].eventFile
        open("Maps")
        tap(onNodeWithTag("chip:Edit events"))
        tap(onNodeWithText("Add warp"))
        val last = before[file].warps.last()
        val new = usages.headers.size
        tap(onNodeWithTag("warp-own-interior"))
        onNodeWithTag("own-interior-note").performScrollTo().assertTextContains("This door now leads to map header $new, a copy of the interior.", substring = true)
        onNodeWithTag("warp-way").assertTextEquals("The player can come back the same way.")
        assertEquals(0, onAllNodesWithTag("warp-own-interior").fetchSemanticsNodes().size, "it shares nothing now")
        val after = MapUsages(project)
        assertEquals(new + 1, after.headers.size)
        assertEquals(before[file].warps + events(project)[file].warps.last().also { assertEquals(new to last.anchor, it.header to it.anchor) }, events(project)[file].warps)
        assertEquals(town to before[file].warps.size, events(project)[after.headers[new].eventFile].warps[last.anchor].let { it.header to it.anchor })

        tap(onNodeWithTag("warp-show"))
        waitForIdle()
        onNodeWithTag("warp-way").performScrollTo().assertTextEquals("The player can come back the same way.")
        model.undo()
        waitForIdle()
        assertEquals(new, MapUsages(project).headers.size, "one step back")
    }

    @Test
    fun aMapIsCopiedInTheMapHeadersEditor() = withHeartGoldApp(height = 1500) { model, project ->
        val headers = MapUsages(project).headers
        model.selectionMemory[EditorKind.HEADERS] = 106
        open("Map headers")
        tap(onNodeWithTag("add-map"))
        onNodeWithTag("add-map-note").performScrollTo().assertTextContains("Added map header ${headers.size}.", substring = true)
        val after = MapUsages(project).headers
        assertEquals(headers.size + 1, after.size)
        assertEquals(headers[106].copy(matrix = after.last().matrix, eventFile = after.last().eventFile, script = after.last().script, levelScript = after.last().levelScript, textArchive = after.last().textArchive), after.last())
        model.undo()
        waitForIdle()
        assertEquals(headers, MapUsages(project).headers)
    }
}
