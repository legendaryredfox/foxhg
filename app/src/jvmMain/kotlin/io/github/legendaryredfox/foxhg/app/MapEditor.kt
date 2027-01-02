package io.github.legendaryredfox.foxhg.app

import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringArrayResource
import org.jetbrains.compose.resources.stringResource
import io.github.legendaryredfox.foxhg.app.resources.*
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.isPrimaryPressed
import androidx.compose.ui.input.pointer.isSecondaryPressed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import io.github.legendaryredfox.foxhg.app.ui.Chip
import io.github.legendaryredfox.foxhg.app.ui.EditorHeader
import io.github.legendaryredfox.foxhg.app.ui.FieldFlow
import io.github.legendaryredfox.foxhg.app.ui.NumberField
import io.github.legendaryredfox.foxhg.app.ui.PickerField
import io.github.legendaryredfox.foxhg.app.ui.SectionCard
import io.github.legendaryredfox.foxhg.app.ui.Swatch
import io.github.legendaryredfox.foxhg.app.ui.ToggleChip
import io.github.legendaryredfox.foxhg.core.FoxResult
import io.github.legendaryredfox.foxhg.core.data.event.EventFile
import io.github.legendaryredfox.foxhg.core.data.event.EventKind
import io.github.legendaryredfox.foxhg.core.data.event.OverworldEvent
import io.github.legendaryredfox.foxhg.core.data.event.Spawnable
import io.github.legendaryredfox.foxhg.core.data.event.Trigger
import io.github.legendaryredfox.foxhg.core.data.event.Warp
import io.github.legendaryredfox.foxhg.core.data.event.OwnInterior
import io.github.legendaryredfox.foxhg.core.data.event.WarpLinks
import io.github.legendaryredfox.foxhg.core.data.mapheader.NewMap
import io.github.legendaryredfox.foxhg.core.data.map.AreaModels
import io.github.legendaryredfox.foxhg.core.data.map.Areas
import io.github.legendaryredfox.foxhg.core.data.map.Bdhc
import io.github.legendaryredfox.foxhg.core.data.map.Building
import io.github.legendaryredfox.foxhg.core.graphics.BuildingTiles
import io.github.legendaryredfox.foxhg.core.graphics.Camera3d
import io.github.legendaryredfox.foxhg.core.graphics.MapScenes
import io.github.legendaryredfox.foxhg.core.graphics.MapAnimations
import io.github.legendaryredfox.foxhg.core.data.map.Collision
import io.github.legendaryredfox.foxhg.core.data.map.FixedPos
import io.github.legendaryredfox.foxhg.core.data.map.MapFile
import io.github.legendaryredfox.foxhg.core.data.map.MapUsage
import io.github.legendaryredfox.foxhg.core.data.map.MapUsages
import io.github.legendaryredfox.foxhg.core.data.map.SurfacePlate
import io.github.legendaryredfox.foxhg.core.data.map.TileTypes
import io.github.legendaryredfox.foxhg.core.project.RomProject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt
import kotlin.time.TimeSource

enum class MapLayer(private val labelResource: StringResource) {
    TYPES(Res.string.map_tile_types), COLLISION(Res.string.map_collision), BOTH(Res.string.map_types_and_collision);

    val label: String get() = tr(labelResource)
}

enum class MapTool(private val labelResource: StringResource) {
    PAINT(Res.string.map_tool_paint), FILL(Res.string.map_tool_fill), PICK(Res.string.map_tool_pick), EVENTS(Res.string.map_edit_events);

    val label: String get() = tr(labelResource)
}

/** How buildings are put down in the Maps editor: switches that stay when the editor is built again, like after an undo. */
class BuildingSwitches {
    /** Buildings put down with the pointer go to the nearest half tile, where the game has nearly all of its own. */
    var snap by mutableStateOf(true)

    /** A building moved with the pointer takes its door and tiles along, and the warps and signs on them; one that is copied or removed does so too. */
    var along by mutableStateOf(true)
}

/** State of the Maps editor: the map files are a [RecordEditorModel], the rest is how they are shown and painted. */
class MapEditorModel(private val project: RomProject, private val switches: BuildingSwitches = BuildingSwitches(), private val onChanged: () -> Unit = {}) {
    private var usages by mutableStateOf(MapUsages(project))
    private val names = project.names
    private var areas by mutableStateOf(Areas(project, usages))
    private val events = RecordEditorModel(project, EventFile.SPEC, { "%03d".format(it) }, onChanged)
    var eventLabels by mutableStateOf(EventLabels(project))
        private set
    var pictures by mutableStateOf(MapPictures(project))
        private set

    val maps: RecordEditorModel<MapFile> = RecordEditorModel(project, MapFile.SPEC, ::label) { pictures.invalidate(maps.selectedIndex); onChanged() }

    var layer by mutableStateOf(MapLayer.BOTH)
    /** FOXHG_MAP_TOOL=EVENTS starts with that tool (for screenshots). */
    var tool by mutableStateOf(System.getenv("FOXHG_MAP_TOOL")?.let { name -> MapTool.entries.firstOrNull { it.name == name } } ?: MapTool.PAINT)
    var brushType by mutableStateOf(2)
    var brushCollision by mutableStateOf(0)
    var paintType by mutableStateOf(true)
    var paintCollision by mutableStateOf(false)
    var showEvents by mutableStateOf(true)
    var showBuildings by mutableStateOf(true)
    var usageIndex by mutableStateOf(0)
    var hover: Pair<Int, Int>? by mutableStateOf(null)

    /** The building selected in the 3D view or the list, by its place in the map's building list. */
    var selectedBuilding: Int? by mutableStateOf(null)

    /** "Select" picks buildings by clicking them in the 3D view; "Move here" puts the selected one where you click. */
    var moveBuildings by mutableStateOf(false)

    var snapBuildings by switches::snap
    var moveAlong by switches::along

    /** The building models the game has loaded on map [map]; null when that is not known. */
    fun loadedModels(map: Int): Set<Int>? = areas.modelsOfMap(map)

