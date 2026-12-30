package io.github.legendaryredfox.foxhg.core.nds

import io.github.legendaryredfox.foxhg.core.FoxErrorCode
import io.github.legendaryredfox.foxhg.core.FoxResult
import io.github.legendaryredfox.foxhg.core.foxErr
import io.github.legendaryredfox.foxhg.core.graphics.Nclr
import io.github.legendaryredfox.foxhg.core.graphics.RgbaImage
import io.github.legendaryredfox.foxhg.core.putU16
import io.github.legendaryredfox.foxhg.core.u16

/**
 * The banner of a ROM: the icon and the titles the DS menu (and flash card menus) show for the game (GBATEK, "DS Cartridge
 * Icon/Title"). Layout: u16 version, u16 checksums, the icon at 0x20 (32x32 pixels, 4 bits each, 8x8 tiles), its 16 colours at
 * 0x220 (the first is transparent), then one title of 128 UTF-16 units for each language from 0x240.
 *
 * Instances do not change; [withTitle] and [withIcon] return a new banner with its checksums computed again.
 */
class Banner private constructor(private val data: ByteArray) {
    val version: Int get() = data.u16(0)

    /** The languages this version has a title for, in the order they are stored. */
    val languages: List<Language> get() = Language.entries.take(titleCount(version))

    enum class Language(val label: String) {
        JAPANESE("Japanese"), ENGLISH("English"), FRENCH("French"), GERMAN("German"), ITALIAN("Italian"), SPANISH("Spanish"), CHINESE("Chinese"), KOREAN("Korean"),
    }

    fun toBytes(): ByteArray = data.copyOf()

    /** The title in [language], lines split by `\n`; empty when this version has none for it. */
    fun title(language: Language): String {
        if (language !in languages) return ""
        val at = titleOffset(language)
        val text = StringBuilder()
        for (i in 0 until TITLE_UNITS) {
            val unit = data.u16(at + i * 2)
            if (unit == 0) break
            text.append(unit.toChar())
        }
        return text.toString()
    }

    fun withTitle(language: Language, text: String): FoxResult<Banner> {
        if (language !in languages) return FoxResult.Err("Banner version $version has no title for $language")
        if (text.length > MAX_TITLE_LENGTH) return foxErr(FoxErrorCode.BANNER_TITLE_LONG, text.length, MAX_TITLE_LENGTH)
        val lines = text.count { it == '\n' } + 1
        if (lines > MAX_TITLE_LINES) return foxErr(FoxErrorCode.BANNER_TITLE_LINES, lines, MAX_TITLE_LINES)
        // The menu draws one glyph for each 16-bit unit, so characters outside that range (emoji) and control codes cannot show.
        val bad = text.indexOfFirst { it.isSurrogate() || (it != '\n' && it.code < 0x20) || it.code >= 0xFFFE }
        if (bad >= 0) return foxErr(FoxErrorCode.BANNER_TITLE_CHARACTER, bad + 1)
        if (text == title(language)) return FoxResult.Ok(this)
        val out = data.copyOf()
        val at = titleOffset(language)
        for (i in 0 until TITLE_UNITS) out.putU16(at + i * 2, if (i < text.length) text[i].code else 0)
        return FoxResult.Ok(sealed(out))
    }

    private fun colors(): IntArray = IntArray(COLORS) { Nclr.rgb555(data.u16(PALETTE + it * 2)) }

    /** The icon, 32x32 pixels. The first colour is transparent. */
    fun icon(): RgbaImage {
        val colors = colors()
        return RgbaImage(ICON_SIZE, ICON_SIZE, IntArray(ICON_SIZE * ICON_SIZE) { i ->
            val index = pixel(i % ICON_SIZE, i / ICON_SIZE)
            if (index == 0) 0 else colors[index]
        })
    }

    private fun pixel(x: Int, y: Int): Int = data[pixelOffset(x, y)].toInt() shr (x % 2 * 4) and 0xF

