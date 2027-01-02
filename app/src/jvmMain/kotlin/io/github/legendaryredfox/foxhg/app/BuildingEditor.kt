package io.github.legendaryredfox.foxhg.app

import org.jetbrains.compose.resources.stringResource
import io.github.legendaryredfox.foxhg.app.resources.*
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.produceState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.awt.FileDialog
import kotlin.math.round
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import io.github.legendaryredfox.foxhg.app.ui.Chip
import io.github.legendaryredfox.foxhg.app.ui.DecimalField
import io.github.legendaryredfox.foxhg.app.ui.FieldFlow
import io.github.legendaryredfox.foxhg.app.ui.Fox
import io.github.legendaryredfox.foxhg.app.ui.NumberField
import io.github.legendaryredfox.foxhg.app.ui.SectionCard
import io.github.legendaryredfox.foxhg.app.ui.ToggleChip
import io.github.legendaryredfox.foxhg.core.data.map.Building
import io.github.legendaryredfox.foxhg.core.data.map.FixedPos
import io.github.legendaryredfox.foxhg.core.data.map.MapFile
import io.github.legendaryredfox.foxhg.core.graphics.BuildingTiles

/**
 * The buildings of a map: the list, and the fields of the selected one. Positions are tiles from the map's centre; y is the height.
 * [under] are the tiles the selected one needs, once they are known.
 */
