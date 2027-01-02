package io.github.legendaryredfox.foxhg.core.nds

import io.github.legendaryredfox.foxhg.core.FoxResult
import io.github.legendaryredfox.foxhg.core.TestRoms
import io.github.legendaryredfox.foxhg.core.graphics.RgbaImage
import io.github.legendaryredfox.foxhg.core.project.RomProject
import io.github.legendaryredfox.foxhg.core.u16
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** The banner of the clean HeartGold ROM; passes with a notice when it is absent. */
class RealRomBannerTest {
    private fun <T> ok(r: FoxResult<T>): T = when (r) { is FoxResult.Ok -> r.value; is FoxResult.Err -> error(r.message) }

    private fun withProject(block: (RomProject, FileRomSource) -> Unit) {
        val path = TestRoms.heartGoldEnglish
        if (!Files.exists(path)) { println("SKIPPED: no ROM at ${path.toAbsolutePath()}"); return }
        FileRomSource(path).use { block(ok(RomProject.open(it)), it) }
    }

    @Test
    fun theTitlesTheIconAndTheChecksumAreRead() = withProject { project, _ ->
        val banner = ok(project.readBanner())
        assertEquals(1, banner.version)
        for (language in banner.languages) assertEquals("Pokémon ${if (TestRoms.isSoulSilver) "SoulSilver" else "HeartGold"}\nNintendo", banner.title(language))
        val bytes = banner.toBytes()
        assertEquals(Crc16.compute(bytes, 0x20, 0x820), bytes.u16(2))
        assertTrue(banner.icon().opaqueColors in 2..15)
        // writing back what was read gives the same bytes, also after a change and its opposite
        val inverted = RgbaImage(32, 32, IntArray(1024) { banner.icon().argb[it] xor 0xFFFFFF })
        val changed = ok(banner.withIcon(inverted))
        assertEquals(banner.icon(), ok(changed.withIcon(banner.icon())).icon())
        ok(project.writeBanner(ok(ok(banner.withTitle(Banner.Language.ENGLISH, "x")).withTitle(Banner.Language.ENGLISH, banner.title(Banner.Language.ENGLISH)))))
        assertTrue(!project.isDirty, "the ROM's own title is no edit")
    }

    /** With and without a new ARM9, which moves the banner. */
    @Test
    fun aBuiltRomHasTheNewBannerAndTheRestAsItWas() = withProject { project, source ->
        val new = ok(ok(project.readBanner()).withTitle(Banner.Language.ENGLISH, "Fox Gold\nA fan"))
        ok(project.writeBanner(new))
        val out = Files.createTempFile("foxhg-banner", ".nds")
        try {
            FileRomSink(out).use { ok(project.build(it)) }
            FileRomSource(out).use { built ->
                assertEquals(source.size, built.size)
                val at = project.rom.header.bannerOffset
                val chunk = 1 shl 20
                var offset = 0L
                while (offset < source.size) {
                    val n = minOf(chunk.toLong(), source.size - offset).toInt()
                    val expected = source.read(offset, n)
                    if (at in offset until offset + n) new.toBytes().copyInto(expected, (at - offset).toInt())
                    assertTrue(expected.contentEquals(built.read(offset, n)), "the megabyte at 0x${offset.toString(16)}")
                    offset += n
                }
            }
            val arm9 = ok(project.readArm9()).also { it[it.size - 1] = (it[it.size - 1] + 1).toByte() }
            ok(project.writeArm9(arm9))
            project.compressArm9 = false
            FileRomSink(out).use { ok(project.build(it)) }
            FileRomSource(out).use { built ->
                val rom = ok(NdsRom.open(built))
                assertTrue(rom.header.bannerOffset > project.rom.header.bannerOffset, "the plain ARM9 is bigger and moves the banner")
                assertContentEquals(new.toBytes(), ok(Banner.of(rom)).toBytes())
            }
        } finally {
            Files.deleteIfExists(out)
        }
    }
}