    /**
     * Replaces the icon with [image], which must be 32x32 and have at most 15 colours besides the transparent one (a pixel less
     * than half opaque). Colours are rounded to the 5 bits a channel of the DS.
     */
    fun withIcon(image: RgbaImage): FoxResult<Banner> {
        if (image.width != ICON_SIZE || image.height != ICON_SIZE) return foxErr(FoxErrorCode.BANNER_ICON_SIZE, ICON_SIZE, image.width, image.height)
        val pixels = IntArray(image.argb.size) { val c = image.argb[it]; if (c ushr 24 < 0x80) TRANSPARENT else to555(c) }
        val used = pixels.filter { it != TRANSPARENT }.distinct()
        if (used.size > COLORS - 1) return foxErr(FoxErrorCode.BANNER_ICON_COLORS, used.size, COLORS - 1)
        // Nothing to do for the same picture: the palette may hold a colour twice, and rewriting would change the bytes for no reason.
        val current = icon().argb
        if (pixels.indices.all { i -> pixels[i] == if (current[i] ushr 24 == 0) TRANSPARENT else to555(current[i]) }) return FoxResult.Ok(this)

        val out = data.copyOf()
        // The first colour is never drawn; it stays as it is.
        for (i in 1 until COLORS) out.putU16(PALETTE + i * 2, used.getOrElse(i - 1) { 0 })
        for (y in 0 until ICON_SIZE) for (x in 0 until ICON_SIZE) {
            val c = pixels[y * ICON_SIZE + x]
            val index = if (c == TRANSPARENT) 0 else used.indexOf(c) + 1
            val at = pixelOffset(x, y)
            val old = out[at].toInt() and 0xFF
            out[at] = (if (x % 2 == 0) (old and 0xF0) or index else (old and 0x0F) or (index shl 4)).toByte()
        }
        return FoxResult.Ok(sealed(out))
    }

    companion object {
        const val ICON_SIZE = 32
        const val MAX_TITLE_LINES = 3

        /** One unit less than the field, so a title always ends in a zero. */
        const val MAX_TITLE_LENGTH = 127

        private const val TITLE_UNITS = 128
        private const val COLORS = 16
        private const val BITMAP = 0x20
        private const val PALETTE = 0x220
        private const val TITLES = 0x240
        private const val TRANSPARENT = -1

        /** The version a DSi title has: eight titles, then an animated icon that DS consoles do not show. */
        private const val DSI_VERSION = 0x103

        private fun titleCount(version: Int): Int = when (version) { 1 -> 6; 2 -> 7; else -> 8 }

        private fun titleOffset(language: Language): Int = TITLES + language.ordinal * TITLE_UNITS * 2

        private fun pixelOffset(x: Int, y: Int): Int = BITMAP + (y / 8 * 4 + x / 8) * 32 + y % 8 * 4 + x % 8 / 2

        private fun to555(argb: Int): Int {
            fun channel(shift: Int) = ((argb shr shift and 0xFF) * 31 + 127) / 255
            return channel(16) or (channel(8) shl 5) or (channel(0) shl 10)
        }

        /** How many bytes a banner of [version] has, or null for a version foxhg does not know. */
        fun sizeOf(version: Int): Int? = when (version) {
            1, 2, 3 -> TITLES + titleCount(version) * TITLE_UNITS * 2
            DSI_VERSION -> 0x23C0
            else -> null
        }

        /** Writes the checksums: each covers the icon and the titles up to those its version added. */
        private fun sealed(data: ByteArray): Banner {
            val version = data.u16(0)
            for (v in 1..3) {
                if (v <= version) data.putU16(v * 2, Crc16.compute(data, BITMAP, TITLES + titleCount(v) * TITLE_UNITS * 2 - BITMAP))
            }
            return Banner(data)
        }

        fun parse(bytes: ByteArray): FoxResult<Banner> {
            if (bytes.size < 2) return FoxResult.Err("The banner is truncated")
            val size = sizeOf(bytes.u16(0)) ?: return foxErr(FoxErrorCode.BANNER_VERSION, "0x" + bytes.u16(0).toString(16))
            if (bytes.size < size) return FoxResult.Err("The banner is truncated: ${bytes.size} bytes, expected $size")
            return FoxResult.Ok(Banner(bytes.copyOf(size)))
        }

        /** The banner stored in [rom]. */
        fun of(rom: NdsRom): FoxResult<Banner> {
            val at = rom.header.bannerOffset
            if (at == 0L) return foxErr(FoxErrorCode.BANNER_NONE)
            val version = rom.readRange(at, 2)
            if (version.size < 2) return FoxResult.Err("The banner lies outside the ROM image")
            return parse(rom.readRange(at, sizeOf(version.u16(0)) ?: 2))
        }
    }
}
