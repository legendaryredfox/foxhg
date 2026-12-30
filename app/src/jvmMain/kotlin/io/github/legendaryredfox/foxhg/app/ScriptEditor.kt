package io.github.legendaryredfox.foxhg.app

import org.jetbrains.compose.resources.stringArrayResource
import org.jetbrains.compose.resources.stringResource
import io.github.legendaryredfox.foxhg.app.resources.*
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.width
import androidx.compose.ui.unit.dp
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.OffsetMapping
import androidx.compose.ui.text.input.TransformedText
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.buildAnnotatedString
import io.github.legendaryredfox.foxhg.app.ui.Chip
import io.github.legendaryredfox.foxhg.app.ui.EditorHeader
import io.github.legendaryredfox.foxhg.app.ui.NumberField
import io.github.legendaryredfox.foxhg.app.ui.PickerField
import io.github.legendaryredfox.foxhg.app.ui.SectionCard
import io.github.legendaryredfox.foxhg.app.ui.TextArea
import io.github.legendaryredfox.foxhg.core.FoxResult
import io.github.legendaryredfox.foxhg.core.data.NarcRecords
import io.github.legendaryredfox.foxhg.core.data.mapheader.MapHeader
import io.github.legendaryredfox.foxhg.core.data.mapheader.MapHeaderTable
import io.github.legendaryredfox.foxhg.core.project.RomProject
import io.github.legendaryredfox.foxhg.core.script.LevelScript
import io.github.legendaryredfox.foxhg.core.text.TextArchive
import io.github.legendaryredfox.foxhg.core.script.LevelTrigger
import io.github.legendaryredfox.foxhg.core.script.ScriptCommands
import io.github.legendaryredfox.foxhg.core.script.ScriptEntry
import io.github.legendaryredfox.foxhg.core.script.ScriptText
import io.github.legendaryredfox.foxhg.core.script.ScriptWeather
import io.github.legendaryredfox.foxhg.core.script.VariableTrigger
import java.awt.Toolkit
import java.awt.datatransfer.StringSelection

/** Script files labelled by the maps that use them. */
class ScriptLabels(project: RomProject) {
    private val headers: List<MapHeader> = (MapHeaderTable.load(project) as? FoxResult.Ok)?.value ?: emptyList()
    private val names = project.names

    private fun mapName(header: Int): String =
        headers.getOrNull(header)?.let { names?.locations?.getOrNull(it.locationName) }?.takeIf { it.isNotBlank() } ?: tr(Res.string.fallback_map_x, header)

    /** The text bank (a file of the message NARC) the script file's first map reads its messages from, or null. */
    fun textBank(file: Int): Int? = scriptUsers(file).firstOrNull()?.let { headers[it].textArchive }

    fun scriptUsers(file: Int): List<Int> = headers.indices.filter { headers[it].script == file }
    fun levelScriptUsers(file: Int): List<Int> = headers.indices.filter { headers[it].levelScript == file }

    /** Script files (header.script) of the maps that use level script [file]; its trigger numbers are scripts of those. */
    fun scriptFilesOfLevel(file: Int): List<Int> = levelScriptUsers(file).map { headers[it].script }.distinct()

    fun describe(users: List<Int>): String = summarize(users.map { "$it (${mapName(it)})" })

    /** The first script file a map uses, so the editor opens on a script with something in it. */
    fun firstUsedFile(): Int = headers.minOfOrNull { it.script }?.coerceAtLeast(0) ?: 0

    fun label(file: Int): String {
        val s = scriptUsers(file)
        val l = levelScriptUsers(file)
        val name = when {
            s.isNotEmpty() -> mapName(s.first()) + if (s.size > 1) " +${s.size - 1}" else ""
            l.isNotEmpty() -> tr(Res.string.script_x_level_script, mapName(l.first()))
            else -> tr(Res.string.script_not_used_by_a_map)
        }
        return "%03d  %s".format(file, name)
    }
}

/** State of the Scripts editor: the file list is a [RecordEditorModel], the text being typed is the draft. */
class ScriptEditorModel(project: RomProject, private val labels: ScriptLabels, onChanged: () -> Unit = {}) {
    val files = RecordEditorModel(project, ScriptEntry.SPEC, labels::label, onChanged)
    init { labels.firstUsedFile().let { if (it in 0 until files.recordCount) files.select(it) } }

