package io.github.legendaryredfox.foxhg.app

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.click
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import io.github.legendaryredfox.foxhg.core.FoxResult
import io.github.legendaryredfox.foxhg.core.data.map.MapFile
import io.github.legendaryredfox.foxhg.core.data.map.SurfacePlate
import io.github.legendaryredfox.foxhg.core.project.RomProject
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** The plates of the walking surface are picked, changed, added and removed, and the 3D view of a matrix selects cells. Skips without the ROM. */
@OptIn(ExperimentalTestApi::class)
class WalkingSurfaceUiEndToEndTest {
    private fun plates(project: RomProject): List<SurfacePlate> =
        (((MapFile.load(project) as FoxResult.Ok).value.records[0].walkingSurface()) as FoxResult.Ok).value.surface

    @Test
    fun aPlateIsAddedMadeARampAndRemoved() = withHeartGoldApp(height = 1100) { model, project ->
        val before = plates(project)
        open("Maps")
        onNodeWithTag("remove-plate").performScrollTo().assertIsNotEnabled()
        tap(onNodeWithTag("add-plate"))
        assertEquals(before, plates(project).dropLast(1), "the others stay")
        for ((field, value) in listOf("West" to "-4", "East" to "4", "Plate height" to "3", "Rise south" to "-2")) {
            onNodeWithTag("decimal:$field").performScrollTo().performTextReplacement(value)
            waitForIdle()
        }
        val ramp = plates(project).last()
        assertEquals(listOf(-4, 4), listOf(ramp.west, ramp.east).map { it / 65536 })
        assertTrue(abs(ramp.height!! - 3) < 0.01 && abs(ramp.riseSouth + 2) < 0.01, "height ${ramp.height}, rise ${ramp.riseSouth}")
        tap(onNodeWithTag("fit-plate"))
        assertTrue(abs(plates(project).last().height!! - 1) < 0.3, "on the ground of the town: ${plates(project).last().height}")
        tap(onNodeWithTag("remove-plate"))
        assertEquals(before, plates(project))
        buildAndReopen(model) { assertEquals(before, plates(it)) }
    }

    @Test
    fun aClickOnTheGroundPicksItsPlate() = withHeartGoldApp(height = 1100) { _, _ ->
        open("Maps")
        tap(onNodeWithTag("chip:Pick plates"))
        waitUntil(timeoutMillis = 30_000) {
            onNodeWithTag("map3d").performScrollTo().performMouseInput { click(Offset(320f, 210f)) }
            waitForIdle()
            onAllNodes(SemanticsMatcher("the fields of a plate") { it.config.getOrElse(SemanticsProperties.TestTag) { "" } == "decimal:Plate height" }).fetchSemanticsNodes().isNotEmpty()
        }
    }

    @Test
    fun aClickInTheViewOfAMatrixSelectsTheCell() = withHeartGoldApp(height = 1100) { _, _ ->
        open("Matrices")
        fun state() = onNodeWithTag("matrix3d").performScrollTo().fetchSemanticsNode().config[SemanticsProperties.StateDescription]
        waitUntil(timeoutMillis = 30_000) { "loading" !in state() }
        val start = state()
        fun cell() = onAllNodesWithText("Cell ", substring = true).fetchSemanticsNodes().single().config[SemanticsProperties.Text].single().text
        val first = cell()
        onNodeWithTag("matrix3d").performMouseInput { click(Offset(250f, 190f)) }
        waitForIdle()
        assertTrue(cell() != first, "the click selected the cell of a map: ${cell()}")
        tap(onNodeWithTag("matrix-go"))
        assertTrue("distance 60.0" in state(), state())
        waitUntil(timeoutMillis = 30_000) { "loading" !in state() }
        tap(onNodeWithTag("matrix-reset"))
        assertEquals(start, state())
        tap(onNodeWithTag("matrix-light:22"))
        waitUntil(timeoutMillis = 30_000) { "loading" !in state() }
        tap(onNodeWithTag("chip:matrix animation"))
        tap(onNodeWithTag("chip:matrix animation"))
    }
}
