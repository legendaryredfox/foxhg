package io.github.legendaryredfox.foxhg.core.data.staticmon

import io.github.legendaryredfox.foxhg.core.FoxResult
import io.github.legendaryredfox.foxhg.core.data.event.EventFile
import io.github.legendaryredfox.foxhg.core.data.mapheader.MapHeaderTable
import io.github.legendaryredfox.foxhg.core.nds.GameVersion
import io.github.legendaryredfox.foxhg.core.project.RomProject
import io.github.legendaryredfox.foxhg.core.script.ScriptEntry
import io.github.legendaryredfox.foxhg.core.script.ScriptItem
import io.github.legendaryredfox.foxhg.core.script.ScriptPaths

/**
 * The games in which the person (or Pokémon) that runs a script is on the map. An object of a map is hidden while its flag is set; Groudon and
 * Kyogre stand in both games' maps, and the scripts of their maps clear the flag of one in SoulSilver and of the other in HeartGold.
 */
internal class PeopleShown(project: RomProject, private val scripts: List<ScriptEntry>) {
    /** By script file and script number: the flags of the objects that run it, 0 for one that is never hidden. */
    private val flagsOf = HashMap<Pair<Int, Int>, MutableSet<Int>>()
    private val shownIn = HashMap<Int, Set<GameVersion>>()
    private val pathsOf = HashMap<Int, ScriptPaths>()

    init {
        val headers = (MapHeaderTable.load(project) as? FoxResult.Ok)?.value.orEmpty()
        val events = (EventFile.load(project) as? FoxResult.Ok)?.value?.records.orEmpty()
        for (header in headers.distinctBy { it.script to it.eventFile }) {
            for (person in events.getOrNull(header.eventFile)?.overworlds.orEmpty()) {
                if (!person.isAlias) flagsOf.getOrPut(header.script to person.script) { HashSet() } += person.flag
            }
        }
    }

    /** The games in which some object that runs one of [numbers] of script file [file] is there; both when a script is not run by an object. */
    fun versionsOf(file: Int, numbers: Set<Int>): Set<GameVersion> {
        if (numbers.isEmpty()) return ScriptPaths.BOTH
        return numbers.flatMapTo(LinkedHashSet()) { number -> flagsOf[file to number]?.flatMap(::gamesShowing) ?: ScriptPaths.BOTH }
    }

    /** A game never shows the object when its scripts set the flag and only those of the other game clear it. */
    private fun gamesShowing(flag: Int): Set<GameVersion> = if (flag == 0) ScriptPaths.BOTH else shownIn.getOrPut(flag) {
        val cleared = gamesRunning(CLEAR_FLAG, flag)
        if (cleared.size != 1) ScriptPaths.BOTH else ScriptPaths.BOTH - ((ScriptPaths.BOTH - cleared) intersect gamesRunning(SET_FLAG, flag))
    }

    private fun gamesRunning(commandId: Int, flag: Int): Set<GameVersion> {
        val games = LinkedHashSet<GameVersion>()
        scripts.forEachIndexed { file, entry ->
            val script = (entry as? ScriptEntry.Script)?.file ?: return@forEachIndexed
            script.items.forEachIndexed { i, item ->
                val command = (item as? ScriptItem.Instruction)?.command
                if (command?.id == commandId && command.args.getOrNull(0) == flag.toLong()) games += pathsOf.getOrPut(file) { ScriptPaths(script) }.versionsOf(i)
            }
        }
        return games
    }

    private companion object {
        const val SET_FLAG = 30
        const val CLEAR_FLAG = 31
    }
}
