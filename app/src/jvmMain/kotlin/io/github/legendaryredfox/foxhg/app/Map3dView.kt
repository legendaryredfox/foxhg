package io.github.legendaryredfox.foxhg.app

import org.jetbrains.compose.resources.stringResource
import io.github.legendaryredfox.foxhg.app.resources.*
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.input.pointer.isCtrlPressed
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.isPrimaryPressed
import androidx.compose.ui.input.pointer.isSecondaryPressed
import androidx.compose.ui.input.pointer.onPointerEvent
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import io.github.legendaryredfox.foxhg.app.ui.ToggleChip
import io.github.legendaryredfox.foxhg.core.data.map.Building
import io.github.legendaryredfox.foxhg.core.data.map.MapFile
import io.github.legendaryredfox.foxhg.core.graphics.Camera3d
import io.github.legendaryredfox.foxhg.core.graphics.MapAnimations
import io.github.legendaryredfox.foxhg.core.graphics.MapScenes
import io.github.legendaryredfox.foxhg.core.graphics.Render3d
import java.awt.FileDialog
import kotlin.math.abs
import kotlin.math.tan
import kotlin.time.TimeSource
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

internal const val VIEW_WIDTH = 640
internal const val VIEW_HEIGHT = 400

/** A moving view shows a picture this often, and rests at least so long after each, so a slow computer still has time for the rest of the app. */
internal const val FRAME_MILLIS = 66L
internal const val MIN_PAUSE_MILLIS = 15L

/** The times of the day the light can be seen at: noon, half past six in the evening and ten at night. */
internal val TIMES = listOf(Res.string.map3d_view_light_day to MapScenes.NOON, Res.string.map3d_view_light_evening to 37 * 1800, Res.string.map3d_view_light_night to 22 * 3600)

/** Building [index] picked up at a point of [height] that is ([dx], [dz]) tiles from where the building stands. */
private class Grab(val index: Int, val building: Building, val height: Double, val dx: Double, val dz: Double) {
    /** Where the building goes when the pointer is at [pointer] in a view of [size] that shows [picture]; null when it points above the horizon. */
    fun under(picture: Render3d, pointer: Offset, size: IntSize): Pair<Double, Double>? =
        picture.levelAt(pointer.x.toDouble() * picture.image.width / size.width, pointer.y.toDouble() * picture.image.height / size.height, height)?.let { it[0] - dx to it[1] - dz }
}

/** The selected building of [model] when it is what [picture] shows under [pointer]. */
private fun grab(picture: Render3d, pointer: Offset, size: IntSize, model: MapEditorModel): Grab? {
    val index = model.selectedBuilding ?: return null
    val px = (pointer.x * picture.image.width / size.width).toInt()
    val py = (pointer.y * picture.image.height / size.height).toInt()
    val building = model.maps.selected?.buildings?.getOrNull(index)?.takeIf { picture.tagAt(px, py) == index } ?: return null
    val point = picture.pointAt(px, py) ?: return null
    return Grab(index, building, point[1], point[0] - building.x.value, point[2] - building.z.value)
}

/**
 * The 3D view of a map: drag to turn and tilt, right drag to pan, Ctrl + wheel to zoom. A click (no drag) selects the building
 * under the pointer, or with "Move here" on puts the selected building on the ground there. Dragging the selected building moves it
 * at its height; it is written when the button is let go, so a drag is one step to undo. The picture is drawn at half
 * size while the view moves, so it follows the pointer.
 */
