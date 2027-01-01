package io.github.legendaryredfox.foxhg.core.project

import io.github.legendaryredfox.foxhg.core.FoxResult
import io.github.legendaryredfox.foxhg.core.u16
import io.github.legendaryredfox.foxhg.core.u32
import io.github.legendaryredfox.foxhg.core.u8

/** One change of one target: how its content changed, and whether it was an edit (and not the ROM's own content) before and after. */
class UndoChange(val target: EditTarget, val editedBefore: Boolean, val editedAfter: Boolean, val delta: ByteDelta) {
    val size: Long get() = delta.size
}

/** What the steps of a history start from: whether [target] is edited, its content and the ROM's own, both as CRC-32. */
data class UndoState(val target: EditTarget, val edited: Boolean, val content: Long, val original: Long)

/**
 * The undo and redo steps of a project as they are saved in `history.bin`, so they survive closing the project. Each
 * step is a list of changes; [undo] is oldest first, [redo] is in the order the redo stack holds it (the next redo last).
 * The steps hold differences only, so they are of use only on the exact contents they were made for: [states] says which.
 *
 * Format: `FHGH`, u32 version (2), u32 states, u32 undo steps, u32 redo steps, then every state: target, u8 edited, u32 CRC of the
 * content, u32 CRC of the ROM's; then every step: u32 changes, then every change: target, u8 flags (bit 0 edited before, bit 1 edited
 * after), u32 hunks, then every hunk: u32 offset, twice (before, after) u32 length and the bytes. Last a u32 CRC of all of it.
 * A target is u8 kind (0 file, 1 ARM9, 2 overlay, 3 banner) and the file path (u16 length, UTF-8) or the overlay id (u32).
 */
class UndoSnapshot(val undo: List<List<UndoChange>>, val redo: List<List<UndoChange>>, val states: List<UndoState>) {
    val size: Long get() = (undo + redo).sumOf { step -> step.sumOf { it.size } }

    fun toBytes(): ByteArray {
        val out = Growable()
        out.bytes("FHGH".encodeToByteArray())
        out.u32(VERSION); out.u32(states.size.toLong()); out.u32(undo.size.toLong()); out.u32(redo.size.toLong())
        fun target(t: EditTarget) = when (t) {
            is EditTarget.File -> { out.u8(0); val p = t.path.encodeToByteArray(); out.u16(p.size); out.bytes(p) }
            EditTarget.Arm9 -> out.u8(1)
            is EditTarget.Overlay -> { out.u8(2); out.u32(t.id.toLong()) }
            EditTarget.Banner -> out.u8(3)
        }
        for (s in states) {
            target(s.target)
            out.u8(if (s.edited) 1 else 0); out.u32(s.content); out.u32(s.original)
        }
        for (step in undo + redo) {
            out.u32(step.size.toLong())
            for (c in step) {
                target(c.target)
                out.u8((if (c.editedBefore) 1 else 0) or (if (c.editedAfter) 2 else 0))
                out.u32(c.delta.hunks.size.toLong())
                for (h in c.delta.hunks) {
                    out.u32(h.at.toLong())
                    for (side in listOf(h.before, h.after)) { out.u32(side.size.toLong()); out.bytes(side) }
                }
            }
        }
        out.u32(out.crc())
        return out.toByteArray()
    }

    /** A snapshot of at most [maxBytes] of data: the oldest undo steps and the furthest redo steps go first. */
    fun trimmed(maxBytes: Long): UndoSnapshot {
        var budget = maxBytes
        val keptUndo = ArrayList<List<UndoChange>>()
        for (step in undo.asReversed()) {
            val s = step.sumOf { it.size }
            if (s > budget) break
            budget -= s
            keptUndo += step
        }
        val keptRedo = ArrayList<List<UndoChange>>()
        for (step in redo.asReversed()) { // the next redo is last, so it is the one to keep
            val s = step.sumOf { it.size }
            if (s > budget) break
            budget -= s
            keptRedo += step
        }
        return UndoSnapshot(keptUndo.asReversed(), keptRedo.asReversed(), states)
    }

