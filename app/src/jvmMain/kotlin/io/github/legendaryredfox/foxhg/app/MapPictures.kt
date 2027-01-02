package io.github.legendaryredfox.foxhg.app

import org.jetbrains.compose.resources.stringResource
import io.github.legendaryredfox.foxhg.app.resources.*
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.setValue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import io.github.legendaryredfox.foxhg.core.FoxResult
import io.github.legendaryredfox.foxhg.core.data.NarcRecords
import io.github.legendaryredfox.foxhg.core.data.map.Collision
import io.github.legendaryredfox.foxhg.core.data.map.MapFile
import io.github.legendaryredfox.foxhg.core.data.map.MapUsages
import io.github.legendaryredfox.foxhg.core.data.matrix.GameMatrix
import io.github.legendaryredfox.foxhg.core.data.map.Building
import io.github.legendaryredfox.foxhg.core.graphics.BuildingTiles
import io.github.legendaryredfox.foxhg.core.graphics.Camera3d
import io.github.legendaryredfox.foxhg.core.graphics.GlbWriter
import io.github.legendaryredfox.foxhg.core.graphics.MapAnimations
import io.github.legendaryredfox.foxhg.core.graphics.MovingMesh
import io.github.legendaryredfox.foxhg.core.graphics.RgbaImage
import io.github.legendaryredfox.foxhg.core.graphics.Rasterizer3d
import io.github.legendaryredfox.foxhg.core.graphics.Render3d
import io.github.legendaryredfox.foxhg.core.graphics.MapScenes
import io.github.legendaryredfox.foxhg.core.project.RomProject
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import kotlin.time.TimeSource
import javax.imageio.ImageIO

/**
 * Pictures of maps for the lists: a top-down render of the map's 3D scene ([MapScenes]), or when a map has no scene a
 * schematic with one pixel per tile (tile type colours, blocked tiles darkened). A matrix is the mosaic of its cells,
 * schematic at first and rendered in the background. Built once per map and matrix; safe to call from several threads.
 */
class MapPictures(project: RomProject) {
    private val usages = MapUsages(project)
    private val scenes = MapScenes(project)
    private val tiles = BuildingTiles(project, scenes)
    private val maps: List<MapFile> get() = scenes.maps

    /** Counts the edits [invalidate] saw, so a picture that is shown can tell it has to be asked for again. */
    var version: Int by mutableIntStateOf(0)
        private set
    private val lock = Any()

    private companion object {
        /** How long [matrix3d] makes new maps before it shows something. */
        const val STEP_MILLIS = 80
    }
    private val cache = HashMap<Any, ImageBitmap>()

    /** Map file [index] was edited: its pictures, and every matrix picture that may hold it, are made again the next time they are asked for. */
    fun invalidate(index: Int) {
        synchronized(lock) {
            scenes.refresh(index)
            // the map picture itself and the matrix pictures (their keys are not strings); the building previews stay
            cache.keys.removeAll { it == "scene$index" || it !is String }
        }
        version++
    }

    /** The models or textures the areas load were changed: every picture with buildings is made again. */
    fun invalidateAreas() {
        synchronized(lock) {
            scenes.refreshAreas()
            cache.clear()
        }
        version++
    }

    /** Map file [index] as a render of its scene, or its tile schematic; null for an unknown map. */
    fun ofMap(index: Int): ImageBitmap? = synchronized(lock) {
        cache.getOrPut("scene$index") {
            val scene = scenes.render(index, 4)
            if (scene != null) toBitmap(scene.width, scene.height, scene.argb)
            else maps.getOrNull(index)?.let { schematic(1, 1) { _, _ -> it } } ?: return null
        }
    }

    /** The ground height per tile of map file [index], for placing markers in 3D; all zero when it has no scene. */
    fun heights(index: Int): FloatArray = synchronized(lock) { scenes.heightGrid(index) }

    /** Whether map file [index] has a 3D scene (terrain model and textures). */
    fun hasScene(index: Int): Boolean = synchronized(lock) { scenes.hasScene(index) }

    /** The map a header shows, or null if no matrix cell uses the header. */
    fun ofHeader(header: Int): ImageBitmap? = usages.mapOf(header)?.let(::ofMap)

    /** The tile schematic of the whole matrix, quick. */
    fun ofMatrix(matrix: GameMatrix): ImageBitmap = synchronized(lock) {
        cache.getOrPut(matrix) {
            schematic(matrix.width, matrix.height) { x, y -> matrix.map(x, y).takeIf { it != GameMatrix.EMPTY }?.let { maps.getOrNull(it) } }
        }
    }