    /** Whether the weather commands of the wiki guide work on this ROM (the code they change is where the guide says); the weather picked for the snippet. */
    val weatherAvailable: Boolean = ScriptWeather.check(project) is FoxResult.Ok
    var weather by mutableIntStateOf(1)

    /** Puts the three weather commands on the clipboard, to paste into a script. */
    fun copyWeatherSnippet() = Toolkit.getDefaultToolkit().systemClipboard.setContents(StringSelection(ScriptWeather.snippet(weather)), null)

    private val archives: List<TextArchive> = (TextArchive.load(project) as? FoxResult.Ok)?.value?.records ?: emptyList()

    /** The messages the selected script file can show, for the notes in its text. */
    private fun messages(file: Int): ScriptText.Messages? =
        labels.textBank(file)?.let { archives.getOrNull(it) }?.let { bank -> ScriptText.Messages { id -> bank.entries.getOrNull(id)?.text() } }

    var draft: String by mutableStateOf("")
        private set
    var draftError: String? by mutableStateOf(null)
        private set

    init { loadDraft() }

    fun select(index: Int) {
        files.select(index)
        loadDraft()
    }

    /** Applies the text as soon as it assembles; until then the file keeps its last good version. */
    fun edit(text: String) {
        draft = text
        if (files.selected !is ScriptEntry.Script) return
        when (val r = ScriptText.parse(text)) {
            is FoxResult.Ok -> {
                draftError = null
                val entry = ScriptEntry.Script(r.value)
                if (entry != files.selected) files.update { entry }
            }
            is FoxResult.Err -> draftError = r.text()
        }
    }

    private fun loadDraft() {
        draft = (files.selected as? ScriptEntry.Script)?.let { ScriptText.toText(it.file, messages(files.selectedIndex)) } ?: ""
        draftError = null
    }
}

