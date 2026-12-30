package io.github.legendaryredfox.foxhg.app

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import io.github.legendaryredfox.foxhg.core.FoxResult
import io.github.legendaryredfox.foxhg.core.nds.Banner
import java.awt.image.BufferedImage
import java.nio.file.Files
import javax.imageio.ImageIO
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The title and icon of the DS menu: typing a title, one for all languages, the icon as a PNG, undo and revert. Skips without the ROM. */
@OptIn(ExperimentalTestApi::class)
class BannerEditorUiEndToEndTest {
    @Test
    fun editTheTitlesAndTheIcon() = withHeartGoldApp { model, project ->
        fun banner() = (project.readBanner() as FoxResult.Ok).value
        val original = banner()
        var now = 0L
        project.clock = { now }
        open("Title and icon")
        onNodeWithTag("banner-icon").assertIsDisplayed()
        onNodeWithTag("revert-banner").performScrollTo().assertIsNotEnabled()

        onNodeWithTag("title:English").performScrollTo().performTextReplacement("Fox Gold\nA fan")
        waitForIdle()
        assertEquals("Fox Gold\nA fan", banner().title(Banner.Language.ENGLISH))
        assertEquals(original.title(Banner.Language.FRENCH), banner().title(Banner.Language.FRENCH))

        // a title that does not fit stays in the box with the reason and does not reach the project
        onNodeWithTag("title:French").performScrollTo().performTextReplacement("1\n2\n3\n4")
        waitForIdle()
        onNodeWithText("The title has 4 lines, the most is 3").assertIsDisplayed()
        assertEquals(original.title(Banner.Language.FRENCH), banner().title(Banner.Language.FRENCH))

        onNodeWithTag("copy-title").performScrollTo().performClick()
        waitForIdle()
        for (language in banner().languages) assertEquals("Fox Gold\nA fan", banner().title(language))
        onNodeWithText("The title has 4 lines, the most is 3").assertDoesNotExist()

        val file = tempFile("foxhg-icon", ".png")
        try {
            withChoosers(file = { _, _, _ -> file }) {
                onNodeWithTag("export-icon").performScrollTo().performClick()
                waitForIdle()
                assertNull(model.error)
                val exported = ImageIO.read(file.toFile())
                assertEquals(32 to 32, exported.width to exported.height)
                assertTrue(exported.getRGB(0, 0, 32, 32, null, 0, 32).contentEquals(original.icon().argb), "the PNG is the icon with its transparency")

                // the exported file with one pixel changed comes back
                exported.setRGB(0, 0, 0xFFFFFFFF.toInt())
                ImageIO.write(exported, "png", file.toFile())
                onNodeWithTag("import-icon").performClick()
                waitForIdle()
                assertNull(model.error)
                assertEquals(0xFFFFFFFF.toInt(), banner().icon().argb[0])
                assertTrue(banner().icon().argb.drop(1) == original.icon().argb.drop(1))

                // a picture of another size and a file that is no picture are refused
                val kept = banner().icon()
                ImageIO.write(BufferedImage(64, 64, BufferedImage.TYPE_INT_ARGB), "png", file.toFile())
                onNodeWithTag("import-icon").performClick()
                waitForIdle()
                assertEquals("The icon must be 32x32 pixels, this picture is 64x64", model.error)
                Files.write(file, ByteArray(100) { 7 })
                onNodeWithTag("import-icon").performClick()
                waitForIdle()
                assertTrue(assertNotNull(model.error).contains("is not a picture"))
                assertEquals(kept, banner().icon())
            }
        } finally {
            Files.deleteIfExists(file)
        }

        now += 10_000 // a step of its own, not merged with the last change
        onNodeWithTag("revert-banner").performScrollTo().performClick()
        waitForIdle()
        assertNull(project.editedBanner)
        assertEquals(original.icon(), banner().icon())
        runOnIdle { model.undo() }
        waitForIdle()
        assertEquals("Fox Gold\nA fan", banner().title(Banner.Language.ENGLISH), "the revert can be undone")
    }
}
