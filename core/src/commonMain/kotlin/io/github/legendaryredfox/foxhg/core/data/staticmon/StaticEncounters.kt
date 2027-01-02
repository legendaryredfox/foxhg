package io.github.legendaryredfox.foxhg.core.data.staticmon

import io.github.legendaryredfox.foxhg.core.FoxErrorCode
import io.github.legendaryredfox.foxhg.core.FoxResult
import io.github.legendaryredfox.foxhg.core.foxErr
import io.github.legendaryredfox.foxhg.core.nds.GameVersion
import io.github.legendaryredfox.foxhg.core.project.RomProject
import io.github.legendaryredfox.foxhg.core.script.ScriptCommand
import io.github.legendaryredfox.foxhg.core.script.ScriptEntry
import io.github.legendaryredfox.foxhg.core.script.ScriptFile
import io.github.legendaryredfox.foxhg.core.script.ScriptItem
import io.github.legendaryredfox.foxhg.core.script.ScriptPaths

/** The script commands that put a Pokémon in front of the player without a wild encounter table: a fixed battle, a gift, an egg, a roamer. */
enum class StaticKind(val commandId: Int, val label: String, val hasLevel: Boolean) {
    /** `WildBattle species, level, shiny`: Lugia, Ho-Oh, the Snorlax, the Red Gyarados and the other scripted battles. */
    BATTLE(589, "Battle", true),

    /** `GiveMon species, level, item, form, ability, var`: the starters' gift Pokémon, the Eevee from Bill, Kenya the Spearow, Shuckle. */
    GIFT(137, "Gift", true),

    /** `GiveEgg species, location`: the Mystery Egg and the other eggs; the hatching level is the game's own. */
    EGG(138, "Egg", false),
    ;

    companion object { fun of(commandId: Int): StaticKind? = entries.firstOrNull { it.commandId == commandId } }
}

/**
 * One scripted Pokémon: the command at [index] of the items of script file [file] (`a/0/1/2`). [species] and [level] are what the script says;
 * when it is not a plain number but a script variable (0x4000 and up), [speciesIsVariable] or [levelIsVariable] is set and the editor leaves
 * it alone.
 *
 * When the species is a variable and the script sets it with a `SetVar` or `SetOrCopyVar` of a plain number on a path that reaches the command
 * (the legendaries, the Game Corner prizes, the gift starters), one encounter is listed for each such assignment: [viaVariable] is set,
 * [index] is the assignment and [commandIndex] the `WildBattle`, `GiveMon` or `GiveEgg` that uses it. Otherwise [index] and [commandIndex] are the same.
 *
 * The level follows the same rule: when it is a variable that the script sets with a `SetVar` or `SetOrCopyVar` of a number from 1 to 100 on a path
 * to the command (Ho-Oh and Lugia: one level for each game version), one encounter is listed for each such assignment, [levelViaVariable] is set and
 * [levelIndex] is the assignment. Otherwise [levelIndex] is [commandIndex]. A level variable nobody sets with a number stays [levelIsVariable].
 *
 * [versions] are the games whose scripts get here with this species and level: both, unless the script asks for the version (see [ScriptPaths]) or
 * the Pokémon that starts the script is only shown in one of them (see [PeopleShown]).
 */
data class StaticEncounter(
    val file: Int, val index: Int, val kind: StaticKind, val species: Int, val level: Int?, val speciesIsVariable: Boolean, val levelIsVariable: Boolean,
    val viaVariable: Boolean = false, val commandIndex: Int = index, val levelViaVariable: Boolean = false, val levelIndex: Int = commandIndex,
    val versions: Set<GameVersion> = ScriptPaths.BOTH,
) {
    val editable: Boolean get() = !speciesIsVariable
}

/**
 * The fixed Pokémon of the game: every `WildBattle`, `GiveMon` and `GiveEgg` in the scripts. Found by scanning the script files, so a ROM with more
 * of them (added by the user) shows them too; a script that does not parse is skipped, as the Scripts editor shows it raw. Roamers
 * (`CreateRoamer`) are not here: their species and level are in the game's code, not in the script.
 */
object StaticEncounters {
    const val FIRST_VARIABLE = 0x4000L

