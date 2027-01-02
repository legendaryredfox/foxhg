package io.github.legendaryredfox.foxhg.core.graphics

import io.github.legendaryredfox.foxhg.core.FoxResult
import io.github.legendaryredfox.foxhg.core.data.NarcRecords
import io.github.legendaryredfox.foxhg.core.data.map.AreaData
import io.github.legendaryredfox.foxhg.core.data.map.AreaLight
import io.github.legendaryredfox.foxhg.core.data.map.AreaLights
import io.github.legendaryredfox.foxhg.core.data.map.Areas
import io.github.legendaryredfox.foxhg.core.data.map.Building
import io.github.legendaryredfox.foxhg.core.data.map.MapFile
import io.github.legendaryredfox.foxhg.core.data.map.MapUsages
import io.github.legendaryredfox.foxhg.core.data.matrix.GameMatrix
import io.github.legendaryredfox.foxhg.core.narc.Narc
import io.github.legendaryredfox.foxhg.core.patch.PatchStatus
import io.github.legendaryredfox.foxhg.core.patch.dspre.DsprePatches
import io.github.legendaryredfox.foxhg.core.project.RomProject
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min

/**
 * Top-down pictures of the maps: the terrain model with the tileset of the map's area, and the buildings (with the textures the area has for them) placed on
 * it, drawn from above with the highest surface on top, and scenes of them for [Rasterizer3d]. The colours are those of the game: the ones the
 * models have for their corners, and the light of the area at noon or another time of the day; windows are lit in the evening. Water and
 * buildings move in a scene that is given a tick (see [MapAnimations]). A map not used by any matrix, or whose area's textures are missing, has none.
 */
class MapScenes(private val project: RomProject) {
    private val usages = MapUsages(project)
    /** The map files as the project had them when this was made, with the ones [refresh] has read again. */
    var maps: List<MapFile> = (NarcRecords.load(project, MapFile.SPEC) as? FoxResult.Ok)?.value?.records ?: emptyList()
        private set
    private var areas = Areas(project, usages)
    private val mapTextures: Narc? by lazy { narc(project.layout.mapTextures) }
    private val outdoorModels: Narc? by lazy { narc(project.layout.buildingModels) }
    private val indoorModels: Narc? by lazy { narc(project.layout.indoorBuildingModels) }
    private var buildingTextures: Narc? = narc(project.layout.buildingTextures)
    private val animations by lazy { MapAnimations(project) }

    /** Whether the game turns buildings by their rotation: it only does with the building rotation patch. */
    val turnsBuildings: Boolean by lazy { DsprePatches.buildingRotation.status(project) == PatchStatus.Applied }

    private val tilesets = HashMap<Int, Nsbtx?>()
    private val buildings = HashMap<ModelKey, BuildingModel?>()
    private val buildingSets = HashMap<Int, Nsbtx?>()
    private val images = HashMap<Any, RgbaImage?>()
    private val rendered = HashMap<Triple<Int, Int, LightKey>, RgbaImage?>()
    private val nearCells = LinkedHashMap<Pair<Int, LightKey>, List<Surface>?>() // the last ones used are at the end
    private val farCells = HashMap<Pair<Int, LightKey>, Mesh3d?>()
    private val terrain = HashMap<Int, List<Surface>?>()
    private val buildingSurfaces = HashMap<ModelKey, List<Surface>>()
    private val litTerrain = HashMap<Pair<Int, LightKey>, List<Surface>>()
    private val litBuildings = HashMap<Pair<ModelKey, LightKey>, List<Surface>>()
    private val stillBuildings = HashMap<Triple<ModelKey, LightKey, Int>, List<Mesh3d>>()
    private val lights = HashMap<Int, AreaLights?>()
    private val heights = HashMap<Int, FloatArray>()

    /** A building model as it looks in the areas with building set [set] (null: with the textures of the model file itself). */
    private data class ModelKey(val outdoor: Boolean, val id: Int, val set: Int?)

    /** What [Mesh3d.lit] needs. */
    private data class LightKey(val light: AreaLight?, val ownColors: Boolean)

    /** One part of a model, number [shape]: [raw] has the texture where the corners say, [still] where material number [index], [material], puts it. */
    private class Surface(val shape: Int, val index: Int, val material: Nsbmd.Material, val raw: Mesh3d, val still: Mesh3d) {
        fun lit(light: LightKey): Surface = raw.lit(light.light, light.ownColors).let { Surface(shape, index, material, it, if (still === raw) it else it.textured(it.image, material.textureMatrix)) }

        /** The surface with [image] on it and its texture placed by [matrix]; null for those of the material. */
        fun textured(image: RgbaImage?, matrix: TextureMatrix?): Mesh3d =
            if (image == null && matrix == null) still else raw.textured(image ?: raw.image, matrix ?: material.textureMatrix)

        /** Whether the game draws it, [moving] or not: materials with alpha 0 are left out, and wind is only to be seen while it blows. */
        fun isShown(moving: Boolean) = raw.opacity > 0f && (moving || material.textureName != "wind")
    }

    private fun lightOf(area: AreaData?, time: Int): LightKey {
        val type = area?.light ?: 1
        return LightKey(lights.getOrPut(type) { AreaLights.load(project, type) }?.at(time), type == 0)
    }

    private class BuildingModel(val model: Nsbmd, val own: Nsbtx?, val set: Nsbtx?)

    private fun key(area: AreaData?, modelId: Int) = ModelKey(area?.outdoor ?: true, modelId, area?.buildingSet)

