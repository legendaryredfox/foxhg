package io.github.legendaryredfox.foxhg.core.emulator

import io.github.legendaryredfox.foxhg.core.FoxResult
import io.github.legendaryredfox.foxhg.core.emulator.EmulatorSupport.available
import io.github.legendaryredfox.foxhg.core.emulator.EmulatorSupport.romPath
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * A ROM whose map file grew, so `NdsBuilder` packs the files and almost every one of them is at another offset: a saved game continues in
 * Viridian's Poké Mart (its map, textures, scripts and text load from the moved files) and the clerk opens the vanilla buy list.
 */
class PackedRomInGameEmulatorTest {
    @Test
    fun theGameFindsEveryMovedFile() {
        if (!available() || !EmulatorSaves.available("viridian")) return
        val work = Files.createTempDirectory("foxhg-packed")
        try {
            val rom = MartInGame.build(work, "packed.nds") { project ->
                val maps = project.rom.file(MAPS)!!
                check(project.write(MAPS, project.rom.read(maps) + ByteArray(4096)) is FoxResult.Ok)
            }
            assertEquals(Files.size(romPath), Files.size(rom), "the ROM still fits its chip, so its files were packed")
            val expected = MartInGame.vanillaMarts().specials[26]
            MartInGame.withBuyListOpen("viridian", rom, "packed-rom.png") { emu ->
                assertTrue(emu.findU16s(expected).size >= 2, "the clerk's list $expected is in the ARM9 and copied by the shop")
            }
        } finally {
            work.toFile().deleteRecursively()
        }
    }

    private companion object {
        const val MAPS = "a/0/6/5"
    }
}