@Composable
fun BuildingCard(model: MapEditorModel, map: MapFile, under: BuildingTiles.Under?) {
    val index = model.maps.selectedIndex
    val names = remember(model, index) { model.pictures.buildingModels(index) }
    val loaded = model.loadedModels(index)
    val full = map.buildings.size >= Building.MAX
    val selected = model.selectedBuilding?.takeIf { it in map.buildings.indices }
    SectionCard(
        stringResource(Res.string.building_buildings),
        subtitle = stringResource(Res.string.building_3d_models_placed_on_the_map_select),
        actions = { Chip(map.buildings.size.toString()) },
    ) {
        FieldFlow {
            ToggleChip(stringResource(Res.string.building_move_here), model.moveBuildings, { model.moveBuildings = it }, Modifier.testTag("chip:Move here"))
            ToggleChip(stringResource(Res.string.building_snap), model.snapBuildings, { model.snapBuildings = it }, Modifier.testTag("chip:Snap"))
            ToggleChip(stringResource(Res.string.building_move_along), model.moveAlong, { model.moveAlong = it }, Modifier.testTag("chip:Move along"))
            OutlinedButton(enabled = !full, onClick = { model.addBuilding(map.buildings.getOrNull(selected ?: -1)?.modelId?.toInt() ?: map.buildings.lastOrNull()?.modelId?.toInt() ?: 0, 0.5, 0.5) }) { Text(stringResource(Res.string.building_add_building)) }
            OutlinedButton(onClick = { selected?.let(model::duplicateBuilding) }, enabled = selected != null && !full) { Text(stringResource(Res.string.building_duplicate_building)) }
            OutlinedButton(onClick = { selected?.let(model::removeBuilding) }, enabled = selected != null) { Text(stringResource(Res.string.building_remove_building)) }
        }
        if (model.moveAlong) Text(stringResource(Res.string.building_move_along_note), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        if (full) Text(stringResource(Res.string.building_full_x, Building.MAX), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        if (map.buildings.isEmpty()) Text(stringResource(Res.string.building_none), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        map.buildings.forEachIndexed { i, b ->
            Row(
                Modifier.fillMaxWidth().testTag("building:$i")
                    .background(if (i == selected) MaterialTheme.colorScheme.primaryContainer else androidx.compose.ui.graphics.Color.Transparent, MaterialTheme.shapes.small)
                    .clickable { model.selectedBuilding = i }.padding(horizontal = 8.dp, vertical = 3.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                BuildingPreview(model, index, b.modelId.toInt(), 28)
                Text(
                    "%02d  %d %s (%.2f, %.2f, %.2f)".format(i, b.modelId, names.getOrNull(b.modelId.toInt()) ?: "", b.x.value, b.y.value, b.z.value), style = Fox.mono,
                    color = if (loaded != null && b.modelId.toInt() !in loaded) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface,
                )
            }
        }
        UnusedModels(model, index, names)
        if (selected != null) {
            val b = map.buildings[selected]
            var browsing by remember(selected) { mutableStateOf(false) }
            var exported: String? by remember(index, b.modelId) { mutableStateOf(null) }
            FieldFlow {
                BuildingPreview(model, index, b.modelId.toInt(), 72)
                OutlinedButton(onClick = { browsing = !browsing }, modifier = Modifier.testTag("browse-models")) { Text(if (browsing) stringResource(Res.string.building_close_models) else stringResource(Res.string.building_browse_models)) }
                OutlinedButton(
                    onClick = {
                        val target = pickFile(tr(Res.string.building_export_model), FileDialog.SAVE, ".glb") ?: return@OutlinedButton
                        exported = model.exportModelGlb(index, b.modelId.toInt(), target)
                    },
                    modifier = Modifier.testTag("export-building"),
                ) { Text(stringResource(Res.string.building_export_model)) }
                NumberField(stringResource(Res.string.building_model), b.modelId.toInt(), 0..maxOf(1, names.size - 1), { v -> model.updateBuilding(selected) { it.copy(modelId = v.toLong()) } }, Modifier.width(100.dp))
                DecimalField(stringResource(Res.string.headbutt_x), b.x.value, -512.0..512.0, { v -> model.updateBuilding(selected) { it.copy(x = FixedPos.of(v)) } })
                DecimalField(stringResource(Res.string.town_map_height), b.y.value, -512.0..512.0, { v -> model.updateBuilding(selected) { it.copy(y = FixedPos.of(v)) } })
                DecimalField(stringResource(Res.string.building_z), b.z.value, -512.0..512.0, { v -> model.updateBuilding(selected) { it.copy(z = FixedPos.of(v)) } })
            }
            exported?.let { Text(it, Modifier.testTag("export-building-status"), style = MaterialTheme.typography.bodySmall) }
            if (loaded != null && b.modelId.toInt() !in loaded) {
                Text(stringResource(Res.string.building_not_loaded_x, b.modelId), Modifier.testTag("model-not-loaded"), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                OutlinedButton(onClick = { model.loadModel(index, b.modelId.toInt()) }, modifier = Modifier.testTag("load-model")) { Text(stringResource(Res.string.building_load_model)) }
            }
            model.loadNote?.takeIf { it.map == index && it.model == b.modelId.toInt() }?.let {
                Text(it.text, Modifier.testTag("load-note"), style = MaterialTheme.typography.bodySmall, color = if (it.ok) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.error)
            }
            val own = remember(model, index, b.modelId) { model.startable(index, b.modelId.toInt()) }
            if (own.started.isNotEmpty()) {
                FieldFlow {
                    own.started.indices.forEach { i ->
                        val name = if (own.isDoor) stringResource(if (i == 0) Res.string.building_open_door else Res.string.building_close_door) else stringResource(Res.string.building_play_x, i + 1)
                        ToggleChip(name, i in model.started3d[selected].orEmpty(), { model.toggleAnimation(selected, i, own.once) }, Modifier.testTag("play:$i"))
                    }
                }
                Text(stringResource(Res.string.building_play_note), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if (browsing) ModelBrowser(model, index, names, loaded, b.modelId.toInt()) { id -> model.updateBuilding(selected) { it.copy(modelId = id.toLong()) } }
            FieldFlow {
                OutlinedButton(onClick = { model.setTilesUnder(selected, true) }, enabled = under?.tiles?.isNotEmpty() == true, modifier = Modifier.testTag("block-tiles")) { Text(stringResource(Res.string.building_block_tiles)) }
                OutlinedButton(onClick = { model.setTilesUnder(selected, false) }, enabled = under?.tiles?.isNotEmpty() == true, modifier = Modifier.testTag("free-tiles")) { Text(stringResource(Res.string.building_free_tiles)) }
                val usage = model.usage(index)
                val doors = under?.doors(map) ?: emptyList()
                OutlinedButton(onClick = { usage?.let { model.addDoorWarps(it, doors) } }, enabled = doors.isNotEmpty() && model.eventsOf(usage) != null, modifier = Modifier.testTag("door-warp")) { Text(stringResource(Res.string.building_door_warp)) }
            }
            if (under != null) Text(
                when {
                    under.tiles.isEmpty() -> stringResource(Res.string.building_tiles_none)
                    under.examples == 0 -> stringResource(Res.string.building_tiles_shape_x, under.tiles.count { it.blocked })
                    else -> stringResource(Res.string.building_tiles_game_x, under.tiles.count { it.blocked }, under.examples)
                },
                Modifier.testTag("tiles-note"), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            FieldFlow {
                DecimalField(stringResource(Res.string.building_rotation_x), degrees(b.rotationX), 0.0..360.0, { v -> model.updateBuilding(selected) { it.copy(rotationX = Building.rotation(v)) } }, tag = "Rotation X")
                DecimalField(stringResource(Res.string.building_rotation_y), degrees(b.rotationY), 0.0..360.0, { v -> model.updateBuilding(selected) { it.copy(rotationY = Building.rotation(v)) } }, tag = "Rotation Y")
                DecimalField(stringResource(Res.string.building_rotation_z), degrees(b.rotationZ), 0.0..360.0, { v -> model.updateBuilding(selected) { it.copy(rotationZ = Building.rotation(v)) } }, tag = "Rotation Z")
                DecimalField(stringResource(Res.string.building_scale_x), Building.factor(b.scaleX), 0.0..100.0, { v -> model.updateBuilding(selected) { it.copy(scaleX = Building.scale(v)) } }, tag = "Scale X")
                DecimalField(stringResource(Res.string.building_scale_y), Building.factor(b.scaleY), 0.0..100.0, { v -> model.updateBuilding(selected) { it.copy(scaleY = Building.scale(v)) } }, tag = "Scale Y")
                DecimalField(stringResource(Res.string.building_scale_z), Building.factor(b.scaleZ), 0.0..100.0, { v -> model.updateBuilding(selected) { it.copy(scaleZ = Building.scale(v)) } }, tag = "Scale Z")
            }
            Text(stringResource(if (model.pictures.turnsBuildings) Res.string.building_rotation_on else Res.string.building_rotation_off), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

/** A stored rotation in degrees with the two decimals it is good for, so what was typed is what stays in the field. */
private fun degrees(rotation: Long): Double = round(Building.degrees(rotation) * 100) / 100

/** The building models the map loads, or all there are for it, as pictures; click one to use it. */
@Composable
private fun ModelBrowser(model: MapEditorModel, map: Int, names: List<String?>, loaded: Set<Int>?, current: Int, onPick: (Int) -> Unit) {
    var onlyLoaded by remember(map) { mutableStateOf(true) }
    val shown = names.indices.filter { !onlyLoaded || loaded == null || it in loaded }
    if (loaded != null) ToggleChip(stringResource(Res.string.building_only_loaded), onlyLoaded, { onlyLoaded = it }, Modifier.testTag("chip:Only loaded"))
    ModelGrid(model, map, names, shown, current, 260, "model", onPick)
}

/** The building models the map loads that no building uses, to take them out of its area again. */
@Composable
private fun UnusedModels(model: MapEditorModel, map: Int, names: List<String?>) {
    var open by remember(map) { mutableStateOf(false) }
    var picked: Int? by remember(map) { mutableStateOf(null) }
    OutlinedButton(onClick = { open = !open }, modifier = Modifier.testTag("unused-models")) { Text(stringResource(if (open) Res.string.building_unused_close else Res.string.building_unused_open)) }
    if (open) {
        val unused = remember(model.maps.records, model.loadedModels(map), map) { model.unusedModels(map).toList() }
        val id = picked?.takeIf { it in unused }
        Text(stringResource(if (unused.isEmpty()) Res.string.building_unused_none else Res.string.building_unused_note), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        if (unused.isNotEmpty()) {
            ModelGrid(model, map, names, unused, id ?: -1, 180, "unused") { picked = it }
            OutlinedButton(onClick = { id?.let { model.unloadModel(map, it) } }, enabled = id != null, modifier = Modifier.testTag("unload-model")) { Text(stringResource(Res.string.building_unload_model)) }
        }
    }
    model.unloadNote?.takeIf { it.map == map }?.let {
        Text(it.text, Modifier.testTag("unload-note"), style = MaterialTheme.typography.bodySmall, color = if (it.ok) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.error)
    }
}

/** The building models [shown] as pictures with number and name; the test tags start with [tag]. Only the rows on screen are drawn. */
@Composable
private fun ModelGrid(model: MapEditorModel, map: Int, names: List<String?>, shown: List<Int>, current: Int, height: Int, tag: String, onPick: (Int) -> Unit) {
    LazyVerticalGrid(GridCells.Adaptive(76.dp), Modifier.fillMaxWidth().height(height.dp).testTag("$tag-browser"), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        items(shown) { id ->
            Column(
                Modifier.testTag("$tag:$id")
                    .background(if (id == current) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.4f), MaterialTheme.shapes.small)
                    .clickable { onPick(id) }.padding(4.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                BuildingPreview(model, map, id, 64)
                Text(id.toString(), style = Fox.mono, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(names.getOrNull(id) ?: "", style = MaterialTheme.typography.labelSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

@Composable
private fun BuildingPreview(model: MapEditorModel, map: Int, modelId: Int, size: Int) {
    val bitmap by produceState<androidx.compose.ui.graphics.ImageBitmap?>(null, map, modelId) { value = withContext(Dispatchers.Default) { model.pictures.buildingPreview(map, modelId) } }
    val ready = bitmap
    Canvas(Modifier.size(size.dp).testTag("building-preview")) {
        if (ready != null) drawImage(ready, IntOffset.Zero, IntSize(ready.width, ready.height), IntOffset.Zero, IntSize(this.size.width.toInt(), this.size.height.toInt()), filterQuality = FilterQuality.Medium)
    }
}
