package io.github.legendaryredfox.foxhg.core.data.event

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertSame

class WarpLinksTest {
    private fun warp(x: Int, header: Int, anchor: Int) = Warp(x, 0, header, anchor, 0)

    /** Header 0 is a town with three doors (the last two of one wide door), 1 and 2 are houses; header 3 uses the events of house 2 as well. */
    private val town = EventFile(warps = listOf(warp(10, 1, 0), warp(20, 2, 0), warp(21, 2, 0)))
    private val files = listOf(town, EventFile(warps = listOf(warp(5, 0, 0))), EventFile(warps = listOf(warp(5, 0, 1))))
    private val eventFiles = listOf(0, 1, 2, 2)

    private fun links(files: List<EventFile> = this.files) = WarpLinks(eventFiles, files)

    private fun withTown(vararg more: Warp) = files.toMutableList().also { it[0] = town.copy(warps = town.warps + more) }

    @Test
    fun aWarpIsJudgedByWhatIsOnTheOtherSide() {
        assertEquals(WarpLinks.Way.Both, links().way(0, 0))
        assertEquals(WarpLinks.Way.Both, links().way(0, 2), "the other half of a wide door")
        val more = links(withTown(warp(40, 1, 0), warp(41, 9, 0), warp(42, 1, 7), warp(43, 1, 0).toLastDoor()))
        assertEquals(WarpLinks.Way.OtherDoor(0), more.way(0, 3), "the house lets the player out at its own door")
        assertEquals(WarpLinks.Way.NoMap(9), more.way(0, 4))
        assertEquals(WarpLinks.Way.NoWarp(1, 1), more.way(0, 5))
        assertEquals(WarpLinks.Way.LastDoor, more.way(0, 6))
        val astray = files.toMutableList().also { it[1] = EventFile(warps = listOf(warp(5, 2, 0))) }
        assertEquals(WarpLinks.Way.OneWay(2), links(astray).way(0, 0))
        assertNull(more.way(0, 7))
        assertNull(more.way(8, 0))
    }

    @Test
    fun anExitThatLeadsBackToTheDoorUsedServesEveryDoor() {
        val two = withTown(warp(40, 1, 0))
        val shared = links(two).changeArrival(two[0].warps[3]) { it.toLastDoor() }
        assertEquals(Warp(5, 0, 0xFFF, 0x100, 0), shared[1].warps[0])
        assertEquals(listOf(WarpLinks.Way.Both, WarpLinks.Way.Both), listOf(0, 3).map { links(shared).way(0, it) })
        val own = links(two).changeArrival(two[0].warps[3]) { it.copy(header = 0, anchor = 3) }
        assertEquals(listOf(WarpLinks.Way.OtherDoor(3), WarpLinks.Way.Both), listOf(0, 3).map { links(own).way(0, it) })
        assertSame(files, links().changeArrival(warp(0, 1, 5)) { it.toLastDoor() }, "nothing to change on the other side")
        assertSame(files, links().changeArrival(warp(0, 1, 0).toLastDoor()) { it.toLastDoor() })
    }

    @Test
    fun removingAWarpKeepsTheOthersConnected() {
        val after = links().removed(0, 0)
        assertEquals(2, after[0].warps.size)
        assertEquals(0, after[2].warps[0].anchor, "the second door is the first now")
        assertEquals(0, after[1].warps[0].anchor, "what led to the removed one leads to the nearest left")
        assertEquals(WarpLinks.Way.Both, links(after).way(0, 0))
        val toLast = files.toMutableList().also { it[1] = EventFile(warps = listOf(warp(5, 0, 2))) }
        assertEquals(1, links(toLast).removed(0, 2)[1].warps[0].anchor, "the other half of the wide door")
        assertSame(files, links().removed(0, 3))
        val shared = files.toMutableList().also { it[1] = EventFile(warps = listOf(warp(5, 0, 0).toLastDoor())) }
        assertEquals(shared[1], links(shared).removed(0, 0)[1], "leading back to the door used has no number to change")
    }

    @Test
    fun clearingTilesTakesTheirWarpsAndSignsAndKeepsTheOthersConnected() {
        val signs = files.toMutableList().also { it[0] = town.added(EventKind.SIGN, 20, 0).added(EventKind.SIGN, 30, 0) }
        val after = links(signs).cleared(0, setOf(10 to 0, 20 to 0))
        assertEquals(listOf(town.warps[2]), after[0].warps)
        assertEquals(listOf(30), after[0].spawnables.map { it.x })
        assertEquals(WarpLinks.Way.Both, links(after).way(0, 0), "the other half of the wide door is the first warp now")
        assertSame(files, links().cleared(0, setOf(99 to 0)))
        assertSame(files, links().cleared(7, setOf(10 to 0)))
    }
}