    private fun narc(path: String): Narc? = project.read(path)?.let { (Narc.parse(it) as? FoxResult.Ok)?.value }

    /**
     * Reads map file [map] from the project again after it was edited and forgets its pictures, so the next one shows the edit. The terrain model
     * is kept: painting tiles and moving buildings do not change it.
     */
    fun refresh(map: Int) {
        val bytes = project.read(project.layout.maps)?.let { (Narc.parse(it) as? FoxResult.Ok)?.value?.files?.getOrNull(map) } ?: return
        val file = (MapFile.SPEC.parse(bytes) as? FoxResult.Ok)?.value ?: return
        if (map !in maps.indices) return
        maps = maps.toMutableList().also { it[map] = file }
        rendered.keys.removeAll { it.first == map }
        farCells.keys.removeAll { it.first == map }
    }

    /** Reads the models and textures of the areas again after they changed. */
    fun refreshAreas() {
        areas = Areas(project, usages)
        buildingTextures = narc(project.layout.buildingTextures)
        buildings.clear()
        buildingSets.clear()
        buildingSurfaces.clear()
        litBuildings.clear()
        stillBuildings.clear()
        images.clear()
        rendered.clear()
        farCells.clear()
    }

    /** The picture of map file [map] from above in the light of [time], `32 * pixelsPerTile` pixels square. */
    fun render(map: Int, pixelsPerTile: Int = 4, time: Int = NOON): RgbaImage? = rendered.getOrPut(Triple(map, pixelsPerTile, lightOf(areas.ofMap(map), time))) { draw(map, pixelsPerTile, time) }

    /** Whether map file [map] has a terrain model and textures to draw. */
    fun hasScene(map: Int): Boolean = terrainSurfaces(map) != null

    /** The archive the building model ids of an outdoor or indoor map point into. */
    private fun modelsFor(outdoor: Boolean): List<ByteArray> = (if (outdoor) outdoorModels else indoorModels)?.files ?: emptyList()

    /** The building models there are for map [map]; its building model ids are below this. */
    fun buildingModelCount(map: Int): Int = modelsFor(isOutdoor(map)).size

    /** The name building model [modelId] of map [map] has in its file, or null. */
    fun buildingModelName(map: Int, modelId: Int): String? = modelsFor(isOutdoor(map)).getOrNull(modelId)?.let(Nsbmd::nameOf)

    /** Equal for two maps where building model [modelId] is the same model with the same textures. */
    fun buildingLook(map: Int, modelId: Int): Any = key(areas.ofMap(map), modelId)

    /**
     * Terrain and [buildings] of map file [map] as textured triangles in tiles around the map's centre (y up), for
     * [Rasterizer3d]. The buildings come from the caller so edits show at once; building `i` is tagged `i`. The light is that of [time], in
     * seconds after midnight. Water and the like are where they are [tick] ticks ([MapAnimations.TICKS_PER_SECOND]) after the map was
     * entered, or as the models have them when that is null. [started] are the animations of buildings that were started (see [startable]).
     */
    fun scene(
        map: Int, buildings: List<Building> = maps.getOrNull(map)?.buildings ?: emptyList(), time: Int = NOON, tick: Int? = null,
        started: Map<Int, List<MapAnimations.Started>> = emptyMap(),
    ): List<Mesh3d>? {
        val base = terrainSurfaces(map) ?: return null
        val area = areas.ofMap(map)
        val light = lightOf(area, time)
        val lit = litTerrain.getOrPut(map to light) { base.map { it.lit(light) } }
        val ground = if (tick == null || area == null) lit.map { it.still } else lit.map { movedGround(it, area, tick) }
        return ground + buildingsOf(map, buildings, time, tick, started)
    }

    /** What building model [modelId] of map [map] can do, with the animations the game starts for it. */
    fun startable(map: Int, modelId: Int): MapAnimations.OfBuilding = animations.ofBuilding(isOutdoor(map), modelId)

    /** The [scene] of map file [map] with all that moves on it, and what the game can start there, as animations. */
    fun movingScene(map: Int, buildings: List<Building> = maps.getOrNull(map)?.buildings ?: emptyList(), time: Int = NOON): List<MovingMesh>? {
        if (!hasScene(map)) return null
        return movingGround(map, time).orEmpty() + movingBuildings(map, buildings, time)
    }

    private fun movingGround(map: Int, time: Int): List<MovingMesh>? {
        val area = areas.ofMap(map) ?: return null
        val motion = animations.groundMotion(area.textureAnimation)
        return passingTerrain(map, time)?.map { surface ->
            val name = surface.material.textureName
            val frames = animations.groundFrames[name]
            val entry = motion?.entries?.getOrNull(surface.index)
            val pictures = if (frames == null) emptyList() else (0 until frames.ticks).map(frames::at)
            val shown = pictures.distinct().associateWith { surface.pictureOf(area, it) }.filterValues { it != null }
            val order = shown.keys.toList()
            val textures = entry?.let { e -> List(motion.frames) { e.at(it) } }
            val moves = listOfNotNull(
                textures?.let { MeshMove(null, motion.frames, textures = it) },
                if (order.size > 1 && order.size == pictures.distinct().size) MeshMove(null, pictures.size, looks = pictures.map(order::indexOf)) else null,
            )
            val images = if (order.isEmpty()) listOf(surface.raw.image) else order.map { shown.getValue(it)!! }
            val matrix = if (textures == null) surface.material.textureMatrix else null
            MovingMesh(images.map { surface.raw.textured(it, matrix) }, moves, texture = textures?.first())
        }
    }

