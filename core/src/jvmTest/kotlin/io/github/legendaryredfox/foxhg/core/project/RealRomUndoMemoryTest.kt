package io.github.legendaryredfox.foxhg.core.project

import io.github.legendaryredfox.foxhg.core.FoxResult
import io.github.legendaryredfox.foxhg.core.TestRoms
import io.github.legendaryredfox.foxhg.core.narc.Narc
import io.github.legendaryredfox.foxhg.core.nds.FileRomSource
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/** The undo journal on the biggest file of the game, the 19 MB of maps, which every painted tile writes again. */
class RealRomUndoMemoryTest {
    private val rom = TestRoms.heartGoldEnglish

    private fun open(source: FileRomSource, edits: Map<String, ByteArray> = emptyMap()) = (RomProject.open(source, edits) as FoxResult.Ok).value

    @Test
    fun aHundredMapEditsTakeLittleAndUndoToTheRom() {
        if (!Files.exists(rom)) { println("SKIPPED: no ROM at $rom"); return }
        FileRomSource(rom).use { source ->
            val project = open(source)
            var now = 0L
            project.clock = { now }
            val maps = project.layout.maps
            val original = assertNotNull(project.read(maps))
            val half = 50
            var middle = original
            val current = original.copyOf()
            for (i in 0 until 100) {
                val at = original.size / 100 * i + 50
                current[at] = (current[at] + 1).toByte()
                project.write(maps, current)
                now += 5000
                if (i == half - 1) middle = current.copyOf()
            }
            val snapshot = project.historySnapshot()
            assertEquals(100, snapshot.undo.size)
            assertTrue(snapshot.size < 100_000, "the journal takes ${snapshot.size} bytes")

            repeat(half) { project.undo() }
            assertContentEquals(middle, project.read(maps))

            // closed here and opened again: both directions go on
            val saved = (UndoSnapshot.parse(project.historySnapshot().toBytes()) as FoxResult.Ok).value
            val again = open(source, project.editedFiles())
            assertTrue(again.restoreHistory(saved))
            repeat(half) { assertNotNull(again.undo()) }
            assertFalse(again.isDirty)
            assertFalse(again.canUndo)
            repeat(100) { assertNotNull(again.redo()) }
            assertContentEquals(current, again.read(maps))
        }
    }

    @Test
    fun aScriptFileThatGrowsStaysSmallInTheJournal() {
        if (!Files.exists(rom)) { println("SKIPPED: no ROM at $rom"); return }
        FileRomSource(rom).use { source ->
            val project = open(source)
            val scripts = project.layout.scripts
            val original = assertNotNull(project.read(scripts))
            val narc = (Narc.parse(original) as FoxResult.Ok).value
            val files = narc.files.toMutableList()
            files[files.size / 2] = files[files.size / 2] + ByteArray(40) { 1 }
            val grown = Narc(files).toBytes()
            project.write(scripts, grown)
            val size = project.historySnapshot().size
            assertTrue(size < original.size / 10, "the step takes $size bytes of ${original.size}")
            project.undo()
            assertFalse(project.isDirty)
            project.redo()
            assertContentEquals(grown, project.read(scripts))
        }
    }
}
