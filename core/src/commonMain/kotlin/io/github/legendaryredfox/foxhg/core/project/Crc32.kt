package io.github.legendaryredfox.foxhg.core.project

/** CRC-32 as in zip files; tells whether a file is still the one the undo history was made for. */
internal object Crc32 {
    private val table = IntArray(256) { n ->
        var c = n
        repeat(8) { c = if (c and 1 != 0) (c ushr 1) xor 0xEDB88320.toInt() else c ushr 1 }
        c
    }

    fun compute(bytes: ByteArray, from: Int = 0, to: Int = bytes.size): Long {
        var crc = -1
        for (i in from until to) crc = (crc ushr 8) xor table[(crc xor bytes[i].toInt()) and 0xFF]
        return crc.inv().toLong() and 0xFFFFFFFFL
    }
}