    /** Picture [frame] of the ground texture of this surface, in the colours of [area]. */
    private fun Surface.pictureOf(area: AreaData, frame: Int): RgbaImage? {
        val name = material.textureName ?: return null
        val frames = animations.groundFrames[name] ?: return null
        return images.getOrPut("t${area.mapTextures}/$name/${material.paletteName}/$frame") { tileset(area.mapTextures)?.imageWithPixels(name, material.paletteName, frames.pictures, frame) }
    }

    private fun movedGround(surface: Surface, area: AreaData, tick: Int): Mesh3d {
        val motion = animations.groundMotion(area.textureAnimation)
        val name = surface.material.textureName
        val frames = animations.groundFrames[name]
        val picture = frames?.let { surface.pictureOf(area, it.at(tick)) }
        return surface.textured(picture, motion?.entries?.getOrNull(surface.index)?.at(tick.mod(motion.frames)))
    }

    /** One thing of a [MatrixScene]: the terrain of map file [map] in cell ([x], [y]), or its building [building] when that is not null. */
    data class MatrixPart(val x: Int, val y: Int, val map: Int, val building: Int?)

    /** All maps of a matrix side by side in tiles around its middle; the meshes tagged `i` are [parts]`[i]`. */
    class MatrixScene(val meshes: List<Mesh3d>, val parts: List<MatrixPart>)

    /**
     * The maps of [matrix] with their buildings where the game puts them: a cell is [MapFile.SIZE] tiles wide and its altitude raises it by half a
     * tile a step. Cells without a map, and maps without a scene, are left out; null if that leaves nothing. A map in several cells looks the same
     * in all of them, with the textures of the first area that uses it.
     */
    fun matrixScene(matrix: GameMatrix): MatrixScene? = joined(matrix, { map -> passingTerrain(map)?.let { ground -> ground.map { it.still } + buildingsOf(map, maps[map].buildings) } }, Mesh3d::tag, Mesh3d::moved)
        ?.let { (meshes, parts) -> MatrixScene(meshes, parts) }

    /** The maps of [matrix] as in [matrixScene] with all that moves, like [movingScene] has it; the meshes tagged `i` are part `i`. */
    fun movingMatrixScene(matrix: GameMatrix, time: Int = NOON): Pair<List<MovingMesh>, List<MatrixPart>>? =
        joined(matrix, { map -> movingGround(map, time)?.let { it + movingBuildings(map, maps[map].buildings, time) } }, MovingMesh::tag, MovingMesh::moved)

    private fun <T> joined(matrix: GameMatrix, sceneOf: (Int) -> List<T>?, tagOf: (T) -> Int, moved: (T, Float, Float, Float, Int) -> T): Pair<List<T>, List<MatrixPart>>? {
        val scenes = HashMap<Int, List<T>?>() // not kept: a big matrix has hundreds of maps
        val meshes = ArrayList<T>()
        val parts = ArrayList<MatrixPart>()
        for (y in 0 until matrix.height) for (x in 0 until matrix.width) {
            val map = matrix.map(x, y)
            if (map !in maps.indices) continue
            val scene = scenes.getOrPut(map) { sceneOf(map) } ?: continue
            val (dx, dy, dz) = placeOf(matrix, x, y)
            for ((tag, things) in scene.groupBy(tagOf)) {
                things.mapTo(meshes) { moved(it, dx, dy, dz, parts.size) }
                parts += MatrixPart(x, y, map, tag.takeIf { it >= 0 })
            }
        }
        return if (parts.isEmpty()) null else meshes to parts
    }

    /** Where the middle of cell ([x], [y]) is in the scenes of [matrix]. */
    fun placeOf(matrix: GameMatrix, x: Int, y: Int): Triple<Float, Float, Float> =
        Triple((x - (matrix.width - 1) / 2f) * MapFile.SIZE, (matrix.altitude(x, y) ?: 0) * ALTITUDE_STEP, (y - (matrix.height - 1) / 2f) * MapFile.SIZE)

    /** What [matrixView] found: everything of cell (x, y) is tagged `y * width + x`. Not [complete] when there was no time to make all of it. */
    class MatrixView(val meshes: List<Mesh3d>, val complete: Boolean)