    /** What came of the last [loadModel], with the map and model it was about, and whether it went well. */
    class LoadNote(val map: Int, val model: Int, val text: String, val ok: Boolean)

    var loadNote: LoadNote? by mutableStateOf(null)
        private set

    /** Makes the areas of map [map] load building model [modelId], so it can stand there. */
    fun loadModel(map: Int, modelId: Int) {
        val adder = AreaModels(project)
        when (val r = adder.add(map, modelId)) {
            is FoxResult.Err -> loadNote = LoadNote(map, modelId, r.text(), false)
            is FoxResult.Ok -> {
                areas = Areas(project, usages)
                pictures.invalidateAreas()
                val lines = ArrayList<String>()
                lines += tr(Res.string.building_model_loaded_x, modelId, r.value.headers.size)
                if (r.value.shared.isNotEmpty()) lines += tr(Res.string.building_textures_shared_x, r.value.shared.joinToString())
                val fits = areas.ofMap(map)?.let { !r.value.load.exceeds(adder.most(it.outdoor)) } ?: true
                if (!fits) lines += tr(Res.string.building_area_heavy)
                loadNote = LoadNote(map, modelId, lines.joinToString(" "), fits)
                unloadNote = null
                onChanged()
            }
        }
    }

    /** The building models that the areas of map [map] load and that stand on none of their maps. */
    fun unusedModels(map: Int): Set<Int> = areas.unusedModels(map, maps.records.map { it.buildings })

    /** What came of the last [unloadModel]. */
    var unloadNote: LoadNote? by mutableStateOf(null)
        private set

    /** Makes the areas of map [map] stop loading building model [modelId], which stands on none of their maps. */
    fun unloadModel(map: Int, modelId: Int) {
        when (val r = AreaModels(project).remove(map, modelId)) {
            is FoxResult.Err -> unloadNote = LoadNote(map, modelId, r.text(), false)
            is FoxResult.Ok -> {
                areas = Areas(project, usages)
                pictures.invalidateAreas()
                unloadNote = LoadNote(map, modelId, tr(Res.string.building_model_unloaded_x, modelId, r.value.headers.size), true)
                loadNote = null
                onChanged()
            }
        }
    }

    /** Building [b] at ([x], [z]) tiles from the map's centre as the pointer puts it there: on the map, and snapped or on a whole model unit. */
    fun placedBuilding(b: Building, x: Double, z: Double): Building {
        val steps = if (snapBuildings) 2 else 16
        fun place(v: Double) = FixedPos.of((v.coerceIn(-16.0, 16.0) * steps).roundToInt() / steps.toDouble())
        return b.copy(x = place(x), z = place(z))
    }

    /** What the 3D view draws over the scene. */
    /** FOXHG_MAP_3D=collision starts with the collision overlay on (for screenshots). */
    var show3dCollision by mutableStateOf(System.getenv("FOXHG_MAP_3D")?.contains("collision") == true)
    var show3dEvents by mutableStateOf(true)
    var show3dSurface by mutableStateOf(System.getenv("FOXHG_MAP_3D")?.contains("surface") == true)

    /** The time of the day whose light the 3D view and the exported map have, in seconds after midnight. */
    var time3d by mutableStateOf(MapScenes.NOON)

    /** Whether water, flowers and the textures of buildings move in the 3D view. */
    var animate3d by mutableStateOf(System.getenv("FOXHG_MAP_3D")?.contains("animation") == true)

    /** Where the 3D view looks from; back to the default when another map is selected. */
    var camera by mutableStateOf(Camera3d())

    /** The animations of buildings of the selected map that were started in the 3D view: when, by building and number of the animation. */
    var started3d: Map<Int, Map<Int, TimeSource.Monotonic.ValueTimeMark>> by mutableStateOf(emptyMap())
        private set

    /** What building model [modelId] of map file [map] can do. */
    fun startable(map: Int, modelId: Int): MapAnimations.OfBuilding = pictures.startable(map, modelId)

    /**
     * Starts animation [animation] of building [building] of the selected map as the game would, or stops it when it runs. Of those that run [once],
     * like a door that opens and one that closes, there is one at a time.
     */
    fun toggleAnimation(building: Int, animation: Int, once: Boolean) {
        val running = started3d[building].orEmpty()
        val next = if (animation in running) running - animation else (if (once) emptyMap() else running) + (animation to TimeSource.Monotonic.markNow())
        started3d = if (next.isEmpty()) started3d - building else started3d + (building to next)
    }

    /** [started3d] in ticks from now, for the 3D view. */
    fun startedNow(): Map<Int, List<MapAnimations.Started>> =
        started3d.mapValues { (_, all) -> all.map { (animation, since) -> MapAnimations.Started(animation, (since.elapsedNow().inWholeMilliseconds * MapAnimations.TICKS_PER_SECOND / 1000).toInt()) } }

    /** Whether something started of [now] still moves on map file [map]. */
    fun isMoving(map: Int, now: Map<Int, List<MapAnimations.Started>>): Boolean = now.any { (building, all) ->
        val own = buildings().getOrNull(building)?.let { startable(map, it.modelId.toInt()) } ?: return@any false
        all.any { s -> !own.once || s.ticks < (own.started.getOrNull(s.animation)?.frames ?: 0) }
    }

    /** Writes the 3D scene of map file [map], with its animations when they are on, to [target] as a `.glb` and says what happened. */
    fun exportGlb(map: Int, target: java.nio.file.Path): String =
        pictures.glb(map, maps.records.getOrNull(map)?.buildings ?: emptyList(), time3d, animate3d)?.let { writeExport(it, target) } ?: tr(Res.string.map3d_view_no_scene)

    /** Writes building model [modelId] of map file [map] alone, with its animations, to [target] as a `.glb` and says what happened. */
    fun exportModelGlb(map: Int, modelId: Int, target: java.nio.file.Path): String =
        pictures.modelGlb(map, modelId)?.let { writeExport(it, target) } ?: tr(Res.string.building_export_empty)

