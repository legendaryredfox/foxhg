package io.github.legendaryredfox.foxhg.core.project

import io.github.legendaryredfox.foxhg.core.FoxResult
import io.github.legendaryredfox.foxhg.core.nds.ByteArrayRomSink
import io.github.legendaryredfox.foxhg.core.nds.ByteArrayRomSource
import io.github.legendaryredfox.foxhg.core.nds.NdsRom
import io.github.legendaryredfox.foxhg.core.testing.SyntheticRom
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

class RomProjectTest {
    private val romBytes = SyntheticRom.build(listOf("one" to ByteArray(100) { 1 }, "two" to ByteArray(300) { 2 }))

    private fun project(): RomProject = (RomProject.open(ByteArrayRomSource(romBytes)) as FoxResult.Ok).value

    @Test
    fun startsCleanAndReadsOriginals() {
        val p = project()
        assertFalse(p.isDirty)
        assertContentEquals(ByteArray(100) { 1 }, p.read("a/one"))
    }

    @Test
    fun editsAreVisibleToReadersAndMarkTheProjectDirty() {
        val p = project()
        assertIs<FoxResult.Ok<Unit>>(p.write("a/one", ByteArray(100) { 9 }))
        assertTrue(p.isDirty && p.isEdited("a/one"))
        assertContentEquals(ByteArray(100) { 9 }, p.read("a/one"))
        assertContentEquals(ByteArray(300) { 2 }, p.read("a/two"))
    }

    @Test
    fun writingTheOriginalBytesBackIsNotAnEdit() {
        val p = project()
        p.write("a/one", ByteArray(100) { 9 })
        p.write("a/one", ByteArray(100) { 1 })
        assertFalse(p.isDirty)
    }

    @Test
    fun buildAppliesEditsAndLeavesTheSourceAlone() {
        val p = project()
        p.write("a/two", ByteArray(50) { 7 })
        val sink = ByteArrayRomSink()
        assertIs<FoxResult.Ok<Unit>>(p.build(sink))
        val built = (NdsRom.open(ByteArrayRomSource(sink.bytes)) as FoxResult.Ok).value
        assertContentEquals(ByteArray(50) { 7 }, built.read("a/two"))
        assertContentEquals(ByteArray(100) { 1 }, built.read("a/one"))
        assertContentEquals(ByteArray(300) { 2 }, p.rom.read("a/two"), "the opened ROM must not change")
    }

    @Test
    fun cleanBuildIsIdentical() {
        val sink = ByteArrayRomSink()
        project().build(sink)
        assertContentEquals(romBytes, sink.bytes)
    }

    @Test
    fun unknownPathIsRejected() {
        assertIs<FoxResult.Err>(project().write("a/nope", byteArrayOf(1)))
        assertEquals(emptySet(), project().editedPaths)
    }

    private fun clocked(): Pair<RomProject, LongArray> {
        val now = longArrayOf(0)
        return project().also { it.clock = { now[0] } } to now
    }

    @Test
    fun undoAndRedoStepThroughEdits() {
        val (p, now) = clocked()
        p.write("a/one", ByteArray(100) { 9 })
        now[0] += 5000
        p.write("a/one", ByteArray(100) { 8 })
        assertTrue(p.canUndo && !p.canRedo)
        assertEquals(listOf<EditTarget>(EditTarget.File("a/one")), p.undo())
        assertContentEquals(ByteArray(100) { 9 }, p.read("a/one"))
        assertTrue(p.canRedo)
        p.undo()
        assertFalse(p.isDirty)
        assertContentEquals(ByteArray(100) { 1 }, p.read("a/one"))
        assertEquals(null, p.undo())
        p.redo()
        p.redo()
        assertContentEquals(ByteArray(100) { 8 }, p.read("a/one"))
        assertEquals(null, p.redo())
    }

    @Test
    fun rapidWritesToOneFileAreOneStep() {
        val (p, now) = clocked()
        for (v in 2..6) { p.write("a/one", ByteArray(100) { v.toByte() }); now[0] += 100 }
        p.undo()
        assertFalse(p.isDirty)
        assertFalse(p.canUndo)
    }

    @Test
    fun writesToOtherFilesAreSeparateStepsAndANewEditClearsRedo() {
        val (p, _) = clocked()
        p.write("a/one", ByteArray(100) { 9 })
        p.write("a/two", ByteArray(300) { 9 })
        p.undo()
        assertContentEquals(ByteArray(300) { 2 }, p.read("a/two"))
        assertContentEquals(ByteArray(100) { 9 }, p.read("a/one"))
        assertTrue(p.canRedo)
        p.write("a/two", ByteArray(300) { 7 })
        assertFalse(p.canRedo)
    }

    @Test
    fun writingTheSameBytesAddsNoStep() {
        val (p, _) = clocked()
        p.write("a/one", ByteArray(100) { 1 })
        assertFalse(p.canUndo)
    }

