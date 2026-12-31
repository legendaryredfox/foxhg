package io.github.legendaryredfox.foxhg.core.data

import io.github.legendaryredfox.foxhg.core.FoxResult
import io.github.legendaryredfox.foxhg.core.TestRoms
import io.github.legendaryredfox.foxhg.core.data.event.EventFile
import io.github.legendaryredfox.foxhg.core.data.event.WarpLinks
import io.github.legendaryredfox.foxhg.core.data.event.WarpLinks.Way
import io.github.legendaryredfox.foxhg.core.data.map.MapUsages
import io.github.legendaryredfox.foxhg.core.nds.FileRomSource
import io.github.legendaryredfox.foxhg.core.project.RomProject
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** How the warps of the game lead to each other. */
class WarpLinksRealRomTest {
    private fun withEvents(block: (MapUsages, List<EventFile>) -> Unit) {
        val rom = TestRoms.heartGoldEnglish
        if (!Files.exists(rom)) return println("SKIPPED: no ROM at $rom")
        FileRomSource(rom).use { source ->
            val project = (RomProject.open(source) as FoxResult.Ok).value
            block(MapUsages(project), (EventFile.load(project) as FoxResult.Ok).value.records)
        }
    }

    private fun ways(files: List<Int>, events: List<EventFile>): Map<Pair<Int, Int>, Way> {
        val links = WarpLinks(files, events)
        return files.indices.flatMap { h -> links.warpsOf(h)!!.indices.map { (h to it) to links.way(h, it)!! } }.toMap()
    }

    @Test
    fun noWarpOfTheGameLeadsNowhereAndNearlyAllLeadBack() = withEvents { usages, events ->
        val ways = ways(usages.headers.map { it.eventFile }, events).values
        assertEquals(1317, ways.size)
        assertEquals(0, ways.count { it is Way.NoMap || it is Way.NoWarp })
        assertEquals(9, ways.count { it is Way.LastDoor })
        assertTrue(ways.count { it is Way.Both } > 1250, "${ways.groupingBy { it::class.simpleName }.eachCount()}")
    }

    @Test
    fun removingAWarpOfATownLeavesTheOtherDoorsAsTheyWere() = withEvents { usages, events ->
        val headers = usages.headers.map { it.eventFile }
        val town = headers.indices.first { h -> events[headers[h]].warps.size > 4 }
        val before = ways(headers, events)
        val after = ways(headers, WarpLinks(headers, events).removed(headers[town], 1))
        assertEquals(before.size - 1, after.size)
        for ((at, way) in before) {
            val (header, index) = at
            if (header == town && index == 1 || events[headers[header]].warps[index].let { it.header == town && it.anchor == 1 }) continue
            val now = after[header to if (header == town && index > 1) index - 1 else index]
            if (way is Way.Both) assertEquals(way, now, "warp $index of header $header")
        }
    }

    @Test
    fun everyHeaderWithWarpsButTheUnusedHasAMap() = withEvents { usages, events ->
        val without = usages.headers.indices.filter { events[usages.headers[it].eventFile].warps.isNotEmpty() && usages.cellsOf(it).isEmpty() }
        println("headers with warps and no map: $without")
        assertTrue(without.size < 10, "$without")
        // The Pokemon Centers of the towns are one map with a header each.
        val center = usages.of(usages.mapOf(69)!!)
        assertTrue(center.size > 15, "${center.size}")
        assertEquals(center.size, center.distinctBy { it.header }.size)
    }
}