    /**
     * What [camera] sees of [matrix] in a picture [aspect] times as wide as high, placed as in [matrixScene]. Maps nearer than [near] tiles are as in
     * [scene], those farther away are their picture from above laid over the heights of the ground. [hasTime] says whether there is time to make one
     * more map that is not ready yet; the nearest ones are made first. Asked again, it goes on from there.
     */
    fun matrixView(matrix: GameMatrix, camera: Camera3d, aspect: Double, near: Double, time: Int = NOON, tick: Int? = null, hasTime: () -> Boolean = { true }): MatrixView {
        val (ex, ey, ez) = camera.eye
        class Cell(val tag: Int, val map: Int, val place: Triple<Float, Float, Float>, val away: Double)
        val cells = ArrayList<Cell>()
        for (y in 0 until matrix.height) for (x in 0 until matrix.width) {
            val map = matrix.map(x, y)
            if (map !in maps.indices) continue
            val place = placeOf(matrix, x, y)
            if (!camera.sees(place.first.toDouble(), place.second.toDouble(), place.third.toDouble(), CELL_RADIUS, aspect)) continue
            val dx = max(0.0, kotlin.math.abs(place.first - ex) - MapFile.SIZE / 2)
            val dz = max(0.0, kotlin.math.abs(place.third - ez) - MapFile.SIZE / 2)
            cells += Cell(y * matrix.width + x, map, place, kotlin.math.sqrt(dx * dx + dz * dz + (place.second - ey) * (place.second - ey)))
        }
        cells.sortBy { it.away }
        val meshes = ArrayList<Mesh3d>()
        var complete = true
        cells.forEachIndexed { i, cell ->
            val area = areas.ofMap(cell.map)
            val key = cell.map to lightOf(area, time)
            val isNear = cell.away < near && i < NEAR_CELLS
            var parts: List<Mesh3d>? = null
            if (isNear) {
                if (key !in nearCells && !hasTime()) complete = false
                else {
                    val ground = if (key in nearCells) nearCells.remove(key) else passingTerrain(cell.map, time)
                    nearCells[key] = ground
                    parts = ground?.let { surfaces -> surfaces.map { if (tick == null || area == null) it.still else movedGround(it, area, tick) } + buildingsOf(cell.map, maps[cell.map].buildings, time, tick) }.orEmpty()
                }
            }
            if (parts == null) {
                if (key !in farCells && !hasTime()) { complete = false; return@forEachIndexed }
                parts = listOfNotNull(farCells.getOrPut(key) { draped(cell.map, time) })
            }
            parts.mapTo(meshes) { it.moved(cell.place.first, cell.place.second, cell.place.third, cell.tag) }
        }
        while (nearCells.size > NEAR_CELLS) nearCells.remove(nearCells.keys.first())
        return MatrixView(meshes, complete)
    }

    /** Map file [map] as it looks from far away: its picture from above over the heights of its ground; null for a map without a scene. */
    private fun draped(map: Int, time: Int): Mesh3d? {
        // the terrain of a map that is not kept is read once here and then forgotten again
        val known = map in terrain
        val ground = heightGrid(map)
        val picture = render(map, FAR_PIXELS, time)
        if (!known) { terrain.remove(map); heights.remove(map) }
        if (picture == null) return null
        val squares = MapFile.SIZE / FAR_SQUARE
        fun height(cx: Int, cz: Int): Float {
            var sum = 0f
            var count = 0
            for (tz in cz * FAR_SQUARE - 1..cz * FAR_SQUARE) for (tx in cx * FAR_SQUARE - 1..cx * FAR_SQUARE) {
                if (tx !in 0 until MapFile.SIZE || tz !in 0 until MapFile.SIZE) continue
                sum += ground[tz * MapFile.SIZE + tx]
                count++
            }
            return sum / count
        }
        val out = FloatArray(squares * squares * 30)
        var p = 0
        for (cz in 0 until squares) for (cx in 0 until squares) for ((dx, dz) in listOf(0 to 0, 0 to 1, 1 to 1, 0 to 0, 1 to 1, 1 to 0)) {
            val x = cx + dx
            val z = cz + dz
            out[p++] = x * FAR_SQUARE - MapFile.SIZE / 2f
            out[p++] = height(x, z)
            out[p++] = z * FAR_SQUARE - MapFile.SIZE / 2f
            out[p++] = x.toFloat() / squares
            out[p++] = z.toFloat() / squares
        }
        return Mesh3d(picture, out, false, false, false, false, shading = Shading.plain(out.size / 5))
    }

    /** Building model [modelId] of map [map] alone, unscaled around its own origin, with the textures it has there; null if there is nothing to see. */
    fun modelMeshes(map: Int, modelId: Int): List<Mesh3d>? = areas.ofMap(map).let { building(key(it, modelId), lightOf(it, NOON), NOON, null) }.takeIf { it.isNotEmpty() }

    /** [modelMeshes] with all the model does by itself and what the game can start. */
    fun movingModel(map: Int, modelId: Int): List<MovingMesh>? = areas.ofMap(map).let { movingModel(key(it, modelId), lightOf(it, NOON), NOON) }.takeIf { it.isNotEmpty() }

    /** Building [b] as it stands on map file [map], in tiles around the map's centre, without its shadow. */
    internal fun buildingMeshes(map: Int, b: Building): List<Mesh3d> = buildingsOf(map, listOf(b)).filter(::isSolid)

    /** Whether [mesh] is a surface and not a shadow, a light or the black around a room. */
    private fun isSolid(mesh: Mesh3d) = mesh.opacity == 1f && mesh.image !== BLANK

    /** Whether map file [map] takes its buildings from the outdoor models. */
    internal fun isOutdoor(map: Int): Boolean = areas.ofMap(map)?.outdoor ?: true

    private fun buildingsOf(map: Int, buildings: List<Building>, time: Int = NOON, tick: Int? = null, started: Map<Int, List<MapAnimations.Started>> = emptyMap()): List<Mesh3d> {
        val area = areas.ofMap(map)
        val light = lightOf(area, time)
        val models = HashMap<ModelKey, List<Mesh3d>>()
        return buildings.flatMapIndexed { i, b ->
            val key = key(area, b.modelId.toInt())
            val own = started[i]
            (if (own.isNullOrEmpty()) models.getOrPut(key) { building(key, light, time, tick) } else building(key, light, time, tick, own)).map { placed(it, b, i) }
        }
    }

    private fun movingBuildings(map: Int, buildings: List<Building>, time: Int): List<MovingMesh> {
        val area = areas.ofMap(map)
        val light = lightOf(area, time)
        val models = HashMap<ModelKey, List<MovingMesh>>()
        return buildings.flatMapIndexed { i, b ->
            val key = key(area, b.modelId.toInt())
            models.getOrPut(key) { movingModel(key, light, time) }.map { it.standing(b.x.value, b.y.value, b.z.value, scaleOf(b), rotationOf(b), i) }
        }
    }

