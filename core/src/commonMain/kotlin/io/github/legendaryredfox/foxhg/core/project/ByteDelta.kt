package io.github.legendaryredfox.foxhg.core.project

/** One changed range: [before] at offset [at] of the old content became [after]. */
class ByteHunk(val at: Int, val before: ByteArray, val after: ByteArray)

/**
 * The difference between two contents of a file, enough to go either way: [forward] turns the old one into the new one and
 * [backward] the new one into the old one. An edit changes a few bytes of a NARC of up to 19 MB, so the undo journal keeps
 * this and not the files. [hunks] are in order and do not overlap; [ByteHunk.at] counts in the old content.
 */
class ByteDelta(val hunks: List<ByteHunk>) {
    /** What it takes in memory, about. */
    val size: Long = hunks.sumOf { HUNK_COST + it.before.size + it.after.size }

    val isEmpty: Boolean get() = hunks.isEmpty()

    fun forward(old: ByteArray): ByteArray = splice(old, { h, _ -> h.at }, { it.before }, { it.after })

    /** In the new content a hunk is where the hunks before it moved it to. */
    fun backward(new: ByteArray): ByteArray = splice(new, { h, moved -> h.at + moved }, { it.after }, { it.before })

    private inline fun splice(content: ByteArray, at: (ByteHunk, Int) -> Int, from: (ByteHunk) -> ByteArray, to: (ByteHunk) -> ByteArray): ByteArray {
        var size = content.size
        for (h in hunks) size += to(h).size - from(h).size
        val out = ByteArray(size)
        var read = 0
        var written = 0
        var moved = 0
        for (h in hunks) {
            val start = at(h, moved)
            content.copyInto(out, written, read, start)
            written += start - read
            to(h).copyInto(out, written)
            written += to(h).size
            read = start + from(h).size
            moved += h.after.size - h.before.size
        }
        content.copyInto(out, written, read)
        return out
    }

    companion object {
        /** The memory a hunk takes besides its bytes; equal runs shorter than this stay inside a hunk. */
        const val HUNK_COST = 64L

        /** Content that moved is only looked for in ranges of this size: below it, keeping both sides costs little. */
        private const val WORTH_MOVING = 0x4000

        /** How far content can have moved and still be found: a NARC gets 8 bytes before its data for each file added. */
        private const val MOVED_MOST = 512
        private const val PROBE = 64
        private const val PLACES = 32

        fun between(old: ByteArray, new: ByteArray): ByteDelta = ByteDelta(ArrayList<ByteHunk>().also { diff(old, 0, old.size, new, 0, new.size, it) })

        private fun diff(old: ByteArray, oldFrom: Int, oldTo: Int, new: ByteArray, newFrom: Int, newTo: Int, hunks: MutableList<ByteHunk>) {
            var o = oldFrom
            var n = newFrom
            while (o < oldTo && n < newTo && old[o] == new[n]) { o++; n++ }
            var oldEnd = oldTo
            var newEnd = newTo
            while (oldEnd > o && newEnd > n && old[oldEnd - 1] == new[newEnd - 1]) { oldEnd--; newEnd-- }
            if (o == oldEnd && n == newEnd) return

            moved(old, o, oldEnd, new, n, newEnd)?.let { (from, to, by) ->
                diff(old, o, from, new, n, from + by, hunks)
                diff(old, to, oldEnd, new, to + by, newEnd, hunks)
                return
            }

            // Between the two ends, ranges that are still equal split the change: a member of a NARC that grew changes the
            // offsets at the start of the file and the member, and nothing between them.
            val both = minOf(oldEnd - o, newEnd - n)
            var from = 0
            var p = 0
            while (p < both) {
                if (old[o + p] != new[n + p]) { p++; continue }
                var q = p
                while (q < both && old[o + q] == new[n + q]) q++
                if (q - p >= HUNK_COST) {
                    if (p > from) hunks += ByteHunk(o + from, old.copyOfRange(o + from, o + p), new.copyOfRange(n + from, n + p))
                    from = q
                }
                p = q
            }
            if (o + from < oldEnd || n + from < newEnd) hunks += ByteHunk(o + from, old.copyOfRange(o + from, oldEnd), new.copyOfRange(n + from, newEnd))
        }

        /**
         * A long range of the old content that is in the new one a little further on or back, as its start, its end and by how much it
         * moved; null when there is none. It looks at a few places only, which is enough for files put in or taken out of a NARC.
         */
        private fun moved(old: ByteArray, oldFrom: Int, oldTo: Int, new: ByteArray, newFrom: Int, newTo: Int): Triple<Int, Int, Int>? {
            val length = oldTo - oldFrom
            if (length < WORTH_MOVING || newTo - newFrom < WORTH_MOVING) return null
            val still = newFrom - oldFrom
            fun same(at: Int, by: Int) = at + by >= newFrom && at + by + PROBE <= newTo && (0 until PROBE).all { old[at + it] == new[at + by + it] }
            for (part in 1 until PLACES) {
                val at = oldFrom + (length.toLong() * part / PLACES).toInt()
                // The same few bytes over and over are found anywhere.
                if (same(at, still) || (0 until PROBE).map { old[at + it] }.distinct().size < PROBE / 4) continue
                val by = (4..MOVED_MOST step 4).firstNotNullOfOrNull { d -> if (same(at, still + d)) still + d else if (same(at, still - d)) still - d else null } ?: continue
                var from = at
                while (from > oldFrom && from + by > newFrom && old[from - 1] == new[from + by - 1]) from--
                var to = at + PROBE
                while (to < oldTo && to + by < newTo && old[to] == new[to + by]) to++
                if (to - from >= WORTH_MOVING / 4) return Triple(from, to, by)
            }
            return null
        }
    }
}
