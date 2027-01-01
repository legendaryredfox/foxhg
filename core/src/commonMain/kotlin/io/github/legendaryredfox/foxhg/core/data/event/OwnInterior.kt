package io.github.legendaryredfox.foxhg.core.data.event

import io.github.legendaryredfox.foxhg.core.FoxErrorCode
import io.github.legendaryredfox.foxhg.core.FoxResult
import io.github.legendaryredfox.foxhg.core.data.mapheader.MapHeaderTable
import io.github.legendaryredfox.foxhg.core.data.mapheader.NewMap
import io.github.legendaryredfox.foxhg.core.foxErr
import io.github.legendaryredfox.foxhg.core.project.RomProject

/** Gives a door an interior of its own: a copy of the one it leads to ([NewMap]), with the door leading in and the exit leading back to it. */
object OwnInterior {
    /** The new map [header], and the maps its other exits lead to: they are still those of the first interior, like the floor above. */
    class Given(val header: Int, val shared: List<Int>)

    /** Does it for warp [index] of map header [header]. */
    fun give(project: RomProject, header: Int, index: Int): FoxResult<Given> = project.atomically {
        val headers = when (val h = MapHeaderTable.load(project)) { is FoxResult.Ok -> h.value; is FoxResult.Err -> return@atomically h }
        val before = when (val e = EventFile.load(project)) { is FoxResult.Ok -> e.value; is FoxResult.Err -> return@atomically e }
        val links = WarpLinks(headers.map { it.eventFile }, before.records)
        val own = links.warpsOf(header) ?: return@atomically foxErr(FoxErrorCode.WARP_NO_INTERIOR)
        val warp = own.getOrNull(index)?.takeIf { !it.isLastDoor && it.header != header } ?: return@atomically foxErr(FoxErrorCode.WARP_NO_INTERIOR)
        val old = warp.header
        val exit = links.warpsOf(old)?.getOrNull(warp.anchor) ?: return@atomically foxErr(FoxErrorCode.WARP_NO_INTERIOR)
        // A wide door has a warp on each of its tiles.
        val door = own.indices.filter { own[it].header == old && !own[it].isLastDoor && own[it].isNextTo(warp) }
        val new = when (val n = NewMap.add(project, old)) { is FoxResult.Ok -> n.value; is FoxResult.Err -> return@atomically n }

        val outside = if (exit.isLastDoor) null else links.warpsOf(exit.header)
        val oldDoor = outside?.getOrNull(exit.anchor)
        fun leadsOut(w: Warp) = !exit.isLastDoor && w.header == exit.header && (w.anchor == exit.anchor || oldDoor != null && outside.getOrNull(w.anchor)?.isNextTo(oldDoor) == true)
        val inside = links.warpsOf(old)!!.mapIndexed { i, w ->
            when {
                w.isLastDoor -> w
                w.header == old -> w.copy(header = new)
                leadsOut(w) -> w.copy(header = header, anchor = door.firstOrNull { own[it].anchor == i } ?: index)
                else -> w
            }
        }
        val events = when (val e = EventFile.load(project)) { is FoxResult.Ok -> e.value; is FoxResult.Err -> return@atomically e }
        // The files were only added to, and the new map's events are the last one.
        val saved = events.withAll(events.records.mapIndexed { i, f ->
            when (i) {
                events.records.lastIndex -> f.copy(warps = inside)
                headers[header].eventFile -> f.copy(warps = f.warps.mapIndexed { k, w -> if (k in door) w.copy(header = new) else w })
                else -> f
            }
        }).save(project)
        if (saved is FoxResult.Err) return@atomically saved
        FoxResult.Ok(Given(new, inside.filter { !it.isLastDoor }.map { it.header }.distinct() - header - new))
    }
}