    /** A building model in [light] with everything it does; the part of the day at [time] picks some of it. */
    private fun movingModel(key: ModelKey, light: LightKey, time: Int): List<MovingMesh> {
        val building = model(key) ?: return emptyList()
        val own = animations.ofBuilding(key.outdoor, key.id)
        val always = own.always + listOfNotNull(own.byTime.getOrNull(if (own.byTime.isEmpty()) 0 else MapAnimations.partOfDay(time)))
        val runs = always.map { null to it } + own.started.mapIndexed { i, a -> (if (own.isDoor) listOf("open", "close")[i] else "animation ${i + 1}") to a }
        val posture = always.lastOrNull { it.parts != null }?.parts
        // parts that move are kept as their nodes have them, and the file says where the nodes are
        val loose = if (runs.any { it.second.parts != null }) building.model.loose() else null
        val parts = loose?.let { all -> surfacesOf(key) { all.map(Nsbmd.Loose::shape) } }
        val rest = if (loose == null) emptyList() else building.model.places(posture, 0)
        val places = runs.map { (_, a) -> if (loose == null) null else a.parts?.let { p -> List(p.frames) { building.model.places(p, it) } } }
        return posed(key, light, posture, 0).mapIndexedNotNull { i, surface ->
            val name = surface.material.name
            var moving = false
            val bones = loose?.get(surface.shape)?.bones
            val held = bones?.places ?: emptyList()
            val patterns = runs.map { (_, a) -> a.pattern?.entries?.firstOrNull { it.name == name } }
            val motions = runs.map { (_, a) -> a.motion?.entries?.firstOrNull { it.name == name } }
            val colors = runs.map { (_, a) -> a.colors?.entries?.firstOrNull { it.name == name } }
            val images = arrayListOf(patterns.take(always.size).lastOrNull { it != null }?.let { surface.pictureIn(key, building, it, 0) } ?: surface.raw.image)
            val restMaterial = colors.take(always.size).lastOrNull { it != null }?.at(0, surface.material)
            val opacity = (restMaterial ?: surface.material).alpha / 31f
            val matrix = motions.take(always.size).lastOrNull { it != null }?.at(0) ?: surface.material.textureMatrix
            val moves = runs.mapIndexedNotNull { r, (start, animation) ->
                val frames = 0 until animation.frames
                val stands = places[r]?.map { all -> held.map(all::get) }?.takeIf { all -> all.any { now -> held.indices.any { !now[it].isLike(rest[held[it]]) } } }
                if (stands != null) moving = true
                val looks = patterns[r]?.let { p -> frames.map { f -> (surface.pictureIn(key, building, p, f) ?: images[0]).let { image -> images.indexOfFirst { it === image }.takeIf { it >= 0 } ?: images.size.also { images += image } } } }
                val textures = motions[r]?.let { m -> frames.map(m::at) }?.takeIf { all -> all.any { it != matrix } }
                val opacities = colors[r]?.let { c -> frames.map { c.at(it, surface.material).alpha / 31f } }?.takeIf { all -> all.any { it != opacity } }
                if (stands == null && textures == null && opacities == null && looks?.any { it != 0 } != true) null
                else MeshMove(start, animation.frames, stands, textures, opacities, looks?.takeIf { all -> all.any { it != 0 } })
            }
            if (surface.material.alpha != 0 && !surface.isShown(true) || opacity == 0f && moves.none { it.opacities != null }) return@mapIndexedNotNull null
            val moved = moves.any { it.textures != null }
            val corners = if (moving) parts!![i].raw.shadedLike(surface.raw) else surface.raw
            val material = restMaterial ?: if (opacity == 0f) colors.firstOrNull { it != null }?.at(0, surface.material)?.let { it.with(0, it.diffuse, it.ambient, it.specular, it.emission) } else null
            MovingMesh(
                images.map { image -> corners.textured(image, if (moved) null else matrix).let { mesh -> material?.let(mesh::colored) ?: mesh } }, moves,
                places = if (moving) held.map(rest::get) else null,
                texture = if (moved) matrix ?: TextureMatrix.NONE else null,
                bones = bones?.takeIf { moving && it.single == null },
            )
        }
    }

    private fun Surface.pictureIn(key: ModelKey, building: BuildingModel, pattern: Nsbtp.Entry, frame: Int): RgbaImage? = pattern.at(frame)?.let { buildingImage(key, building, it.texture, it.palette) }

    /** A building model in [light]: the part of the day at [time] picks some of its textures, and with a [tick] they move. So do the animations [started], without one. */
    private fun building(key: ModelKey, light: LightKey, time: Int, tick: Int?, started: List<MapAnimations.Started> = emptyList()): List<Mesh3d> {
        val own = animations.ofBuilding(key.outdoor, key.id)
        val part = if (own.byTime.isEmpty()) 0 else MapAnimations.partOfDay(time)
        val begun = started.mapNotNull { s -> own.started.getOrNull(s.animation)?.let { it to if (own.once) s.ticks.coerceIn(0, it.frames - 1) else s.ticks.mod(it.frames) } }
        if (tick != null && !own.isEmpty || begun.isNotEmpty()) {
            val running = (if (tick == null) emptyList() else own.always) + listOfNotNull(own.byTime.getOrNull(part))
            return animated(key, light, running.map { it to (tick ?: 0).mod(it.frames) } + begun, tick != null)
        }
        return stillBuildings.getOrPut(Triple(key, light, part)) { animated(key, light, listOfNotNull(own.byTime.getOrNull(part)).map { it to 0 }, false) }
    }