    @Test
    fun revertAllUndoesAsOneStep() {
        val (p, now) = clocked()
        p.write("a/one", ByteArray(100) { 9 })
        now[0] += 5000
        p.write("a/two", ByteArray(300) { 9 })
        now[0] += 5000
        p.revertAll()
        assertFalse(p.isDirty)
        p.undo()
        assertEquals(setOf("a/one", "a/two"), p.editedPaths)
        assertContentEquals(ByteArray(100) { 9 }, p.read("a/one"))
    }

    @Test
    fun theHistoryRoundTripsThroughBytesAndComesBackOnAFreshProject() {
        val (p, now) = clocked()
        p.write("a/one", ByteArray(100) { 9 })
        now[0] += 5000
        p.write("a/two", ByteArray(300) { 8 })
        now[0] += 5000
        p.undo() // one undo step is now a redo step
        val bytes = p.historySnapshot().toBytes()

        // a fresh project with the same files, as after reopening
        val fresh = project()
        fresh.write("a/one", ByteArray(100) { 9 })
        val parsed = (UndoSnapshot.parse(bytes) as FoxResult.Ok).value
        assertTrue(fresh.restoreHistory(parsed))
        assertTrue(fresh.canUndo && fresh.canRedo)
        fresh.redo()
        assertContentEquals(ByteArray(300) { 8 }, fresh.read("a/two"))
        fresh.undo()
        fresh.undo()
        assertFalse(fresh.isDirty, "both steps undone: the project is as the ROM")
        // a new edit right after reopening is a new step, not merged into the old one
        val again = project()
        again.write("a/one", ByteArray(100) { 9 })
        again.restoreHistory(parsed)
        again.write("a/one", ByteArray(100) { 7 })
        again.undo()
        assertContentEquals(ByteArray(100) { 9 }, again.read("a/one"))
    }

    @Test
    fun aHistoryThatDoesNotFitTheFilesIsDropped() {
        val (p, now) = clocked()
        p.write("a/one", ByteArray(100) { 9 })
        val snapshot = p.historySnapshot()
        val other = project() // the file was not edited: the history would undo something that is not there
        assertFalse(other.restoreHistory(snapshot))
        assertFalse(other.canUndo)
        val changed = project()
        changed.write("a/one", ByteArray(100) { 5 }) // edited elsewhere
        assertFalse(changed.restoreHistory(snapshot))
        assertTrue(p.historyDirty)
        p.markHistorySaved()
        assertFalse(p.historyDirty)
        now[0] += 5000
        p.write("a/two", ByteArray(300) { 1 })
        assertTrue(p.historyDirty)
    }

    @Test
    fun damagedHistoryBytesAreRefusedAndTrimmingKeepsTheNewestSteps() {
        assertIs<FoxResult.Err>(UndoSnapshot.parse(ByteArray(10)))
        assertIs<FoxResult.Err>(UndoSnapshot.parse("FHGH".encodeToByteArray() + ByteArray(12)).let { if (it is FoxResult.Ok && it.value.undo.isEmpty()) FoxResult.Err("empty") else it })
        val (p, now) = clocked()
        for (v in 1..5) { p.write("a/two", ByteArray(300) { v.toByte() }); now[0] += 5000 }
        val full = p.historySnapshot()
        assertEquals(5, full.undo.size)
        val small = full.trimmed(1400) // each step holds 600 bytes and 64 for the range: two fit
        assertEquals(2, small.undo.size)
        assertContentEquals(ByteArray(300) { 5 }, small.undo.last().single().delta.hunks.single().after)
        val bytes = small.toBytes()
        val back = (UndoSnapshot.parse(bytes) as FoxResult.Ok).value
        assertEquals(2, back.undo.size)
        assertIs<FoxResult.Err>(UndoSnapshot.parse(bytes.copyOf(bytes.size - 5)))
        for (i in bytes.indices step 7) {
            val damaged = bytes.copyOf().also { it[i] = (it[i] + 1).toByte() }
            assertIs<FoxResult.Err>(UndoSnapshot.parse(damaged), "byte $i")
        }
    }

    @Test
    fun theJournalStaysWithinItsBudgetAndKeepsTheNewestStep() {
        val (p, now) = clocked()
        p.maxHistoryBytes = 1400 // each step holds 600 bytes and 64 for the range: two fit
        for (v in 3..7) { p.write("a/two", ByteArray(300) { v.toByte() }); now[0] += 5000 }
        p.undo(); p.undo()
        assertFalse(p.canUndo, "the older steps are gone")
        assertContentEquals(ByteArray(300) { 5 }, p.read("a/two"))
        p.redo(); p.redo()
        assertContentEquals(ByteArray(300) { 7 }, p.read("a/two"))
        p.maxHistoryBytes = 10
        p.write("a/two", ByteArray(300) { 9 })
        p.undo()
        assertContentEquals(ByteArray(300) { 7 }, p.read("a/two"), "a step over the budget can still be undone")
        assertFalse(p.canUndo)
    }

