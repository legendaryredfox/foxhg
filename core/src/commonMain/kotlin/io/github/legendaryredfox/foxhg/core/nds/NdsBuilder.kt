package io.github.legendaryredfox.foxhg.core.nds

import io.github.legendaryredfox.foxhg.core.FoxResult
import io.github.legendaryredfox.foxhg.core.putU16
import io.github.legendaryredfox.foxhg.core.putU32
import io.github.legendaryredfox.foxhg.core.u32

/**
 * Replacement contents for files, keyed by FAT id, and optionally a new ARM9 as it must be stored in the ROM
 * (see `Arm9.forRom`) and a new [banner] of the same size. A new ARM9 moves everything after it.
 */
class RomEdits(val files: Map<Int, ByteArray> = emptyMap(), val arm9: ByteArray? = null, val banner: Banner? = null) {
    val isEmpty: Boolean get() = files.isEmpty() && arm9 == null && banner == null
}

/**
 * Builds a new `.nds` by patching a copy of the original image, so everything foxhg does not understand (secure
 * area, signatures, padding, unused gaps) is preserved and **an unedited build is byte-identical to the input**.
 *
 * - A replacement that fits its old slot is written in place; the rest of the slot is cleared to 0xFF.
 * - A larger replacement (or one whose slot is shared by another FAT entry) is appended after the last file,
 *   aligned to [ALIGNMENT]; its old slot is cleared if nothing else points into it.
 * - When appending would need a bigger chip, the files are packed instead: they keep their order and close the gaps the
 *   moved ones leave ([PackedLayout]). It is only used when it saves a chip size, because it moves almost every file.
 * - The FAT, the used ROM size (0x80), the chip capacity (0x14) and the header CRC (0x15E) are updated as needed.
 *
 * A replaced ARM9 is handled first, through [Arm9ReplacedSource]: the ROM is viewed with the new ARM9 in place and
 * everything after it shifted, then the file edits apply on that view.
 *
 * A replaced banner is written over the old one; its size cannot change.
 *
 * Not handled: replacing the ARM7 binary.
 */
object NdsBuilder {
    const val ALIGNMENT = 0x200L
    private const val CAPACITY_UNIT = 0x20000L
    private const val COPY_CHUNK = 1L shl 20

    /** The cartridge capacity byte is a shift of [CAPACITY_UNIT]; a header claiming more is corrupt. */
    private const val MAX_CAPACITY = 15

    /** [progress] is told how far along the build is, 0.0 to 1.0, as the ROM is copied. */
    fun build(rom: NdsRom, source: RomSource, edits: RomEdits, sink: RomSink, progress: (Double) -> Unit = {}): FoxResult<Unit> {
        if (edits.arm9 != null) {
            val view = when (val v = Arm9ReplacedSource.create(rom, source, edits.arm9)) {
                is FoxResult.Ok -> v.value
                is FoxResult.Err -> return v
            }
            val shifted = when (val r = NdsRom.open(view)) {
                is FoxResult.Ok -> r.value
                is FoxResult.Err -> return FoxResult.Err("Rebuilt layout is invalid: ${r.message}")
            }
            return build(shifted, view, RomEdits(edits.files, banner = edits.banner), sink, force = true, progress)
        }
        return build(rom, source, edits, sink, force = false, progress)
    }

    private fun build(rom: NdsRom, source: RomSource, edits: RomEdits, sink: RomSink, force: Boolean, progress: (Double) -> Unit): FoxResult<Unit> {
        for (id in edits.files.keys) {
            if (id < 0 || id >= rom.fileCount) return FoxResult.Err("File id $id is not in the ROM")
        }
        val banner = edits.banner?.toBytes()
        if (banner != null) {
            when (val old = Banner.of(rom)) {
                is FoxResult.Ok -> if (old.value.version != edits.banner.version) return FoxResult.Err("The banner must stay version ${old.value.version}, got ${edits.banner.version}")
                is FoxResult.Err -> return old
            }
        }
        if (edits.isEmpty && !force) {
            copy(source, sink, 0, source.size, 0, progress)
            return FoxResult.Ok(Unit.also { progress(1.0) })
        }

        val header = rom.header
        val fat = source.read(header.fileAllocationTable.offset, header.fileAllocationTable.size.toInt())
        val old = FileSlots(LongArray(rom.fileCount) { fat.u32(it * 8) }, LongArray(rom.fileCount) { fat.u32(it * 8 + 4) })
        val headerBytes = source.read(0, NdsHeader.SIZE)
        val oldCapacity = headerBytes[0x14].toInt() and 0xFF

        val appended = appendedSlots(header, old, edits)
        val appendedCapacity = capacityFor(oldCapacity, maxOf(header.usedRomSize, appended.lastEnd))
        val packed = if (appendedCapacity > oldCapacity) {
            PackedLayout.of(rom, source, old, edits)?.takeIf { capacityFor(oldCapacity, it.usedEnd) < appendedCapacity }
        } else null

        val slots: FileSlots
        val usedEnd: Long
        if (packed != null) {
            slots = packed.slots
            usedEnd = packed.usedEnd
            writePacked(source, sink, old, packed, edits, progress)
        } else {
            slots = appended
            usedEnd = maxOf(header.usedRomSize, appended.lastEnd)
            copy(source, sink, 0, source.size, 0, progress)
            for ((id, data) in edits.files.toSortedMap()) {
                sink.write(slots.starts[id], data)
                if (slots.starts[id] == old.starts[id]) clear(sink, slots.ends[id], old.ends[id])
                else if (!old.isShared(id)) clear(sink, old.starts[id], old.ends[id])
            }
        }
        val starts = slots.starts
        val ends = slots.ends
        if (banner != null) sink.write(header.bannerOffset, banner)

        val newFat = ByteArray(fat.size)
        for (i in 0 until rom.fileCount) {
            newFat.putU32(i * 8, starts[i])
            newFat.putU32(i * 8 + 4, ends[i])
        }
        sink.write(header.fileAllocationTable.offset, newFat)

        updateOverlayTable(rom, source, sink, header.arm9Overlays, rom.arm9Overlays, starts, ends, edits)
        updateOverlayTable(rom, source, sink, header.arm7Overlays, rom.arm7Overlays, starts, ends, edits)

        val capacity = capacityFor(oldCapacity, usedEnd)
        headerBytes.putU32(0x80, usedEnd)
        headerBytes[0x14] = capacity.toByte()
        headerBytes.putU16(Crc16.HEADER_CRC_OFFSET, Crc16.compute(headerBytes, 0, Crc16.HEADER_CRC_LENGTH))
        sink.write(0, headerBytes)
        sink.extendTo(CAPACITY_UNIT shl capacity)
        progress(1.0)
        return FoxResult.Ok(Unit)
    }