    /** The surfaces of a building model in frame [frame] of [parts], or as it is made. */
    private fun posed(key: ModelKey, light: LightKey, parts: Nsbca?, frame: Int): List<Surface> =
        if (parts == null) litBuildings.getOrPut(key to light) { surfacesOf(key).map { it.lit(light) } }
        else surfacesOf(key) { it.posed(parts, frame) }.map { it.lit(light) }

    /** A building model with the animations [moves], each in its frame. */
    private fun animated(key: ModelKey, light: LightKey, moves: List<Pair<MapAnimations.Animation, Int>>, moving: Boolean): List<Mesh3d> {
        val posture = moves.lastOrNull { it.first.parts != null }
        val surfaces = posed(key, light, posture?.first?.parts, posture?.second ?: 0)
        return surfaces.filter { it.material.alpha == 0 || it.isShown(moving) }.map { surface ->
            var picture: RgbaImage? = null
            var matrix: TextureMatrix? = null
            var material: Nsbmd.Material? = null
            for ((move, frame) in moves) {
                move.colors?.entries?.firstOrNull { it.name == surface.material.name }?.let { material = it.at(frame, surface.material) }
                move.motion?.entries?.firstOrNull { it.name == surface.material.name }?.let { matrix = it.at(frame) }
                move.pattern?.entries?.firstOrNull { it.name == surface.material.name }?.at(frame)?.let { shown -> model(key)?.let { m -> buildingImage(key, m, shown.texture, shown.palette)?.let { picture = it } } }
            }
            surface.textured(picture, matrix).let { mesh -> material?.let(mesh::colored) ?: mesh }
        }.filter { it.opacity > 0f }
    }

    /** The terrain of [map] for one use: all maps are drawn or exported once each, and keeping them all takes too much memory. */
    private fun passingTerrain(map: Int, time: Int = NOON): List<Surface>? {
        val light = lightOf(areas.ofMap(map), time)
        return (if (map in terrain) terrain[map] else buildTerrain(map))?.map { it.lit(light) }
    }

    /** [mesh] where building [b] stands: scaled, turned if the game does that, and moved. */
    private fun placed(mesh: Mesh3d, b: Building, tag: Int): Mesh3d {
        val scale = scaleOf(b)
        val rotation = rotationOf(b)
        if (rotation == null && scale.all { it == 1.0 }) return mesh.placed(b.x.value, b.y.value, b.z.value, tag)
        return mesh.shaped(scale, rotation).placed(b.x.value, b.y.value, b.z.value, tag)
    }

    private fun scaleOf(b: Building) = doubleArrayOf(Building.factor(b.scaleX), Building.factor(b.scaleY), Building.factor(b.scaleZ))

    /** How the game turns building [b]; null when it does not. */
    private fun rotationOf(b: Building): LongArray? = longArrayOf(b.rotationX, b.rotationY, b.rotationZ).takeIf { r -> turnsBuildings && r.any { it and 0xFFFF != 0L } }

    /** A picture of map file [map] from [camera], [width] x [height] pixels; transparent where there is nothing. Building [highlight] is tinted, [time] and [tick] are those of [scene]. */
    fun render3d(
        map: Int, camera: Camera3d, width: Int, height: Int,
        buildings: List<Building> = maps.getOrNull(map)?.buildings ?: emptyList(),
        highlight: Int = Render3d.NOTHING,
        time: Int = NOON,
        tick: Int? = null,
    ): Render3d? = scene(map, buildings, time, tick)?.let { Rasterizer3d.render(it, camera, width, height, highlight) }

    /**
     * The height of the ground at the middle of each of the 32 x 32 tiles of map [map] (row by row, tiles from the north
     * west corner), in tiles; the lowest terrain surface there (trees and the like stand on it). 0 where there is no terrain or no scene.
     */
    fun heightGrid(map: Int): FloatArray = heights.getOrPut(map) {
        val grid = FloatArray(MapFile.SIZE * MapFile.SIZE) { Float.POSITIVE_INFINITY }
        for (mesh in terrainSurfaces(map).orEmpty().map { it.still }) {
            if (!isSolid(mesh)) continue
            val v = mesh.vertices
            for (t in 0 until v.size / 15) {
                val o = t * 15
                val x = FloatArray(3) { v[o + it * 5] }
                val y = FloatArray(3) { v[o + it * 5 + 1] }
                val z = FloatArray(3) { v[o + it * 5 + 2] }
                val den = (z[1] - z[2]) * (x[0] - x[2]) + (x[2] - x[1]) * (z[0] - z[2])
                if (kotlin.math.abs(den) < 1e-9f) continue
                val tx0 = max(0, floor(min(x[0], min(x[1], x[2])) + 16 - 0.5f).toInt())
                val tx1 = min(MapFile.SIZE - 1, ceil(max(x[0], max(x[1], x[2])) + 16 - 0.5f).toInt())
                val tz0 = max(0, floor(min(z[0], min(z[1], z[2])) + 16 - 0.5f).toInt())
                val tz1 = min(MapFile.SIZE - 1, ceil(max(z[0], max(z[1], z[2])) + 16 - 0.5f).toInt())
                for (tz in tz0..tz1) for (tx in tx0..tx1) {
                    val px = tx - 16 + 0.5f
                    val pz = tz - 16 + 0.5f
                    val a = ((z[1] - z[2]) * (px - x[2]) + (x[2] - x[1]) * (pz - z[2])) / den
                    val b = ((z[2] - z[0]) * (px - x[2]) + (x[0] - x[2]) * (pz - z[2])) / den
                    val c = 1 - a - b
                    if (a < -1e-4f || b < -1e-4f || c < -1e-4f) continue
                    val h = a * y[0] + b * y[1] + c * y[2]
                    if (h < grid[tz * MapFile.SIZE + tx]) grid[tz * MapFile.SIZE + tx] = h
                }
            }
        }
        FloatArray(grid.size) { if (grid[it] == Float.POSITIVE_INFINITY) 0f else grid[it] }
    }

