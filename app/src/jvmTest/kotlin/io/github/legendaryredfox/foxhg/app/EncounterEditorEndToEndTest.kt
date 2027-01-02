package io.github.legendaryredfox.foxhg.app

import io.github.legendaryredfox.foxhg.core.FoxResult
import io.github.legendaryredfox.foxhg.core.data.encounter.EncounterData
import io.github.legendaryredfox.foxhg.core.nds.FileRomSource
import io.github.legendaryredfox.foxhg.core.nds.Game
import io.github.legendaryredfox.foxhg.core.project.RomProject
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Edits wild encounters through the view model on the real ROM, builds, reopens, reads back. Skips without the ROM. */
class EncounterEditorEndToEndTest {
    @Test
    fun theOtherGamesDataCanBeCopiedAndSurvivesABuild() {
        if (!romAvailable()) return
        val app = testModel()
        val built = tempFile("foxhg-e2e", ".nds")
        try {
            app.openRom(romPath)
            val project = app.project!!
            val model = EncounterEditorModel(project, onChanged = app::projectChanged)
            val isSoulSilver = project.rom.header.game == Game.SOULSILVER_EN
            val (own, other) = if (isSoulSilver) "a/1/3/6" to "a/0/3/7" else "a/0/3/7" to "a/1/3/6"
            assertEquals(if (isSoulSilver) "HeartGold" else "SoulSilver", model.otherName)
            val differing = model.differingAreas()
            assertTrue(differing > 10)

            // One area first: Route 30, then everything.
            val route30 = model.editor.rows().first { model.editor.label(it).contains("Route 30") }
            model.editor.select(route30)
            val exclusive = model.names!!.species.indexOf(if (isSoulSilver) "SPINARAK" else "LEDYBA")
            assertFalse(model.editor.records[route30].let { r -> exclusive in r.landMorning + r.landDay + r.landNight })
            model.copySelectedFromOther()
            assertTrue(model.editor.records[route30].let { r -> exclusive in r.landMorning + r.landDay + r.landNight })
            assertFalse(model.differsFromOther(route30))
            assertEquals(differing - 1, model.differingAreas())

            assertEquals(differing - 1, model.copyAllFromOther())
            assertEquals(0, model.differingAreas())
            assertEquals(0, model.copyAllFromOther(), "nothing left to copy")

            app.build(built)
            assertNull(app.error, app.error)
            FileRomSource(built).use { source ->
                val reopened = (RomProject.open(source) as FoxResult.Ok).value
                // The game's own table now equals the other game's, which itself was not touched.
                assertContentEquals(reopened.read(other), reopened.read(own))
                assertContentEquals(project.rom.read(other), reopened.read(other))
                val hg = (EncounterData.load(reopened) as FoxResult.Ok).value
                assertEquals(142, hg.records.size)
            }
        } finally {
            app.close()
            Files.deleteIfExists(built)
        }
    }
}
