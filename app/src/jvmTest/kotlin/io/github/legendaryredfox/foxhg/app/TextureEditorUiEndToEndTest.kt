package io.github.legendaryredfox.foxhg.app

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import io.github.legendaryredfox.foxhg.core.FoxResult
import io.github.legendaryredfox.foxhg.core.graphics.GroundPictures
import io.github.legendaryredfox.foxhg.core.graphics.TextureArchive
import io.github.legendaryredfox.foxhg.core.graphics.TextureFiles
import java.awt.image.BufferedImage
import java.nio.file.Files
import javax.imageio.ImageIO
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The Textures editor: a texture goes out as a PNG and comes back changed, for a tileset and a building. Skips without the ROM. */
@OptIn(ExperimentalTestApi::class)
class TextureEditorUiEndToEndTest {
    @Test
    fun aTextureIsExportedReplacedAndReverted() = withHeartGoldApp { model, project ->
        fun files(archive: TextureArchive) = (TextureFiles.load(project, archive) as FoxResult.Ok).value
        fun picture(archive: TextureArchive, name: String): IntArray {
            val files = files(archive)
            val t = files.textures(0)!!.names.indexOf(name)
            return files.textures(0)!!.image(t, files.paletteOf(0, t))!!.argb
        }
        open("Textures")
        onNodeWithTag("texture-picture").assertIsDisplayed()
        onNodeWithTag("revert-textures").performScrollTo().assertIsNotEnabled()
        onNodeWithTag("texture:grass02").performScrollTo().performClick()
        waitForIdle()

        val png = tempFile("foxhg-texture", ".png")
        try {
            withChoosers(file = { _, _, _ -> png }) {
                val original = picture(TextureArchive.TILESETS, "grass02")
                onNodeWithTag("export-texture").performScrollTo().performClick()
                waitForIdle()
                assertNull(model.error)
                val exported = ImageIO.read(png.toFile())
                assertEquals(16 to 16, exported.width to exported.height)
                assertContentEquals(original, exported.getRGB(0, 0, 16, 16, null, 0, 16))

                // magenta is in no palette of the tileset: the texture takes it over
                val magenta = BufferedImage(16, 16, BufferedImage.TYPE_INT_RGB).also { p -> for (y in 0 until 16) for (x in 0 until 16) p.setRGB(x, y, 0xFF00FF) }
                ImageIO.write(magenta, "png", png.toFile())
                onNodeWithTag("chip:Keep the palette").performScrollTo().assertIsOff()
                onNodeWithTag("replace-texture").performScrollTo().performClick()
                waitForIdle()
                assertNull(model.error)
                assertEquals("Replaced grass02", model.status)
                assertTrue(picture(TextureArchive.TILESETS, "grass02").all { it == 0xFFFF00FF.toInt() })
                assertEquals(setOf(project.layout.mapTextures), project.editedPaths)

                // a picture of another size and a file that is no picture are refused
                ImageIO.write(BufferedImage(64, 32, BufferedImage.TYPE_INT_RGB), "png", png.toFile())
                onNodeWithTag("replace-texture").performClick()
                waitForIdle()
                assertEquals("The texture is 16x16 pixels, this picture is 64x32", model.error)
                Files.write(png, ByteArray(50) { 9 })
                onNodeWithTag("replace-texture").performClick()
                waitForIdle()
                assertTrue(model.error!!.contains("is not a picture"))

                onNodeWithTag("revert-textures").performScrollTo().performClick()
                waitForIdle()
                assertContentEquals(original, picture(TextureArchive.TILESETS, "grass02"))
                assertTrue(project.editedPaths.isEmpty())
            }
        } finally {
            Files.deleteIfExists(png)
        }

        onNodeWithTag("chip:Building models").performClick()
        waitForIdle()
        onNodeWithTag("chip:Building models").assertIsOn()
        val building = files(TextureArchive.BUILDINGS).textures(0)!!.names.last()
        onNodeWithTag("texture:$building").performScrollTo().performClick()
        waitForIdle()
        onNodeWithTag("texture-picture").performScrollTo().assertIsDisplayed()
    }

    @Test
    fun aPictureOfTheMovingSeaIsExportedReplacedAndReverted() = withHeartGoldApp { model, project ->
        fun ground() = (GroundPictures.load(project, (TextureFiles.load(project, TextureArchive.TILESETS) as FoxResult.Ok).value) as FoxResult.Ok).value
        open("Textures")
        onNodeWithTag("chip:Animated ground").performClick()
        waitForIdle()
        onNodeWithTag("chip:Animated ground").assertIsOn()
        onNodeWithTag("revert-ground").performScrollTo().assertIsNotEnabled()
        onNodeWithTag("ground-picture:3").performScrollTo().performClick()
        waitForIdle()
        val tileset = ground().tilesetsWith(0).first()
        val png = tempFile("foxhg-ground", ".png")
        try {
            withChoosers(file = { _, _, _ -> png }) {
                val original = ground().image(0, 2, tileset)!!
                onNodeWithTag("export-texture").performScrollTo().performClick()
                waitForIdle()
                assertNull(model.error)
                val exported = ImageIO.read(png.toFile())
                assertContentEquals(original.argb, exported.getRGB(0, 0, 32, 32, null, 0, 32))

                val turned = BufferedImage(32, 32, BufferedImage.TYPE_INT_ARGB).also { it.setRGB(0, 0, 32, 32, original.argb.reversedArray(), 0, 32) }
                ImageIO.write(turned, "png", png.toFile())
                onNodeWithTag("replace-texture").performScrollTo().performClick()
                waitForIdle()
                assertNull(model.error)
                assertEquals("Replaced sea_on 3", model.status)
                assertContentEquals(original.argb.reversedArray(), ground().image(0, 2, tileset)!!.argb)
                assertEquals(setOf(project.layout.groundTextureFrames), project.editedPaths)

                onNodeWithTag("revert-ground").performScrollTo().performClick()
                waitForIdle()
                assertTrue(project.editedPaths.isEmpty())
                onNodeWithTag("revert-ground").assertIsNotEnabled()
            }
        } finally {
            Files.deleteIfExists(png)
        }
        onNodeWithTag("chip:Map tilesets").performClick()
        waitForIdle()
        onNodeWithTag("texture-picture").performScrollTo().assertIsDisplayed()
    }
}
