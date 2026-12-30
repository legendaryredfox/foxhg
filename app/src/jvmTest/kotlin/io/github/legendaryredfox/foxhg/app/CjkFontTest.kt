package io.github.legendaryredfox.foxhg.app

import androidx.compose.material3.Text
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.use
import io.github.legendaryredfox.foxhg.app.ui.CjkFont
import io.github.legendaryredfox.foxhg.app.ui.FoxTheme
import io.github.legendaryredfox.foxhg.core.text.Charmap
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.TimeUnit
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import org.jetbrains.skia.Data
import org.jetbrains.skia.FontMgr

/** The font for systems that have none for Chinese, Japanese and Korean. */
class CjkFontTest {
    private val typeface = checkNotNull(FontMgr.default.makeFromData(Data.makeFromBytes(CjkFont.bytes)))

    /** From the CJK radicals on, plus the conjoining jamo of the character map: what a Latin font such as DejaVu does not have. */
    private fun missing(text: String): String = text.filter { (it.code >= 0x2E80 || it.code in 0x1100..0x11FF) && typeface.getUTF32Glyph(it.code) == 0.toShort() }.toSet().joinToString("")

    @Test
    fun theBundledFontHasEveryWideCharacterOfTheStrings() {
        val files = Files.walk(Path.of("src/jvmMain/composeResources")).use { all -> all.filter { it.toString().endsWith(".xml") }.toList() }
        assertEquals(4, files.size)
        for (file in files) assertEquals("", missing(Files.readString(file)), "$file: run scripts/gen-fallback-font.py again")
    }

    @Test
    fun theBundledFontHasEveryWideCharacterOfTheGame() {
        assertEquals("", missing(Charmap.HGSS.decode(IntArray(0x10000) { it })), "run scripts/gen-fallback-font.py again")
    }

    /** The folder of DejaVu, the only font of a fresh install of Debian or Ubuntu; it has no Chinese, Japanese or Korean character. */
    private fun dejaVu(): Path? = Path.of("/usr/share/fonts").takeIf { Files.isDirectory(it) }
        ?.let { root -> Files.walk(root).use { all -> all.filter { it.endsWith("DejaVuSans.ttf") }.findFirst().orElse(null)?.parent } }

    /** Another JVM, because Skia reads the fonts of the system once: there fontconfig knows DejaVu alone. */
    @Test
    fun chineseJapaneseAndKoreanShowWithoutASystemFontForThem() {
        val fonts = dejaVu() ?: return println("SKIPPED: needs fontconfig and the DejaVu fonts")
        val dir = Files.createTempDirectory("foxhg-fonts")
        try {
            val config = dir.resolve("fonts.conf")
            Files.writeString(config, """<?xml version="1.0"?><fontconfig><dir>$fonts</dir><cachedir>$dir/cache</cachedir></fontconfig>""")
            val java = Path.of(System.getProperty("java.home"), "bin", "java").toString()
            val process = ProcessBuilder(java, "--enable-native-access=ALL-UNNAMED", "-Djava.awt.headless=true", "-cp", System.getProperty("java.class.path"), "io.github.legendaryredfox.foxhg.app.CjkFontTestKt")
                .redirectErrorStream(true).also { it.environment()["FONTCONFIG_FILE"] = config.toString() }.redirectOutput(dir.resolve("out").toFile()).start()
            val ended = process.waitFor(60, TimeUnit.SECONDS)
            if (!ended) process.destroyForcibly()
            val output = Files.readString(dir.resolve("out"))
            assertTrue(ended && process.exitValue() == 0, output)
            assertTrue("system fonts: false" in output, output)
            assertTrue("distinct pictures: 6" in output, output)
        } finally {
            dir.toFile().deleteRecursively()
        }
    }
}

/** Draws two characters of each script, each on its own; characters that no font has all give the same box. */
fun main() {
    println("system fonts: ${CjkFont.systemHasFonts()}")
    val pictures = "中文あい한글".map { char ->
        ImageComposeScene(40, 40) { FoxTheme(dark = false) { Text(char.toString()) } }.use { it.render().encodeToData()!!.bytes.toList() }
    }
    println("distinct pictures: ${pictures.toSet().size}")
}
