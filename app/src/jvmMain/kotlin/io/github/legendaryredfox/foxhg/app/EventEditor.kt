package io.github.legendaryredfox.foxhg.app

import org.jetbrains.compose.resources.stringArrayResource
import org.jetbrains.compose.resources.stringResource
import io.github.legendaryredfox.foxhg.app.resources.*
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import io.github.legendaryredfox.foxhg.app.ui.Chip
import io.github.legendaryredfox.foxhg.app.ui.EditorHeader
import io.github.legendaryredfox.foxhg.app.ui.FieldFlow
import io.github.legendaryredfox.foxhg.app.ui.NumberField
import io.github.legendaryredfox.foxhg.app.ui.OverworldIcon
import io.github.legendaryredfox.foxhg.app.ui.PickerField
import io.github.legendaryredfox.foxhg.app.ui.SectionCard
import io.github.legendaryredfox.foxhg.core.FoxResult
import io.github.legendaryredfox.foxhg.core.data.csv.RecordCsv
import io.github.legendaryredfox.foxhg.core.data.event.EventCsv
import io.github.legendaryredfox.foxhg.core.data.event.EventFile
import io.github.legendaryredfox.foxhg.core.data.event.EventKind
import io.github.legendaryredfox.foxhg.core.data.event.MAP_SIZE
import io.github.legendaryredfox.foxhg.core.data.event.OverworldEvent
import io.github.legendaryredfox.foxhg.core.data.event.Spawnable
import io.github.legendaryredfox.foxhg.core.data.event.Trigger
import io.github.legendaryredfox.foxhg.core.data.event.Warp
import io.github.legendaryredfox.foxhg.core.data.event.WarpLinks
import io.github.legendaryredfox.foxhg.core.data.mapheader.MapHeader
import io.github.legendaryredfox.foxhg.core.data.mapheader.MapHeaderTable
import io.github.legendaryredfox.foxhg.core.project.RomProject
import java.awt.FileDialog
import java.nio.file.Files

/** Event files with the maps that use them, so a file reads as "Route 29" instead of a number. */
class EventLabels(project: RomProject) {
    private val headers: List<MapHeader> = (MapHeaderTable.load(project) as? FoxResult.Ok)?.value ?: emptyList()
    private val names = project.names

    fun mapName(header: Int): String {
        val h = headers.getOrNull(header) ?: return tr(Res.string.event_header_x_not_a_map, header)
        return names?.locations?.getOrNull(h.locationName)?.takeIf { it.isNotBlank() } ?: "Map"
    }

    /** Header numbers that load event file [file]. */
    fun usedBy(file: Int): List<Int> = headers.indices.filter { headers[it].eventFile == file }

    /** How the warps of [files] lead to each other. */
    fun links(files: List<EventFile>) = WarpLinks(headers.map { it.eventFile }, files)

    fun label(file: Int): String {
        val users = usedBy(file)
        val name = if (users.isEmpty()) tr(Res.string.event_unused) else mapName(users.first()) + if (users.size > 1) " +${users.size - 1}" else ""
        return "%03d  %s".format(file, name)
    }
}