    /** The matrix as rendered scenes, 2 pixels per tile; slow for a big matrix (all of the overworld takes seconds), so call it off the UI thread. */
    fun sceneOfMatrix(matrix: GameMatrix, onProgress: (done: Int, total: Int) -> Unit = { _, _ -> }): ImageBitmap {
        val key = Pair(matrix, "scenes")
        // one map at a time, so other pictures do not have to wait for all of them
        return synchronized(lock) { cache[key] } ?: run {
            val tile = MapFile.SIZE * 2
            val argb = IntArray(matrix.width * tile * matrix.height * tile)
            val stride = matrix.width * tile
            val total = matrix.width * matrix.height
            for (cy in 0 until matrix.height) for (cx in 0 until matrix.width) {
                onProgress(cy * matrix.width + cx, total)
                val map = matrix.map(cx, cy).takeIf { it != GameMatrix.EMPTY } ?: continue
                val picture = synchronized(lock) { scenes.render(map, 2) } ?: continue
                for (y in 0 until tile) picture.argb.copyInto(argb, (cy * tile + y) * stride + cx * tile, y * tile, (y + 1) * tile)
            }
            toBitmap(stride, matrix.height * tile, argb).also { synchronized(lock) { cache[key] = it } }
        }
    }

    /** The scene of map file [index] from [camera] as a bitmap with a sky behind it; null when the map has no scene. [tick] and [started] are those of [MapScenes.scene]. Rendering takes tens of milliseconds, so call it off the UI thread. */
    fun render3d(index: Int, camera: Camera3d, width: Int, height: Int, buildings: List<Building>, highlight: Int, time: Int = MapScenes.NOON, tick: Int? = null, started: Map<Int, List<MapAnimations.Started>> = emptyMap()): Render3dBitmap? {
        // only the scene needs the lock: a moving view would keep the other pictures waiting
        val scene = synchronized(lock) { scenes.scene(index, buildings, time, tick, started) } ?: return null
        return underSky(Rasterizer3d.render(scene, camera, width, height, highlight))
    }

    private fun underSky(picture: Render3d): Render3dBitmap {
        val sky = 0xFF8EC9E8.toInt()
        val argb = picture.image.argb
        return Render3dBitmap(toBitmap(picture.image.width, picture.image.height, IntArray(argb.size) { Rasterizer3d.blend(argb[it], sky) }), picture)
    }

    /**
     * What [camera] sees of [matrix] (see [MapScenes.matrixView]), and whether that is all there is: it stops after some time so the view can show what
     * there is so far, and goes on when it is asked again. The tags in the picture are `y * width + x` of the cell; [highlight] is one of them.
     */
    fun matrix3d(matrix: GameMatrix, camera: Camera3d, width: Int, height: Int, highlight: Int, near: Double, time: Int, tick: Int?): Pair<Render3dBitmap, Boolean> {
        val started = TimeSource.Monotonic.markNow()
        val view = synchronized(lock) { scenes.matrixView(matrix, camera, width.toDouble() / height, near, time, tick) { started.elapsedNow().inWholeMilliseconds < STEP_MILLIS } }
        return underSky(Rasterizer3d.render(view.meshes, camera, width, height, highlight)) to view.complete
    }

    /** Where the middle of cell ([x], [y]) is in the 3D view of [matrix]. */
    fun placeInMatrix(matrix: GameMatrix, x: Int, y: Int): Triple<Float, Float, Float> = scenes.placeOf(matrix, x, y)

    /** The scene of map file [index] as a `.glb` file: terrain and [buildings] as they are now, in the light of [time], and with [animations] what moves on it; null when the map has no scene. */
    fun glb(index: Int, buildings: List<Building>, time: Int = MapScenes.NOON, animations: Boolean = false): ByteArray? = synchronized(lock) {
        if (animations) scenes.movingScene(index, buildings, time) else scenes.scene(index, buildings, time)?.map(::MovingMesh)
    }?.let { scene ->
        GlbWriter.writeMoving(scene, { tag -> buildings.getOrNull(tag)?.let { "building ${tag + 1} (model ${it.modelId})" } ?: "terrain" }, ::png)
    }

    /** What building model [modelId] of map file [index] can do, with the animations the game starts for it. */
    fun startable(index: Int, modelId: Int): MapAnimations.OfBuilding = synchronized(lock) { scenes.startable(index, modelId) }

    /** Building model [modelId] of map file [index] alone as a `.glb` file, with the textures it has there and its animations; null when there is nothing to see. */
    fun modelGlb(index: Int, modelId: Int): ByteArray? = synchronized(lock) { scenes.movingModel(index, modelId)?.let { it to scenes.buildingModelName(index, modelId) } }
        ?.let { (meshes, name) -> GlbWriter.writeMoving(meshes, { name ?: "model $modelId" }, ::png) }

    /** All maps of [matrix] with their buildings, and with [animations] what moves on them, as a `.glb` file; null when none has a scene. Takes seconds for a big matrix, so call it off the UI thread. */
    fun matrixGlb(matrix: GameMatrix, animations: Boolean = false): ByteArray? = synchronized(lock) {
        (if (animations) scenes.movingMatrixScene(matrix) else scenes.matrixScene(matrix)?.let { it.meshes.map(::MovingMesh) to it.parts })?.let { it to maps }
    }?.let { (scene, files) ->
        GlbWriter.writeMoving(scene.first, { tag ->
            val part = scene.second[tag]
            val cell = "cell ${part.x},${part.y} map ${part.map}"
            part.building?.let { "$cell building ${it + 1} (model ${files[part.map].buildings[it].modelId})" } ?: "$cell terrain"
        }, ::png)
    }