    fun find(project: RomProject): FoxResult<List<StaticEncounter>> {
        val records = when (val r = ScriptEntry.load(project)) {
            is FoxResult.Ok -> r.value
            is FoxResult.Err -> return r
        }
        val people = PeopleShown(project, records.records)
        val out = ArrayList<StaticEncounter>()
        records.records.forEachIndexed { file, entry ->
            val script = (entry as? ScriptEntry.Script)?.file ?: return@forEachIndexed
            val paths by lazy { ScriptPaths(script) }
            script.items.forEachIndexed { index, item ->
                val command = (item as? ScriptItem.Instruction)?.command ?: return@forEachIndexed
                val kind = StaticKind.of(command.id) ?: return@forEachIndexed
                val species = command.args.getOrNull(0) ?: return@forEachIndexed
                val level = if (kind.hasLevel) command.args.getOrNull(1) else null
                val levelIsVariable = level != null && level >= FIRST_VARIABLE
                val speciesIsVariable = species >= FIRST_VARIABLE
                val speciesSources = if (speciesIsVariable) assignmentsReaching(script, paths, index, species.toInt(), 1..MAX_SPECIES) else emptyList()
                val levelSources = if (levelIsVariable) assignmentsReaching(script, paths, index, level!!.toInt(), 1..MAX_LEVEL) else emptyList()
                val reaching = paths.versionsOf(index).let { games -> (games intersect people.versionsOf(file, paths.scriptsTo(index))).ifEmpty { games } }
                // the games in which the assignment runs and is the one the command sees
                fun versionsOf(source: Assignment, variable: Long, values: IntRange): Set<GameVersion> = paths.versionsOf(source.index).filterTo(LinkedHashSet()) { version ->
                    assignmentsReaching(script, paths, index, variable.toInt(), values, version).any { it.index == source.index }
                }
                val speciesVersions = speciesSources.associateWith { versionsOf(it, species, 1..MAX_SPECIES) }
                val levelVersions = levelSources.associateWith { versionsOf(it, level!!, 1..MAX_LEVEL) }
                // a species nobody sets with a number can not be edited, so its level is not expanded either
                for (source in if (speciesIsVariable) speciesSources.ifEmpty { listOf(null) } else listOf(null)) {
                    for (levelSource in if (source == null && speciesIsVariable) listOf(null) else levelSources.ifEmpty { listOf(null) }) {
                        val rowIndex = source?.index ?: index
                        val levelIndex = levelSource?.index ?: index
                        val versions = reaching intersect (source?.let(speciesVersions::getValue) ?: ScriptPaths.BOTH) intersect (levelSource?.let(levelVersions::getValue) ?: ScriptPaths.BOTH)
                        if (versions.isEmpty()) continue // a species of one game with a level of the other
                        if (source != null && out.any { it.file == file && it.index == rowIndex && it.levelIndex == levelIndex }) continue
                        out += StaticEncounter(
                            file, rowIndex, kind, source?.value ?: species.toInt(), levelSource?.value ?: level?.toInt(),
                            speciesIsVariable = speciesIsVariable && source == null, levelIsVariable = levelIsVariable && levelSource == null,
                            viaVariable = source != null, commandIndex = index, levelViaVariable = levelSource != null, levelIndex = levelIndex,
                            versions = versions,
                        )
                    }
                }
            }
        }
        return FoxResult.Ok(out)
    }

    private class Assignment(val index: Int, val value: Int)

    /**
     * The `SetVar` and `SetOrCopyVar` of a number in [values] (a species or a level) to [variable] that can run just before the command at [commandIndex]: found by walking
     * the script backwards from the command through fall-through and jumps, stopping at the first assignment of [variable] on each path. A path
     * that meets anything else that writes the variable, or that gets to the start of the script, adds nothing. A function is entered from its callers, but what a call does to the variable in between is not followed.
     */
    private fun assignmentsReaching(script: ScriptFile, paths: ScriptPaths, commandIndex: Int, variable: Int, values: IntRange, version: GameVersion? = null): List<Assignment> {
        val found = LinkedHashMap<Int, Assignment>()
        val seen = HashSet<Int>()
        val pending = ArrayDeque(paths.before(commandIndex, version))
        while (pending.isNotEmpty()) {
            val i = pending.removeFirst()
            if (!seen.add(i)) continue
            val c = (script.items[i] as? ScriptItem.Instruction)?.command
            val writes = c != null && c.id in WRITERS && c.args.getOrNull(0) == variable.toLong()
            if (!writes) { pending += paths.before(i, version); continue }
            val value = c.args.getOrNull(1)
            if ((c.id == SET_VAR || c.id == SET_OR_COPY_VAR) && value != null && value in values.first.toLong()..values.last.toLong()) found[i] = Assignment(i, value.toInt())
        }
        return found.values.sortedBy { it.index }
    }

