package io.github.legendaryredfox.foxhg.core.data

import io.github.legendaryredfox.foxhg.core.FoxErrorCode
import io.github.legendaryredfox.foxhg.core.FoxResult
import io.github.legendaryredfox.foxhg.core.TestRoms
import io.github.legendaryredfox.foxhg.core.data.event.EventFile
import io.github.legendaryredfox.foxhg.core.data.event.OwnInterior
import io.github.legendaryredfox.foxhg.core.data.event.WarpLinks
import io.github.legendaryredfox.foxhg.core.data.event.WarpLinks.Way
import io.github.legendaryredfox.foxhg.core.data.map.MapUsages
import io.github.legendaryredfox.foxhg.core.data.mapheader.MapHeader
import io.github.legendaryredfox.foxhg.core.data.mapheader.MapHeaderTable
import io.github.legendaryredfox.foxhg.core.data.mapheader.NewMap
import io.github.legendaryredfox.foxhg.core.narc.Narc
import io.github.legendaryredfox.foxhg.core.nds.FileRomSource
import io.github.legendaryredfox.foxhg.core.nds.Game
import io.github.legendaryredfox.foxhg.core.patch.PatchStatus
import io.github.legendaryredfox.foxhg.core.patch.dspre.DsprePatches
import io.github.legendaryredfox.foxhg.core.project.RomProject
import io.github.legendaryredfox.foxhg.core.u32
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Maps added to the game: the headers as files, a copied map, and an interior copied for a door. */
class NewMapRealRomTest {
    private fun <T> FoxResult<T>.ok(): T = (this as? FoxResult.Ok)?.value ?: error((this as FoxResult.Err).message)

    private fun withProject(block: (RomProject) -> Unit) {
        val rom = TestRoms.heartGoldEnglish
        if (!Files.exists(rom)) return println("SKIPPED: no ROM at $rom")
        FileRomSource(rom).use { source -> block(RomProject.open(source).ok()) }
    }

    private fun narc(project: RomProject, path: String) = Narc.parse(project.read(path)!!).ok().files
    private fun bytes(headers: List<MapHeader>) = headers.map { it.toBytes().toList() }
    private fun links(project: RomProject) = WarpLinks(MapHeaderTable.load(project).ok().map { it.eventFile }, EventFile.load(project).ok().records)

    @Test
    fun theHeadersMoveIntoFilesAndEveryPointerToTheTableIsReplaced() = withProject { project ->
        val headers = MapHeaderTable.load(project).ok()
        val table = 0x02000000L + MapHeaderTable.offsetFor(Game.HEARTGOLD_EN)!!
        fun pointers() = project.readArm9().ok().let { arm9 -> (0 until arm9.size - 3 step 4).count { arm9.u32(it) in table until table + MapHeader.SIZE } }
        assertEquals(27, pointers())
        DsprePatches.dynamicHeaders.apply(project).ok()
        assertEquals(PatchStatus.Applied, DsprePatches.dynamicHeaders.status(project))
        assertEquals(0, pointers(), "nothing reads the table in the ARM9 any more")
        assertEquals(bytes(headers), narc(project, project.layout.mapHeaderFiles).map { it.toList() })
        assertEquals(bytes(headers), bytes(MapHeaderTable.load(project).ok()))

        // An edit goes to the files, not to the table nothing reads.
        val arm9 = project.readArm9().ok()
        val edited = headers.toMutableList().also { it[60] = it[60].withWeather(5) }
        MapHeaderTable.write(project, edited).ok()
        assertContentEquals(arm9, project.readArm9().ok())
        assertEquals(5, MapHeaderTable.load(project).ok()[60].weather)
        assertEquals(bytes(headers), bytes(MapHeaderTable.original(project)))
        project.undo(); project.undo()
        assertFalse(project.isDirty)
    }

    @Test
    fun aCopiedMapHasFilesOfItsOwnAndTheRestStaysByteForByte() = withProject { project ->
        val layout = project.layout
        val headers = MapHeaderTable.load(project).ok()
        val paths = listOf(layout.matrices, layout.maps, layout.events, layout.scripts, layout.messages, layout.headbutt, layout.rockSmash)
        val before = paths.associateWith { narc(project, it) }
        val source = 106 // a cave of six map files
        val new = NewMap.add(project, source).ok()
        assertEquals(headers.size, new)
        val after = MapHeaderTable.load(project).ok()
        assertEquals(bytes(headers), bytes(after.dropLast(1)))
        val old = headers[source]
        val copy = after[new]
        for ((path, files) in before) {
            val now = narc(project, path)
            files.forEachIndexed { i, f -> assertContentEquals(f, now[i], "$path/$i") }
        }
        fun same(path: String, a: Int, b: Int) = assertContentEquals(before.getValue(path)[a], narc(project, path)[b], path).also { assertTrue(b >= before.getValue(path).size, "$path: a file of its own") }
        same(layout.events, old.eventFile, copy.eventFile)
        same(layout.scripts, old.script, copy.script)
        same(layout.scripts, old.levelScript, copy.levelScript)
        same(layout.messages, old.textArchive, copy.textArchive)
        same(layout.headbutt, source, new)
        same(layout.rockSmash, source, new)
        assertEquals(old, copy.copy(matrix = old.matrix, eventFile = old.eventFile, script = old.script, levelScript = old.levelScript, textArchive = old.textArchive))
        val usages = MapUsages(project)
        val (oldCells, newCells) = usages.cellsOf(source) to usages.cellsOf(new)
        assertEquals(6, newCells.size)
        assertEquals(oldCells.map { it.second.x to it.second.y }.toSet(), newCells.map { it.second.x to it.second.y }.toSet())
        for ((map, cell) in newCells) same(layout.maps, oldCells.first { it.second.x == cell.x && it.second.y == cell.y }.first, map)
        assertEquals(new + 1, NewMap.add(project, new).ok(), "a copy can be copied")
        val history = project.historySnapshot()
        history.undo.flatten().forEach { println("${it.target.label}: ${it.size} bytes in ${it.delta.hunks.size} ranges, largest ${it.delta.hunks.maxOf { h -> h.before.size }}") }
        assertEquals(2, history.undo.size, "each map is one undo step")
        val kept = history.undo.sumOf { step -> step.sumOf { it.size } }
        assertTrue(kept < 2_000_000, "the undo journal keeps what was added, not the archives: $kept bytes")
        project.undo(); project.undo()
        assertFalse(project.isDirty)
    }

