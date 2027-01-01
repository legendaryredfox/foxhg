package io.github.legendaryredfox.foxhg.core.data

import io.github.legendaryredfox.foxhg.core.FoxResult
import io.github.legendaryredfox.foxhg.core.TestRoms
import io.github.legendaryredfox.foxhg.core.data.map.Building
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

    private fun withScenes(block: (MapScenes) -> Unit) {
        val path = TestRoms.heartGoldEnglish
        if (!Files.exists(path)) {
            check(System.getenv("FOXHG_REQUIRE_ROM") == null) { "no ROM at $path (FOXHG_REQUIRE_ROM is set)" }
            println("SKIPPED: no ROM at $path"); return
        }
        FileRomSource(path).use { block(MapScenes((RomProject.open(it) as FoxResult.Ok).value)) }
    }

    @Test
    fun theFileHoldsTheSceneOfTheMap() = withScenes { scenes ->
        for (map in listOf(0, 1, 100, 300)) {
            val scene = scenes.scene(map) ?: continue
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
    fun aModelInTwoPlacesIsStoredOnceAndAnEmptySceneIsAFile() {
        val image = RgbaImage(1, 1, intArrayOf(-1))
        val one = Mesh3d(image, FloatArray(15) { (it * it % 7).toFloat() }, true, false, false, false)
        val flat = Mesh3d(image, FloatArray(15), true, false, false, false)
        val glb = Glb(GlbWriter.write(listOf(one.placed(1.0, 0.0, 2.0, 0), one.placed(3.0, 0.0, 4.0, 1), flat.placed(0.0, 0.0, 0.0, 2)), { "b$it" }, ::png))
        assertEquals(listOf(2, 1, 1, 1), listOf("nodes", "meshes", "materials", "images").map { glb.list(it).size })
        assertEquals(setOf("asset", "scene", "scenes"), Glb(GlbWriter.write(emptyList(), { "" }, ::png)).json.keys)
    }
}
