package io.github.legendaryredfox.foxhg.core.data

import io.github.legendaryredfox.foxhg.core.FoxResult
import io.github.legendaryredfox.foxhg.core.TestRoms
import io.github.legendaryredfox.foxhg.core.data.map.Building
import io.github.legendaryredfox.foxhg.core.data.matrix.GameMatrix
import io.github.legendaryredfox.foxhg.core.graphics.GlbWriter
import io.github.legendaryredfox.foxhg.core.graphics.MapScenes
import io.github.legendaryredfox.foxhg.core.graphics.Mesh3d
import io.github.legendaryredfox.foxhg.core.graphics.RgbaImage
import io.github.legendaryredfox.foxhg.core.nds.FileRomSource
import io.github.legendaryredfox.foxhg.core.project.RomProject
import io.github.legendaryredfox.foxhg.core.u32
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.float
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import java.nio.file.Files
import java.nio.file.Path
import javax.imageio.ImageIO
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** [GlbWriter]: the file is read back with a small reader of its own and has the triangles, places and textures of the scene. */
class GlbWriterRealRomTest {
    private fun png(image: RgbaImage): ByteArray {
        val picture = BufferedImage(image.width, image.height, BufferedImage.TYPE_INT_ARGB)
        picture.setRGB(0, 0, image.width, image.height, image.argb, 0, image.width)
        return ByteArrayOutputStream().also { ImageIO.write(picture, "png", it) }.toByteArray()
    }

    private class Glb(bytes: ByteArray) {
        val json: JsonObject
        private val binary: ByteArray

        init {
            assertEquals("glTF", bytes.decodeToString(0, 4))
            assertEquals(listOf(2L, bytes.size.toLong()), listOf(bytes.u32(4), bytes.u32(8)))
            val size = bytes.u32(12).toInt()
            assertEquals("JSON", bytes.decodeToString(16, 20))
            json = Json.parseToJsonElement(bytes.decodeToString(20, 20 + size)).jsonObject
            binary = if (20 + size < bytes.size) bytes.copyOfRange(28 + size, bytes.size) else ByteArray(0)
            assertTrue(size % 4 == 0 && binary.size % 4 == 0, "the chunks are padded to 4 bytes")
        }

        fun list(name: String) = json[name]!!.jsonArray.map { it.jsonObject }
        fun view(index: Int): ByteArray = list("bufferViews")[index].let { v -> v.int("byteOffset").let { binary.copyOfRange(it, it + v.int("byteLength")) } }
        fun floats(accessor: Int): List<Float> = view(list("accessors")[accessor].int("bufferView")).let { b -> List(b.size / 4) { Float.fromBits(b.u32(it * 4).toInt()) } }
        fun ints(accessor: Int): List<Int> = view(list("accessors")[accessor].int("bufferView")).let { b -> List(b.size / 4) { b.u32(it * 4).toInt() } }
        fun JsonObject.int(name: String) = this[name]!!.jsonPrimitive.int
    }

    /** The triangles of a mesh as corners of x, y, z, s, t where they stand, without those that have no area. */
    private fun corners(mesh: Mesh3d): List<List<Float>> = (0 until mesh.vertices.size / 15).flatMap { t ->
        val c = List(3) { k -> List(5) { mesh.vertices[t * 15 + k * 5 + it] + 0f } }
        if (c.map { it.take(3) }.toSet().size < 3) emptyList() else c
    }

    /** Colour [index] of a COLOR_0 list as 0xRRGGBB on the screen: the file has linear light. */
    private fun display(colors: ByteArray, index: Int): Int = (0..2).fold(0) { out, k ->
        val v = ((colors[index * 8 + k * 2].toInt() and 0xFF) or ((colors[index * 8 + k * 2 + 1].toInt() and 0xFF) shl 8)) / 65535.0
        val s = if (v <= 0.0031308) v * 12.92 else 1.055 * v.pow(1 / 2.4) - 0.055
        (out shl 8) or (s * 255).roundToInt()
    }

    private fun withScenes(block: (MapScenes) -> Unit) = withProject { block(MapScenes(it)) }

    private fun withProject(block: (RomProject) -> Unit) {
        val path = TestRoms.heartGoldEnglish
        if (!Files.exists(path)) {
            check(System.getenv("FOXHG_REQUIRE_ROM") == null) { "no ROM at $path (FOXHG_REQUIRE_ROM is set)" }
            println("SKIPPED: no ROM at $path"); return
        }
        FileRomSource(path).use { block((RomProject.open(it) as FoxResult.Ok).value) }
    }