    private fun png(image: RgbaImage): ByteArray {
        val picture = BufferedImage(image.width, image.height, BufferedImage.TYPE_INT_ARGB).also { it.setRGB(0, 0, image.width, image.height, image.argb, 0, image.width) }
        return ByteArrayOutputStream().also { ImageIO.write(picture, "png", it) }.toByteArray()
    }

    /** A rendered view with the data to find what is under a pixel. */
    class Render3dBitmap(val bitmap: ImageBitmap, val picture: Render3d)

    /** The tiles building [b] needs where it stands on map file [index]. The first time for a model it looks through all maps, so call it off the UI thread. */
    fun tilesUnder(index: Int, b: Building): BuildingTiles.Under = synchronized(lock) { tiles.under(index, b) }

    /** Map file [map] with [under] blocked, or open again. */
    fun withTiles(map: MapFile, under: BuildingTiles.Under, blocked: Boolean): MapFile = if (blocked) tiles.block(map, under.tiles) else tiles.free(map, under.tiles)

    /** Map file [index], [map] now, with building [building] put where [to] is and its tiles moved along. */
    fun withMoved(index: Int, map: MapFile, building: Int, to: Building): BuildingTiles.Moved = synchronized(lock) { tiles.move(index, map, building, to) }

    /** Map file [index], [map] now, without building [building] and what belongs to it. */
    fun withRemoved(index: Int, map: MapFile, building: Int): BuildingTiles.Removed = synchronized(lock) { tiles.remove(index, map, building) }

    /** Map file [index], [map] now, with a copy of building [building] and what belongs to it where there is room, not on a tile that is [taken]. */
    fun withCopy(index: Int, map: MapFile, building: Int, taken: (Int, Int) -> Boolean): BuildingTiles.Copied = synchronized(lock) { tiles.duplicate(index, map, building, taken) }

    /** Building model [modelId] of map [map] alone as a small picture, or null when the ROM has no such model. */
    fun buildingPreview(map: Int, modelId: Int): ImageBitmap? = synchronized(lock) {
        cache.getOrPut("building${scenes.buildingLook(map, modelId)}") {
            scenes.renderBuilding(map, modelId, 96, 96)?.let { toBitmap(it.width, it.height, it.argb) } ?: return null
        }
    }

    /** The names of the building models there are for map [map], by model id: outdoor and indoor maps have different ones. */
    fun buildingModels(map: Int): List<String?> = synchronized(lock) { List(scenes.buildingModelCount(map)) { scenes.buildingModelName(map, it) } }

    /** Whether the game (with its patches) and so the 3D view turn buildings by their rotation. */
    val turnsBuildings: Boolean get() = scenes.turnsBuildings

    private fun toBitmap(width: Int, height: Int, argb: IntArray): ImageBitmap =
        BufferedImage(width, height, BufferedImage.TYPE_INT_ARGB).also { it.setRGB(0, 0, width, height, argb, 0, width) }.toComposeImageBitmap()

    private fun schematic(columns: Int, rows: Int, mapAt: (Int, Int) -> MapFile?): ImageBitmap {
        val size = MapFile.SIZE
        val image = BufferedImage(columns * size, rows * size, BufferedImage.TYPE_INT_ARGB)
        for (cy in 0 until rows) for (cx in 0 until columns) {
            val map = mapAt(cx, cy) ?: continue
            for (y in 0 until size) for (x in 0 until size) image.setRGB(cx * size + x, cy * size + y, tileColor(map, x, y).toArgb())
        }
        return image.toComposeImageBitmap()
    }

    private fun tileColor(map: MapFile, x: Int, y: Int): Color {
        val base = typeColor(map.type(x, y))
        return if (Collision.isBlocked(map.collision(x, y))) lerp(base, Color(0xFF3B1F1F), 0.7f) else base
    }
}

/** A map picture that is made in the background; blank until it is ready, so scrolling a list of maps never waits for a render. */
@Composable
fun AsyncMapPicture(key: Any, width: Dp = 26.dp, height: Dp = width, load: () -> ImageBitmap?) {
    val bitmap: ImageBitmap? by produceState<ImageBitmap?>(null, key) { value = withContext(Dispatchers.Default) { load() } }
    MapPicture(bitmap, width, height)
}

/** [bitmap] scaled to fit a [width] x [height] box, keeping its proportions; nothing if there is no picture. */
@Composable
fun MapPicture(bitmap: ImageBitmap?, width: Dp = 26.dp, height: Dp = width) {
    Canvas(Modifier.size(width, height).testTag("map-thumbnail")) {
        if (bitmap == null) return@Canvas
        val scale = minOf(size.width / bitmap.width, size.height / bitmap.height)
        val w = (bitmap.width * scale).toInt().coerceAtLeast(1)
        val h = (bitmap.height * scale).toInt().coerceAtLeast(1)
        drawImage(bitmap, IntOffset.Zero, IntSize(bitmap.width, bitmap.height), IntOffset(((size.width - w) / 2).toInt(), ((size.height - h) / 2).toInt()), IntSize(w, h), filterQuality = FilterQuality.Medium)
    }
}