    /** Building model [modelId] of map [map] alone, seen from the south-east and above, for a picker; null if there is no such model. */
    fun renderBuilding(map: Int, modelId: Int, width: Int, height: Int): RgbaImage? {
        val meshes = modelMeshes(map, modelId) ?: return null
        var top = 0f
        var reach = 1f
        for (m in meshes) for (i in 0 until m.vertices.size / 5) {
            top = max(top, m.vertices[i * 5 + 1])
            reach = max(reach, max(kotlin.math.abs(m.vertices[i * 5]), kotlin.math.abs(m.vertices[i * 5 + 2])))
        }
        val camera = Camera3d(yaw = 0.7, pitch = 0.6, distance = (reach + top) * 2.6 + 2, targetY = top / 2.0)
        return Rasterizer3d.render(meshes, camera, width, height).image
    }

    private fun terrainSurfaces(map: Int): List<Surface>? = terrain.getOrPut(map) { buildTerrain(map) }

    private fun buildTerrain(map: Int): List<Surface>? {
        val file = maps.getOrNull(map) ?: return null
        val area = areas.ofMap(map) ?: return null
        val tileset = tileset(area.mapTextures) ?: return null
        val model = (Nsbmd.parse(file.model) as? FoxResult.Ok)?.value ?: return null
        return surfacesOf(model, model.shapes) { tex, pal -> image(tileset, "t${area.mapTextures}", tex, pal) }.filter { it.isShown(false) }
    }

    private fun surfacesOf(key: ModelKey): List<Surface> = buildingSurfaces.getOrPut(key) { surfacesOf(key) { it.shapes } }

    /** The surfaces of a building model with the [shapes] it has at some moment. */
    private fun surfacesOf(key: ModelKey, shapes: (Nsbmd) -> List<Nsbmd.Shape>): List<Surface> {
        val building = model(key) ?: return emptyList()
        return surfacesOf(building.model, shapes(building.model)) { tex, pal -> buildingImage(key, building, tex, pal) }
    }

    private fun tileset(index: Int): Nsbtx? = tilesets.getOrPut(index) { mapTextures?.files?.getOrNull(index)?.let { (Nsbtx.parse(it) as? FoxResult.Ok)?.value } }

    private fun image(textures: Nsbtx?, source: String, texture: String, palette: String?): RgbaImage? =
        images.getOrPut("$source/$texture/$palette") { textures?.image(texture, palette) }

    /** The game draws a building with the textures of the area's set; those of the model file only help out for a model that is not in the set. */
    private fun buildingImage(key: ModelKey, building: BuildingModel, texture: String, palette: String?): RgbaImage? =
        if (building.set != null && building.set.textureIndex(texture) >= 0) image(building.set, "s${key.set}", texture, palette)
        else image(building.own, "b${key.outdoor}${key.id}", texture, palette)

    private fun surfacesOf(model: Nsbmd, shapes: List<Nsbmd.Shape>, image: (texture: String, palette: String?) -> RgbaImage?): List<Surface> {
        val out = ArrayList<Surface>()
        for ((number, shape) in shapes.withIndex()) {
            val material = model.materials.getOrNull(shape.material) ?: continue
            val picture = if (material.textureName == null) BLANK else image(material.textureName, material.paletteName) ?: continue
            val v = shape.triangles
            val vertices = FloatArray(v.size)
            for (i in 0 until v.size / 5) {
                vertices[i * 5] = v[i * 5] / 16f
                vertices[i * 5 + 1] = v[i * 5 + 1] / 16f
                vertices[i * 5 + 2] = v[i * 5 + 2] / 16f
                vertices[i * 5 + 3] = v[i * 5 + 3] / picture.width
                vertices[i * 5 + 4] = v[i * 5 + 4] / picture.height
            }
            val raw = Mesh3d(picture, vertices, material.repeatS, material.repeatT, material.flipS, material.flipT, shading = Shading(shape.colors, shape.normals, material, null, false), opacity = material.alpha / 31f)
            out += Surface(number, shape.material, material, raw, raw.textured(picture, material.textureMatrix))
        }
        return out
    }

    private fun draw(map: Int, ppt: Int, time: Int): RgbaImage? {
        // A list of all maps draws each of them once: their terrain is not kept for that.
        val meshes = (passingTerrain(map, time)?.map { it.still } ?: return null) + buildingsOf(map, maps[map].buildings, time)
        val canvas = Canvas(MapFile.SIZE * ppt)
        for (mesh in meshes) if (mesh.opacity == 1f) canvas.draw(mesh, ppt)
        canvas.translucent = true
        for (mesh in meshes) if (mesh.translucent) canvas.draw(mesh, ppt)
        return RgbaImage(canvas.size, canvas.size, canvas.picture())
    }

