package io.github.legendaryredfox.foxhg.core.data

import io.github.legendaryredfox.foxhg.core.FoxErrorCode
import io.github.legendaryredfox.foxhg.core.FoxResult
import io.github.legendaryredfox.foxhg.core.TestRoms
import io.github.legendaryredfox.foxhg.core.graphics.ColorReduction
import io.github.legendaryredfox.foxhg.core.graphics.Nclr
import io.github.legendaryredfox.foxhg.core.graphics.Nsbtx
import io.github.legendaryredfox.foxhg.core.graphics.RgbaImage
import io.github.legendaryredfox.foxhg.core.graphics.TextureArchive
import io.github.legendaryredfox.foxhg.core.graphics.TextureFiles
import io.github.legendaryredfox.foxhg.core.nds.FileRomSource
import io.github.legendaryredfox.foxhg.core.project.RomProject
import java.nio.file.Files
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Replacing textures in the files of the real ROM: [Nsbtx.replace] and [TextureFiles]. */
class TextureFilesRealRomTest {
    private fun <T> FoxResult<T>.ok(): T = when (this) {
        is FoxResult.Ok -> value
        is FoxResult.Err -> error(message)
    }

    private fun withProject(block: (RomProject) -> Unit) {
        val rom = TestRoms.heartGoldEnglish
        if (!Files.exists(rom)) return println("SKIPPED: no ROM at $rom")
        FileRomSource(rom).use { block(RomProject.open(it).ok()) }
    }

    private fun mirrored(i: RgbaImage) = RgbaImage(i.width, i.height, IntArray(i.argb.size) { i.argb[it / i.width * i.width + i.width - 1 - it % i.width] })

    /** Every picture of [file] as it is drawn, by texture. */
    private fun pictures(files: TextureFiles, index: Int, file: Nsbtx) = file.names.indices.map { file.image(it, files.paletteOf(index, it))!!.argb }

    @Test
    fun everyTextureOfTheRomCanBeReplacedAndPutBack() = withProject { project ->
        for (archive in TextureArchive.entries) {
            val files = TextureFiles.load(project, archive).ok()
            var textures = 0
            for (index in 0 until files.count) {
                val file = files.textures(index) ?: continue
                val before = pictures(files, index, file)
                for (t in file.names.indices) {
                    val palette = files.paletteOf(index, t)
                    val image = file.image(t, palette)!!
                    val where = "$archive $index ${file.names[t]}"
                    val same = file.replace(t, palette, image, keepPalette = false).ok()
                    assertFalse(same.paletteChanged, where)
                    val flipped = file.replace(t, palette, mirrored(image), keepPalette = false).ok()
                    assertFalse(flipped.paletteChanged, "$where: the same colours need no new palette")
                    assertEquals(same.bytes.size, flipped.bytes.size, where)
                    val reread = Nsbtx.parse(flipped.bytes).ok()
                    assertContentEquals(mirrored(image).argb, reread.image(t, palette)!!.argb, where)
                    val shared = file.sharedWith(t)
                    for (other in file.names.indices) if (other != t && other !in shared) {
                        assertContentEquals(before[other], reread.image(other, files.paletteOf(index, other))!!.argb, "$where changed ${file.names[other]}")
                    }
                    textures++
                }
            }
            println("TEXTURES $archive: $textures in ${files.count} files")
            assertTrue(textures > 1000)
        }
        assertTrue(project.editedPaths.isEmpty())
    }

