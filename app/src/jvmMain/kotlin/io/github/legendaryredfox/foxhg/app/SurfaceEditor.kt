package io.github.legendaryredfox.foxhg.app

import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import io.github.legendaryredfox.foxhg.app.resources.*
import io.github.legendaryredfox.foxhg.app.ui.Chip
import io.github.legendaryredfox.foxhg.app.ui.DecimalField
import io.github.legendaryredfox.foxhg.app.ui.FieldFlow
import io.github.legendaryredfox.foxhg.app.ui.PickerField
import io.github.legendaryredfox.foxhg.app.ui.SectionCard
import io.github.legendaryredfox.foxhg.app.ui.ToggleChip
import io.github.legendaryredfox.foxhg.core.data.map.MapFile
import io.github.legendaryredfox.foxhg.core.data.map.SurfacePlate
import kotlin.math.round
import org.jetbrains.compose.resources.stringResource

/** How far from the middle of the map a side of a plate can be; some of the game reach into the next map. */
private const val EDGE = 32.0

/** The least width of a plate. */
private const val LEAST = 0.0625

/**
 * The walking surface of a map: the heights the player and the others walk at, apart from the model that is drawn. The plates are picked from a
 * list or in the 3D view; sides are tiles from the middle of the map like the places of buildings.
 */
@Composable
fun SurfaceCard(model: MapEditorModel, map: MapFile) {
    val index = model.maps.selectedIndex
    val plates = remember(map) { model.surfaceOf(index)?.surface } ?: return
    val selected = model.selectedPlate?.takeIf { it in plates.indices }
    fun fitted(plate: SurfacePlate) = plate.fitted(model.pictures.heights(index))
    SectionCard(stringResource(Res.string.surface_title), subtitle = stringResource(Res.string.surface_about), actions = { Chip(plates.size.toString()) }) {
        FieldFlow {
            PickerField(stringResource(Res.string.surface_plate), (selected ?: -1) + 1, listOf(stringResource(Res.string.surface_none)) + plates.mapIndexed { i, p -> nameOf(i, p) }, { model.selectedPlate = (it - 1).takeIf { i -> i >= 0 } }, Modifier.width(320.dp), tag = "Plate")
            ToggleChip(stringResource(Res.string.surface_pick), model.pickPlates, { model.pickPlates = it }, Modifier.testTag("chip:Pick plates"))
            OutlinedButton(onClick = { model.addPlate(newPlate(model).let { fitted(it) ?: it }) }, modifier = Modifier.testTag("add-plate")) { Text(stringResource(Res.string.surface_add)) }
            OutlinedButton(onClick = { selected?.let { model.addPlate(plates[it]) } }, enabled = selected != null, modifier = Modifier.testTag("duplicate-plate")) { Text(stringResource(Res.string.surface_duplicate)) }
            OutlinedButton(onClick = { selected?.let(model::removePlate) }, enabled = selected != null && plates.size > 1, modifier = Modifier.testTag("remove-plate")) { Text(stringResource(Res.string.surface_remove)) }
        }
        if (selected != null) {
            val p = plates[selected]
            fun tiles(side: Int) = side / 65536.0
            FieldFlow {
                DecimalField(stringResource(Res.string.surface_west), tiles(p.west), -EDGE..tiles(p.east) - LEAST, { v -> model.updatePlate(selected) { it.resized(west = v) } }, tag = "West")
                DecimalField(stringResource(Res.string.surface_north), tiles(p.north), -EDGE..tiles(p.south) - LEAST, { v -> model.updatePlate(selected) { it.resized(north = v) } }, tag = "North")
                DecimalField(stringResource(Res.string.surface_east), tiles(p.east), tiles(p.west) + LEAST..EDGE, { v -> model.updatePlate(selected) { it.resized(east = v) } }, tag = "East")
                DecimalField(stringResource(Res.string.surface_south), tiles(p.south), tiles(p.north) + LEAST..EDGE, { v -> model.updatePlate(selected) { it.resized(south = v) } }, tag = "South")
            }
            FieldFlow {
                DecimalField(stringResource(Res.string.surface_height), p.height ?: 0.0, -512.0..512.0, { v -> model.updatePlate(selected) { it.raised(height = v) } }, Modifier.width(150.dp), tag = "Plate height")
                DecimalField(stringResource(Res.string.surface_rise_east), shown(p.riseEast), -512.0..512.0, { v -> model.updatePlate(selected) { it.raised(riseEast = v) } }, Modifier.width(150.dp), tag = "Rise east")
                DecimalField(stringResource(Res.string.surface_rise_south), shown(p.riseSouth), -512.0..512.0, { v -> model.updatePlate(selected) { it.raised(riseSouth = v) } }, Modifier.width(150.dp), tag = "Rise south")
                OutlinedButton(onClick = { fitted(p)?.let { new -> model.updatePlate(selected) { new } } }, modifier = Modifier.testTag("fit-plate")) { Text(stringResource(Res.string.surface_fit)) }
            }
        }
        model.surfaceError?.let { Text(it, Modifier.testTag("surface-error"), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error) }
    }
}

/** A plate of 4 x 4 tiles where the 3D view looks. */
private fun newPlate(model: MapEditorModel): SurfacePlate {
    val x = round(model.camera.targetX).coerceIn(-14.0, 14.0)
    val z = round(model.camera.targetZ).coerceIn(-14.0, 14.0)
    return SurfacePlate.flat(x - 2, z - 2, x + 2, z + 2, 0.0)
}

/** A rise without the small error the stored direction of a plate has. */
private fun shown(rise: Double) = round(rise * 100) / 100

private fun nameOf(index: Int, p: SurfacePlate): String {
    val sides = listOf(p.west, p.north, p.east, p.south).map { it / 65536.0 }
    val slope = if (p.normal.x == 0 && p.normal.z == 0) "" else " ⟋"
    return "%d  (%.1f, %.1f) – (%.1f, %.1f)  %.2f%s".format(index, sides[0], sides[1], sides[2], sides[3], p.height ?: 0.0, slope)
}
