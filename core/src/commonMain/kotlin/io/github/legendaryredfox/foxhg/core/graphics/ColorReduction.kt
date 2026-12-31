package io.github.legendaryredfox.foxhg.core.graphics

/** Fits the colours of a picture into a palette. Colours are DS colours, five bits each of red, green and blue. */
object ColorReduction {
    private fun channel(color: Int, channel: Int): Int = color shr channel * 5 and 31

    /** How different two colours look: the eye tells greens apart best and blues least. */
    private fun distance(a: Int, b: Int): Int {
        val r = channel(a, 0) - channel(b, 0)
        val g = channel(a, 1) - channel(b, 1)
        val l = channel(a, 2) - channel(b, 2)
        return r * r * 3 + g * g * 6 + l * l * 2
    }

    /** The place in [palette] of the colour nearest to [color]. */
    fun nearest(color: Int, palette: List<Int>): Int = palette.indices.minByOrNull { distance(color, palette[it]) } ?: 0

    /**
     * At most [room] colours that stand for the colours of [counts] (colour to number of pixels): all of them when they fit, else a
     * median cut. The set of colours is split where it is widest, most used parts first, and each part gives its average.
     */
    fun reduce(counts: Map<Int, Int>, room: Int): List<Int> {
        if (counts.size <= room) return counts.keys.sorted()
        if (room <= 0) return emptyList()
        fun width(part: List<Int>, c: Int) = part.maxOf { channel(it, c) } - part.minOf { channel(it, c) }
        fun weight(part: List<Int>) = part.sumOf { counts.getValue(it).toLong() }
        val parts = mutableListOf(counts.keys.sorted())
        while (parts.size < room) {
            val part = parts.filter { it.size > 1 }.maxByOrNull { p -> weight(p) * (0..2).maxOf { width(p, it) } } ?: break
            val widest = (0..2).maxBy { width(part, it) }
            val sorted = part.sortedBy { channel(it, widest) }
            val half = weight(part) / 2
            var seen = 0L
            val cut = sorted.indexOfFirst { seen += counts.getValue(it); seen > half }.coerceIn(1, sorted.size - 1)
            parts.remove(part)
            parts += sorted.subList(0, cut)
            parts += sorted.subList(cut, sorted.size)
        }
        return parts.map { part ->
            val total = weight(part)
            (0..2).sumOf { c -> ((part.sumOf { channel(it, c).toLong() * counts.getValue(it) } + total / 2) / total).toInt() shl c * 5 }
        }.distinct()
    }
}
