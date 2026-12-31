package io.github.legendaryredfox.foxhg.core.emulator

import io.github.legendaryredfox.foxhg.core.FoxResult
import io.github.legendaryredfox.foxhg.core.data.mapheader.MapHeaderTable
import io.github.legendaryredfox.foxhg.core.emulator.EmulatorSupport.available
import io.github.legendaryredfox.foxhg.core.graphics.RgbaImage
import io.github.legendaryredfox.foxhg.core.graphics.TextureArchive
import io.github.legendaryredfox.foxhg.core.graphics.TextureFiles
import java.awt.image.BufferedImage
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertTrue

/** The textures of the ground of the shop the player stands in painted magenta. */
class EditedTextureInGameEmulatorTest {
    @Test
    fun theGameDrawsAReplacedTexture() = PaintedShop.check(TextureArchive.TILESETS, "texture-magenta.png", 5000)
}

/** The same for the shelves and other furniture: the game takes their textures from the building sets. */
class EditedBuildingTextureInGameEmulatorTest {
    @Test
    fun theGameDrawsAReplacedBuildingTexture() = PaintedShop.check(TextureArchive.BUILDINGS, "building-texture-magenta.png", 1000)
}

/**
 * Paints all textures of an archive that Cherrygrove City uses magenta, starts the game inside its shop and counts the magenta pixels (the picture
 * is in build/emulator-shots). In the vanilla game one pixel of the same view counts as magenta.
 */
private object PaintedShop {
    private fun magenta(picture: BufferedImage): Int = (0 until minOf(192, picture.height)).sumOf { y ->
        (0 until picture.width).count { x -> picture.getRGB(x, y).let { c -> (c shr 16 and 0xFF) > 120 && (c and 0xFF) > 100 && (c shr 8 and 0xFF) < 60 } }
    }

    fun check(archive: TextureArchive, shot: String, atLeast: Int) {
        if (!available() || !EmulatorSaves.available("cherrygrove")) return
        val work = Files.createTempDirectory("foxhg-texture")
        try {
            var painted = 0
            val rom = MartInGame.build(work, "texture.nds") { project ->
                val headers = (MapHeaderTable.load(project) as FoxResult.Ok).value
                val town = headers.indices.filter { project.names!!.locations.getOrNull(headers[it].locationName) == "Cherrygrove City" }.toSet()
                val files = (TextureFiles.load(project, archive) as FoxResult.Ok).value
                for (set in (0 until files.count).filter { files.headersOf(it).any(town::contains) }) {
                    val file = files.textures(set) ?: continue
                    for (t in file.names.indices.filter { !file.info(it).hasAlpha }) {
                        val info = file.info(t)
                        val r = files.replace(set, t, files.paletteOf(set, t), RgbaImage(info.width, info.height, IntArray(info.width * info.height) { MAGENTA }), keepPalette = false)
                        check(r is FoxResult.Ok) { r.toString() }
                        painted++
                    }
                }
            }
            assertTrue(painted > 5, "$painted textures painted")
            val saves = work.resolve("saves")
            EmulatorSaves.install("cherrygrove", rom, saves)
            val seen = EmulatorDriver(rom, saves).use { emu ->
                emu.run("s1500,START,s200,A*3,s400,A,s500,B,s60")
                Files.createDirectories(MartInGame.shotDir)
                emu.savePicture(MartInGame.shotDir.resolve(shot))
                magenta(emu.screenshot()!!)
            }
            assertTrue(seen > atLeast, "$seen magenta pixels")
        } finally {
            work.toFile().deleteRecursively()
        }
    }

    private const val MAGENTA = 0xFFFF00FF.toInt()
}