    @Test
    fun theFileHoldsTheSceneOfTheMap() = withScenes { scenes ->
        var blended = 0
        for (map in listOf(0, 1, 100, 300)) {
            val scene = scenes.scene(map) ?: continue
            blended += scene.count { it.opacity < 1f }
            val bytes = GlbWriter.write(scene, { if (it < 0) "terrain" else "building $it" }, ::png)
            System.getenv("FOXHG_DUMP_DIR")?.let { Files.write(Path.of(it, "map$map.glb"), bytes) }
            val glb = Glb(bytes)
            with(glb) {
                val groups = scene.groupBy { it.tag }.filterValues { parts -> parts.any { corners(it).isNotEmpty() } }
                val nodes = list("nodes")
                assertEquals(groups.keys.map { if (it < 0) "terrain" else "building $it" }, nodes.map { it["name"]!!.jsonPrimitive.content })
                for ((node, parts) in nodes.zip(groups.values)) {
                    assertEquals(parts[0].let { listOf(it.offsetX, it.offsetY, it.offsetZ) }, node["translation"]!!.jsonArray.map { it.jsonPrimitive.float })
                    val primitives = list("meshes")[node.int("mesh")]["primitives"]!!.jsonArray.map { it.jsonObject }
                    val drawn = parts.filter { corners(it).isNotEmpty() }
                    assertEquals(drawn.size, primitives.size)
                    for ((mesh, primitive) in drawn.zip(primitives)) {
                        val positions = floats(primitive["attributes"]!!.jsonObject.int("POSITION")).chunked(3)
                        val coordinates = floats(primitive["attributes"]!!.jsonObject.int("TEXCOORD_0")).chunked(2)
                        assertEquals(corners(mesh), ints(primitive.int("indices")).map { positions[it] + coordinates[it] })
                        val material = list("materials")[primitive.int("material")]
                        assertEquals(if (mesh.translucent) "BLEND" else "MASK", material["alphaMode"]!!.jsonPrimitive.content)
                        val factor = material["pbrMetallicRoughness"]!!.jsonObject["baseColorFactor"]?.jsonArray?.map { it.jsonPrimitive.float }
                        assertEquals(mesh.opacity, factor?.last() ?: 1f)
                        val tints = primitive["attributes"]!!.jsonObject["COLOR_0"]?.jsonPrimitive?.int?.let { view(list("accessors")[it].int("bufferView")) }
                        val wanted = (0 until mesh.vertices.size / 15).filter { t -> (0..2).map { k -> List(3) { mesh.vertices[t * 15 + k * 5 + it] + 0f } }.toSet().size == 3 }
                            .flatMap { t -> (0..2).map { mesh.shading!!.colors[t * 3 + it] } }
                        val written = ints(primitive.int("indices")).map { if (tints == null) 0xFFFFFF else display(tints, it) }
                        assertEquals(wanted, written, "the colours of the corners")
                        val texture = list("textures")[material["pbrMetallicRoughness"]!!.jsonObject["baseColorTexture"]!!.jsonObject.int("index")]
                        val picture = ImageIO.read(view(list("images")[texture.int("source")].int("bufferView")).inputStream())
                        assertEquals(listOf(mesh.image.width, mesh.image.height), listOf(picture.width, picture.height))
                        assertContentEquals(mesh.image.argb, picture.getRGB(0, 0, picture.width, picture.height, null, 0, picture.width))
                        val sampler = list("samplers")[texture.int("sampler")]
                        fun wrap(repeat: Boolean, flip: Boolean) = if (!repeat) 33071 else if (flip) 33648 else 10497
                        assertEquals(listOf(wrap(mesh.repeatS, mesh.flipS), wrap(mesh.repeatT, mesh.flipT)), listOf(sampler.int("wrapS"), sampler.int("wrapT")))
                    }
                }
            }
        }
        assertTrue(blended > 5, "$blended shadows")
    }

    @Test
    fun aBuildingModelAloneIsOneNodeAtTheOriginWithTheTrianglesItHasOnTheMap() = withScenes { scenes ->
        for (map in listOf(0, 1)) for (id in scenes.maps[map].buildings.map { it.modelId.toInt() }.distinct()) {
            val b = scenes.maps[map].buildings.indexOfFirst { it.modelId.toInt() == id }
            val meshes = scenes.modelMeshes(map, id) ?: continue
            val glb = Glb(GlbWriter.write(meshes, { "alone" }, ::png))
            val node = glb.list("nodes").single()
            assertEquals(listOf(0f, 0f, 0f), node["translation"]!!.jsonArray.map { it.jsonPrimitive.float }, "model $id")
            val standing = scenes.scene(map)!!.filter { it.tag == b }
            assertEquals(standing.map { it.image }, meshes.map { it.image }, "model $id has the textures of the map")
            val building = scenes.maps[map].buildings[b]
            if (listOf(building.scaleX, building.scaleY, building.scaleZ).all { Building.factor(it) == 1.0 }) {
                assertEquals(standing.flatMap(::corners), meshes.flatMap(::corners), "model $id")
            }
        }
        assertEquals(null, scenes.modelMeshes(0, scenes.buildingModelCount(0)), "there is no such model")
    }