@OptIn(ExperimentalComposeUiApi::class)
@Composable
fun Map3dView(model: MapEditorModel, map: Int) {
    val camera = model.camera
    var moving by remember { mutableStateOf(false) }
    var exported by remember(map) { mutableStateOf<String?>(null) }
    var held by remember(map) { mutableStateOf<Pair<Int, Building>?>(null) } // the building being dragged, where it is now
    val stored = model.maps.records.getOrNull(map)?.buildings ?: emptyList()
    val buildings = held?.let { (index, b) -> stored.mapIndexed { i, old -> if (i == index) b else old } } ?: stored
    val selected = model.selectedBuilding ?: Render3d.NOTHING
    val started = remember(map, model.animate3d) { TimeSource.Monotonic.markNow() }
    val rendered by produceState<MapPictures.Render3dBitmap?>(null, map, camera, moving, buildings, selected, model.time3d, model.animate3d, model.started3d) {
        val scale = if (moving) 2 else 1 // half size while moving
        suspend fun show(tick: Int?): Boolean {
            val now = model.startedNow()
            value = withContext(Dispatchers.Default) { model.pictures.render3d(map, camera, VIEW_WIDTH / scale, VIEW_HEIGHT / scale, buildings, selected, model.time3d, tick, now) }
            return model.isMoving(map, now)
        }
        while (true) {
            val begin = TimeSource.Monotonic.markNow()
            val goesOn = show(if (model.animate3d) (started.elapsedNow().inWholeMilliseconds * MapAnimations.TICKS_PER_SECOND / 1000).toInt() else null)
            if (!goesOn && !model.animate3d) break
            delay((FRAME_MILLIS - begin.elapsedNow().inWholeMilliseconds).coerceAtLeast(MIN_PAUSE_MILLIS))
        }
    }
    val current by rememberUpdatedState(rendered)
    val surface = remember(model.maps.records.getOrNull(map)) { model.surfaceOf(map) }
    val currentSurface by rememberUpdatedState(surface)
    val usage = model.usage(map)
    val events = model.eventsOf(usage)
    val mapFile = model.maps.records.getOrNull(map)
    val heights by produceState(FloatArray(MapFile.SIZE * MapFile.SIZE), map) { value = withContext(Dispatchers.Default) { model.pictures.heights(map) } }
    // The markers of the picture that is on screen; the click handler and the drawing use the same ones.
    val markers = remember(rendered, events, usage, model.show3dEvents) {
        val r = rendered
        if (r != null && events != null && usage != null && model.show3dEvents) eventMarkers(r.picture, events, usage, heights) else emptyList()
    }
    val currentMarkers by rememberUpdatedState(markers)
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Canvas(
            Modifier.size(VIEW_WIDTH.dp, VIEW_HEIGHT.dp).clipToBounds().testTag("map3d")
                .semantics { stateDescription = "yaw %.2f pitch %.2f distance %.1f x %.1f z %.1f".format(camera.yaw, camera.pitch, camera.distance, camera.targetX, camera.targetZ) }
                .pointerInput(map) {
                    awaitPointerEventScope {
                        var start = Offset.Zero
                        var last = Offset.Zero
                        var dragged = false
                        var pan = false
                        var grabbed: Grab? = null
                        while (true) {
                            val event = awaitPointerEvent()
                            val change = event.changes.first()
                            when (event.type) {
                                PointerEventType.Press -> {
                                    start = change.position; last = change.position; dragged = false; pan = event.buttons.isSecondaryPressed
                                    grabbed = if (pan || model.moveBuildings || model.pickPlates) null else current?.picture?.let { grab(it, change.position, size, model) }
                                }
                                PointerEventType.Move -> if (event.buttons.isPrimaryPressed || event.buttons.isSecondaryPressed) {
                                    if (!dragged && (change.position - start).getDistance() > 4f) { dragged = true; moving = true }
                                    val g = grabbed
                                    if (dragged && g != null) {
                                        val at = current?.picture?.let { g.under(it, change.position, size) }
                                        if (at != null) held = g.index to model.placedBuilding(g.building, at.first, at.second)
                                    } else if (dragged) {
                                        val d = change.position - last
                                        val now = model.camera // read again: the pointer block outlives recompositions
                                        model.camera = if (pan) {
                                            // One pixel of the picture is this many tiles at the target's distance.
                                            val tiles = 2 * now.distance * tan(now.fov / 2) / size.height
                                            now.panned(-d.x * tiles, d.y * tiles)
                                        } else now.with(yaw = now.yaw - d.x * 0.008, pitch = now.pitch + d.y * 0.008)
                                    }
                                    last = change.position
                                }
                                PointerEventType.Release -> {
                                    held?.let { (index, b) -> model.putBuilding(index, b) }
                                    held = null
                                    grabbed = null
                                    if (!dragged && !pan) current?.let { r ->
                                        val px = (change.position.x * r.picture.image.width / size.width).toInt()
                                        val py = (change.position.y * r.picture.image.height / size.height).toInt()
                                        val marker = if (model.pickPlates) null else markerAt(currentMarkers, change.position.x.toDouble() * r.picture.image.width / size.width, change.position.y.toDouble() * r.picture.image.height / size.height, 14.0 * r.picture.image.width / size.width)
                                        if (marker != null) {
                                            model.selectedEvent = marker.kind to marker.index
                                            model.tool = MapTool.EVENTS
                                            dragged = false; moving = false
                                            return@let
                                        }
                                        val tag = r.picture.tagAt(px, py)
                                        val ground = r.picture.pointAt(px, py)
                                        if (model.pickPlates) {
                                            ground?.let { model.selectedPlate = currentSurface?.plateAt(it[0], it[2], it[1]) }
                                            moving = false
                                            return@let
                                        }
                                        val chosen = model.selectedBuilding
                                        if (model.moveBuildings && chosen != null && ground != null) {
                                            model.maps.selected?.buildings?.getOrNull(chosen)?.let { model.putBuilding(chosen, model.placedBuilding(it, ground[0], ground[2])) }
                                        } else model.selectedBuilding = tag.takeIf { it >= 0 }
                                    }
                                    dragged = false
                                    moving = false
                                }
                                else -> {}
                            }
                        }
                    }
                }
                .onPointerEvent(PointerEventType.Scroll) { event ->
                    // Plain scrolling belongs to the page; only Ctrl + wheel zooms.
                    if (!event.keyboardModifiers.isCtrlPressed) return@onPointerEvent
                    val delta = event.changes.firstOrNull()?.scrollDelta?.y ?: 0f
                    model.camera = model.camera.let { it.with(distance = it.distance * (1 + delta * 0.08)) }
                    // Zooming used the wheel turn: without this the page around the view scrolls as well.
                    event.changes.forEach { it.consume() }
                },
        ) {
            val r = rendered ?: return@Canvas
            val b = r.bitmap
            drawImage(b, IntOffset.Zero, IntSize(b.width, b.height), IntOffset.Zero, IntSize(size.width.toInt(), size.height.toInt()), filterQuality = FilterQuality.Medium)
            val scale = size.width / r.picture.image.width
            if ((model.show3dSurface || model.pickPlates) && surface != null) drawSurface(r.picture, surface, model.selectedPlate, scale)
            if (model.show3dCollision && mapFile != null) drawCollision(r.picture, mapFile, heights, scale)
            if (events != null) drawMarkers(markers, events, model.selectedEvent, scale)
        }
        @OptIn(ExperimentalLayoutApi::class)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp), itemVerticalAlignment = Alignment.CenterVertically) {
            OutlinedButton(onClick = { model.camera = Camera3d() }, modifier = Modifier.testTag("reset-view")) { Text(stringResource(Res.string.map3d_view_reset_view)) }
            OutlinedButton(
                onClick = {
                    val target = pickFile(tr(Res.string.map3d_view_export_model), FileDialog.SAVE, ".glb") ?: return@OutlinedButton
                    exported = model.exportGlb(map, target)
                },
                modifier = Modifier.testTag("export-glb"),
            ) { Text(stringResource(Res.string.map3d_view_export_model)) }
            ToggleChip(stringResource(Res.string.map3d_view_collision), model.show3dCollision, { model.show3dCollision = it }, Modifier.testTag("chip:3D collision"))
            ToggleChip(stringResource(Res.string.map3d_view_walking_surface), model.show3dSurface, { model.show3dSurface = it }, Modifier.testTag("chip:3D surface"))
            ToggleChip(stringResource(Res.string.map3d_view_events), model.show3dEvents, { model.show3dEvents = it }, Modifier.testTag("chip:3D events"))
            ToggleChip(stringResource(Res.string.map3d_view_animation), model.animate3d, { model.animate3d = it }, Modifier.testTag("chip:3D animation"))
            TIMES.forEach { (name, time) -> ToggleChip(stringResource(name), model.time3d == time, { model.time3d = time }, Modifier.testTag("light:${time / 3600}")) }
        }
        val hint = if (model.pickPlates) tr(Res.string.map3d_view_click_a_plate) else if (model.moveBuildings) tr(Res.string.map3d_view_move_here_is_on_click_the_ground_t) else tr(Res.string.map3d_view_click_a_building_to_select_it)
        Text(hint, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        if (model.animate3d) Text(stringResource(Res.string.map3d_view_export_animated), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        exported?.let { Text(it, Modifier.testTag("export-glb-status"), style = MaterialTheme.typography.bodySmall) }
    }
}
