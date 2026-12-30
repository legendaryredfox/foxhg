package io.github.legendaryredfox.foxhg.core.script

import io.github.legendaryredfox.foxhg.core.FoxErrorCode
import io.github.legendaryredfox.foxhg.core.FoxResult
import io.github.legendaryredfox.foxhg.core.foxErr

/**
 * A script file as text, and back.
 *
 * ```
 * script_1:                  ; a header entry
 *     LockAll
 *     GoToIf 5, function_1   ; the jump parameter is written as a label
 *     End
 * function_1:
 *     ...
 * action_1:                  ; a movement list: movement name and repeat count, ended by End
 *     FaceNorth 1
 *     End
 * .pad 2                     ; zero bytes (one less before a movement list that would be at an odd offset)
 * ```
 *
 * Commands use the names of the script command database. Numbers are decimal or `0x` hexadecimal. `;` and `//` start a
 * comment. Labels may be numbered freely but `script_N` must run 1..n; the order of lines is the layout of the file.
 */
object ScriptText {
    /** Looks messages up for the notes next to commands that show text. */
    fun interface Messages {
        fun text(id: Int): String?
    }

    /**
     * The text form of [file]. With [messages] (the text bank the script reads from) commands that show a message get
     * the start of it as a comment; flag and variable numbers always get their name as a comment.
     */
    fun toText(file: ScriptFile, messages: Messages? = null): String = buildString {
        for (item in file.items) {
            when (item) {
                is ScriptItem.Label -> {
                    if (isNotEmpty() && !endsWith("\n\n") && !(this.lines().dropLast(1).lastOrNull()?.endsWith(":") ?: false)) append('\n')
                    append(item.ref).append(":\n")
                }
                is ScriptItem.Pad -> append("    .pad ").append(item.bytes).append('\n')
                is ScriptItem.Move -> append("    ").append(moveText(item.movement)).append('\n')
                is ScriptItem.Instruction -> {
                    val line = "    " + commandText(item.command)
                    val note = notes(item.command, messages)
                    append(line)
                    if (note.isNotEmpty()) append(" ".repeat((44 - line.length).coerceAtLeast(2))).append("; ").append(note)
                    append('\n')
                }
            }
        }
    }

    private val COMMANDS_IN_TEXT = Regex("\\{[^}]*\\}")

    /** One line of at most 36 characters: line breaks and {commands} become spaces or an ellipsis. */
    private fun shorten(text: String): String {
        val flat = COMMANDS_IN_TEXT.replace(text, "…").replace("\\n", " ").replace("\\r", " ").replace("\\f", " ").replace("\n", " ").trim()
        return if (flat.length > 36) flat.take(35) + "…" else flat
    }

    private fun notes(c: ScriptCommand, messages: Messages?): String {
        val out = ArrayList<String>()
        var i = 0
        while (ScriptCommands.nextArgSize(c.id, c.args.take(i)) != null) {
            val v = c.args.getOrNull(i)?.toInt() ?: 0
            if (i != ScriptCommands.jumpIndex(c.id)) {
                when (ScriptCommands.role(c.id, i)) {
                    ParamRole.FLAG -> ScriptSymbols.flagName(v)?.let { out += it }
                    ParamRole.MESSAGE -> messages?.text(v)?.let { out += "\"" + shorten(it) + "\"" }
                    ParamRole.PLAIN -> if (v >= ScriptSymbols.FIRST_VARIABLE) ScriptSymbols.variableName(v)?.let { out += it }
                }
            }
            i++
        }
        return out.joinToString(", ")
    }

    private fun moveText(m: Movement): String = when {
        m.id == ScriptFile.MOVEMENT_END -> if (m.count == 0) "End" else "End ${m.count}"
        ScriptCommands.movements[m.id] != null -> "${ScriptCommands.movements[m.id]} ${m.count}"
        else -> "Move ${m.id}, ${m.count}"
    }

    private fun commandText(c: ScriptCommand): String {
        val name = ScriptCommands.byId(c.id)?.name ?: "Command_${c.id}"
        val jump = ScriptCommands.jumpIndex(c.id)
        val parts = ArrayList<String>()
        var i = 0
        while (ScriptCommands.nextArgSize(c.id, c.args.take(i)) != null) {
            parts += if (i == jump) c.target.toString() else c.args.getOrElse(i) { 0L }.toString()
            i++
        }
        return if (parts.isEmpty()) name else name + " " + parts.joinToString(", ")
    }

