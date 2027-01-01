package io.github.legendaryredfox.foxhg.core.data.event

import kotlin.math.abs

/**
 * How the warps of the game hang together. A warp names a map header and the number of a warp of that header's event file, and the player
 * comes out there; the way back is an entry of its own. An exit can also lead back to whatever door the player came in by ([Warp.LAST_DOOR]),
 * which lets several buildings share one interior: the game has nine of those.
 *
 * [eventFiles] is the event file of every map header, [files] are the event files.
 */
class WarpLinks(private val eventFiles: List<Int>, private val files: List<EventFile>) {
    /** Where a warp leads, and what the player finds there. */
    sealed interface Way {
        /** Back to the door the player came in by. */
        data object LastDoor : Way

        /** There is no map header with the number. */
        data class NoMap(val header: Int) : Way

        /** The target map has only [count] warps, and not the one asked for. */
        data class NoWarp(val header: Int, val count: Int) : Way

        /** The warp on the other side leads back to this one (or to the tile next to it, for a wide door), or to the door used. */
        data object Both : Way

        /** The warp on the other side leads to this map, but to its warp [index], which is somewhere else. */
        data class OtherDoor(val index: Int) : Way

        /** The warp on the other side leads to map header [header], not back. */
        data class OneWay(val header: Int) : Way
    }

    /** The warps of map header [header]; null when there is no such header. */
    fun warpsOf(header: Int): List<Warp>? = eventFiles.getOrNull(header)?.let { files.getOrNull(it)?.warps ?: emptyList() }

    /** The way warp [index] of map header [header] leads; null when there is no such warp. */
    fun way(header: Int, index: Int): Way? {
        val own = warpsOf(header) ?: return null
        val warp = own.getOrNull(index) ?: return null
        if (warp.isLastDoor) return Way.LastDoor
        val there = warpsOf(warp.header) ?: return Way.NoMap(warp.header)
        val arrival = there.getOrNull(warp.anchor) ?: return Way.NoWarp(warp.header, there.size)
        if (arrival.isLastDoor) return Way.Both
        if (arrival.header != header) return Way.OneWay(arrival.header)
        val out = own.getOrNull(arrival.anchor)
        return if (out != null && out.isNextTo(warp)) Way.Both else Way.OtherDoor(arrival.anchor)
    }

    /** The event files with the warp that [warp] arrives at changed by [change]; the same list when it arrives nowhere. */
    fun changeArrival(warp: Warp, change: (Warp) -> Warp): List<EventFile> {
        val file = eventFiles.getOrNull(warp.header)?.takeIf { it in files.indices && !warp.isLastDoor } ?: return files
        if (warp.anchor !in files[file].warps.indices) return files
        return files.mapIndexed { i, f -> if (i != file) f else f.copy(warps = f.warps.mapIndexed { k, w -> if (k == warp.anchor) change(w) else w }) }
    }

    /**
     * The event files without warp [index] of event file [file]. The later warps of the file move up one place, so the warps that lead to them
     * get the new number. Those that led to the removed one lead to the nearest one left, the other half of a wide door for one.
     */
    fun removed(file: Int, index: Int): List<EventFile> {
        val warps = files.getOrNull(file)?.warps ?: return files
        val gone = warps.getOrNull(index) ?: return files
        val nearest = (warps.indices - index).minByOrNull { abs(warps[it].x - gone.x) + abs(warps[it].y - gone.y) } ?: index
        fun moved(anchor: Int) = (if (anchor == index) nearest else anchor).let { if (it > index) it - 1 else it }
        return files.mapIndexed { i, f ->
            val kept = if (i == file) f.removed(EventKind.WARP, index) else f
            if (kept.warps.none { leadsTo(it, file) && it.anchor in index..warps.lastIndex }) kept
            else kept.copy(warps = kept.warps.map { if (leadsTo(it, file) && it.anchor in index..warps.lastIndex) it.copy(anchor = moved(it.anchor)) else it })
        }
    }

    /** The event files without the warps and signs of event file [file] on [tiles], which are counted as the file does; each warp goes as in [removed]. */
    fun cleared(file: Int, tiles: Set<Pair<Int, Int>>): List<EventFile> {
        val old = files.getOrNull(file) ?: return files
        val without = old.warps.indices.reversed().filter { old.warps[it].let { w -> w.x to w.y } in tiles }.fold(files) { all, i -> WarpLinks(eventFiles, all).removed(file, i) }
        if (old.spawnables.none { it.x to it.y in tiles }) return without
        return without.mapIndexed { i, f -> if (i == file) f.copy(spawnables = f.spawnables.filterNot { it.x to it.y in tiles }) else f }
    }

    /**
     * The other doors that lead to the place warp [index] of map header [header] arrives at, each a header and the number of its warp: with any
     * of them the interior is shared.
     */
    fun otherDoors(header: Int, index: Int): List<Pair<Int, Int>> {
        val own = warpsOf(header) ?: return emptyList()
        val warp = own.getOrNull(index)?.takeIf { !it.isLastDoor && it.header != header } ?: return emptyList()
        val there = warpsOf(warp.header) ?: return emptyList()
        val arrival = there.getOrNull(warp.anchor) ?: return emptyList()
        return eventFiles.indices.flatMap { h ->
            val warps = files.getOrNull(eventFiles[h])?.warps ?: emptyList()
            warps.indices.filter { i ->
                val w = warps[i]
                w.header == warp.header && !w.isLastDoor && !(h == header && w.isNextTo(warp)) && there.getOrNull(w.anchor)?.isNextTo(arrival) == true
            }.map { h to it }
        }
    }

    private fun leadsTo(warp: Warp, file: Int) = !warp.isLastDoor && eventFiles.getOrNull(warp.header) == file
}

/** Warps this close to each other belong to one door. */
private const val WIDE_DOOR = 2

/** Whether the two are on the tiles of one door. */
internal fun Warp.isNextTo(other: Warp): Boolean = abs(x - other.x) + abs(y - other.y) <= WIDE_DOOR
