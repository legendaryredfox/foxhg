package io.github.legendaryredfox.foxhg.app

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
import androidx.compose.runtime.mutableIntStateOf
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
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.isCtrlPressed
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
import io.github.legendaryredfox.foxhg.app.resources.*
import io.github.legendaryredfox.foxhg.app.ui.ToggleChip
import io.github.legendaryredfox.foxhg.core.data.map.MapFile
import io.github.legendaryredfox.foxhg.core.data.matrix.GameMatrix
import io.github.legendaryredfox.foxhg.core.graphics.Camera3d
import io.github.legendaryredfox.foxhg.core.graphics.MapAnimations
import io.github.legendaryredfox.foxhg.core.graphics.MapScenes
import kotlin.math.max
import kotlin.math.min
import kotlin.math.tan
import kotlin.time.TimeSource
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import org.jetbrains.compose.resources.stringResource

/** Maps nearer than this many tiles are drawn in full; fewer of them while the view moves. */
private const val NEAR = 120.0
private const val NEAR_MOVING = 60.0

/** How far the viewer has to be to see one more cell, next to the others or behind them, and how near "Go to the cell" goes. */
private const val WIDE = 29.0
private const val HIGH = 38.0
private const val CLOSE = 60.0

/**
 * All maps of matrix number [index] in 3D: drag to turn and tilt, right drag to pan, Ctrl + wheel to zoom, a click selects the cell under the
 * pointer. Maps that were not seen yet appear one after the other, the nearest first.
 */
@OptIn(ExperimentalComposeUiApi::class, ExperimentalLayoutApi::class)
@Composable
fun Matrix3dView(pictures: MapPictures, index: Int, matrix: GameMatrix, cellX: Int, cellY: Int, animated: Boolean, onAnimated: (Boolean) -> Unit, onSelect: (Int, Int) -> Unit) {
    // it starts with all of the matrix in view
    val whole = Camera3d(distance = max(matrix.width * WIDE, matrix.height * HIGH), reach = max(150.0, max(matrix.width, matrix.height) * MapFile.SIZE * 2.0))
    var camera by remember(index) { mutableStateOf(whole) }
    var moving by remember(index) { mutableStateOf(false) }
    var loading by remember(index) { mutableStateOf(true) }
    var time by remember { mutableIntStateOf(MapScenes.NOON) }
    val started = remember(index, animated) { TimeSource.Monotonic.markNow() }
    val highlight = cellY * matrix.width + cellX
    val rendered by produceState<MapPictures.Render3dBitmap?>(null, matrix, camera, moving, highlight, animated, time, pictures.version) {
        val scale = if (moving) 2 else 1 // half size while moving
        do {
            val begin = TimeSource.Monotonic.markNow()
            val tick = if (animated) (started.elapsedNow().inWholeMilliseconds * MapAnimations.TICKS_PER_SECOND / 1000).toInt() else null
            val (picture, complete) = withContext(Dispatchers.Default) { pictures.matrix3d(matrix, camera, VIEW_WIDTH / scale, VIEW_HEIGHT / scale, highlight, if (moving) NEAR_MOVING else NEAR, time, tick) }
            value = picture
            loading = !complete
            if (complete && animated) delay((FRAME_MILLIS - begin.elapsedNow().inWholeMilliseconds).coerceAtLeast(MIN_PAUSE_MILLIS))
        } while (!complete || animated)
    }
    val current by rememberUpdatedState(rendered)
    val select by rememberUpdatedState(onSelect)
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Canvas(
            Modifier.size(VIEW_WIDTH.dp, VIEW_HEIGHT.dp).clipToBounds().testTag("matrix3d")
                .semantics { stateDescription = "yaw %.2f pitch %.2f distance %.1f x %.1f z %.1f%s".format(camera.yaw, camera.pitch, camera.distance, camera.targetX, camera.targetZ, if (loading) " loading" else "") }
                .pointerInput(index, matrix.width) {
                    awaitPointerEventScope {
                        var start = Offset.Zero
                        var last = Offset.Zero
                        var dragged = false
                        while (true) {
                            val event = awaitPointerEvent()
                            val at = event.changes.first().position
                            when (event.type) {
                                PointerEventType.Press -> { start = at; last = at; dragged = false }
                                PointerEventType.Move -> if (event.buttons.isPrimaryPressed || event.buttons.isSecondaryPressed) {
                                    if (!dragged && (at - start).getDistance() > 4f) { dragged = true; moving = true }
                                    if (dragged) {
                                        val d = at - last
                                        val tiles = 2 * camera.distance * tan(camera.fov / 2) / size.height // those one pixel shows
                                        camera = if (event.buttons.isSecondaryPressed) camera.panned(-d.x * tiles, d.y * tiles) else camera.with(yaw = camera.yaw - d.x * 0.008, pitch = camera.pitch + d.y * 0.008)
                                    }
                                    last = at
                                }
                                PointerEventType.Release -> {
                                    val picture = current?.picture
                                    if (!dragged && picture != null) {
                                        val tag = picture.tagAt((at.x * picture.image.width / size.width).toInt(), (at.y * picture.image.height / size.height).toInt())
                                        if (tag >= 0) select(tag % matrix.width, tag / matrix.width)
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
                    if (!event.keyboardModifiers.isCtrlPressed) return@onPointerEvent
                    val delta = event.changes.firstOrNull()?.scrollDelta?.y ?: 0f
                    camera = camera.with(distance = camera.distance * (1 + delta * 0.08))
                    event.changes.forEach { it.consume() }
                },
        ) {
            val b = rendered?.bitmap ?: return@Canvas
            drawImage(b, IntOffset.Zero, IntSize(b.width, b.height), IntOffset.Zero, IntSize(size.width.toInt(), size.height.toInt()), filterQuality = FilterQuality.Medium)
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp), itemVerticalAlignment = Alignment.CenterVertically) {
            OutlinedButton(onClick = { camera = whole }, modifier = Modifier.testTag("matrix-reset")) { Text(stringResource(Res.string.map3d_view_reset_view)) }
            OutlinedButton(
                onClick = {
                    val (x, y, z) = pictures.placeInMatrix(matrix, cellX, cellY)
                    camera = Camera3d(camera.yaw, camera.pitch, min(camera.distance, CLOSE), x.toDouble(), y.toDouble(), z.toDouble(), reach = whole.reach)
                },
                modifier = Modifier.testTag("matrix-go"),
            ) { Text(stringResource(Res.string.matrix_3d_go)) }
            ToggleChip(stringResource(Res.string.map3d_view_animation), animated, onAnimated, Modifier.testTag("chip:matrix animation"))
            TIMES.forEach { (name, at) -> ToggleChip(stringResource(name), time == at, { time = at }, Modifier.testTag("matrix-light:${at / 3600}")) }
            if (loading) Text(stringResource(Res.string.matrix_3d_loading), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}