    /** The plate of the walking surface that is selected, and whether a click in the 3D view selects one. */
    var selectedPlate: Int? by mutableStateOf(null)
    var pickPlates by mutableStateOf(false)

    /** Why the last change of the walking surface was not made, or null. */
    var surfaceError: String? by mutableStateOf(null)
        private set

    /** The walking surface of map file [map], or null when it cannot be read. */
    fun surfaceOf(map: Int): Bdhc? = (maps.records.getOrNull(map)?.walkingSurface() as? FoxResult.Ok)?.value

    /** Gives the selected map the walking surface of the plates [change] makes of those it has. */
    fun updateSurface(change: (List<SurfacePlate>) -> List<SurfacePlate>) {
        val plates = surfaceOf(maps.selectedIndex)?.surface ?: return
        when (val made = Bdhc.of(change(plates))) {
            is FoxResult.Ok -> { surfaceError = null; maps.update { it.withSurface(made.value) } }
            is FoxResult.Err -> surfaceError = made.text()
        }
    }

    fun updatePlate(index: Int, change: (SurfacePlate) -> SurfacePlate) = updateSurface { it.mapIndexed { i, plate -> if (i == index) change(plate) else plate } }

    /** Adds [plate] and selects it. */
    fun addPlate(plate: SurfacePlate) {
        updateSurface { it + plate }
        if (surfaceError == null) selectedPlate = (surfaceOf(maps.selectedIndex)?.surface?.size ?: 0) - 1
    }

    fun removePlate(index: Int) {
        updateSurface { it.filterIndexed { i, _ -> i != index } }
        selectedPlate = null
    }

    private fun buildings(): List<Building> = maps.selected?.buildings ?: emptyList()

    private fun setBuildings(list: List<Building>) = maps.update { it.withBuildings(list) }

    fun updateBuilding(index: Int, change: (Building) -> Building) {
        val list = buildings()
        if (index in list.indices) setBuildings(list.toMutableList().also { it[index] = change(list[index]) })
    }

    /** Puts building [index] where [to] is, moved with the pointer: with [moveAlong] its tiles go too, and the warps and signs on them, in one undo step. */
    fun putBuilding(index: Int, to: Building) {
        val map = maps.selected?.takeIf { index in it.buildings.indices } ?: return
        if (!moveAlong) return updateBuilding(index) { to }
        val moved = pictures.withMoved(maps.selectedIndex, map, index, to)
        project.atomically {
            maps.update { moved.file }
            val files = eventCells().fold(events.records) { files, (file, left, top) -> files.mapIndexed { i, f -> if (i == file) moved.along(f, left, top) else f } }
            if (files != events.records) events.updateAll { files }
            FoxResult.Ok(Unit)
        }
    }

    /** The event files of the selected map, each with the tile of its matrix the map's corner is at: a map can be a cell of several maps, each with events of its own. */
    private fun eventCells(): List<Triple<Int, Int, Int>> = usagesOf(maps.selectedIndex).mapNotNull { u -> eventFileOf(u)?.let { Triple(it, u.x * MapFile.SIZE, u.y * MapFile.SIZE) } }.distinct()

    /** A new building of [modelId] at ([x], [z]) tiles from the map's centre, standing on the ground (y = 0); it is selected. */
    fun addBuilding(modelId: Int, x: Double, z: Double) {
        val list = buildings()
        if (list.size >= Building.MAX) return
        val template = list.lastOrNull()
        val added = Building(
            modelId.toLong(), FixedPos.of(x), FixedPos.of(template?.y?.value ?: 0.0), FixedPos.of(z),
            0, 0, 0, Building.ONE, Building.ONE, Building.ONE, List(8) { 0 },
        )
        setBuildings(list + added)
        selectedBuilding = list.size
    }

    /** A copy of building [index], which is selected: with [moveAlong] where there is room for it, with a door and tiles like the first has; its door has no warp yet. */
    fun duplicateBuilding(index: Int) {
        val map = maps.selected?.takeIf { index in it.buildings.indices && it.buildings.size < Building.MAX } ?: return
        val copied = if (moveAlong) {
            val cells = eventCells().mapNotNull { (file, left, top) -> events.records.getOrNull(file)?.let { Triple(it, left, top) } }
            pictures.withCopy(maps.selectedIndex, map, index) { x, y -> cells.any { (file, left, top) -> file.at(left + x, top + y).isNotEmpty() } }
        } else {
            val original = map.buildings[index]
            BuildingTiles.Copied(map.withBuildings(map.buildings + original.copy(x = FixedPos.of(original.x.value + 1), z = FixedPos.of(original.z.value + 1))), map.buildings.size)
        }
        maps.update { copied.file }
        selectedBuilding = copied.index
    }

    /** Takes building [index] away: with [moveAlong] its door and tiles too, and the warps and signs on them, in one undo step. */
    fun removeBuilding(index: Int) {
        val map = maps.selected?.takeIf { index in it.buildings.indices } ?: return
        started3d = emptyMap() // the numbers of the others change
        if (!moveAlong) setBuildings(map.buildings.filterIndexed { i, _ -> i != index })
        else {
            val removed = pictures.withRemoved(maps.selectedIndex, map, index)
            project.atomically {
                maps.update { removed.file }
                val files = eventCells().fold(events.records) { files, (file, left, top) -> eventLabels.links(files).cleared(file, removed.tiles.mapTo(HashSet()) { (x, y) -> left + x to top + y }) }
                if (files != events.records) {
                    events.updateAll { files }
                    selectedEvent = null
                }
                FoxResult.Ok(Unit)
            }
        }
        selectedBuilding = null
    }

    /** Gives building [index] the tiles it needs under it, or opens them again before it is moved or removed. */
    fun setTilesUnder(index: Int, blocked: Boolean) {
        val under = buildings().getOrNull(index)?.let { pictures.tilesUnder(maps.selectedIndex, it) } ?: return
        maps.update { pictures.withTiles(it, under, blocked) }
    }

    fun usagesOf(map: Int): List<MapUsage> = usages.of(map)