    companion object {
        /** Since 3 any hunk can change the size and not only the last one; 2 reads the same. */
        private const val VERSION = 3L
        private const val OLDEST_VERSION = 2L

        fun parse(b: ByteArray): FoxResult<UndoSnapshot> = try {
            read(b)
        } catch (e: IndexOutOfBoundsException) {
            FoxResult.Err("history.bin is truncated")
        }

        private fun unknownKind() = FoxResult.Err("history.bin has a change of an unknown kind")

        private fun read(b: ByteArray): FoxResult<UndoSnapshot> {
            if (b.size < 24 || b.decodeToString(0, 4) != "FHGH") return FoxResult.Err("Not an undo history file")
            // Version 1 held whole files; its history is dropped, the edits of the project are not in this file.
            if (b.u32(4) !in OLDEST_VERSION..VERSION) return FoxResult.Err("Unknown undo history version ${b.u32(4)}")
            if (Crc32.compute(b, 0, b.size - 4) != b.u32(b.size - 4)) return FoxResult.Err("history.bin is damaged")
            val stateCount = b.u32(8).toInt()
            val undoCount = b.u32(12).toInt()
            val redoCount = b.u32(16).toInt()
            var p = 20
            fun target(): EditTarget? = when (b.u8(p++)) {
                0 -> { val n = b.u16(p); p += 2; EditTarget.File(b.decodeToString(p, p + n)).also { p += n } }
                1 -> EditTarget.Arm9
                2 -> EditTarget.Overlay(b.u32(p).toInt()).also { p += 4 }
                3 -> EditTarget.Banner
                else -> null
            }
            fun bytes(): ByteArray {
                val n = b.u32(p).toInt(); p += 4
                if (n < 0 || n > b.size - p) throw IndexOutOfBoundsException("a stored range is $n bytes but only ${b.size - p} are left")
                return b.copyOfRange(p, p + n).also { p += n }
            }
            fun step(): List<UndoChange>? {
                val count = b.u32(p).toInt(); p += 4
                return (0 until count).map {
                    val target = target() ?: return null
                    val flags = b.u8(p++)
                    val hunks = b.u32(p).toInt(); p += 4
                    val delta = ByteDelta((0 until hunks).map {
                        val at = b.u32(p).toInt(); p += 4
                        val before = bytes()
                        ByteHunk(at, before, bytes())
                    })
                    UndoChange(target, flags and 1 != 0, flags and 2 != 0, delta)
                }
            }
            val states = (0 until stateCount).map {
                val target = target() ?: return unknownKind()
                UndoState(target, b.u8(p) != 0, b.u32(p + 1), b.u32(p + 5)).also { p += 9 }
            }
            val undo = (0 until undoCount).map { step() ?: return unknownKind() }
            val redo = (0 until redoCount).map { step() ?: return unknownKind() }
            return FoxResult.Ok(UndoSnapshot(undo, redo, states))
        }
    }

    private class Growable {
        private var data = ByteArray(1 shl 16)
        private var size = 0
        private fun room(n: Int) { if (size + n > data.size) data = data.copyOf(maxOf(data.size * 2, size + n)) }
        fun u8(v: Int) { room(1); data[size++] = v.toByte() }
        fun u16(v: Int) { u8(v and 0xFF); u8((v shr 8) and 0xFF) }
        fun u32(v: Long) { u16((v and 0xFFFF).toInt()); u16(((v shr 16) and 0xFFFF).toInt()) }
        fun bytes(b: ByteArray) { room(b.size); b.copyInto(data, size); size += b.size }
        fun crc(): Long = Crc32.compute(data, 0, size)
        fun toByteArray(): ByteArray = data.copyOf(size)
    }
}
