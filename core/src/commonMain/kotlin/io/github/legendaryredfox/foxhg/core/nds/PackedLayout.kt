package io.github.legendaryredfox.foxhg.core.nds

import io.github.legendaryredfox.foxhg.core.FoxResult

/** Where every file of the FAT starts and ends, by id. */
internal class FileSlots(val starts: LongArray, val ends: LongArray) {
    val lastEnd: Long get() = ends.maxOrNull() ?: 0L

    fun copy() = FileSlots(starts.copyOf(), ends.copyOf())

    /** Whether another file uses part of the bytes of file [id]. */
    fun isShared(id: Int): Boolean =
        starts.indices.any { it != id && starts[it] < ends[id] && starts[id] < ends[it] && ends[it] > starts[it] }

    /** Whether [size] bytes can be written over file [id] without touching anything else. */
    fun fits(id: Int, size: Int): Boolean = size <= ends[id] - starts[id] && !isShared(id)
}

/**
 * The files after the last fixed part of the ROM (binaries, tables, banner) one after the other in their old order, so an
 * edited file that grew takes only what it grew. [order] is the ids from [from] on as they must be written; files before
 * [from] (the overlays) stay where they are unless an edit no longer fits, and then they go last.
 */
internal class PackedLayout private constructor(val from: Long, val order: List<Int>, val slots: FileSlots, val usedEnd: Long) {
    companion object {
        /** Null when packing could lose something: files that overlap, or data between the files that belongs to none. */
        fun of(rom: NdsRom, source: RomSource, old: FileSlots, edits: RomEdits): PackedLayout? {
            val h = rom.header
            val ids = old.starts.indices
            if (ids.any { old.starts[it] > old.ends[it] || old.ends[it] > source.size }) return null
            val fixed = listOf(h.arm9, h.arm7, h.fileNameTable, h.fileAllocationTable, h.arm9Overlays, h.arm7Overlays)
            val bannerEnd = if (h.bannerOffset == 0L) 0L else h.bannerOffset + ((Banner.of(rom) as? FoxResult.Ok)?.value?.toBytes()?.size ?: return null)
            val fixedEnd = maxOf(h.headerSize, bannerEnd, fixed.filter { it.size > 0 }.maxOfOrNull { it.offset + it.size } ?: 0L)

            val after = ids.filter { old.starts[it] >= fixedEnd }.sortedWith(compareBy({ old.starts[it] }, { old.ends[it] }, { it }))
            val from = after.firstOrNull()?.let { old.starts[it] } ?: return null
            if (from % NdsBuilder.ALIGNMENT != 0L) return null
            var end = from
            for (id in after) {
                if (old.starts[id] < end || !isPadding(source, end, old.starts[id])) return null
                end = old.ends[id]
            }
            if (!isPadding(source, end, source.size)) return null

            val displaced = edits.files.keys.filter { old.starts[it] < from && !old.fits(it, edits.files.getValue(it).size) }.sorted()
            val slots = old.copy()
            for ((id, data) in edits.files) if (old.starts[id] < from) slots.ends[id] = old.starts[id] + data.size
            var cursor = from
            var usedEnd = from
            for (id in after + displaced) {
                val size = edits.files[id]?.size?.toLong() ?: (old.ends[id] - old.starts[id])
                slots.starts[id] = cursor
                slots.ends[id] = cursor + size
                usedEnd = cursor + size
                cursor = NdsBuilder.alignUp(usedEnd)
            }
            return PackedLayout(from, after + displaced, slots, usedEnd)
        }

        /** Whether the bytes from [from] until [to] are all 0xFF or all zero. */
        private fun isPadding(source: RomSource, from: Long, to: Long): Boolean {
            if (from >= to) return true
            val first = source.read(from, 1)[0]
            if (first != 0xFF.toByte() && first != 0.toByte()) return false
            var at = from
            while (at < to) {
                val n = minOf(to - at, 1L shl 20).toInt()
                if (source.read(at, n).any { it != first }) return false
                at += n
            }
            return true
        }
    }
}