    @Test
    fun aPartOfTheOverworldIsRefusedAndNothingChanges() = withProject { project ->
        val headers = MapHeaderTable.load(project).ok()
        val town = headers.indexOfFirst { it.matrix == 0 }
        assertFalse(NewMap.canCopy(project, town))
        assertEquals(FoxErrorCode.MAP_PART_OF_LARGER, (NewMap.add(project, town) as FoxResult.Err).error?.code)
        assertEquals(FoxErrorCode.MAP_NONE_TO_COPY, (NewMap.add(project, 540) as FoxResult.Err).error?.code)
        assertFalse(project.isDirty)
        assertTrue(headers.indices.count { NewMap.canCopy(project, it) } > 400)
    }

    /** Every door of the overworld towns with an interior gets one of its own: the way in and back holds, and the first interior keeps its files. */
    @Test
    fun aDoorGetsAnInteriorOfItsOwnAndTheFloorAboveCanFollow() = withProject { project ->
        val first = links(project)
        val headers = MapHeaderTable.load(project).ok()
        // A house in the overworld with a floor above: the door, and in the interior the stairs.
        val (town, door) = headers.indices.filter { headers[it].matrix == 0 }.firstNotNullOf { h ->
            first.warpsOf(h)!!.indices.firstOrNull { i ->
                val inside = first.warpsOf(h)!![i].header
                first.way(h, i) == Way.Both && NewMap.canCopy(project, inside) && first.warpsOf(inside)!!.any { it.header != h && it.header != inside && NewMap.canCopy(project, it.header) && first.warpsOf(it.header).orEmpty().all { w -> w.header == inside } }
            }?.let { h to it }
        }
        val old = first.warpsOf(town)!![door].header
        assertEquals(emptyList(), first.otherDoors(town, door), "the interior belongs to one door")

        // A second door beside it that shares the interior.
        val events = EventFile.load(project).ok()
        val file = headers[town].eventFile
        val second = events.records[file].warps.size
        events.with(file, events.records[file].let { f -> f.copy(warps = f.warps + f.warps[door].let { it.copy(x = it.x + 10) }) }).save(project).ok()
        assertEquals(listOf(town to door), links(project).otherDoors(town, second))
        val before = narc(project, project.layout.events)

        val given = OwnInterior.give(project, town, second).ok()
        assertEquals(540, given.header)
        val now = links(project)
        assertEquals(given.header, now.warpsOf(town)!![second].header)
        assertEquals(Way.Both, now.way(town, second))
        assertEquals(Way.Both, now.way(town, door), "the first door is as it was")
        assertEquals(emptyList(), now.otherDoors(town, second))
        val files = narc(project, project.layout.events)
        for (i in before.indices) if (i != file) assertContentEquals(before[i], files[i])
        assertTrue(given.shared.isNotEmpty())

        // The stairs of the copy lead to the floor above of the first house until they get one too.
        val stairs = now.warpsOf(given.header)!!.indexOfFirst { it.header == given.shared.first() }
        assertEquals(Way.OneWay(old), now.way(given.header, stairs))
        assertTrue(now.otherDoors(given.header, stairs).isNotEmpty())
        val above = OwnInterior.give(project, given.header, stairs).ok()
        assertEquals(541, above.header)
        val last = links(project)
        assertEquals(Way.Both, last.way(given.header, stairs))
        assertEquals(Way.Both, last.way(old, stairs), "the first house keeps its own floor")
        println("town $town: door $door to $old, copies ${given.header} and ${above.header}, shared ${given.shared}")

        assertEquals(FoxErrorCode.WARP_NO_INTERIOR, (OwnInterior.give(project, town, 999) as FoxResult.Err).error?.code)
    }

    /** Copying the interior behind any warp that has one leaves no broken way, whatever the shape of its doors. */
    @Test
    fun theWayBackHoldsForInteriorsOfEveryShape() = withProject { project ->
        val headers = MapHeaderTable.load(project).ok()
        val all = links(project)
        val doors = headers.indices.filter { headers[it].matrix == 0 }.flatMap { h -> all.warpsOf(h)!!.indices.map { h to it } }
            .filter { (h, i) -> all.way(h, i) == Way.Both && !all.warpsOf(h)!![i].isLastDoor && NewMap.canCopy(project, all.warpsOf(h)!![i].header) }
        // One door per interior is enough, and every tenth of those.
        val some = doors.distinctBy { (h, i) -> all.warpsOf(h)!![i].header }.filterIndexed { n, _ -> n % 10 == 0 }
        assertTrue(some.size > 10, "${some.size} doors")
        for ((h, i) in some) {
            OwnInterior.give(project, h, i).ok()
            val now = links(project)
            assertEquals(Way.Both, now.way(h, i), "warp $i of header $h")
            assertTrue(now.warpsOf(540)!!.indices.none { k -> now.way(540, k).let { it is Way.NoMap || it is Way.NoWarp } }, "warp $i of header $h")
            project.undo()
        }
        assertFalse(project.isDirty)
    }
}
