/*
 * SPDX-License-Identifier: AGPL-3.0-only
 *
 * Ported from DSPRE (https://github.com/DS-Pokemon-Rom-Editor/DSPRE), copyright (c) the DSPRE contributors, licensed under the
 * GNU Affero General Public License v3.0 (see LICENSES/AGPL-3.0.txt and THIRD_PARTY_NOTICES.md).
 * Taken from DSPRE's PatchToolboxDialog and Resources/ROMToolboxDB: the routine and the places in the ARM9 it writes.
 * Changes: rewritten in Kotlin for foxhg, only the HeartGold English values kept; the replaced bytes are checked first.
 */
package io.github.legendaryredfox.foxhg.core.patch.dspre

import io.github.legendaryredfox.foxhg.core.FoxResult
import io.github.legendaryredfox.foxhg.core.data.mapheader.MapHeader
import io.github.legendaryredfox.foxhg.core.data.mapheader.MapHeaderTable
import io.github.legendaryredfox.foxhg.core.game.HgssEnglishLayout
import io.github.legendaryredfox.foxhg.core.narc.Narc
import io.github.legendaryredfox.foxhg.core.nds.Game
import io.github.legendaryredfox.foxhg.core.patch.ByteEdit
import io.github.legendaryredfox.foxhg.core.patch.BytePatch
import io.github.legendaryredfox.foxhg.core.patch.PatchTarget
import io.github.legendaryredfox.foxhg.core.patch.edit
import io.github.legendaryredfox.foxhg.core.project.RomProject
import io.github.legendaryredfox.foxhg.core.putU32

/** Per function that reads a field: where it multiplies the header number, where it keeps the table address, and the field that address points at. */
private val READERS = listOf(
    Triple(0x3B282, 0x3B28C, 1), Triple(0x3B296, 0x3B2A8, 0), Triple(0x3B2B2, 0x3B2BC, 4), Triple(0x3B2C6, 0x3B2D0, 10),
    Triple(0x3B2DA, 0x3B2E4, 6), Triple(0x3B2EE, 0x3B2F8, 8), Triple(0x3B302, 0x3B30C, 12), Triple(0x3B316, 0x3B320, 14),
    Triple(0x3B32A, 0x3B340, 0), Triple(0x3B34A, 0x3B354, 0), Triple(0x3B35E, 0x3B368, 16), Triple(0x3B372, 0x3B384, 0),
    Triple(0x3B38E, 0x3B3A4, 0), Triple(0x3B3AE, 0x3B3C4, 0), Triple(0x3B3CE, 0x3B3E0, 0), Triple(0x3B3EA, 0x3B3FC, 0),
    Triple(0x3B406, 0x3B418, 0), Triple(0x3B422, 0x3B434, 0), Triple(0x3B43E, 0x3B450, 0), Triple(0x3B45A, 0x3B46C, 0),
    Triple(0x3B476, 0x3B488, 0), Triple(0x3B492, 0x3B4A4, 0), Triple(0x3B4AE, 0x3B4C0, 0), Triple(0x3B4CA, 0x3B4D8, 0),
    Triple(0x3B4E2, 0x3B4F4, 0), Triple(0x3B4FE, 0x3B514, 0),
)

/**
 * Moves the map headers out of the ARM9 into files, one per header, so there can be more than the original 540. The function that checked a
 * header number now loads the file with that number and leaves its address in r3; every function that reads a field multiplied the number by
 * 24 and added the address of the table, and now takes r3 and adds only the place of the field. The files replace the three of `a/0/5/0`,
 * which the game does not use.
 */
internal val dynamicHeadersPatch = object : BytePatch(
    id = "dynamic-headers",
    title = "Map headers in files",
    description = "Moves the map headers from the ARM9 into files (DSPRE's dynamic headers), so new maps can be added. Adding a map applies it by itself.",
    fixedEdits = buildList {
        add(edit(PatchTarget.Arm9, MapHeaderTable.LOADER, "08 B5 87 21 89 00 88 42 02 D3 EA F7 53 F9 01 20 08 BD 00 00", "00 B5 01 1C 32 20 00 22 CC F7 58 F9 03 1C DF F7 49 FC 00 BD", "header loader in place of the number check"))
        val table = HgssEnglishLayout.arm9Base + MapHeaderTable.offsetFor(Game.HEARTGOLD_EN)!!
        fun pointer(offset: Int, field: Int) {
            fun word(v: Int) = ByteArray(4).also { it.putU32(0, v.toLong()) }
            add(ByteEdit(PatchTarget.Arm9, offset, word(table + field), word(field), "table address becomes the place of the field"))
        }
        for ((code, address, field) in READERS) {
            add(edit(PatchTarget.Arm9, code, "18 21 41 43", "19 00 C0 46", "take the loaded header"))
            pointer(address, field)
        }
        // The reader of the two world map coordinates has another instruction between the two.
        add(edit(PatchTarget.Arm9, 0x3B522, "18 21", "19 00", "take the loaded header"))
        add(edit(PatchTarget.Arm9, 0x3B526, "41 43", "C0 46", "take the loaded header"))
        pointer(0x3B53C, 0)
    },
) {
    override val changes: List<String> get() = super.changes + "${HgssEnglishLayout.mapHeaderFiles}: its files become the ${MapHeaderTable.COUNT} map headers"

    override fun changesFor(project: RomProject): List<String> = changes

    override fun apply(project: RomProject): FoxResult<Unit> = project.atomically {
        val headers = when (val h = MapHeaderTable.load(project)) {
            is FoxResult.Ok -> h.value
            is FoxResult.Err -> return@atomically h
        }
        when (val applied = super.apply(project)) {
            is FoxResult.Ok -> project.write(project.layout.mapHeaderFiles, Narc(headers.map(MapHeader::toBytes)).toBytes())
            is FoxResult.Err -> applied
        }
    }
}
