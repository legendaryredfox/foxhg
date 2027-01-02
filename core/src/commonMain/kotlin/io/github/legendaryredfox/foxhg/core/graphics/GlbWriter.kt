package io.github.legendaryredfox.foxhg.core.graphics

import io.github.legendaryredfox.foxhg.core.putU16
import io.github.legendaryredfox.foxhg.core.putU32
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlin.math.pow
import kotlin.math.roundToInt

/**
 * Writes [Mesh3d] triangles as a binary glTF 2.0 file (`.glb`), which Blender and most 3D tools open: one file with the textures inside. Written
 * from the Khronos specification. Things with the same [Mesh3d.tag] become one node, and a model that stands in several places is stored once. The
 * units are map tiles, y up, as in [MapScenes]. Materials are unlit and double sided with sharp pixels: the light is in the colours of the
 * corners. Meshes that can be seen through are blended, in the others the transparent texels are cut out.
 */
object GlbWriter {
    private const val FLOAT = 5126
    private const val UNSIGNED_SHORT = 5123
    private const val UNSIGNED_INT = 5125
    private const val ARRAY_BUFFER = 34962
    private const val ELEMENT_ARRAY_BUFFER = 34963
    private const val NEAREST = 9728
    private const val CLAMP = 33071
    private const val MIRROR = 33648
    private const val REPEAT = 10497
    private const val JSON_CHUNK = 0x4E4F534AL
    private const val BINARY_CHUNK = 0x004E4942L

    /** The file for [meshes]; [nameOf] names the node of a tag and [encodePng] makes the PNG file of a texture. */
    fun write(meshes: List<Mesh3d>, nameOf: (Int) -> String, encodePng: (RgbaImage) -> ByteArray): ByteArray {
        val out = Builder(encodePng)
        val nodes = meshes.groupBy { it.tag }.mapNotNull { (tag, parts) -> out.node(nameOf(tag), parts) }
        return out.file(nodes)
    }

    /** A picture by identity: [RgbaImage] compares all its pixels, and the scene shares its pictures anyway. */
    private class Same(val value: Any) {
        override fun equals(other: Any?) = other is Same && other.value === value
        override fun hashCode() = System.identityHashCode(value)
    }

    private class Builder(private val encodePng: (RgbaImage) -> ByteArray) {
        private val chunks = ArrayList<ByteArray>()
        private var length = 0
        private val views = ArrayList<JsonElement>()
        private val accessors = ArrayList<JsonElement>()
        private val images = ArrayList<JsonElement>()
        private val imageIds = HashMap<Same, Int>()
        private val samplers = LinkedHashMap<Pair<Int, Int>, Int>()
        private val textures = ArrayList<JsonElement>()
        private val materials = ArrayList<JsonElement>()
        private val materialIds = HashMap<List<Any>, Int>()
        private val meshes = ArrayList<JsonElement>()
        private val meshIds = HashMap<List<List<Any?>>, Int?>()

        fun node(name: String, parts: List<Mesh3d>): JsonObject? {
            val mesh = meshIds.getOrPut(parts.map { p -> listOf(Same(p.vertices), p.shading?.let { Same(it.colors) }) }) {
                val primitives = parts.mapNotNull(::primitive)
                if (primitives.isEmpty()) null else add(meshes, json("name" to name, "primitives" to JsonArray(primitives)))
            } ?: return null
            val at = parts.first()
            return json("name" to name, "mesh" to mesh, "translation" to numbers(at.offsetX, at.offsetY, at.offsetZ))
        }

        private fun primitive(mesh: Mesh3d): JsonObject? {
            val v = mesh.vertices
            val colors = mesh.shading?.colors
            val ids = HashMap<List<Float>, Int>()
            val indices = ArrayList<Int>(v.size / 5)
            for (t in 0 until v.size / 15) {
                val corners = List(3) { c -> List(5) { v[t * 15 + c * 5 + it] + 0f } + (colors?.get(t * 3 + c) ?: WHITE).toFloat() } // + 0f turns -0 into 0, so the two are one vertex
                val places = corners.map { it.subList(0, 3) }
                if (places.toSet().size < 3) continue // a strip closes on itself with triangles that have no area
                corners.mapTo(indices) { ids.getOrPut(it) { ids.size } }
            }
            if (indices.isEmpty()) return null
            val vertices = ids.entries.sortedBy { it.value }.map { it.key }
            val low = FloatArray(3) { k -> vertices.minOf { it[k] } }
            val high = FloatArray(3) { k -> vertices.maxOf { it[k] } }
            val positions = accessor(floats(vertices.flatMap { it.subList(0, 3) }), ARRAY_BUFFER, FLOAT, "VEC3", vertices.size, "min" to numbers(*low), "max" to numbers(*high))
            val coordinates = accessor(floats(vertices.flatMap { it.subList(3, 5) }), ARRAY_BUFFER, FLOAT, "VEC2", vertices.size)
            val order = ByteArray(indices.size * 4).also { b -> indices.forEachIndexed { i, n -> b.putU32(i * 4, n.toLong()) } }
            val tints = vertices.map { it[5].toInt() }
            val attributes = arrayListOf<Pair<String, Any>>("POSITION" to positions, "TEXCOORD_0" to coordinates)
            if (tints.any { it != WHITE }) attributes += "COLOR_0" to accessor(linear(tints), ARRAY_BUFFER, UNSIGNED_SHORT, "VEC4", tints.size, "normalized" to true)
            return json(
                "attributes" to json(*attributes.toTypedArray()),
                "indices" to accessor(order, ELEMENT_ARRAY_BUFFER, UNSIGNED_INT, "SCALAR", indices.size),
                "material" to material(mesh),
            )
        }

