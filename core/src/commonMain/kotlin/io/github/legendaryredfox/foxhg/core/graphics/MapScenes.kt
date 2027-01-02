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
 * models have for their corners, and the light of the area at noon or another time of the day; windows are lit in the evening. Water and the
 * textures of buildings move in a scene that is given a tick (see [MapAnimations]). A map not used by any matrix, or whose area's textures are missing, has none.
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
    private val rendered = HashMap<Pair<Int, Int>, RgbaImage?>()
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

    /** One part of a model: [raw] has the texture where the corners say, [still] where material number [index], [material], puts it. */
    private class Surface(val index: Int, val material: Nsbmd.Material, val raw: Mesh3d, val still: Mesh3d) {
        fun lit(light: LightKey): Surface = raw.lit(light.light, light.ownColors).let { Surface(index, material, it, if (still === raw) it else it.textured(it.image, material.textureMatrix)) }

        /** The surface with [image] on it and its texture placed by [matrix]; null for those of the material. */
        fun textured(image: RgbaImage?, matrix: TextureMatrix?): Mesh3d =
            if (image == null && matrix == null) still else raw.textured(image ?: raw.image, matrix ?: material.textureMatrix)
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
    }

    /** The picture of map file [map], `32 * pixelsPerTile` pixels square. */
    fun render(map: Int, pixelsPerTile: Int = 4): RgbaImage? = rendered.getOrPut(map to pixelsPerTile) { draw(map, pixelsPerTile) }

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
     * entered, or as the models have them when that is null.
     */
    fun scene(map: Int, buildings: List<Building> = maps.getOrNull(map)?.buildings ?: emptyList(), time: Int = NOON, tick: Int? = null): List<Mesh3d>? {
        val base = terrainSurfaces(map) ?: return null
        val area = areas.ofMap(map)
        val light = lightOf(area, time)
        val lit = litTerrain.getOrPut(map to light) { base.map { it.lit(light) } }
        val ground = if (tick == null || area == null) lit.map { it.still } else lit.map { movedGround(it, area, tick) }
        return ground + buildingsOf(map, buildings, time, tick)
    }

    private fun movedGround(surface: Surface, area: AreaData, tick: Int): Mesh3d {
        val motion = animations.groundMotion(area.textureAnimation)
        val name = surface.material.textureName
        val frames = animations.groundFrames[name]
        val picture = if (name == null || frames == null) null else frames.at(tick).let { frame ->
            images.getOrPut("t${area.mapTextures}/$name/${surface.material.paletteName}/$frame") { tileset(area.mapTextures)?.imageWithPixels(name, surface.material.paletteName, frames.pictures, frame) }
        }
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
    fun matrixScene(matrix: GameMatrix): MatrixScene? {
        val scenes = HashMap<Int, List<Mesh3d>?>() // not kept: a big matrix has hundreds of maps
        val meshes = ArrayList<Mesh3d>()
        val parts = ArrayList<MatrixPart>()
        for (y in 0 until matrix.height) for (x in 0 until matrix.width) {
            val map = matrix.map(x, y)
            if (map !in maps.indices) continue
            val scene = scenes.getOrPut(map) { passingTerrain(map)?.let { it + buildingsOf(map, maps[map].buildings) } } ?: continue
            val dx = (x - (matrix.width - 1) / 2f) * MapFile.SIZE
            val dy = (matrix.altitude(x, y) ?: 0) * ALTITUDE_STEP
            val dz = (y - (matrix.height - 1) / 2f) * MapFile.SIZE
            for ((tag, things) in scene.groupBy { it.tag }) {
                things.mapTo(meshes) { it.moved(dx, dy, dz, parts.size) }
                parts += MatrixPart(x, y, map, tag.takeIf { it >= 0 })
            }
        }
        return if (parts.isEmpty()) null else MatrixScene(meshes, parts)
    }

    /** Building model [modelId] of map [map] alone, unscaled around its own origin, with the textures it has there; null if there is nothing to see. */
    fun modelMeshes(map: Int, modelId: Int): List<Mesh3d>? = areas.ofMap(map).let { building(key(it, modelId), lightOf(it, NOON), NOON, null) }.takeIf { it.isNotEmpty() }

    /** Building [b] as it stands on map file [map], in tiles around the map's centre, without its shadow. */
    internal fun buildingMeshes(map: Int, b: Building): List<Mesh3d> = buildingsOf(map, listOf(b)).filter(::isSolid)

    /** Whether [mesh] is a surface and not a shadow, a light or the black around a room. */
    private fun isSolid(mesh: Mesh3d) = mesh.opacity == 1f && mesh.image !== BLANK

    /** Whether map file [map] takes its buildings from the outdoor models. */
    internal fun isOutdoor(map: Int): Boolean = areas.ofMap(map)?.outdoor ?: true

    private fun buildingsOf(map: Int, buildings: List<Building>, time: Int = NOON, tick: Int? = null): List<Mesh3d> {
        val area = areas.ofMap(map)
        val light = lightOf(area, time)
        val models = HashMap<ModelKey, List<Mesh3d>>()
        return buildings.flatMapIndexed { i, b -> key(area, b.modelId.toInt()).let { key -> models.getOrPut(key) { building(key, light, time, tick) } }.map { placed(it, b, i) } }
    }

    /** A building model in [light]: the part of the day at [time] picks some of its textures, and with a [tick] they move. */
    private fun building(key: ModelKey, light: LightKey, time: Int, tick: Int?): List<Mesh3d> {
        val own = animations.ofBuilding(key.outdoor, key.id)
        val part = if (own.byTime.isEmpty()) 0 else MapAnimations.partOfDay(time)
        if (tick != null && !own.isEmpty) return animated(key, light, own.always + listOfNotNull(own.byTime.getOrNull(part)), tick)
        return stillBuildings.getOrPut(Triple(key, light, part)) { animated(key, light, listOfNotNull(own.byTime.getOrNull(part)), 0) }
    }

    private fun animated(key: ModelKey, light: LightKey, moves: List<MapAnimations.Animation>, tick: Int): List<Mesh3d> =
        litBuildings.getOrPut(key to light) { surfacesOf(key).map { it.lit(light) } }.map { surface ->
            var picture: RgbaImage? = null
            var matrix: TextureMatrix? = null
            for (move in moves) {
                val frame = tick.mod(move.frames)
                move.motion?.entries?.firstOrNull { it.name == surface.material.name }?.let { matrix = it.at(frame) }
                move.pattern?.entries?.firstOrNull { it.name == surface.material.name }?.at(frame)?.let { shown -> model(key)?.let { m -> buildingImage(key, m, shown.texture, shown.palette)?.let { picture = it } } }
            }
            surface.textured(picture, matrix)
        }

    /** The terrain of [map] at noon for one use: all maps are drawn or exported once each, and keeping them all takes too much memory. */
    private fun passingTerrain(map: Int): List<Mesh3d>? {
        val light = lightOf(areas.ofMap(map), NOON)
        return (if (map in terrain) terrain[map] else buildTerrain(map))?.map { it.lit(light).still }
    }

    /** [mesh] where building [b] stands: scaled, turned if the game does that, and moved. */
    private fun placed(mesh: Mesh3d, b: Building, tag: Int): Mesh3d {
        val scale = doubleArrayOf(Building.factor(b.scaleX), Building.factor(b.scaleY), Building.factor(b.scaleZ))
        val turned = turnsBuildings && (b.rotationX or b.rotationY or b.rotationZ) and 0xFFFF != 0L
        if (!turned && scale.all { it == 1.0 }) return mesh.placed(b.x.value, b.y.value, b.z.value, tag)
        return mesh.shaped(scale, if (turned) longArrayOf(b.rotationX, b.rotationY, b.rotationZ) else null).placed(b.x.value, b.y.value, b.z.value, tag)
    }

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
        return surfacesOf(model) { tex, pal -> image(tileset, "t${area.mapTextures}", tex, pal) }
    }

    private fun surfacesOf(key: ModelKey): List<Surface> = buildingSurfaces.getOrPut(key) {
        val building = model(key) ?: return@getOrPut emptyList()
        surfacesOf(building.model) { tex, pal -> buildingImage(key, building, tex, pal) }
    }

    private fun tileset(index: Int): Nsbtx? = tilesets.getOrPut(index) { mapTextures?.files?.getOrNull(index)?.let { (Nsbtx.parse(it) as? FoxResult.Ok)?.value } }

    private fun image(textures: Nsbtx?, source: String, texture: String, palette: String?): RgbaImage? =
        images.getOrPut("$source/$texture/$palette") { textures?.image(texture, palette) }

    /** The game draws a building with the textures of the area's set; those of the model file only help out for a model that is not in the set. */
    private fun buildingImage(key: ModelKey, building: BuildingModel, texture: String, palette: String?): RgbaImage? =
        if (building.set != null && building.set.textureIndex(texture) >= 0) image(building.set, "s${key.set}", texture, palette)
        else image(building.own, "b${key.outdoor}${key.id}", texture, palette)

    private fun surfacesOf(model: Nsbmd, image: (texture: String, palette: String?) -> RgbaImage?): List<Surface> {
        val out = ArrayList<Surface>()
        for (shape in model.shapes) {
            val material = model.materials.getOrNull(shape.material) ?: continue
            if (material.alpha == 0 || material.textureName == "wind") continue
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
            out += Surface(shape.material, material, raw, raw.textured(picture, material.textureMatrix))
        }
        return out
    }

    private fun draw(map: Int, ppt: Int): RgbaImage? {
        // A list of all maps draws each of them once: their terrain is not kept for that.
        val meshes = (passingTerrain(map) ?: return null) + buildingsOf(map, maps[map].buildings)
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