    fun usage(map: Int): MapUsage? = usagesOf(map).getOrNull(usageIndex.coerceAtMost((usagesOf(map).size - 1).coerceAtLeast(0)))

    fun headerName(header: Int): String =
        usages.headers.getOrNull(header)?.let { names?.locations?.getOrNull(it.locationName) }?.takeIf { it.isNotBlank() } ?: tr(Res.string.fly_header_x, header)

    fun label(map: Int): String {
        val first = usages.of(map).firstOrNull()
        return "%03d  %s".format(map, first?.let { headerName(it.header) } ?: tr(Res.string.map_not_in_a_matrix))
    }

    private fun eventFileOf(usage: MapUsage?): Int? = usage?.let { usages.headers.getOrNull(it.header)?.eventFile }

    fun eventsOf(usage: MapUsage?): EventFile? = eventFileOf(usage)?.let { events.records.getOrNull(it) }

    /** The event being edited: its kind and its place in the list of that kind. */
    var selectedEvent: Pair<EventKind, Int>? by mutableStateOf(null)
    private var dragging by mutableStateOf(false)

    private fun change(usage: MapUsage?, transform: (EventFile) -> EventFile) {
        val file = eventFileOf(usage) ?: return
        if (file !in 0 until events.recordCount) return
        events.select(file)
        events.update(transform)
    }

    private fun global(usage: MapUsage, tx: Int, ty: Int) = usage.x * MapFile.SIZE + tx to usage.y * MapFile.SIZE + ty

    /** Selects the event on the tile, or the next one when several share it and one is selected already; starts a drag. */
    fun pressEvent(usage: MapUsage?, tx: Int, ty: Int) {
        val file = eventsOf(usage) ?: return
        val (gx, gy) = global(usage ?: return, tx, ty)
        val here = file.at(gx, gy)
        val current = here.indexOf(selectedEvent)
        selectedEvent = when {
            here.isEmpty() -> null
            current >= 0 && here.size > 1 -> here[(current + 1) % here.size]
            else -> here.first()
        }
        dragging = selectedEvent != null
    }

    fun dragEvent(usage: MapUsage?, tx: Int, ty: Int) {
        val (kind, index) = selectedEvent ?: return
        if (!dragging || usage == null) return
        val (gx, gy) = global(usage, tx, ty)
        if (eventsOf(usage)?.positionOf(kind, index) == gx to gy) return
        change(usage) { it.moved(kind, index, gx, gy) }
    }

    fun endDrag() { dragging = false }

    /** Adds an event of [kind] on the tile (or in the middle of the cell) and selects it. */
    fun addEvent(usage: MapUsage?, kind: EventKind, tile: Pair<Int, Int>?) {
        if (usage == null) return
        val (tx, ty) = tile ?: (16 to 16)
        val (gx, gy) = global(usage, tx, ty)
        change(usage) { it.added(kind, gx, gy) }
        selectedEvent = kind to ((eventsOf(usage)?.count(kind) ?: 1) - 1)
    }

    fun removeSelected(usage: MapUsage?) {
        val (kind, index) = selectedEvent ?: return
        val file = eventFileOf(usage)
        if (kind == EventKind.WARP && file != null) events.updateAll { eventLabels.links(it).removed(file, index) } else change(usage) { it.removed(kind, index) }
        selectedEvent = null
    }

    /** Where warp [index] of the map [usage] shows leads to. */
    fun wayOf(usage: MapUsage, index: Int): WarpLinks.Way? = eventLabels.links(events.records).way(usage.header, index)

    /** The warps of map header [header], as places another warp can lead to; null when there is no such header. */
    fun arrivals(header: Int): List<Warp>? = eventLabels.links(events.records).warpsOf(header)

    /** Makes the warp that warp [index] arrives at lead back to it, or with [anyDoor] to whatever door the player came in by. */
    fun leadBack(usage: MapUsage, index: Int, anyDoor: Boolean) {
        val warp = eventsOf(usage)?.warps?.getOrNull(index) ?: return
        events.updateAll { files -> eventLabels.links(files).changeArrival(warp) { if (anyDoor) it.toLastDoor() else it.copy(header = usage.header, anchor = index) } }
    }

    /** Whether warp [index] shares the interior it leads to with another door, and that can be copied for this one. */
    fun sharesInterior(usage: MapUsage, index: Int): Boolean =
        eventsOf(usage)?.warps?.getOrNull(index)?.let { NewMap.canCopy(project, it.header) && eventLabels.links(events.records).otherDoors(usage.header, index).isNotEmpty() } ?: false

    /** What came of the last [giveOwnInterior], for the warp [index] of map header [header] it was about. */
    class InteriorNote(val header: Int, val index: Int, val text: String, val ok: Boolean)

    var interiorNote: InteriorNote? by mutableStateOf(null)
        private set

    /** Makes warp [index] lead into a copy of the interior it leads to now, which belongs to this door alone. */
    fun giveOwnInterior(usage: MapUsage, index: Int) {
        val given = when (val r = OwnInterior.give(project, usage.header, index)) {
            is FoxResult.Ok -> r.value
            is FoxResult.Err -> { interiorNote = InteriorNote(usage.header, index, r.text(), false); return }
        }
        usages = MapUsages(project)
        areas = Areas(project, usages)
        eventLabels = EventLabels(project)
        pictures = MapPictures(project)
        events.reload()
        maps.reload()
        val lines = arrayListOf(tr(Res.string.warp_own_interior_done_x, given.header))
        if (given.shared.isNotEmpty()) lines += tr(Res.string.warp_own_interior_shared_x, given.shared.joinToString { "$it (${headerName(it)})" })
        interiorNote = InteriorNote(usage.header, index, lines.joinToString(" "), true)
        onChanged()
    }

    /** Whether some map shows header [header], so [showArrival] has something to show. */
    fun hasMap(header: Int): Boolean = usages.mapOf(header) != null