        private fun material(mesh: Mesh3d): Int {
            val s = wrap(mesh.repeatS, mesh.flipS)
            val t = wrap(mesh.repeatT, mesh.flipT)
            return materialIds.getOrPut(listOf(Same(mesh.image), s, t, mesh.opacity)) {
                val image = imageIds.getOrPut(Same(mesh.image)) { add(images, json("mimeType" to "image/png", "bufferView" to view(encodePng(mesh.image), null))) }
                val sampler = samplers.getOrPut(s to t) { samplers.size }
                val texture = add(textures, json("sampler" to sampler, "source" to image))
                val look = arrayListOf<Pair<String, Any>>("baseColorTexture" to json("index" to texture), "metallicFactor" to 0, "roughnessFactor" to 1)
                if (mesh.opacity < 1f) look += "baseColorFactor" to numbers(1f, 1f, 1f, mesh.opacity)
                val fields = arrayListOf("name" to "material ${materials.size}", "pbrMetallicRoughness" to json(*look.toTypedArray()), "doubleSided" to true)
                if (mesh.translucent) fields += "alphaMode" to "BLEND" else { fields += "alphaMode" to "MASK"; fields += "alphaCutoff" to 0.5 }
                fields += "extensions" to json("KHR_materials_unlit" to json())
                add(materials, json(*fields.toTypedArray()))
            }
        }

        private fun wrap(repeat: Boolean, flip: Boolean) = if (!repeat) CLAMP else if (flip) MIRROR else REPEAT

        private fun accessor(bytes: ByteArray, target: Int, type: Int, shape: String, count: Int, vararg more: Pair<String, Any>): Int =
            add(accessors, json("bufferView" to view(bytes, target), "componentType" to type, "count" to count, "type" to shape, *more))

        private fun view(bytes: ByteArray, target: Int?): Int {
            val at = length
            chunks += bytes.copyOf((bytes.size + 3) and 3.inv())
            length += chunks.last().size
            val fields = arrayListOf<Pair<String, Any>>("buffer" to 0, "byteOffset" to at, "byteLength" to bytes.size)
            if (target != null) fields += "target" to target
            return add(views, json(*fields.toTypedArray()))
        }

        fun file(nodes: List<JsonObject>): ByteArray {
            val fields = arrayListOf<Pair<String, Any>>("asset" to json("version" to "2.0", "generator" to "foxhg"), "scene" to 0)
            val scene = if (nodes.isEmpty()) json() else json("nodes" to JsonArray(nodes.indices.map { JsonPrimitive(it) }))
            fields += "scenes" to JsonArray(listOf(scene))
            // an empty list is not valid glTF: it must be left out
            if (nodes.isNotEmpty()) {
                fields += "extensionsUsed" to JsonArray(listOf(JsonPrimitive("KHR_materials_unlit")))
                fields += "nodes" to JsonArray(nodes)
                fields += "meshes" to JsonArray(meshes)
                fields += "materials" to JsonArray(materials)
                fields += "textures" to JsonArray(textures)
                fields += "samplers" to JsonArray(samplers.keys.map { (s, t) -> json("magFilter" to NEAREST, "minFilter" to NEAREST, "wrapS" to s, "wrapT" to t) })
                fields += "images" to JsonArray(images)
                fields += "accessors" to JsonArray(accessors)
                fields += "bufferViews" to JsonArray(views)
                fields += "buffers" to JsonArray(listOf(json("byteLength" to length)))
            }
            val text = json(*fields.toTypedArray()).toString().encodeToByteArray()
            val head = text.copyOf((text.size + 3) and 3.inv()).also { it.fill(' '.code.toByte(), text.size) }
            val binary = if (length == 0) 0 else 8 + length
            val out = ByteArray(12 + 8 + head.size + binary)
            "glTF".encodeToByteArray().copyInto(out)
            out.putU32(4, 2); out.putU32(8, out.size.toLong())
            out.putU32(12, head.size.toLong()); out.putU32(16, JSON_CHUNK)
            head.copyInto(out, 20)
            if (binary > 0) {
                var at = 20 + head.size
                out.putU32(at, length.toLong()); out.putU32(at + 4, BINARY_CHUNK)
                at += 8
                for (chunk in chunks) { chunk.copyInto(out, at); at += chunk.size }
            }
            return out
        }
    }

    private fun <T> add(list: MutableList<T>, item: T): Int = list.size.also { list += item }

    private fun floats(values: List<Float>) = ByteArray(values.size * 4).also { b -> values.forEachIndexed { i, v -> b.putU32(i * 4, v.toRawBits().toLong() and 0xFFFFFFFFL) } }

    private const val WHITE = 0xFFFFFF

    /** Colours (0xRRGGBB) as four 16 bit numbers each. glTF multiplies linear light, the DS the stored values, so they are raised to match. */
    private fun linear(colors: List<Int>) = ByteArray(colors.size * 8).also { b ->
        colors.forEachIndexed { i, color ->
            for (k in 0..2) b.putU16(i * 8 + k * 2, LINEAR[color shr (16 - 8 * k) and 0xFF])
            b.putU16(i * 8 + 6, 0xFFFF)
        }
    }

    private val LINEAR = IntArray(256) { i -> (i / 255.0).let { if (it <= 0.04045) it / 12.92 else ((it + 0.055) / 1.055).pow(2.4) }.let { (it * 0xFFFF).roundToInt() } }

    private fun numbers(vararg values: Float) = JsonArray(values.map { JsonPrimitive(it) })

    private fun json(vararg fields: Pair<String, Any>): JsonObject = buildJsonObject {
        for ((name, value) in fields) put(
            name,
            when (value) {
                is JsonElement -> value
                is String -> JsonPrimitive(value)
                is Boolean -> JsonPrimitive(value)
                else -> JsonPrimitive(value as Number)
            },
        )
    }
}
