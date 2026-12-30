package io.github.legendaryredfox.foxhg.core.project

/** One changed range: [before] at offset [at] of the old content became [after]. */
class ByteHunk(val at: Int, val before: ByteArray, val after: ByteArray)

/**
 * The difference between two contents of a file, enough to go either way: [forward] turns the old one into the new one and
 * [backward] the new one into the old one. An edit changes a few bytes of a NARC of up to 19 MB, so the undo journal keeps
 * this and not the files. [hunks] are in order and do not overlap; only the last one can change the size.
 */
class ByteDelta(val hunks: List<ByteHunk>) {
    /** What it takes in memory, about. */
    val size: Long = hunks.sumOf { HUNK_COST + it.before.size + it.after.size }

    val isEmpty: Boolean get() = hunks.isEmpty()

    fun forward(old: ByteArray): ByteArray = splice(old, { it.before }, { it.after })

    fun backward(new: ByteArray): ByteArray = splice(new, { it.after }, { it.before })

    private inline fun splice(content: ByteArray, from: (ByteHunk) -> ByteArray, to: (ByteHunk) -> ByteArray): ByteArray {
        var size = content.size
        for (h in hunks) size += to(h).size - from(h).size
        val out = ByteArray(size)
        var read = 0
        var written = 0
        for (h in hunks) {
            content.copyInto(out, written, read, h.at)
            written += h.at - read
            to(h).copyInto(out, written)
            written += to(h).size
            read = h.at + from(h).size
        }
        content.copyInto(out, written, read)
        return out
    }

    companion object {
        /** The memory a hunk takes besides its bytes; equal runs shorter than this stay inside a hunk. */
        const val HUNK_COST = 64L

        fun between(old: ByteArray, new: ByteArray): ByteDelta {
            val shorter = minOf(old.size, new.size)
            var start = 0
            while (start < shorter && old[start] == new[start]) start++
            if (start == shorter && old.size == new.size) return ByteDelta(emptyList())
            var oldEnd = old.size
            var newEnd = new.size
            while (oldEnd > start && newEnd > start && old[oldEnd - 1] == new[newEnd - 1]) { oldEnd--; newEnd-- }

            // Between the two ends, ranges that are still equal split the change: a member of a NARC that grew changes the
            // offsets at the start of the file and the member, and nothing between them.
            val hunks = ArrayList<ByteHunk>()
            val both = minOf(oldEnd, newEnd)
            var from = start
            var p = start
            while (p < both) {
                if (old[p] != new[p]) { p++; continue }
                var q = p
                while (q < both && old[q] == new[q]) q++
                if (q - p >= HUNK_COST) {
                    hunks += ByteHunk(from, old.copyOfRange(from, p), new.copyOfRange(from, p))
                    from = q
                }
                p = q
            }
            hunks += ByteHunk(from, old.copyOfRange(from, oldEnd), new.copyOfRange(from, newEnd))
            return ByteDelta(hunks)
        }
    }
}