    /** Goes to the map warp [warp] leads to, with the warp it arrives at selected. */
    fun showArrival(warp: Warp) {
        val arrival = arrivals(warp.header)?.getOrNull(warp.anchor)
        val cells = usages.cellsOf(warp.header)
        val cell = cells.firstOrNull { arrival != null && it.second.x == arrival.x / MapFile.SIZE && it.second.y == arrival.y / MapFile.SIZE } ?: cells.firstOrNull() ?: return
        select(cell.first)
        usageIndex = usagesOf(cell.first).indexOf(cell.second).coerceAtLeast(0)
        if (arrival != null) selectedEvent = EventKind.WARP to warp.anchor
        tool = MapTool.EVENTS
    }

    /** Puts a warp on each of the tiles [doors] that has none, like the last warp of the map, and selects the warp of the first one. */
    fun addDoorWarps(usage: MapUsage, doors: List<Pair<Int, Int>>) {
        val at = doors.map { (x, y) -> global(usage, x, y) }.ifEmpty { return }
        fun warpAt(file: EventFile, tile: Pair<Int, Int>) = file.warps.indexOfFirst { it.x == tile.first && it.y == tile.second }
        val before = eventsOf(usage) ?: return
        if (at.any { warpAt(before, it) < 0 }) change(usage) { at.fold(it) { f, tile -> if (warpAt(f, tile) >= 0) f else f.added(EventKind.WARP, tile.first, tile.second) } }
        selectedEvent = eventsOf(usage)?.let { warpAt(it, at.first()) }?.takeIf { it >= 0 }?.let { EventKind.WARP to it }
        tool = MapTool.EVENTS
    }

    fun duplicateSelected(usage: MapUsage?) {
        val (kind, index) = selectedEvent ?: return
        change(usage) { it.duplicated(kind, index) }
        selectedEvent = kind to ((eventsOf(usage)?.count(kind) ?: 1) - 1)
    }

    fun setObject(usage: MapUsage?, o: OverworldEvent) = selectedEvent?.let { (_, i) -> change(usage) { f -> f.copy(overworlds = f.overworlds.mapIndexed { k, e -> if (k == i) o else e }) } }
    fun setWarp(usage: MapUsage?, w: Warp) = selectedEvent?.let { (_, i) -> change(usage) { f -> f.copy(warps = f.warps.mapIndexed { k, e -> if (k == i) w else e }) } }
    fun setTrigger(usage: MapUsage?, t: Trigger) = selectedEvent?.let { (_, i) -> change(usage) { f -> f.copy(triggers = f.triggers.mapIndexed { k, e -> if (k == i) t else e }) } }
    fun setSign(usage: MapUsage?, s: Spawnable) = selectedEvent?.let { (_, i) -> change(usage) { f -> f.copy(spawnables = f.spawnables.mapIndexed { k, e -> if (k == i) s else e }) } }

    fun isEventFileEdited(usage: MapUsage?): Boolean = eventFileOf(usage)?.let { events.isEdited(it) } == true

    fun select(map: Int) {
        usageIndex = 0
        selectedBuilding = null
        selectedPlate = null
        surfaceError = null
        camera = Camera3d()
        started3d = emptyMap()
        selectedEvent = null
        maps.select(map)
    }

    fun apply(x: Int, y: Int) {
        val type = if (paintType) brushType else null
        val collision = if (paintCollision) brushCollision else null
        when (tool) {
            MapTool.PICK -> maps.selected?.let { m -> brushType = m.type(x, y); brushCollision = m.collision(x, y) }
            MapTool.PAINT -> maps.selected?.let { m ->
                if ((type == null || m.type(x, y) == type) && (collision == null || m.collision(x, y) == collision)) return
                maps.update { it.withTile(x, y, type, collision) }
            }
            MapTool.FILL -> maps.update { it.filled(x, y, type, collision) }
            MapTool.EVENTS -> {}
        }
    }
}

