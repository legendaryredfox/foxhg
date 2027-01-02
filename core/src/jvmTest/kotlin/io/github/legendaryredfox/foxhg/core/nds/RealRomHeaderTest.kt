package io.github.legendaryredfox.foxhg.core.nds

import io.github.legendaryredfox.foxhg.core.TestRoms
import io.github.legendaryredfox.foxhg.core.FoxResult
import java.nio.file.Files
import java.nio.file.Path
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Runs against the clean HeartGold ROM at roms/heartgold.nds; prints a notice and passes when it is absent. */
class RealRomHeaderTest {
    private val rom: Path = TestRoms.heartGoldEnglish

    @Test
    fun readsTheHeader() {
        if (!Files.exists(rom)) {
            println("SKIPPED: no ROM at ${rom.toAbsolutePath()} (set FOXHG_ROM or link roms/heartgold.nds)")
            return
        }
        val header = (readNdsHeader(rom) as FoxResult.Ok).value
        assertEquals(if (TestRoms.isSoulSilver) Game.SOULSILVER_EN else Game.HEARTGOLD_EN, header.game, "expected a clean English ROM")
        assertTrue(header.fileAllocationTable.size > 0)
        assertTrue(header.arm9.offset >= header.headerSize)
    }
}