    /** The capacity byte for a ROM that uses [usedEnd] bytes, never below [current]. */
    private fun capacityFor(current: Int, usedEnd: Long): Int {
        var capacity = current
        while (capacity < MAX_CAPACITY && CAPACITY_UNIT shl capacity < usedEnd) capacity++
        return capacity
    }

    /** Edited files stay in their slot when they fit and it is theirs alone; the others go after everything the ROM holds. */
    private fun appendedSlots(header: NdsHeader, old: FileSlots, edits: RomEdits): FileSlots {
        val slots = old.copy()
        // After the last file and not only the size in the header, so a trimmed or odd ROM whose files pass it loses nothing.
        var cursor = alignUp(maxOf(header.usedRomSize, old.lastEnd))
        for ((id, data) in edits.files.toSortedMap()) {
            if (!old.fits(id, data.size)) {
                slots.starts[id] = cursor
                cursor = alignUp(cursor + data.size)
            }
            slots.ends[id] = slots.starts[id] + data.size
        }
        return slots
    }

    /** The part before the packed files is copied with its edits in place, then every packed file is written in its new slot. */
    private fun writePacked(source: RomSource, sink: RomSink, old: FileSlots, packed: PackedLayout, edits: RomEdits, progress: (Double) -> Unit) {
        val total = packed.usedEnd.toDouble()
        copy(source, sink, 0, packed.from, 0) { progress(it * packed.from / total) }
        for ((id, data) in edits.files.toSortedMap()) {
            if (old.starts[id] >= packed.from) continue
            if (packed.slots.starts[id] == old.starts[id]) {
                sink.write(old.starts[id], data)
                clear(sink, packed.slots.ends[id], old.ends[id])
            } else if (!old.isShared(id)) clear(sink, old.starts[id], old.ends[id])
        }
        var end = packed.from
        for (id in packed.order) {
            val start = packed.slots.starts[id]
            clear(sink, end, start)
            val data = edits.files[id]
            if (data != null) sink.write(start, data) else copy(source, sink, old.starts[id], old.ends[id], start) {}
            end = packed.slots.ends[id]
            progress(0.95 * end / total)
        }
    }

    /**
     * A compressed overlay's table entry stores the size of its file (low 24 bits of the last word) and the loader
     * relies on it, so a replaced overlay must update it. The flag byte is kept.
     */
    private fun updateOverlayTable(
        rom: NdsRom,
        source: RomSource,
        sink: RomSink,
        region: RomRegion,
        overlays: List<OverlayEntry>,
        starts: LongArray,
        ends: LongArray,
        edits: RomEdits,
    ) {
        val changed = overlays.filter { it.isCompressed && it.fileId in edits.files.keys }
        if (changed.isEmpty()) return
        val table = source.read(region.offset, region.size.toInt())
        for (overlay in changed) {
            val index = overlays.indexOf(overlay)
            val size = ends[overlay.fileId] - starts[overlay.fileId]
            table.putU32(index * OverlayEntry.ENTRY_SIZE + 28, (overlay.flags.toLong() shl 24) or (size and 0xFFFFFF))
        }
        sink.write(region.offset, table)
    }

    /** Copies [from] until [to] of the source to [target]. Copying is almost all of the work; it reports up to 0.95 and the file edits finish the rest. */
    private fun copy(source: RomSource, sink: RomSink, from: Long, to: Long, target: Long, progress: (Double) -> Unit) {
        var offset = from
        while (offset < to) {
            val n = minOf(COPY_CHUNK, to - offset).toInt()
            sink.write(target + offset - from, source.read(offset, n))
            offset += n
            progress(0.95 * (offset - from) / (to - from))
        }
    }

    private fun clear(sink: RomSink, from: Long, to: Long) {
        if (to > from) sink.write(from, ByteArray((to - from).toInt()) { 0xFF.toByte() })
    }

    internal fun alignUp(value: Long) = (value + ALIGNMENT - 1) / ALIGNMENT * ALIGNMENT
}