    @Test
    fun aHistoryIsDroppedWhenAnOlderFileOrTheRomChanged() {
        val (p, now) = clocked()
        p.write("a/one", ByteArray(100) { 9 })
        now[0] += 5000
        p.write("a/two", ByteArray(300) { 9 })
        val snapshot = p.historySnapshot()
        val olderChanged = project()
        olderChanged.write("a/one", ByteArray(100) { 5 })
        olderChanged.write("a/two", ByteArray(300) { 9 })
        assertFalse(olderChanged.restoreHistory(snapshot), "the file of the older step is not what it was")
        val otherRom = SyntheticRom.build(listOf("one" to ByteArray(100) { 4 }, "two" to ByteArray(300) { 2 }))
        val relinked = (RomProject.open(ByteArrayRomSource(otherRom), p.editedFiles()) as FoxResult.Ok).value
        assertFalse(relinked.restoreHistory(snapshot), "the ROM's own file is not what it was")
    }

    @Test
    fun undoAndRedoOfRandomEditsMatchWholeCopies() {
        val random = Random(4)
        repeat(40) {
            val (p, now) = clocked()
            fun state() = listOf("a/one", "a/two").map { p.read(it)!!.toList() to p.isEdited(it) }
            val states = arrayListOf(state())
            repeat(30) {
                val path = listOf("a/one", "a/two").random(random)
                when (random.nextInt(8)) {
                    0 -> p.revert(path)
                    1 -> p.revertAll()
                    else -> {
                        val bytes = p.read(path)!!
                        val at = random.nextInt(0, bytes.size + 1)
                        val grown = bytes.copyOfRange(0, at) + random.nextBytes(random.nextInt(0, 5)) + bytes.copyOfRange(minOf(bytes.size, at + random.nextInt(0, 5)), bytes.size)
                        p.write(path, grown)
                    }
                }
                now[0] += 5000
                if (state() != states.last()) states += state()
            }
            for (i in states.indices.reversed().drop(1)) { p.undo(); assertEquals(states[i], state()) }
            assertFalse(p.canUndo)
            for (i in states.indices.drop(1)) { p.redo(); assertEquals(states[i], state()) }
            assertFalse(p.canRedo)
        }
    }

    @Test
    fun aSaveThatFailsHalfWayTakesBackWhatItWrote() {
        val p = project()
        p.write("a/one", ByteArray(100) { 5 })
        val stepsBefore = p.undoTargets
        val failed = p.atomically {
            p.write("a/one", ByteArray(100) { 9 })
            p.write("a/two", ByteArray(300) { 8 })
            p.write("a/missing", ByteArray(1))
        }
        assertIs<FoxResult.Err>(failed)
        assertContentEquals(ByteArray(100) { 5 }, p.read("a/one"), "the earlier edit stays, the failed save's writes are gone")
        assertFalse(p.isEdited("a/two"))
        assertEquals(stepsBefore, p.undoTargets, "the journal is as it was")
        assertTrue(runCatching { p.atomically<Unit> { p.write("a/two", ByteArray(300) { 8 }); error("broken") } }.isFailure)
        assertFalse(p.isEdited("a/two"), "the same when it throws")
        assertEquals(stepsBefore, p.undoTargets)
    }

    @Test
    fun aSaveThatSucceedsKeepsItsWrites() {
        val p = project()
        assertIs<FoxResult.Ok<Unit>>(p.atomically { p.write("a/one", ByteArray(100) { 9 }); p.write("a/two", ByteArray(300) { 8 }) })
        assertTrue(p.isEdited("a/one") && p.isEdited("a/two"))
    }

    @Test
    fun aSaveOfSeveralFilesIsOneUndoStep() {
        val (p, now) = clocked()
        p.write("a/one", ByteArray(100) { 5 })
        now[0] += 5000
        p.atomically { p.write("a/one", ByteArray(100) { 6 }); p.write("a/two", ByteArray(300) { 8 }); p.write("a/one", ByteArray(100) { 9 }) }
        assertEquals(2, p.undoTargets.size)
        p.undo()
        assertContentEquals(ByteArray(100) { 5 }, p.read("a/one"))
        assertFalse(p.isEdited("a/two"))
        p.redo()
        assertContentEquals(ByteArray(100) { 9 }, p.read("a/one"))
        assertContentEquals(ByteArray(300) { 8 }, p.read("a/two"))
        repeat(2) { p.undo() }
        assertFalse(p.canUndo || p.isDirty)

        // A save that changes one file joins the last one, like typing in a field.
        for (v in 1..3) p.atomically { p.write("a/one", ByteArray(100) { v.toByte() }); p.write("a/two", p.read("a/two")!!) }
        p.undo()
        assertFalse(p.canUndo || p.isDirty)
    }
}