    private fun model(key: ModelKey): BuildingModel? = buildings.getOrPut(key) {
        val bytes = modelsFor(key.outdoor).getOrNull(key.id) ?: return@getOrPut null
        val model = (Nsbmd.parse(bytes) as? FoxResult.Ok)?.value ?: return@getOrPut null
        val set = key.set?.let { buildingSets.getOrPut(it) { buildingTextures?.files?.getOrNull(it)?.let { b -> (Nsbtx.parse(b) as? FoxResult.Ok)?.value } } }
        BuildingModel(model, (Nsbtx.parse(bytes) as? FoxResult.Ok)?.value, set)
    }

    companion object {
        /** Twelve o'clock, in seconds after midnight. */
        const val NOON = 12 * 3600

        /** How many tiles one step of a matrix altitude is: the game shifts it left by 15, which is 8 units of 16 per tile. */
        private const val ALTITUDE_STEP = 0.5f

        /** From the middle of a cell to everything on it. */
        private const val CELL_RADIUS = 30.0

        /** How many maps of a matrix are kept and shown in full. */
        private const val NEAR_CELLS = 24

        /** A map far away has this many pixels per tile, and a height every so many tiles. */
        private const val FAR_PIXELS = 2
        private const val FAR_SQUARE = 4

        /** The picture of a material without a texture, which shows the colours of the corners. */
        private val BLANK = RgbaImage(1, 1, intArrayOf(0xFFFFFFFF.toInt()))
    }

    private class Canvas(val size: Int) {
        private val pixels = IntArray(size * size)
        private val depth = FloatArray(size * size) { Float.NEGATIVE_INFINITY }
        private val layer by lazy { IntArray(size * size) }
        private val layerDepth by lazy { FloatArray(size * size) { Float.NEGATIVE_INFINITY } }

        /** What [draw] draws: the opaque pixels, or those that go on top of them afterwards, like [Rasterizer3d] does it. */
        var translucent = false

        fun picture() = IntArray(pixels.size) { i -> if (layer[i] == 0) pixels[i] else if (pixels[i] == 0) layer[i] else Rasterizer3d.blend(layer[i], pixels[i]) }

        /** Draws [mesh], which is in tiles from the map's centre, [ppt] pixels per tile. */
        fun draw(mesh: Mesh3d, ppt: Int) {
            val v = mesh.vertices
            val colors = mesh.shading?.colors
            for (t in 0 until v.size / 15) {
                val o = t * 15
                fillTriangle(
                    FloatArray(3) { (v[o + it * 5] + 16 + mesh.offsetX) * ppt },
                    FloatArray(3) { (v[o + it * 5 + 2] + 16 + mesh.offsetZ) * ppt },
                    FloatArray(3) { v[o + it * 5 + 1] + mesh.offsetY },
                    FloatArray(3) { v[o + it * 5 + 3] },
                    FloatArray(3) { v[o + it * 5 + 4] },
                    IntArray(3) { colors?.get(t * 3 + it) ?: 0xFFFFFF },
                    mesh,
                )
            }
        }

        private fun fillTriangle(x: FloatArray, y: FloatArray, h: FloatArray, s: FloatArray, t: FloatArray, colors: IntArray, m: Mesh3d) {
            val image = m.image
            val denominator = (y[1] - y[2]) * (x[0] - x[2]) + (x[2] - x[1]) * (y[0] - y[2])
            if (kotlin.math.abs(denominator) < 1e-9f) return
            val x0 = max(0, floor(min(x[0], min(x[1], x[2]))).toInt())
            val x1 = min(size - 1, ceil(max(x[0], max(x[1], x[2]))).toInt())
            val y0 = max(0, floor(min(y[0], min(y[1], y[2]))).toInt())
            val y1 = min(size - 1, ceil(max(y[0], max(y[1], y[2]))).toInt())
            for (py in y0..y1) for (px in x0..x1) {
                val cx = px + 0.5f
                val cy = py + 0.5f
                val a = ((y[1] - y[2]) * (cx - x[2]) + (x[2] - x[1]) * (cy - y[2])) / denominator
                val b = ((y[2] - y[0]) * (cx - x[2]) + (x[0] - x[2]) * (cy - y[2])) / denominator
                val c = 1 - a - b
                if (a < -1e-4f || b < -1e-4f || c < -1e-4f) continue
                val height = a * h[0] + b * h[1] + c * h[2]
                val at = py * size + px
                if (height < depth[at] || translucent && height < layerDepth[at]) continue
                val u = wrap(a * s[0] + b * s[1] + c * s[2], m.repeatS, m.flipS)
                val w = wrap(a * t[0] + b * t[1] + c * t[2], m.repeatT, m.flipT)
                val color = image.argb[min(image.height - 1, (w * image.height).toInt()) * image.width + min(image.width - 1, (u * image.width).toInt())]
                val alpha = ((color ushr 24) * m.opacity).toInt()
                if (if (translucent) alpha == 0 || alpha == 0xFF else alpha < 0xFF) continue
                (if (translucent) layerDepth else depth)[at] = height
                fun part(shift: Int): Int {
                    val shade = a * (colors[0] shr shift and 0xFF) + b * (colors[1] shr shift and 0xFF) + c * (colors[2] shr shift and 0xFF)
                    return ((color shr shift and 0xFF) * shade / 255).toInt().coerceIn(0, 255) shl shift
                }
                (if (translucent) layer else pixels)[at] = (alpha shl 24) or part(16) or part(8) or part(0)
            }
        }

        private fun wrap(v: Float, repeat: Boolean, flip: Boolean): Float {
            if (!repeat) return v.coerceIn(0f, 1f)
            val whole = floor(v)
            val frac = v - whole
            return if (flip && whole.toInt() % 2 != 0) 1f - frac else frac
        }
    }
}
