package io.github.legendaryredfox.foxhg.core.graphics

import io.github.legendaryredfox.foxhg.core.FoxErrorCode
import io.github.legendaryredfox.foxhg.core.FoxResult
import io.github.legendaryredfox.foxhg.core.TestRoms
import io.github.legendaryredfox.foxhg.core.nds.FileRomSource
import io.github.legendaryredfox.foxhg.core.project.RomProject
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/** The pictures of the sea, the flowers and the like on a real ROM. Skips when there is none. */
class GroundPicturesRealRomTest {
    private fun withProject(block: (RomProject, GroundPictures) -> Unit) {
        val rom = TestRoms.heartGoldEnglish
        if (!Files.exists(rom)) return println("SKIPPED: no ROM at ${rom.toAbsolutePath()}")
        FileRomSource(rom).use { source ->
            val project = (RomProject.open(source) as FoxResult.Ok).value
            block(project, load(project))
        }
    }

    private fun load(project: RomProject) = (GroundPictures.load(project, (TextureFiles.load(project, TextureArchive.TILESETS) as FoxResult.Ok).value) as FoxResult.Ok).value

    @Test
    fun everyTextureIsSeenInTheColoursOfItsTilesets() = withProject { _, ground ->
        assertEquals(listOf("sea_on", "swave_p", "swave_un", "sea_rock", "sea_rock_m", "flower01", "flower02", "dsea_on", "r_sea_rock"), ground.names)
        for (i in ground.names.indices) {
            val tilesets = ground.tilesetsWith(i)
            val count = ground.pictures(i)!!.textureCount
            println("ground: ${ground.names[i]} $count pictures, steps ${ground.steps(i)}, ${tilesets.size} tilesets")
            assertTrue(tilesets.isNotEmpty() && ground.steps(i).all { (picture, _) -> picture in 0 until count }, ground.names[i])
            for (tileset in tilesets) for (picture in 0 until count) assertNotNull(ground.image(i, picture, tileset), "${ground.names[i]} $picture in $tileset")
        }
    }

    @Test
    fun theSamePictureAgainChangesNothing() = withProject { _, ground ->
        for (i in ground.names.indices) for (picture in 0 until ground.pictures(i)!!.textureCount) {
            val tileset = ground.tilesetsWith(i).first()
            val before = ground.image(i, picture, tileset)!!
            assertTrue(ground.replace(i, picture, tileset, before) is FoxResult.Ok)
            assertContentEquals(before.argb, ground.image(i, picture, tileset)!!.argb, "${ground.names[i]} $picture")
        }
    }

    @Test
    fun aPictureIsReplacedAloneAndRevertedExactly() = withProject { project, ground ->
        val path = project.layout.groundTextureFrames
        val original = project.read(path)!!
        val flower = ground.names.indexOf("flower01")
        val tileset = ground.tilesetsWith(flower).first()
        val others = (0..2).map { ground.image(flower, it, tileset)!!.argb }
        val turned = ground.image(flower, 1, tileset)!!.let { RgbaImage(it.width, it.height, it.argb.reversedArray()) }
        val done = ground.replace(flower, 1, tileset, turned)
        assertTrue(done is FoxResult.Ok)
        assertEquals(done.value.pictureColors, done.value.usedColors, "its colours are all in the palette")
        assertTrue(ground.isEdited(flower) && !ground.isEdited(0))

        val again = load(project)
        assertEquals(setOf(path), project.editedPaths, "the tileset stays as it is")
        assertContentEquals(others[0], again.image(flower, 0, tileset)!!.argb)
        assertContentEquals(turned.argb, again.image(flower, 1, tileset)!!.argb)
        assertContentEquals(others[2], again.image(flower, 2, tileset)!!.argb)

        val small = ground.replace(flower, 1, tileset, RgbaImage(8, 8, IntArray(64)))
        assertEquals(FoxErrorCode.TEXTURE_SIZE, (small as FoxResult.Err).error?.code)

        assertTrue(ground.revert(flower) is FoxResult.Ok)
        assertFalse(ground.isEdited(flower))
        assertContentEquals(original, project.read(path)!!)
    }
}