    fun parse(text: String): FoxResult<ScriptFile> {
        val items = ArrayList<ScriptItem>()
        var inAction = false
        for ((n, raw) in text.lines().withIndex()) {
            val line = raw.substringBefore(';').substringBefore("//").trim()
            if (line.isEmpty()) continue
            fun err(reason: FoxResult.Err) = foxErr(FoxErrorCode.SCRIPT_LINE, n + 1, reason)
            if (line.endsWith(":")) {
                val ref = parseLabel(line.dropLast(1).trim()) ?: return err(foxErr(FoxErrorCode.SCRIPT_BAD_LABEL, line.dropLast(1)))
                // An action list the game runs ends with End: without it the game would read on into whatever follows.
                if (inAction) return err(foxErr(FoxErrorCode.SCRIPT_ACTION_NOT_ENDED, line.dropLast(1)))
                items += ScriptItem.Label(ref)
                inAction = ref.kind == LabelRef.Kind.ACTION
                continue
            }
            val name = line.substringBefore(' ').trim()
            val rest = line.substring(name.length).trim()
            val args = if (rest.isEmpty()) emptyList() else rest.split(',').map { it.trim() }
            if (name == ".pad") {
                val count = args.singleOrNull()?.let(::number)?.takeIf { it in 0..0xFFFF } ?: return err(foxErr(FoxErrorCode.SCRIPT_PAD_COUNT))
                items += ScriptItem.Pad(count.toInt())
                continue
            }
            if (inAction) {
                val step = when (val r = parseMove(name, args)) { is FoxResult.Ok -> r.value; is FoxResult.Err -> return err(r) }
                items += ScriptItem.Move(step)
                if (step.id == ScriptFile.MOVEMENT_END) inAction = false
                continue
            }
            val info = ScriptCommands.byName(name) ?: return err(foxErr(FoxErrorCode.SCRIPT_UNKNOWN_COMMAND, name))
            val command = when (val r = parseCommand(info, args)) { is FoxResult.Ok -> r.value; is FoxResult.Err -> return err(r) }
            items += ScriptItem.Instruction(command)
        }
        if (inAction) return foxErr(FoxErrorCode.SCRIPT_LAST_ACTION_NOT_ENDED)
        val file = ScriptFile(items)
        file.problem()?.let { return FoxResult.Err(it) }
        return FoxResult.Ok(file)
    }

    private fun number(s: String): Long? =
        (if (s.startsWith("0x") || s.startsWith("0X")) s.substring(2).toLongOrNull(16) else s.toLongOrNull()) ?: ScriptSymbols.idOf(s)?.toLong()

    private fun parseLabel(s: String): LabelRef? {
        val kind = LabelRef.Kind.entries.firstOrNull { s.startsWith(it.name.lowercase() + "_") } ?: return null
        val number = s.substringAfter('_').toIntOrNull()?.takeIf { it >= 1 } ?: return null
        return LabelRef(kind, number)
    }

    private fun parseMove(name: String, args: List<String>): FoxResult<Movement> {
        if (name == "End") {
            val count = if (args.isEmpty()) 0L else args.singleOrNull()?.let(::number) ?: return foxErr(FoxErrorCode.SCRIPT_END_COUNT)
            return FoxResult.Ok(Movement(ScriptFile.MOVEMENT_END, count.toInt()))
        }
        if (name == "Move") {
            val id = args.getOrNull(0)?.let(::number)?.takeIf { it in 0..0xFFFF }
            val count = args.getOrNull(1)?.let(::number)?.takeIf { it in 0..0xFFFF }
            if (args.size != 2 || id == null || count == null) return foxErr(FoxErrorCode.SCRIPT_MOVE_ARGS)
            return FoxResult.Ok(Movement(id.toInt(), count.toInt()))
        }
        val id = ScriptCommands.movementIds[name] ?: return foxErr(FoxErrorCode.SCRIPT_UNKNOWN_MOVEMENT, name)
        val count = if (args.isEmpty()) 1L else args.singleOrNull()?.let(::number)?.takeIf { it in 0..0xFFFF } ?: return foxErr(FoxErrorCode.SCRIPT_REPEAT_COUNT, name)
        return FoxResult.Ok(Movement(id, count.toInt()))
    }

    private fun parseCommand(info: CommandInfo, args: List<String>): FoxResult<ScriptCommand> {
        val jump = ScriptCommands.jumpIndex(info.id)
        val values = ArrayList<Long>()
        var target: LabelRef? = null
        var i = 0
        while (true) {
            val size = ScriptCommands.nextArgSize(info.id, values) ?: break
            val token = args.getOrNull(i) ?: return foxErr(FoxErrorCode.SCRIPT_MISSING_PARAMETER, info.name, describe(info, i))
            if (i == jump) {
                target = parseLabel(token) ?: return foxErr(FoxErrorCode.SCRIPT_NOT_LABEL, info.name, token)
                values += 0L
            } else {
                val v = number(token) ?: return foxErr(FoxErrorCode.SCRIPT_NOT_NUMBER, info.name, token)
                val max = if (size >= 4) 0xFFFFFFFFL else (1L shl (8 * size)) - 1
                if (v < 0 || v > max) return foxErr(FoxErrorCode.SCRIPT_TOO_BIG, info.name, v, size)
                values += v
            }
            i++
        }
        if (args.size > i) return foxErr(FoxErrorCode.SCRIPT_PARAMETER_COUNT, info.name, i, args.size)
        return FoxResult.Ok(ScriptCommand(info.id, values, target))
    }

    private fun describe(info: CommandInfo, index: Int): String = info.params?.getOrNull(index)?.let { "${it.name}: ${it.type}" } ?: "parameter ${index + 1}"
}