    /** Sets the species (and the level, for kinds that have one and unless it comes from a variable no script sets with a number) of [encounter] in its script. */
    fun change(project: RomProject, encounter: StaticEncounter, species: Int, level: Int?): FoxResult<Unit> {
        if (encounter.speciesIsVariable) return foxErr(FoxErrorCode.STATIC_SPECIES_FROM_VARIABLE)
        if (species !in 1..MAX_SPECIES) return foxErr(FoxErrorCode.SPECIES_MISSING, species, MAX_SPECIES)
        if (level != null && level !in 1..100) return foxErr(FoxErrorCode.LEVEL_RANGE)
        val records = when (val r = ScriptEntry.load(project)) {
            is FoxResult.Ok -> r.value
            is FoxResult.Err -> return r
        }
        val entry = records.records.getOrNull(encounter.file) as? ScriptEntry.Script ?: return foxErr(FoxErrorCode.SCRIPT_FILE_NOT_SCRIPT, encounter.file)
        val items = entry.file.items.toMutableList()
        val command = items.getOrNull(encounter.commandIndex) as? ScriptItem.Instruction ?: return foxErr(FoxErrorCode.STATIC_COMMAND_GONE)
        if (command.command.id != encounter.kind.commandId) return FoxResult.Err("The script changed: the command is not a ${encounter.kind.label.lowercase()} any more")
        fun put(index: Int, args: List<Long>) {
            val old = (items[index] as ScriptItem.Instruction).command
            items[index] = ScriptItem.Instruction(ScriptCommand(old.id, args, old.target))
        }
        if (encounter.viaVariable) {
            val assignment = items.getOrNull(encounter.index) as? ScriptItem.Instruction ?: return foxErr(FoxErrorCode.STATIC_ASSIGNMENT_GONE)
            if (assignment.command.id != SET_VAR && assignment.command.id != SET_OR_COPY_VAR) return foxErr(FoxErrorCode.STATIC_ASSIGNMENT_GONE)
            put(encounter.index, assignment.command.args.toMutableList().also { it[1] = species.toLong() })
        } else {
            put(encounter.commandIndex, command.command.args.toMutableList().also { it[0] = species.toLong() })
        }
        if (encounter.kind.hasLevel && level != null && !encounter.levelIsVariable) {
            val levelItem = items.getOrNull(encounter.levelIndex) as? ScriptItem.Instruction ?: return foxErr(FoxErrorCode.STATIC_LEVEL_GONE)
            if (encounter.levelViaVariable) {
                if (levelItem.command.id != SET_VAR && levelItem.command.id != SET_OR_COPY_VAR) return foxErr(FoxErrorCode.STATIC_LEVEL_ASSIGNMENT_GONE)
                put(encounter.levelIndex, levelItem.command.args.toMutableList().also { it[1] = level.toLong() })
            } else {
                put(encounter.commandIndex, levelItem.command.args.toMutableList().also { it[1] = level.toLong() })
            }
        }
        val changed = entry.file.copy(items = items)
        return records.with(encounter.file, ScriptEntry.Script(changed)).save(project)
    }

    const val MAX_SPECIES = 493
    const val MAX_LEVEL = 100

    private const val SET_VAR = 0x29
    private const val COPY_VAR = 0x2A
    private const val SET_OR_COPY_VAR = 0x2B
    private const val ADD_VAR = 0x27
    private const val SUB_VAR = 0x28
    private val WRITERS = setOf(SET_VAR, COPY_VAR, SET_OR_COPY_VAR, ADD_VAR, SUB_VAR)
}
