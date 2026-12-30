package io.github.legendaryredfox.foxhg.core.nds

import io.github.legendaryredfox.foxhg.core.FoxErrorCode
import io.github.legendaryredfox.foxhg.core.FoxResult
import io.github.legendaryredfox.foxhg.core.graphics.RgbaImage
import io.github.legendaryredfox.foxhg.core.nds.Banner.Language
import io.github.legendaryredfox.foxhg.core.testing.SyntheticBanner
import io.github.legendaryredfox.foxhg.core.testing.SyntheticRom
import io.github.legendaryredfox.foxhg.core.u16
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertIs

class BannerTest {
    private fun <T> ok(r: FoxResult<T>): T = assertIs<FoxResult.Ok<T>>(r).value
    private fun code(r: FoxResult<*>): FoxErrorCode? = assertIs<FoxResult.Err>(r).error?.code

    private fun banner(version: Int = 1) = ok(Banner.parse(SyntheticBanner.bytes(version)))

    private fun picture(pixel: (x: Int, y: Int) -> Int) = RgbaImage(32, 32, IntArray(32 * 32) { pixel(it % 32, it / 32) })

    @Test
    fun aTitleChangesOnlyItsLanguageAndTheChecksum() {
        val old = banner()
        val new = ok(old.withTitle(Language.FRENCH, "Pokémon\nFox"))
        assertEquals("Pokémon\nFox", new.title(Language.FRENCH))
        assertEquals("Title", new.title(Language.ENGLISH))
        val bytes = new.toBytes()
        assertEquals(Crc16.compute(bytes, 0x20, 0x820), bytes.u16(2))
        val field = 0x240 + 2 * 0x100
        for (i in bytes.indices) if (i !in 2..3 && i !in field until field + 0x100) assertEquals(old.toBytes()[i], bytes[i], "byte $i")
        assertContentEquals(old.toBytes(), ok(new.withTitle(Language.FRENCH, "Title")).toBytes(), "and back")
    }

    @Test
    fun aShorterTitleLeavesNothingOfTheOldOne() {
        val new = ok(ok(banner().withTitle(Language.ENGLISH, "A long title")).withTitle(Language.ENGLISH, "A"))
        assertEquals("A", new.title(Language.ENGLISH))
        assertContentEquals(ByteArray(254), new.toBytes().copyOfRange(0x342, 0x440))
    }

    @Test
    fun titlesThatDoNotFitAreRefused() {
        val b = banner()
        assertEquals("x".repeat(127), ok(b.withTitle(Language.ENGLISH, "x".repeat(127))).title(Language.ENGLISH))
        assertEquals(FoxErrorCode.BANNER_TITLE_LONG, code(b.withTitle(Language.ENGLISH, "x".repeat(128))))
        assertEquals(FoxErrorCode.BANNER_TITLE_LINES, code(b.withTitle(Language.ENGLISH, "1\n2\n3\n4")))
        assertEquals(FoxErrorCode.BANNER_TITLE_CHARACTER, code(b.withTitle(Language.ENGLISH, "fox \uD83E\uDD8A")))
        assertEquals(FoxErrorCode.BANNER_TITLE_CHARACTER, code(b.withTitle(Language.ENGLISH, "a\tb")))
    }

    @Test
    fun everyVersionHasItsLanguagesAndChecksums() {
        assertEquals(6, banner(1).languages.size)
        assertEquals(Language.CHINESE, banner(2).languages.last())
        val korean = ok(banner(3).withTitle(Language.KOREAN, "포켓몬"))
        assertEquals("포켓몬", korean.title(Language.KOREAN))
        val bytes = korean.toBytes()
        assertEquals(0xA40, bytes.size)
        assertEquals(listOf(0x820, 0x920, 0xA20).map { Crc16.compute(bytes, 0x20, it) }, listOf(2, 4, 6).map { bytes.u16(it) })
        assertIs<FoxResult.Err>(banner(1).withTitle(Language.KOREAN, "x"))
    }

    @Test
    fun anIconIsStoredAndReadBack() {
        val red = 0xFFFF0000.toInt(); val blue = 0xFF0000FF.toInt()
        val image = picture { x, y -> if (x == y) 0 else if (x > y) red else blue }
        val new = ok(banner().withIcon(image))
        assertEquals(image, new.icon())
        val bytes = new.toBytes()
        assertEquals(Crc16.compute(bytes, 0x20, 0x820), bytes.u16(2))
        // the first row of the first tile: transparent, then red (colour 1), low half byte first
        assertEquals(listOf(0x10, 0x11, 0x11, 0x11), (0x20..0x23).map { bytes[it].toInt() and 0xFF })
        assertEquals(0x001F, bytes.u16(0x222), "red is in the low bits")
        assertContentEquals(bytes, ok(new.withIcon(new.icon())).toBytes(), "the same picture changes nothing")
    }

    @Test
    fun iconsThatDoNotFitAreRefused() {
        val b = banner()
        fun shades(n: Int) = picture { x, y -> val s = ((y * 32 + x) % n) * 8; (0xFF shl 24) or (s shl 16) }
        assertEquals(15, ok(b.withIcon(shades(15))).icon().opaqueColors)
        assertEquals(FoxErrorCode.BANNER_ICON_COLORS, code(b.withIcon(shades(16))))
        assertEquals(FoxErrorCode.BANNER_ICON_SIZE, code(b.withIcon(RgbaImage(16, 32, IntArray(512)))))
        // colours that become the same on the DS count once
        val close = picture { x, _ -> (0xFF shl 24) or (0x80 + x % 2) }
        assertEquals(1, ok(b.withIcon(close)).icon().opaqueColors)
    }

    @Test
    fun damagedAndMissingBannersAreErrors() {
        assertEquals(FoxErrorCode.BANNER_VERSION, code(Banner.parse(ByteArray(0x840))))
        assertIs<FoxResult.Err>(Banner.parse(SyntheticBanner.bytes().copyOf(0x800)))
        assertIs<FoxResult.Err>(Banner.parse(ByteArray(0)))
        val plain = SyntheticRom.build(listOf("one" to ByteArray(4)))
        assertEquals(FoxErrorCode.BANNER_NONE, code(Banner.of(ok(NdsRom.open(ByteArrayRomSource(plain))))))
    }

    @Test
    fun aBuildWritesTheBannerAndNothingElse() {
        val rom = SyntheticBanner.into(SyntheticRom.build(listOf("one" to ByteArray(100) { 1 })))
        val source = ByteArrayRomSource(rom)
        val new = ok(banner().withTitle(Language.ENGLISH, "Fox"))
        val sink = ByteArrayRomSink()
        ok(NdsBuilder.build(ok(NdsRom.open(source)), source, RomEdits(banner = new), sink))
        val expected = rom.copyOf().also { new.toBytes().copyInto(it, SyntheticBanner.OFFSET) }
        assertContentEquals(expected, sink.bytes)
        assertIs<FoxResult.Err>(NdsBuilder.build(ok(NdsRom.open(source)), source, RomEdits(banner = banner(3)), ByteArrayRomSink()), "a bigger version does not fit")
    }
}