@Composable
fun ScriptEditor(model: ScriptEditorModel, labels: ScriptLabels, modifier: Modifier = Modifier) {
    val dark = MaterialTheme.colorScheme.background.luminance() < 0.5f
    val highlight = remember(dark) { ScriptHighlight(dark) }
    RecordListDetail(model.files, modifier, onSelect = model::select, rowDetail = { labels.scriptUsers(it).firstOrNull()?.let { h -> tr(Res.string.components_hdr_x, h) } }) { entry ->
        val index = model.files.selectedIndex
        EditorHeader(index.toString(), nameOf(model.files.label(index)))
        val scriptUsers = labels.scriptUsers(index)
        val levelUsers = labels.levelScriptUsers(index)
        if (scriptUsers.isNotEmpty()) Text(stringResource(Res.string.script_of_map_header_x, labels.describe(scriptUsers)), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        if (levelUsers.isNotEmpty()) Text(stringResource(Res.string.level_script_of_map_header_x, labels.describe(levelUsers)), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        if (entry is ScriptEntry.Script) ScriptSounds(model.draft)
        if (entry is ScriptEntry.Script && model.weatherAvailable) WeatherSnippet(model)
        when (entry) {
            is ScriptEntry.Script -> SectionCard(
                stringResource(Res.string.event_script),
                subtitle = stringResource(Res.string.script_commands_as_in_the_script_command),
                actions = { Chip(stringResource(Res.string.script_x_scripts, entry.file.scriptCount)) },
            ) {
                TextArea(model.draft, model::edit, invalid = model.draftError != null, modifier = Modifier.fillMaxWidth(), minHeight = androidx.compose.ui.unit.Dp(480f), transformation = highlight)
                model.draftError?.let { Text(stringResource(Res.string.script_not_applied_x, it), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error) }
            }
            is ScriptEntry.Level -> LevelScriptForm(entry.file, labels.scriptFilesOfLevel(index)) { changed -> model.files.update { ScriptEntry.Level(changed.aligned()) } }
            is ScriptEntry.Raw -> SectionCard(stringResource(Res.string.script_not_editable_yet), subtitle = entry.reason, actions = { Chip(stringResource(Res.string.script_x_bytes, entry.bytes.size)) }) {
                Text(
                    entry.bytes.take(512).chunked(16).joinToString("\n") { row -> row.joinToString(" ") { "%02X".format(it) } } + if (entry.bytes.size > 512) "\n…" else "",
                    style = io.github.legendaryredfox.foxhg.app.ui.Fox.mono,
                )
            }
        }
    }
}

/** The weather commands of the wiki guide, ready to paste: pick a weather, copy. */
@Composable
private fun WeatherSnippet(model: ScriptEditorModel) {
    var copied by remember { mutableStateOf(false) }
    SectionCard(stringResource(Res.string.script_weather_title), subtitle = stringResource(Res.string.script_weather_subtitle)) {
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
            PickerField(
                stringResource(Res.string.script_weather_label), model.weather, ScriptWeather.NAMES.keys.map { weatherName(it) },
                { model.weather = it; copied = false }, tag = "Weather",
            )
            OutlinedButton(onClick = { model.copyWeatherSnippet(); copied = true }, modifier = Modifier.testTag("weather-copy")) { Text(stringResource(Res.string.script_weather_copy)) }
            if (copied) Text(stringResource(Res.string.script_weather_copied), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun weatherName(id: Int): String = stringResource(
    when (id) {
        0 -> Res.string.script_weather_name_0; 1 -> Res.string.script_weather_name_1; 2 -> Res.string.script_weather_name_2
        3 -> Res.string.script_weather_name_3; 4 -> Res.string.script_weather_name_4; 5 -> Res.string.script_weather_name_5
        6 -> Res.string.script_weather_name_6; 7 -> Res.string.script_weather_name_7; 8 -> Res.string.script_weather_name_8
        9 -> Res.string.script_weather_name_9; 10 -> Res.string.script_weather_name_10; 11 -> Res.string.script_weather_name_11
        12 -> Res.string.script_weather_name_12; else -> Res.string.script_weather_name_13
    },
)

/** Colours labels, command names, numbers and comments of a script text. */
internal class ScriptHighlight(dark: Boolean) : VisualTransformation {
    private val label = if (dark) Color(0xFFFFA070) else Color(0xFFC2410C)
    private val known = if (dark) Color(0xFF8AB4FF) else Color(0xFF1D4ED8)
    private val unknown = if (dark) Color(0xFFFF8A8A) else Color(0xFFB91C1C)
    private val numberColor = if (dark) Color(0xFF5FD7A7) else Color(0xFF047857)
    private val commentColor = if (dark) Color(0xFFA8B0BD) else Color(0xFF5B6472)
    private val number = Regex("""\b(0x[0-9A-Fa-f]+|\d+)\b""")

    override fun filter(text: AnnotatedString): TransformedText {
        val styled = buildAnnotatedString {
            append(text.text)
            var offset = 0
            for (line in text.text.split('\n')) {
                val comment = listOf(line.indexOf(';'), line.indexOf("//")).filter { it >= 0 }.minOrNull() ?: -1
                val code = if (comment >= 0) line.substring(0, comment) else line
                val trimmed = code.trim()
                val indent = code.length - code.trimStart().length
                when {
                    trimmed.endsWith(":") -> addStyle(SpanStyle(color = label, fontWeight = FontWeight.Bold), offset + indent, offset + indent + trimmed.length)
                    trimmed.isNotEmpty() -> {
                        val nameEnd = trimmed.indexOf(' ').let { if (it < 0) trimmed.length else it }
                        val name = trimmed.substring(0, nameEnd)
                        val isKnown = name.startsWith(".") || ScriptCommands.byName(name) != null || ScriptCommands.movementIds.containsKey(name) || name == "Move"
                        addStyle(SpanStyle(color = if (isKnown) known else unknown, fontWeight = FontWeight.SemiBold), offset + indent, offset + indent + nameEnd)
                        for (m in number.findAll(trimmed, nameEnd)) addStyle(SpanStyle(color = numberColor), offset + indent + m.range.first, offset + indent + m.range.last + 1)
                    }
                }
                if (comment >= 0) addStyle(SpanStyle(color = commentColor), offset + comment, offset + line.length)
                offset += line.length + 1
            }
        }
        return TransformedText(styled, OffsetMapping.Identity)
    }
}

@Composable
private fun LevelScriptForm(file: LevelScript, scriptFiles: List<Int>, set: (LevelScript) -> Unit) {
    val targets = if (scriptFiles.isEmpty()) tr(Res.string.script_no_map_uses_this_level_script) else tr(Res.string.script_numbers_are_of_script_file_x, scriptFiles.joinToString(", "))
    SectionCard(stringResource(Res.string.map_header_level_script), subtitle = targets) {
        Text(stringResource(Res.string.script_runs_when_the_map_is_entered_map_c), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    SectionCard(stringResource(Res.string.script_triggers), actions = { Chip(file.triggers.count { it.type != LevelScript.VARIABLE_VALUE }.toString()) }) {
        file.triggers.forEachIndexed { i, t ->
            if (t.type == LevelScript.VARIABLE_VALUE) {
                Text(stringResource(Res.string.script_variable_triggers_below_are_listed), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            } else Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.Bottom) {
                val types = LevelScript.TYPES.keys.sorted()
                val typeNames = stringArrayResource(Res.array.list_level_script_types)
                PickerField(stringResource(Res.string.script_when), types.indexOf(t.type).coerceAtLeast(0), typeNames, { v -> set(file.copy(triggers = file.triggers.toMutableList().also { it[i] = t.copy(type = types[v]) })) }, Modifier.width(180.dp))
                NumberField(stringResource(Res.string.event_script), t.script, 0..65535, { v -> set(file.copy(triggers = file.triggers.toMutableList().also { it[i] = t.copy(script = v) })) }, Modifier.width(110.dp))
                TextButton(onClick = { set(file.copy(triggers = file.triggers.filterIndexed { k, _ -> k != i })) }) { Text(stringResource(Res.string.learnset_remove)) }
            }
        }
        Button(onClick = { set(file.copy(triggers = file.triggers + LevelTrigger(2, 1))) }) { Text(stringResource(Res.string.script_add_trigger)) }
    }
    SectionCard(stringResource(Res.string.script_variable_triggers), subtitle = stringResource(Res.string.script_run_a_script_on_map_load_while_a_v), actions = { Chip(file.variableTriggers.size.toString()) }) {
        file.variableTriggers.forEachIndexed { i, v ->
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.Bottom) {
                fun put(n: VariableTrigger) = set(file.withVariableTriggers(file.variableTriggers.toMutableList().also { it[i] = n }))
                NumberField(stringResource(Res.string.script_variable), v.variable, 1..65535, { n -> put(v.copy(variable = n)) }, Modifier.width(110.dp))
                NumberField(stringResource(Res.string.script_equals), v.value, 0..65535, { n -> put(v.copy(value = n)) }, Modifier.width(110.dp))
                NumberField(stringResource(Res.string.event_script), v.script, 0..65535, { n -> put(v.copy(script = n)) }, Modifier.width(110.dp))
                TextButton(onClick = { set(file.withVariableTriggers(file.variableTriggers.filterIndexed { k, _ -> k != i })) }) { Text(stringResource(Res.string.learnset_remove)) }
            }
        }
        Button(onClick = { set(file.withVariableTriggers(file.variableTriggers + VariableTrigger(0x4000, 0, 1))) }) { Text(stringResource(Res.string.script_add_variable_trigger)) }
    }
}

private val SOUND_COMMANDS = Regex("""^\s*(PlaySE|StopSE|WaitSE|PlayFanfare|PlayBGM|TempBGM|PlayCry)\s+(0x[0-9A-Fa-f]+|\d+)""", RegexOption.MULTILINE)

/** The sounds a script plays, with a button for each; only shown when there is any. */
@Composable
private fun ScriptSounds(text: String) {
    val found = remember(text) {
        SOUND_COMMANDS.findAll(text).mapNotNull { m ->
            val id = m.groupValues[2].let { if (it.startsWith("0x") || it.startsWith("0X")) it.substring(2).toIntOrNull(16) else it.toIntOrNull() } ?: return@mapNotNull null
            m.groupValues[1] to id
        }.distinct().toList()
    }
    if (found.isEmpty()) return
    SectionCard(stringResource(Res.string.script_sounds_in_this_script), subtitle = stringResource(Res.string.script_press_play_to_hear_what_the_comman)) {
        found.forEach { (command, id) ->
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("$command $id", style = io.github.legendaryredfox.foxhg.app.ui.Fox.mono, modifier = Modifier.width(160.dp))
                io.github.legendaryredfox.foxhg.app.ui.Preview(if (command == tr(Res.string.script_playcry)) io.github.legendaryredfox.foxhg.app.ui.PreviewKind.CRY else io.github.legendaryredfox.foxhg.app.ui.PreviewKind.SOUND, id, named = true)
            }
        }
        io.github.legendaryredfox.foxhg.app.ui.AudioStatus()
    }
}
