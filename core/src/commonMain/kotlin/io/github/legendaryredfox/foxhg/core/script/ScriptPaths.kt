package io.github.legendaryredfox.foxhg.core.script

import io.github.legendaryredfox.foxhg.core.nds.GameVersion

/**
 * The ways through a script, walked backwards: what can run just before an item, by fall-through and by jumps.
 *
 * HeartGold and SoulSilver hold the same scripts, and a script that differs asks which game it runs in:
 * `GetGameVersion var`, `CompareVarToValue var, 7` (7 is HeartGold, 8 is SoulSilver) and `GoToIf condition, label`. With a version, the ways that
 * game never takes at such a test are left out. Only these three commands in a row count as a test; anything else is open to both games.
 */
class ScriptPaths(private val script: ScriptFile) {
    private class Way(val from: Int, val versions: Set<GameVersion>)

    private val ways: List<List<Way>> = build()

    private val reached: Map<GameVersion, Set<Int>> = BOTH.associateWith { reachedIn(it) }

    /** The items that can run just before item [index], in [version] or, when that is null, in either game. */
    fun before(index: Int, version: GameVersion? = null): List<Int> =
        ways[index].filter { version == null || version in it.versions }.map { it.from }

    /** The games that can get to item [index] from the start of a script. Code that no script gets to is of both. */
    fun versionsOf(index: Int): Set<GameVersion> = BOTH.filterTo(LinkedHashSet()) { index in reached.getValue(it) }.ifEmpty { BOTH }

    /** The numbers of the scripts (`script_N`) that can get to item [index]. */
    fun scriptsTo(index: Int): Set<Int> {
        val scripts = LinkedHashSet<Int>()
        val seen = HashSet<Int>()
        val pending = ArrayDeque(listOf(index))
        while (pending.isNotEmpty()) {
            val i = pending.removeFirst()
            if (!seen.add(i)) continue
            (script.items[i] as? ScriptItem.Label)?.ref?.takeIf { it.kind == LabelRef.Kind.SCRIPT }?.let { scripts += it.number }
            pending += before(i)
        }
        return scripts
    }

    private fun command(index: Int): ScriptCommand? = (script.items.getOrNull(index) as? ScriptItem.Instruction)?.command

    private fun build(): List<List<Way>> {
        val items = script.items
        val labelAt = HashMap<LabelRef, Int>()
        items.forEachIndexed { i, item -> if (item is ScriptItem.Label) labelAt[item.ref] = i }
        val into = List(items.size) { ArrayList<Way>() }
        for (i in items.indices) {
            val c = command(i)
            val jumpers = versionsJumping(i)
            val falls = when (items[i]) {
                is ScriptItem.Label -> true
                is ScriptItem.Instruction -> c!!.id !in ScriptCommands.endCodes
                else -> false
            }
            // a call comes back, so what follows CallIf runs in both games
            val falling = if (jumpers != null && c?.id == GO_TO_IF) BOTH - jumpers else BOTH
            if (falls && i + 1 < items.size) into[i + 1] += Way(i, falling)
            val target = c?.target ?: continue
            if (target.kind != LabelRef.Kind.ACTION) labelAt[target]?.let { into[it] += Way(i, jumpers ?: BOTH) }
        }
        return into
    }

    /** The games that take the jump of the command at [index] when it follows a test of the version, else null. */
    private fun versionsJumping(index: Int): Set<GameVersion>? {
        val jump = command(index)?.takeIf { it.id == GO_TO_IF || it.id == CALL_IF } ?: return null
        val compare = command(index - 1)?.takeIf { it.id == COMPARE_VAR_TO_VALUE } ?: return null
        val get = command(index - 2)?.takeIf { it.id == GET_GAME_VERSION } ?: return null
        if (get.args.getOrNull(0) != compare.args.getOrNull(0)) return null
        val value = compare.args.getOrNull(1) ?: return null
        return BOTH.filterTo(LinkedHashSet()) { version ->
            val order = NUMBERS.getValue(version).compareTo(value)
            when (jump.args.getOrNull(0)) {
                0L -> order < 0
                1L -> order == 0
                2L -> order > 0
                3L -> order <= 0
                4L -> order >= 0
                5L -> order != 0
                else -> return null
            }
        }
    }

    /** Every item [version] can run, forwards from the entries of the scripts. (The compiler leaves a `GoTo` nothing runs after some tests; it leads nowhere.) */
    private fun reachedIn(version: GameVersion): Set<Int> {
        val next = List(ways.size) { ArrayList<Int>() }
        ways.forEachIndexed { to, from -> for (way in from) if (version in way.versions) next[way.from] += to }
        val pending = ArrayDeque<Int>()
        script.items.forEachIndexed { i, item ->
            if ((item as? ScriptItem.Label)?.ref?.kind == LabelRef.Kind.SCRIPT) pending += i
        }
        val seen = HashSet<Int>()
        while (pending.isNotEmpty()) {
            val i = pending.removeFirst()
            if (seen.add(i)) pending += next[i]
        }
        return seen
    }

    companion object {
        /** The two games that share these scripts. */
        val BOTH: Set<GameVersion> = linkedSetOf(GameVersion.HEARTGOLD, GameVersion.SOULSILVER)

        /** What `GetGameVersion` answers in each game. */
        val NUMBERS: Map<GameVersion, Long> = mapOf(GameVersion.HEARTGOLD to 7L, GameVersion.SOULSILVER to 8L)

        private const val COMPARE_VAR_TO_VALUE = 0x11
        private const val GO_TO_IF = 0x1C
        private const val CALL_IF = 0x1D
        private const val GET_GAME_VERSION = 495
    }
}
