package io.github.legendaryredfox.foxhg.core.data

import io.github.legendaryredfox.foxhg.core.FoxResult
import io.github.legendaryredfox.foxhg.core.TestRoms
import io.github.legendaryredfox.foxhg.core.nds.FileRomSource
import io.github.legendaryredfox.foxhg.core.project.RomProject
import io.github.legendaryredfox.foxhg.core.script.ScriptCommand
import io.github.legendaryredfox.foxhg.core.script.ScriptCommands
import io.github.legendaryredfox.foxhg.core.script.ScriptEntry
import io.github.legendaryredfox.foxhg.core.script.ScriptFile
import io.github.legendaryredfox.foxhg.core.script.ScriptItem
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Every script file of the real ROM with a 3 byte command put before its first one: the movement lists must stay at even offsets. */
class ScriptAlignmentRealRomTest {
    /** Offsets of the movement lists of a parsed file, counted item by item. */
    private fun listOffsets(file: ScriptFile): List<Int> {
        var at = file.scriptCount * 4 + 2
        val lists = ArrayList<Int>()
        for (item in file.items) when (item) {
            is ScriptItem.Label -> if (item.isAction()) lists += at
            is ScriptItem.Pad -> at += item.bytes
            is ScriptItem.Move -> at += 4
            is ScriptItem.Instruction -> {
                at += 2
                val c = item.command
                var i = 0
                while (true) at += ScriptCommands.nextArgSize(c.id, c.args.take(i++)) ?: break
            }
        }
        assertEquals(file.toBytes().size, at, "every byte is counted")
        return lists
    }

    @Test
    fun aLongerScriptKeepsItsMovementListsAligned() {
        if (!Files.exists(TestRoms.heartGoldEnglish)) return println("SKIPPED: no ROM at ${TestRoms.heartGoldEnglish.toAbsolutePath()}")
        FileRomSource(TestRoms.heartGoldEnglish).use { source ->
            val project = (RomProject.open(source) as FoxResult.Ok).value
            var checked = 0
            for ((number, entry) in (ScriptEntry.load(project) as FoxResult.Ok).value.records.withIndex()) {
                val file = (entry as? ScriptEntry.Script)?.file ?: continue
                val first = file.items.indexOfFirst { it is ScriptItem.Instruction }
                if (first < 0) continue
                val npcMsg = ScriptItem.Instruction(ScriptCommand(45, listOf(1L), null))
                val longer = ScriptFile(file.items.toMutableList().also { it.add(first, npcMsg) })
                val again = (ScriptFile.parse(longer.toBytes()) as? FoxResult.Ok)?.value ?: error("script file $number no longer parses")
                val lists = listOffsets(again)
                assertTrue(lists.all { it % 2 == 0 }, "script file $number has a movement list at an odd offset")
                assertEquals(file.items.filterIsInstance<ScriptItem.Move>(), again.items.filterIsInstance<ScriptItem.Move>(), "script file $number")
                checked += lists.size
            }
            println("SCRIPTALIGN $checked movement lists")
            assertTrue(checked > 1000)
        }
    }
}