@Composable
fun MapEditor(model: MapEditorModel, modifier: Modifier = Modifier) {
    RecordListDetail(
        model.maps, modifier,
        rowDetail = { model.usagesOf(it).size.takeIf { n -> n > 1 }?.let { n -> "×$n" } },
        onSelect = model::select,
        leading = { i -> AsyncMapPicture(i to model.pictures.version) { model.pictures.ofMap(i) } },
    ) { map ->
        val index = model.maps.selectedIndex
        EditorHeader(index.toString(), nameOf(model.maps.label(index)), trailing = { AsyncMapPicture(index to model.pictures.version, 96.dp) { model.pictures.ofMap(index) } })
        val usages = model.usagesOf(index)
        val usage = model.usage(index)
        val building = model.selectedBuilding?.let(map.buildings::getOrNull)
        val under by produceState<BuildingTiles.Under?>(null, index, building) {
            value = building?.let { withContext(Dispatchers.Default) { model.pictures.tilesUnder(index, it) } }
            // Moving it asks for the tiles of the others too, and the first time for a model takes a while.
            if (building != null) withContext(Dispatchers.Default) { for (b in map.buildings) { ensureActive(); model.pictures.tilesUnder(index, b) } }
        }
        if (usages.size > 1) {
            PickerField(stringResource(Res.string.map_used_as), model.usageIndex.coerceAtMost(usages.size - 1), usages.map { tr(Res.string.map_matrix_x_cell_x_x_x, it.matrix, it.x, it.y, "${it.header} ${model.headerName(it.header)}") }, { model.usageIndex = it }, Modifier.width(420.dp))
        } else if (usage != null) {
            Text(stringResource(Res.string.map_matrix_x_cell_x_x_map_header_x, usage.matrix, usage.x, usage.y, usage.header), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        SectionCard(stringResource(Res.string.map_tiles), subtitle = stringResource(Res.string.map_left_click_paints_right_click_pick)) {
            ToolbarRow(stringResource(Res.string.trainer_show)) { MapLayer.entries.forEach { l -> ToggleChip(l.label, model.layer == l, { model.layer = l }) } }
            ToolbarRow(stringResource(Res.string.map_tool)) { MapTool.entries.forEach { t -> ToggleChip(t.label, model.tool == t, { model.tool = t }) } }
            ToolbarRow(stringResource(Res.string.editor_overlays)) {
                ToggleChip(stringResource(Res.string.map_show_events), model.showEvents, { model.showEvents = it })
                ToggleChip(stringResource(Res.string.map_show_buildings), model.showBuildings, { model.showBuildings = it })
            }
            ToolbarRow(stringResource(Res.string.map_brush_tile_type)) {
                ToggleChip(stringResource(Res.string.map_paint_type), model.paintType, { model.paintType = it })
                PickerField(stringResource(Res.string.move_type), model.brushType, TileTypes.all.map { "${it.id}  ${it.label}" }, { model.brushType = it }, Modifier.width(280.dp), leading = { Swatch(typeColor(it)) })
            }
            ToolbarRow(stringResource(Res.string.map_brush_collision)) {
                ToggleChip(stringResource(Res.string.map_paint_collision), model.paintCollision, { model.paintCollision = it })
                NumberField(stringResource(Res.string.map_collision), model.brushCollision, 0..255, { model.brushCollision = it }, Modifier.width(110.dp))
                ToggleChip(stringResource(Res.string.map_walk), model.brushCollision == 0, { model.brushCollision = 0 })
                ToggleChip(stringResource(Res.string.map_block), model.brushCollision == Collision.BLOCKED, { model.brushCollision = Collision.BLOCKED })
            }
            MapCanvas(model, map, usage, under)
            MapLegend(model, map)
        }
        if (model.tool == MapTool.EVENTS) EventPanel(model, usage)
        // Whether the map has a scene is found out in the background: it decodes the terrain model the first time.
        val hasScene by produceState(false, index) { value = withContext(Dispatchers.Default) { model.pictures.hasScene(index) } }
        if (hasScene) {
            SectionCard(stringResource(Res.string.map_3d_view), subtitle = stringResource(Res.string.map_the_map_as_the_game_draws_it_witho)) { Map3dView(model, index) }
        }
        BuildingCard(model, map, under)
        SurfaceCard(model, map)
    }
}

/** One captioned row of the map toolbar, so choices of the same kind sit together. */
@Composable
private fun ToolbarRow(caption: String, content: @Composable () -> Unit) {
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.Bottom) {
        Text(caption, Modifier.width(120.dp).padding(bottom = 6.dp), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        FieldFlow(Modifier.weight(1f)) { content() }
    }
}

private const val CELL = 18f

internal fun typeColor(type: Int): Color {
    val info = TileTypes.info(type)
    val name = info.name ?: ""
    return when {
        type == 0 -> Color(0xFFEFEAE0)
        info.passage -> Color(0xFFB794F4)
        info.surfable -> Color(0xFF63B3ED)
        info.encounters -> Color(0xFF68D391)
        name.startsWith("JUMP") || name.startsWith("SLIDE") || name == "ICE" -> Color(0xFFF6AD55)
        else -> Color.hsv(((type * 47) % 360).toFloat(), 0.35f, 0.9f)
    }
}

@Composable
private fun MapCanvas(model: MapEditorModel, map: MapFile, usage: MapUsage?, under: BuildingTiles.Under?) {
    val events = model.eventsOf(usage)
    val outline = MaterialTheme.colorScheme.outline
    val icons = io.github.legendaryredfox.foxhg.app.ui.LocalIcons.current
    Canvas(
        Modifier.size((CELL * MapFile.SIZE).dp).clipToBounds().testTag("map-canvas").pointerInput(model, map, usage) {
            awaitPointerEventScope {
                while (true) {
                    val event = awaitPointerEvent()
                    val p = event.changes.first().position
                    val cell = (p.x / (size.width / MapFile.SIZE.toFloat())).toInt() to (p.y / (size.height / MapFile.SIZE.toFloat())).toInt()
                    val inside = cell.first in 0 until MapFile.SIZE && cell.second in 0 until MapFile.SIZE
                    model.hover = if (inside) cell else null
                    if (!inside) continue
                    when (event.type) {
                        PointerEventType.Press -> when {
                            model.tool == MapTool.EVENTS -> if (event.buttons.isPrimaryPressed) model.pressEvent(usage, cell.first, cell.second)
                            event.buttons.isSecondaryPressed -> { val keep = model.tool; model.tool = MapTool.PICK; model.apply(cell.first, cell.second); model.tool = keep }
                            event.buttons.isPrimaryPressed -> model.apply(cell.first, cell.second)
                        }
                        PointerEventType.Move -> if (event.buttons.isPrimaryPressed) {
                            if (model.tool == MapTool.EVENTS) model.dragEvent(usage, cell.first, cell.second) else if (model.tool == MapTool.PAINT) model.apply(cell.first, cell.second)
                        }
                        PointerEventType.Release -> model.endDrag()
                        else -> {}
                    }
                }
            }
        },
    ) {
        val cell = size.width / MapFile.SIZE
        for (y in 0 until MapFile.SIZE) for (x in 0 until MapFile.SIZE) {
            val type = map.type(x, y)
            val collision = map.collision(x, y)
            val topLeft = Offset(x * cell, y * cell)
            val base = if (model.layer == MapLayer.COLLISION) Color(0xFFEFEAE0) else typeColor(type)
            drawRect(base, topLeft, Size(cell, cell))
            if (model.layer != MapLayer.TYPES) {
                if (Collision.isBlocked(collision)) drawRect(Color(0xAA7F1D1D), topLeft, Size(cell, cell))
                else if (collision != 0) drawCircle(Color(0x667F1D1D), cell * 0.1f, topLeft + Offset(cell / 2, cell / 2))
            }
        }
        for (i in 0..MapFile.SIZE) {
            val c = i * cell
            val w = if (i % 8 == 0) 1.5f else 0.5f
            drawLine(outline.copy(alpha = if (i % 8 == 0) 0.7f else 0.3f), Offset(c, 0f), Offset(c, size.height), w)
            drawLine(outline.copy(alpha = if (i % 8 == 0) 0.7f else 0.3f), Offset(0f, c), Offset(size.width, c), w)
        }
        if (model.showBuildings) {
            for (t in under?.tiles.orEmpty()) {
                drawRect(Color(0x99FBD38D), Offset(t.x * cell, t.y * cell), Size(cell, cell))
                drawRect(Color(0xFFDD6B20), Offset(t.x * cell, t.y * cell), Size(cell, cell), style = Stroke(1f))
            }
            for (b in map.buildings) {
                val bx = (b.x.value + 16).toFloat() * cell
                val by = (b.z.value + 16).toFloat() * cell
                drawRect(Color(0xFFDD6B20), Offset(bx - cell / 2, by - cell / 2), Size(cell, cell), style = Stroke(2f))
            }
        }
        if (model.showEvents && events != null && usage != null) {
            fun cellOf(x: Int, y: Int): Offset? = if (x / MapFile.SIZE == usage.x && y / MapFile.SIZE == usage.y) Offset((x % MapFile.SIZE) * cell, (y % MapFile.SIZE) * cell) else null
            for (o in events.overworlds) cellOf(o.x, o.y)?.let {
                val sprite = icons?.overworld(o.spriteEntry, o.orientation)
                val tint = if (o.type == 1) Color(0xFFE53E3E) else Color(0xFF2B6CB0)
                if (sprite == null) drawCircle(tint, cell * 0.32f, it + Offset(cell / 2, cell / 2))
                else {
                    // A 32x32 sprite spans two cells, with the feet on the cell's lower middle; a ring keeps trainers recognisable.
                    drawCircle(tint, cell * 0.42f, it + Offset(cell / 2, cell / 2), style = Stroke(1.5f))
                    drawImage(sprite, IntOffset.Zero, IntSize(sprite.width, sprite.height), IntOffset((it.x - cell / 2).toInt(), (it.y - cell * 1.1f).toInt()), IntSize((cell * 2).toInt(), (cell * 2).toInt()), filterQuality = FilterQuality.None)
                }
            }
            for (w in events.warps) cellOf(w.x, w.y)?.let { drawRect(Color(0xFF6B46C1), it + Offset(cell * 0.15f, cell * 0.15f), Size(cell * 0.7f, cell * 0.7f)) }
            for (t in events.triggers) cellOf(t.x, t.y)?.let { drawRect(Color(0xFF2F855A), it, Size(cell * t.width.coerceAtLeast(1), cell * t.height.coerceAtLeast(1)), style = Stroke(2f)) }
            for (s in events.spawnables) cellOf(s.x, s.y)?.let { drawCircle(Color(0xFF975A16), cell * 0.18f, it + Offset(cell / 2, cell / 2), style = Stroke(2f)) }
        }
        model.selectedEvent?.let { (kind, index) ->
            if (events != null && usage != null) events.positionOf(kind, index)?.let { (ex, ey) ->
                if (ex / MapFile.SIZE == usage.x && ey / MapFile.SIZE == usage.y) {
                    val w = if (kind == EventKind.TRIGGER) events.triggers[index].width.coerceAtLeast(1) else 1
                    val h = if (kind == EventKind.TRIGGER) events.triggers[index].height.coerceAtLeast(1) else 1
                    drawRect(Color(0xFFFFC107), Offset((ex % MapFile.SIZE) * cell, (ey % MapFile.SIZE) * cell), Size(cell * w, cell * h), style = Stroke(3f))
                }
            }
        }
        model.hover?.let { (x, y) -> drawRect(Color.Black, Offset(x * cell, y * cell), Size(cell, cell), style = Stroke(2f)) }
    }
}

@Composable
private fun MapLegend(model: MapEditorModel, map: MapFile) {
    val hover = model.hover
    androidx.compose.foundation.layout.Column(Modifier.width(576.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        if (hover != null) {
            val (x, y) = hover
            val info = TileTypes.info(map.type(x, y))
            Text(stringResource(Res.string.map_tile_x_x, x, y), style = MaterialTheme.typography.titleSmall)
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                Swatch(typeColor(info.id))
                Text(stringResource(Res.string.map_type_x_x, info.id, info.label), style = MaterialTheme.typography.bodySmall)
            }
            Text(stringResource(if (Collision.isBlocked(map.collision(x, y))) Res.string.map_collision_blocked_x else Res.string.map_collision_x, "%02X".format(map.collision(x, y))), style = MaterialTheme.typography.bodySmall)
            if (info.surfable || info.encounters) Text(listOfNotNull("surfable".takeIf { info.surfable }, tr(Res.string.app_wild_encounters).takeIf { info.encounters }).joinToString(", "), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        } else Text(stringResource(Res.string.map_point_at_a_tile), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        val used = (0 until MapFile.SIZE * MapFile.SIZE).map { map.type(it % MapFile.SIZE, it / MapFile.SIZE) }.groupingBy { it }.eachCount().entries.sortedByDescending { it.value }.take(8)
        Text(stringResource(Res.string.map_most_used_types), style = MaterialTheme.typography.titleSmall)
        used.forEach { (t, n) ->
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                Swatch(typeColor(t), 14.dp)
                Text(stringResource(Res.string.matrix_x_x, n, TileTypes.info(t).label), style = MaterialTheme.typography.bodySmall)
            }
        }
        Text(stringResource(Res.string.map_markers_blue_npc_red_trainer_purpl), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}


/** Adding, editing, copying and removing the events of the map's cell; shown while the Events tool is on. */
@Composable
private fun EventPanel(model: MapEditorModel, usage: MapUsage?) {
    val file = model.eventsOf(usage)
    SectionCard(
        stringResource(Res.string.editor_events),
        subtitle = if (file == null) stringResource(Res.string.map_this_map_has_no_event_file) else stringResource(Res.string.map_click_a_marker_to_select_it_and_dr),
        actions = { if (model.isEventFileEdited(usage)) Chip(stringResource(Res.string.map_edited), emphasis = true) },
    ) {
        if (file == null || usage == null) return@SectionCard
        FieldFlow {
            val kindNames = stringArrayResource(Res.array.list_event_kinds)
            EventKind.entries.forEach { kind -> OutlinedButton(onClick = { model.addEvent(usage, kind, model.hover) }) { Text(stringResource(Res.string.map_add_x, kindNames[kind.ordinal].lowercase())) } }
        }
        val selected = model.selectedEvent
        if (selected == null) {
            Text(stringResource(Res.string.map_no_event_selected), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            return@SectionCard
        }
        val (kind, index) = selected
        val (gx, gy) = file.positionOf(kind, index) ?: return@SectionCard
        FieldFlow {
            Chip(stringResource(Res.string.map_x_x_of_x, stringArrayResource(Res.array.list_event_kinds)[kind.ordinal], index + 1, file.count(kind)), emphasis = true)
            Text(stringResource(Res.string.map_tile_x_x_2, gx % MapFile.SIZE, gy % MapFile.SIZE), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            OutlinedButton(onClick = { model.duplicateSelected(usage) }) { Text(stringResource(Res.string.map_duplicate)) }
            OutlinedButton(onClick = { model.removeSelected(usage) }) { Text(stringResource(Res.string.learnset_remove)) }
        }
        when (kind) {
            EventKind.OVERWORLD -> file.overworlds.getOrNull(index)?.let { OverworldForm(it) { o -> model.setObject(usage, o) } }
            EventKind.WARP -> file.warps.getOrNull(index)?.let {
                WarpForm(it, model.eventLabels) { w -> model.setWarp(usage, w) }
                WarpWay(model, usage, index, it)
            }
            EventKind.TRIGGER -> file.triggers.getOrNull(index)?.let { TriggerForm(it) { t -> model.setTrigger(usage, t) } }
            EventKind.SIGN -> file.spawnables.getOrNull(index)?.let { SpawnableForm(it) { s -> model.setSign(usage, s) } }
        }
    }
}

/** Which warp of the target map warp [index] arrives at, whether the player can come back through it, and the buttons that make it so. */
@Composable
private fun WarpWay(model: MapEditorModel, usage: MapUsage, index: Int, warp: Warp) {
    val way = model.wayOf(usage, index) ?: return
    val arrivals = if (warp.isLastDoor) emptyList() else model.arrivals(warp.header) ?: emptyList()
    if (arrivals.isNotEmpty()) PickerField(
        stringResource(Res.string.warp_arrives_at), warp.anchor,
        arrivals.mapIndexed { i, w -> if (w.isLastDoor) tr(Res.string.warp_arrival_last_door_x, i, w.x % MapFile.SIZE, w.y % MapFile.SIZE) else tr(Res.string.warp_arrival_x, i, w.x % MapFile.SIZE, w.y % MapFile.SIZE, model.headerName(w.header)) },
        { model.setWarp(usage, warp.copy(anchor = it)) }, Modifier.width(420.dp),
    )
    Text(
        when (way) {
            WarpLinks.Way.LastDoor -> stringResource(Res.string.warp_way_last_door)
            is WarpLinks.Way.NoMap -> stringResource(Res.string.warp_way_no_map_x, way.header)
            is WarpLinks.Way.NoWarp -> stringResource(Res.string.warp_way_no_warp_x, way.count, warp.anchor)
            WarpLinks.Way.Both -> stringResource(Res.string.warp_way_both)
            is WarpLinks.Way.OtherDoor -> model.eventsOf(usage)?.warps?.getOrNull(way.index).let { stringResource(Res.string.warp_way_other_door_x_x, (it?.x ?: 0) % MapFile.SIZE, (it?.y ?: 0) % MapFile.SIZE) }
            is WarpLinks.Way.OneWay -> stringResource(Res.string.warp_way_one_way_x, model.headerName(way.header))
        },
        Modifier.testTag("warp-way"), style = MaterialTheme.typography.bodySmall,
        color = if (way is WarpLinks.Way.NoMap || way is WarpLinks.Way.NoWarp) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
    )
    FieldFlow {
        val fixable = way is WarpLinks.Way.OneWay || way is WarpLinks.Way.OtherDoor
        OutlinedButton(onClick = { model.leadBack(usage, index, anyDoor = true) }, enabled = fixable, modifier = Modifier.testTag("warp-any-door")) { Text(stringResource(Res.string.warp_lead_back_any)) }
        OutlinedButton(onClick = { model.leadBack(usage, index, anyDoor = false) }, enabled = fixable, modifier = Modifier.testTag("warp-lead-back")) { Text(stringResource(Res.string.warp_lead_back_here)) }
        OutlinedButton(onClick = { model.showArrival(warp) }, enabled = !warp.isLastDoor && model.hasMap(warp.header), modifier = Modifier.testTag("warp-show")) { Text(stringResource(Res.string.warp_show_arrival)) }
    }
    val shares = remember(model.eventLabels, model.eventsOf(usage), usage, index) { model.sharesInterior(usage, index) }
    if (shares) {
        OutlinedButton(onClick = { model.giveOwnInterior(usage, index) }, modifier = Modifier.testTag("warp-own-interior")) { Text(stringResource(Res.string.warp_own_interior)) }
        Text(stringResource(Res.string.warp_own_interior_note), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    model.interiorNote?.takeIf { it.header == usage.header && it.index == index }?.let {
        Text(it.text, Modifier.testTag("own-interior-note"), style = MaterialTheme.typography.bodySmall, color = if (it.ok) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.error)
    }
    if (way is WarpLinks.Way.OneWay || way is WarpLinks.Way.OtherDoor) Text(stringResource(Res.string.warp_lead_back_note), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

/** Writes [bytes] to [target] and says what happened. */
internal fun writeExport(bytes: ByteArray, target: java.nio.file.Path): String =
    try {
        java.nio.file.Files.write(target, bytes)
        tr(Res.string.app_wrote_x, target.fileName)
    } catch (e: java.io.IOException) {
        tr(Res.string.app_cannot_write_x_x, target.fileName, e.message)
    }