    @Test
    fun aMatrixIsItsMapsSideBySideAtTheirAltitudes() = withProject { project ->
        val scenes = MapScenes(project)
        val matrices = (GameMatrix.load(project) as FoxResult.Ok).value.records
        // a matrix of one map is the scene of this map
        val single = matrices.first { it.width * it.height == 1 && scenes.scene(it.map(0, 0)).orEmpty().any { m -> m.tag >= 0 } }
        val alone = scenes.scene(single.map(0, 0))!!
        val same = scenes.matrixScene(single)!!
        assertEquals(alone.map { listOf(it.offsetX, it.offsetY, it.offsetZ) }, same.meshes.map { listOf(it.offsetX, it.offsetY, it.offsetZ) })
        assertEquals(alone.map { it.tag.takeIf { t -> t >= 0 } }, same.meshes.map { same.parts[it.tag].building })

        // the overworld: every map that has a scene is in it once per cell, 32 tiles from the next and half a tile up for each altitude step
        val world = matrices[0]
        val scene = scenes.matrixScene(world)!!
        val terrain = scene.meshes.filter { scene.parts[it.tag].building == null }.groupBy { scene.parts[it.tag] }
        val cells = (0 until world.height).flatMap { y -> (0 until world.width).map { x -> x to y } }.filter { (x, y) -> world.map(x, y).let { it != GameMatrix.EMPTY && scenes.hasScene(it) } }
        assertEquals(cells, terrain.keys.map { it.x to it.y })
        for ((part, meshes) in terrain) {
            val place = listOf((part.x - 23f) * 32, world.altitude(part.x, part.y)!! / 2f, (part.y - 8f) * 32)
            assertTrue(part.map == world.map(part.x, part.y) && meshes.all { listOf(it.offsetX, it.offsetY, it.offsetZ) == place }, "cell ${part.x},${part.y}")
        }

        // at that altitude the ground goes on from one map to the next where their altitudes differ; the maps that fill the gaps of the
        // overworld stand in many cells and are left uneven where they only meet each other, so one of the two has to be a map with one place
        val once = world.maps.toList().groupingBy { it }.eachCount().filterValues { it == 1 }.keys
        var joined = 0; var flat = 0; var tiles = 0
        for ((x, y) in cells) for ((nx, ny) in listOf(x + 1 to y, x to y + 1)) {
            if ((nx to ny) !in cells || world.altitude(x, y) == world.altitude(nx, ny) || (world.map(x, y) !in once && world.map(nx, ny) !in once)) continue
            val here = scenes.heightGrid(world.map(x, y))
            val there = scenes.heightGrid(world.map(nx, ny))
            val step = (world.altitude(nx, ny)!! - world.altitude(x, y)!!) / 2f
            for (i in 0 until 32) {
                val a = if (nx > x) here[i * 32 + 31] else here[31 * 32 + i]
                val b = if (nx > x) there[i * 32] else there[i]
                tiles++
                if (kotlin.math.abs(b + step - a) < 0.1f) joined++
                if (kotlin.math.abs(b - a) < 0.1f) flat++
            }
        }
        println("altitude borders: $tiles tiles, $joined joined with the altitude, $flat without")
        assertTrue(tiles > 0 && joined > tiles / 2 && joined > flat * 10, "$joined of $tiles tiles go on with the altitude, $flat without")

        val start = System.nanoTime()
        val bytes = GlbWriter.write(scene.meshes, { scene.parts[it].toString() }, ::png)
        println("overworld: ${cells.size} cells, ${scene.parts.size} parts, ${bytes.size} bytes, ${(System.nanoTime() - start) / 1_000_000} ms")
        System.getenv("FOXHG_DUMP_DIR")?.let { Files.write(Path.of(it, "matrix0.glb"), bytes) }
        val glb = Glb(bytes)
        val shown = scene.meshes.filter { corners(it).isNotEmpty() }.map { it.tag }.distinct()
        assertEquals(shown.map { scene.parts[it].toString() }, glb.list("nodes").map { it["name"]!!.jsonPrimitive.content })

        assertEquals(null, scenes.matrixScene(GameMatrix(2, 1, ByteArray(0), null, null, intArrayOf(GameMatrix.EMPTY, 60000))), "there is nothing to see")
    }

    @Test
    fun aModelInTwoPlacesIsStoredOnceAndAnEmptySceneIsAFile() {
        val image = RgbaImage(1, 1, intArrayOf(-1))
        val one = Mesh3d(image, FloatArray(15) { (it * it % 7).toFloat() }, true, false, false, false)
        val flat = Mesh3d(image, FloatArray(15), true, false, false, false)
        val glb = Glb(GlbWriter.write(listOf(one.placed(1.0, 0.0, 2.0, 0), one.placed(3.0, 0.0, 4.0, 1), flat.placed(0.0, 0.0, 0.0, 2)), { "b$it" }, ::png))
        assertEquals(listOf(2, 1, 1, 1), listOf("nodes", "meshes", "materials", "images").map { glb.list(it).size })
        assertEquals(setOf("asset", "scene", "scenes"), Glb(GlbWriter.write(emptyList(), { "" }, ::png)).json.keys)
    }
}
