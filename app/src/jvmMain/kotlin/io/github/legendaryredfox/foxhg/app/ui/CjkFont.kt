package io.github.legendaryredfox.foxhg.app.ui

import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.platform.Font
import org.jetbrains.skia.FontMgr
import org.jetbrains.skia.FontStyle

/**
 * Chinese, Japanese and Korean text on a system with no font for it, such as a fresh Linux install with only DejaVu: the interface in
 * Chinese and the kana and Hangul of the game's character map would show as boxes. The app carries a cut-down Noto Sans CJK
 * (scripts/gen-fallback-font.py) for that case and leaves the text alone where the system has fonts of its own.
 */
internal object CjkFont {
    const val RESOURCE = "fonts/foxhg-cjk.otf"

    /** One character of each script: a Han character, a Hiragana and a Hangul syllable. */
    private val SAMPLES = listOf('中', 'あ', '한')

    val bytes: ByteArray by lazy {
        checkNotNull(CjkFont::class.java.classLoader.getResourceAsStream(RESOURCE)) { "missing $RESOURCE" }.use { it.readBytes() }
    }

    fun systemHasFonts(): Boolean = SAMPLES.all { FontMgr.default.matchFamilyStyleCharacter(null, FontStyle.NORMAL, null, it.code) != null }

    /**
     * Makes the bundled font known to [resolver] when the system lacks one. Resolving a family registers its font with Skia, which then
     * asks the registered fonts for every character that the font of a text does not have, so no text style has to name it.
     */
    fun register(resolver: FontFamily.Resolver, systemHasFonts: Boolean = systemHasFonts()) {
        if (!systemHasFonts) resolver.resolve(FontFamily(Font("foxhg-cjk", bytes)))
    }
}