    @Test
    fun aPictureWithNewColoursChangesThePaletteAndOnlyTheTexturesThatUseIt() = withProject { project ->
        val random = Random(3)
        for (archive in TextureArchive.entries) {
            val files = TextureFiles.load(project, archive).ok()
            for (index in 0 until files.count step 9) {
                val file = files.textures(index) ?: continue
                val before = pictures(files, index, file)
                for (t in file.names.indices) {
                    val info = file.info(t)
                    val palette = files.paletteOf(index, t)
                    val where = "$archive $index ${info.name} format ${info.format}"
                    // As many random colours as the palette has room for: they must all come out exactly.
                    val room = minOf(info.colors, file.paletteSize(palette)) - if (info.hasTransparentColor) 1 else 0
                    val colors = List(room) { Nclr.rgb555(random.nextInt(0x8000)) }
                    val picture = RgbaImage(info.width, info.height, IntArray(info.width * info.height) { colors[it % colors.size] })
                    val replaced = file.replace(t, palette, picture, keepPalette = false).ok()
                    val reread = Nsbtx.parse(replaced.bytes).ok()
                    assertContentEquals(picture.argb, reread.image(t, palette)!!.argb, where)
                    val touched = file.sharedWith(t) + files.paletteUsers(index, t, palette)
                    for (other in file.names.indices) if (other != t && other !in touched) {
                        assertContentEquals(before[other], reread.image(other, files.paletteOf(index, other))!!.argb, "$where changed ${file.names[other]}")
                    }

                    // With the palette kept, every pixel is one of the colours it had and no other texture changes.
                    val kept = file.replace(t, palette, picture, keepPalette = true).ok()
                    assertFalse(kept.paletteChanged)
                    val again = Nsbtx.parse(kept.bytes).ok()
                    for (other in file.names.indices) if (other != t && other !in file.sharedWith(t)) {
                        assertContentEquals(before[other], again.image(other, files.paletteOf(index, other))!!.argb, "$where changed ${file.names[other]}")
                    }
                }
            }
        }
    }

    @Test
    fun aFileIsWrittenToTheProjectAndReverted() = withProject { project ->
        val files = TextureFiles.load(project, TextureArchive.TILESETS).ok()
        assertTrue(files.headersOf(0).isNotEmpty())
        val file = files.textures(0)!!
        val t = file.names.indexOf("grass02")
        val palette = files.paletteOf(0, t)
        val info = file.info(t)
        // More colours than fit: they are reduced, and the result stays close to the picture.
        val gradient = RgbaImage(info.width, info.height, IntArray(info.width * info.height) { i -> 0xFF shl 24 or ((i % info.width) * 255 / info.width shl 16) or ((i / info.width) * 255 / info.height shl 8) })
        val replaced = files.replace(0, t, palette, gradient, keepPalette = false).ok()
        assertTrue(replaced.pictureColors > replaced.usedColors && replaced.usedColors > 1, "${replaced.pictureColors} to ${replaced.usedColors}")
        assertTrue(files.isEdited(0) && !files.isEdited(1))
        assertEquals(setOf(project.layout.mapTextures), project.editedPaths)
        val stored = TextureFiles.load(project, TextureArchive.TILESETS).ok().textures(0)!!.image(t, palette)!!
        val error = stored.argb.indices.map { i -> listOf(16, 8).sumOf { s -> kotlin.math.abs((stored.argb[i] shr s and 0xFF) - (gradient.argb[i] shr s and 0xFF)) } }.average()
        assertTrue(error < 110, "average error $error")

        val wrongSize = files.replace(0, t, palette, RgbaImage(8, 8, IntArray(64)), false) as FoxResult.Err
        assertEquals(FoxErrorCode.TEXTURE_SIZE, wrongSize.error?.code)
        val opaque = file.names.indices.first { file.info(it).let { i -> i.format in 2..4 && !i.hasTransparentColor } }
        val clear = file.info(opaque).let { RgbaImage(it.width, it.height, IntArray(it.width * it.height)) }
        assertEquals(FoxErrorCode.TEXTURE_TRANSPARENT, (files.replace(0, opaque, files.paletteOf(0, opaque), clear, false) as FoxResult.Err).error?.code)

        files.revert(0).ok()
        assertFalse(files.isEdited(0))
        assertTrue(project.editedPaths.isEmpty(), "the archive is the ROM's again")
    }

    @Test
    fun coloursAreReducedToThoseThatStandForThem() {
        val white = 0x7FFF
        assertEquals(listOf(0, 31, white), ColorReduction.reduce(mapOf(white to 5, 0 to 9, 31 to 1), 3))
        // two groups of near colours give one colour each
        val two = ColorReduction.reduce(mapOf(0 to 10, 1 to 10, 2 to 10, 29 to 10, 30 to 10, 31 to 10), 2)
        assertEquals(setOf(1, 30), two.toSet())
        assertEquals(1, ColorReduction.nearest(28, listOf(1, 30)))
        for (c in 0 until 0x8000) assertEquals(c, Nclr.to555(Nclr.rgb555(c)))
    }
}