@Composable
fun EventEditor(model: RecordEditorModel<EventFile>, labels: EventLabels, modifier: Modifier = Modifier) {
    RecordListDetail(model, modifier, rowDetail = { i ->
        val count = model.records.getOrNull(i)?.count?.takeIf { n -> n > 0 }?.toString()
        listOfNotNull(labels.usedBy(i).firstOrNull()?.let { tr(Res.string.components_hdr_x, it) }, count).joinToString(" · ").ifEmpty { null }
    }) { file ->
        val users = labels.usedBy(model.selectedIndex)
        EditorHeader(model.selectedIndex.toString(), nameOf(model.label(model.selectedIndex)), trailing = { ExportAllEvents(model.records, labels) })
        if (users.isNotEmpty()) {
            Text(
                stringResource(Res.string.event_loaded_by_map_header_x, summarize(users.map { "$it (${labels.mapName(it)})" })),
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        key(model.selectedIndex) {
            EventSection(tr(Res.string.event_overworld_objects), tr(Res.string.event_npcs_trainers_and_item_balls), file.overworlds, { model.update { f -> f.copy(overworlds = it) } },
                csv = OverworldEvent.CSV,
                summary = { tr(if (it.isAlias) Res.string.event_alias_of_x else Res.string.event_object_x, it.id, it.spriteEntry, it.script) },
                create = { file.overworlds.lastOrNull()?.copy(id = (file.overworlds.maxOfOrNull { o -> o.id } ?: 0) + 1) ?: OverworldEvent(1, 1, 0, 0, 0, 0, 1, 0, 0, 0, 0, 0, 0, 0, 0) },
                leading = { OverworldIcon(it.spriteEntry, it.orientation, 32.dp) },
            ) { o, set -> OverworldForm(o, set) }
            EventSection("Warps", tr(Res.string.event_doors_and_exits_to_another_map_hea), file.warps, { model.update { f -> f.copy(warps = it) } }, csv = Warp.CSV,
                summary = { tr(Res.string.event_to_header_x_x_anchor_x, it.header, labels.mapName(it.header), it.anchor) },
                create = { file.warps.lastOrNull() ?: Warp(0, 0, 0, 0, 0) },
                onRemove = { i -> model.updateAll { files -> labels.links(files).removed(model.selectedIndex, i) } },
            ) { w, set -> WarpForm(w, labels, set) }
            EventSection(tr(Res.string.script_triggers), tr(Res.string.event_scripts_that_run_when_the_player_s), file.triggers, { model.update { f -> f.copy(triggers = it) } }, csv = Trigger.CSV,
                summary = { if (it.variable != 0) tr(Res.string.event_script_x_when_var_x_is_x, it.script, it.variable, it.expectedValue) else tr(Res.string.event_script_x, it.script) },
                create = { file.triggers.lastOrNull() ?: Trigger(0, 0, 0, 1, 1, 0, 0, 0) },
            ) { t, set -> TriggerForm(t, set) }
            val signTypes = stringArrayResource(Res.array.list_sign_types)
            EventSection(tr(Res.string.event_signs_boards_and_hidden_items), null, file.spawnables, { model.update { f -> f.copy(spawnables = it) } }, csv = Spawnable.CSV,
                summary = { sp -> tr(Res.string.event_x_script_x, signTypes.getOrElse(sp.type) { n -> tr(Res.string.event_type_x, n) }, sp.script) },
                create = { file.spawnables.lastOrNull() ?: Spawnable(0, 0, 0, 0, 0, 0, 0, 0, 0) },
            ) { s, set -> SpawnableForm(s, set) }
        }
    }
}

/** Writes the events of every map as four CSV files beside the chosen name: `<name>_objects.csv`, `_warps`, `_triggers` and `_signs`. */
@Composable
private fun ExportAllEvents(files: List<EventFile>, labels: EventLabels) {
    var message by remember { mutableStateOf<String?>(null) }
    var failed by remember { mutableStateOf(false) }
    OutlinedButton(onClick = {
        val path = pickFile(tr(Res.string.event_export_all_name), FileDialog.SAVE, ".csv") ?: return@OutlinedButton
        val stem = path.fileName.toString().removeSuffix(".csv")
        runCatching {
            for ((kind, suffix) in listOf(EventKind.OVERWORLD to "objects", EventKind.WARP to "warps", EventKind.TRIGGER to "triggers", EventKind.SIGN to "signs")) {
                Files.writeString(path.resolveSibling("${stem}_$suffix.csv"), EventCsv.export(files, kind) { labels.label(it) })
            }
        }.onSuccess { failed = false; message = tr(Res.string.csv_buttons_exported_to_x, "${stem}_*.csv") }
            .onFailure { failed = true; message = tr(Res.string.csv_buttons_export_failed_x, it.message) }
    }) { Text(stringResource(Res.string.event_export_all_csv)) }
    message?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = if (failed) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant) }
}

