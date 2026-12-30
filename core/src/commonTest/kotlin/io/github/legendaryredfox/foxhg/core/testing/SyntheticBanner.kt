package io.github.legendaryredfox.foxhg.core.testing

import io.github.legendaryredfox.foxhg.core.nds.Crc16
import io.github.legendaryredfox.foxhg.core.putU16
import io.github.legendaryredfox.foxhg.core.putU32

/** A banner of version 1 with an empty icon and the title "Title" in every language, and a ROM that has it. */
object SyntheticBanner {
    const val OFFSET = 0x10000

    fun bytes(version: Int = 1): ByteArray {
        val titles = version + 5
        val out = ByteArray(0x240 + titles * 0x100)
        out.putU16(0, version)
        for (t in 0 until titles) "Title".forEachIndexed { i, c -> out.putU16(0x240 + t * 0x100 + i * 2, c.code) }
        for (v in 1..version) out.putU16(v * 2, Crc16.compute(out, 0x20, 0x220 + (v + 5) * 0x100))
        return out
    }

    /** [rom] (see [SyntheticRom]) with [banner] at [OFFSET], past its files. */
    fun into(rom: ByteArray, banner: ByteArray = bytes()): ByteArray = rom.copyOf().also {
        banner.copyInto(it, OFFSET)
        it.putU32(0x68, OFFSET.toLong())
        it.putU32(0x80, (OFFSET + banner.size).toLong())
        it.putU16(0x15E, Crc16.compute(it, 0, 0x15E))
    }
}