/** A list of events as collapsible rows with add, duplicate and remove. */
@Composable
private fun <T> EventSection(
    title: String,
    subtitle: String?,
    items: List<T>,
    onChange: (List<T>) -> Unit,
    summary: (T) -> String,
    create: () -> T,
    leading: (@Composable (T) -> Unit)? = null,
    csv: RecordCsv<T>? = null,
    onRemove: (Int) -> Unit = { i -> onChange(items.filterIndexed { k, _ -> k != i }) },
    form: @Composable (T, (T) -> Unit) -> Unit,
) {
    var open by remember { mutableStateOf<Int?>(null) }
    SectionCard(title, subtitle = subtitle, actions = {
        if (csv != null) CsvButtons(csv, title, { items }, { "" }) { change -> onChange(change(items)) }
        Chip(items.size.toString())
    }) {
        if (items.isEmpty()) Text(stringResource(Res.string.building_none), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        items.forEachIndexed { i, item ->
            Row(Modifier.fillMaxWidth().clickable { open = if (open == i) null else i }.padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(if (open == i) "▾" else "▸", color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text("%02d".format(i), style = io.github.legendaryredfox.foxhg.app.ui.Fox.mono, color = MaterialTheme.colorScheme.onSurfaceVariant)
                leading?.invoke(item)
                Text(summary(item), Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                TextButton(onClick = { onChange(items + item); open = items.size }) { Text(stringResource(Res.string.map_duplicate)) }
                TextButton(onClick = { onRemove(i); open = null }) { Text(stringResource(Res.string.learnset_remove)) }
            }
            if (open == i) Column(Modifier.padding(start = 24.dp, bottom = 8.dp)) { form(item) { changed -> onChange(items.toMutableList().also { it[i] = changed }) } }
        }
        Button(onClick = { onChange(items + create()); open = items.size }) { Text(stringResource(Res.string.encounter_add)) }
    }
}

@Composable
internal fun PositionFields(x: Int, y: Int, onX: (Int) -> Unit, onY: (Int) -> Unit) {
    NumberField(stringResource(Res.string.headbutt_x), x, 0..65535, onX, Modifier.width(100.dp))
    NumberField(stringResource(Res.string.headbutt_y), y, 0..65535, onY, Modifier.width(100.dp))
    Chip(stringResource(Res.string.event_cell_x_x_tile_x_x, x / MAP_SIZE, y / MAP_SIZE, x % MAP_SIZE, y % MAP_SIZE))
}

@Composable
internal fun OverworldForm(o: OverworldEvent, set: (OverworldEvent) -> Unit) = FieldFlow {
    NumberField(stringResource(Res.string.event_object_id), o.id, 0..65535, { set(o.copy(id = it)) })
    OverworldIcon(o.spriteEntry, o.orientation, 40.dp)
    NumberField(stringResource(Res.string.event_sprite_entry), o.spriteEntry, 0..65535, { set(o.copy(spriteEntry = it)) })
    NumberField(stringResource(Res.string.event_script_65535_alias), o.script, 0..65535, { set(o.copy(script = it)) }, Modifier.width(170.dp))
    NumberField(stringResource(Res.string.move_type), o.type, 0..65535, { set(o.copy(type = it)) })
    Chip(stringArrayResource(Res.array.list_overworld_types).getOrNull(OverworldEvent.TYPES.keys.indexOf(o.type)) ?: stringResource(Res.string.event_other))
    NumberField(stringResource(Res.string.trainer_flag_bulk_flag), o.flag, 0..65535, { set(o.copy(flag = it)) })
    NumberField(stringResource(Res.string.event_movement), o.movement, 0..65535, { set(o.copy(movement = it)) })
    NumberField(stringResource(Res.string.new_save_facing), o.orientation, 0..65535, { set(o.copy(orientation = it)) })
    NumberField(stringResource(Res.string.event_sight_range), o.sightRange, 0..65535, { set(o.copy(sightRange = it)) })
    NumberField(stringResource(Res.string.event_x_range), o.xRange, 0..65535, { set(o.copy(xRange = it)) })
    NumberField(stringResource(Res.string.event_y_range), o.yRange, 0..65535, { set(o.copy(yRange = it)) })
    PositionFields(o.x, o.y, { set(o.copy(x = it)) }, { set(o.copy(y = it)) })
    NumberField(stringResource(Res.string.town_map_height), o.z, Int.MIN_VALUE..Int.MAX_VALUE, { set(o.copy(z = it)) }, Modifier.width(130.dp))
    NumberField(stringResource(Res.string.event_unknown_1), o.unknown1, 0..65535, { set(o.copy(unknown1 = it)) })
    NumberField(stringResource(Res.string.event_unknown_2), o.unknown2, 0..65535, { set(o.copy(unknown2 = it)) })
}

@Composable
internal fun WarpForm(w: Warp, labels: EventLabels, set: (Warp) -> Unit) = FieldFlow {
    NumberField(stringResource(Res.string.event_target_header), w.header, 0..65535, { set(w.copy(header = it)) }, Modifier.width(120.dp))
    Chip(labels.mapName(w.header))
    NumberField(stringResource(Res.string.event_anchor), w.anchor, 0..65535, { set(w.copy(anchor = it)) })
    PositionFields(w.x, w.y, { set(w.copy(x = it)) }, { set(w.copy(y = it)) })
    NumberField(stringResource(Res.string.town_map_height), w.height.toInt(), Int.MIN_VALUE..Int.MAX_VALUE, { set(w.copy(height = it.toLong() and 0xFFFFFFFFL)) }, Modifier.width(130.dp))
}

@Composable
internal fun TriggerForm(t: Trigger, set: (Trigger) -> Unit) = FieldFlow {
    NumberField(stringResource(Res.string.event_script), t.script, 0..65535, { set(t.copy(script = it)) })
    NumberField(stringResource(Res.string.event_variable_0_always), t.variable, 0..65535, { set(t.copy(variable = it)) }, Modifier.width(170.dp))
    NumberField(stringResource(Res.string.event_expected_value), t.expectedValue, 0..65535, { set(t.copy(expectedValue = it)) }, Modifier.width(130.dp))
    PositionFields(t.x, t.y, { set(t.copy(x = it)) }, { set(t.copy(y = it)) })
    NumberField(stringResource(Res.string.town_map_width), t.width, 0..65535, { set(t.copy(width = it)) })
    NumberField(stringResource(Res.string.town_map_height), t.height, 0..65535, { set(t.copy(height = it)) })
    NumberField(stringResource(Res.string.building_z), t.z, 0..65535, { set(t.copy(z = it)) })
}

@Composable
internal fun SpawnableForm(s: Spawnable, set: (Spawnable) -> Unit) = FieldFlow {
    PickerField(stringResource(Res.string.move_type), s.type.coerceAtMost(Spawnable.TYPES.lastIndex), stringArrayResource(Res.array.list_sign_types), { set(s.copy(type = it)) })
    NumberField(stringResource(Res.string.event_script), s.script, 0..65535, { set(s.copy(script = it)) })
    NumberField(stringResource(Res.string.new_save_facing), s.direction, 0..65535, { set(s.copy(direction = it)) })
    PositionFields(s.x, s.y, { set(s.copy(x = it)) }, { set(s.copy(y = it)) })
    NumberField(stringResource(Res.string.town_map_height), s.z, Int.MIN_VALUE..Int.MAX_VALUE, { set(s.copy(z = it)) }, Modifier.width(130.dp))
    NumberField(stringResource(Res.string.event_unknown_2), s.unknown2, 0..65535, { set(s.copy(unknown2 = it)) })
    NumberField(stringResource(Res.string.event_unknown_4), s.unknown4, 0..65535, { set(s.copy(unknown4 = it)) })
    NumberField(stringResource(Res.string.event_unknown_5), s.unknown5, 0..65535, { set(s.copy(unknown5 = it)) })
}
