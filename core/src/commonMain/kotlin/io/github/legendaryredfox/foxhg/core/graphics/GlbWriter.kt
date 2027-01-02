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
 *
 * What moves ([MovingMesh]) becomes animations, one for all that starts again after the same time and one for each that the game starts. Parts that move
 * are nodes of their own, and skins hang on bones. glTF cannot change the picture of a material, so there is a node for each and those that are not to be seen have the size 0. Textures
 * that slide and materials that fade need `KHR_animation_pointer`; a program that does not know it shows them as they are at the start.
 */
object GlbWriter {
    private const val FLOAT = 5126
    private const val UNSIGNED_BYTE = 5121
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
    fun write(meshes: List<Mesh3d>, nameOf: (Int) -> String, encodePng: (RgbaImage) -> ByteArray): ByteArray = writeMoving(meshes.map(::MovingMesh), nameOf, encodePng)

    /** The same for [meshes] that move. */
    fun writeMoving(meshes: List<MovingMesh>, nameOf: (Int) -> String, encodePng: (RgbaImage) -> ByteArray): ByteArray {
        val out = Builder(encodePng)
        for ((tag, parts) in meshes.groupBy { it.tag }) out.thing(nameOf(tag), parts)
        return out.file()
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
        private val materialIds = HashMap<List<Any?>, Int>()
        private val meshes = ArrayList<JsonElement>()
        private val skins = ArrayList<JsonElement>()
        private val meshIds = HashMap<List<Any?>, Int?>()
        private val corners = HashMap<Any, Corners?>()
        private val nodes = ArrayList<JsonElement>()
        private val roots = ArrayList<Int>()
        private val beside = ArrayList<Int>() // the skins of the thing being written
        private val animations = LinkedHashMap<String, Animation>()
        private val times = HashMap<List<Int>, Int>()
        private val moving = HashSet<Any>()
        private val extensions = sortedSetOf("KHR_materials_unlit")

        private class Animation {
            val channels = ArrayList<JsonElement>()
            val samplers = ArrayList<JsonElement>()
        }

        /** What a material does, as one of the same thing for all that share it: [owner] is the building when the game starts some of it there. */
        private class Skin(val mesh: MovingMesh, val name: String) {
            private val changes = mesh.moves.filter { it.textures != null || it.opacities != null }
            val owner: Any? = if (changes.isEmpty()) null else listOf(changes.map(::Same), if (changes.any { it.name != null }) name else null)
        }

        /** The terrain or a building: one node with what stands still, and under it what moves. */
        fun thing(name: String, parts: List<MovingMesh>) {
            val still = parts.filter { it.places == null && it.looks.size == 1 }
            val rest = parts - still.toSet()
            val mesh = mesh(name, still.map { it.looks[0] to Skin(it, name) })
            val children = rest.groupBy { it.axes?.toList() }.flatMap { (axes, group) ->
                val inside = group.mapNotNull { part(name, it) }
                if (axes == null || inside.isEmpty()) inside
                else listOf(add(nodes, json("name" to "$name parts", "children" to ids(inside), "matrix" to numbers(*FloatArray(16) { i -> if (i % 4 == 3 || i >= 12) (if (i == 15) 1f else 0f) else axes[i / 4 * 3 + i % 4].toFloat() }))))
            }
            if (mesh == null && children.isEmpty()) return
            val at = parts.first().looks[0]
            val fields = arrayListOf<Pair<String, Any>>("name" to name, "translation" to numbers(at.offsetX, at.offsetY, at.offsetZ))
            if (mesh != null) fields += "mesh" to mesh
            if (children.isNotEmpty()) fields += "children" to ids(children)
            roots += add(nodes, json(*fields.toTypedArray()))
            roots += beside
            beside.clear()
        }

        /** The node of [part]: with its place when it moves, and with a node for each of its looks when there are several. */
        private fun part(name: String, part: MovingMesh): Int? {
            val skin = Skin(part, name)
            val looks = part.looks.map { mesh(name, listOf(it to skin)) }
            if (looks.all { it == null }) return null
            if (part.bones != null) return skinned(name, part, part.bones, looks[0] ?: return null)
            val place = part.places?.single()
            val stand = if (place == null) emptyArray() else arrayOf<Pair<String, Any>>("translation" to numbers(place.move), "rotation" to numbers(place.turn), "scale" to numbers(place.scale))
            val node = if (looks.size == 1) add(nodes, json("name" to "$name part", "mesh" to looks[0]!!, *stand))
            else {
                val children = looks.mapIndexedNotNull { i, mesh -> mesh?.let { i to add(nodes, json("name" to "$name look ${i + 1}", "mesh" to it, "scale" to size(i == 0))) } }
                for (move in part.moves) for ((i, child) in children) {
                    // a look that this animation never shows was hidden at the start and stays so
                    move.looks?.takeIf { shown -> i == 0 || i in shown }?.let { shown -> channel(name, move, shown.map { s -> DoubleArray(3) { if (s == i) 1.0 else 0.0 } }, "VEC3", jumps = true, target = json("node" to child, "path" to "scale")) }
                }
                add(nodes, json("name" to "$name part", "children" to ids(children.map { it.second }), *stand))
            }
            if (place != null) for (move in part.moves) move.places?.let { all -> moved(name, move, node, all.map { it.single() }, place) }
            return node
        }

        /** A skin: a node for each bone, and the mesh beside the building, because the bones say where it is. Returns the node that holds the bones. */
        private fun skinned(name: String, part: MovingMesh, bones: Bones, mesh: Int): Int {
            val joints = part.places!!.mapIndexed { i, place ->
                val node = add(nodes, json("name" to "$name bone ${i + 1}", "translation" to numbers(place.move), "rotation" to numbers(place.turn), "scale" to numbers(place.scale)))
                for (move in part.moves) move.places?.let { all -> moved(name, move, node, all.map { it[i] }, place) }
                node
            }
            val back = bones.backs.flatMap { b -> List(16) { i -> if (i % 4 == 3) (if (i == 15) 1f else 0f) else if (b == null) (if (i % 5 == 0) 1f else 0f) else (b[i / 4 * 3 + i % 4] / if (i >= 12) 16 else 1).toFloat() } }
            val top = add(nodes, json("name" to "$name bones", "children" to ids(joints)))
            val skin = add(skins, json("joints" to ids(joints), "inverseBindMatrices" to accessor(floats(back), null, FLOAT, "MAT4", joints.size)))
            beside += add(nodes, json("name" to "$name skin", "mesh" to mesh, "skin" to skin))
            return top
        }

        private fun moved(name: String, move: MeshMove, node: Int, places: List<PartPlace>, still: PartPlace) {
            channel(name, move, places.map { it.move }, "VEC3", json("node" to node, "path" to "translation"), still = still.move)
            channel(name, move, places.map { it.turn }, "VEC4", json("node" to node, "path" to "rotation"), turns = true, still = still.turn)
            channel(name, move, places.map { it.scale }, "VEC3", json("node" to node, "path" to "scale"), still = still.scale)
        }

        private fun size(shown: Boolean) = if (shown) numbers(1f, 1f, 1f) else numbers(0f, 0f, 0f)

        /** Adds [values], one per tick of [move], as what [target] does; left out when it does nothing but what it is at the start, [still]. */
        private fun channel(
            name: String, move: MeshMove, values: List<DoubleArray>, shape: String, target: JsonObject,
            turns: Boolean = false, jumps: Boolean = false, leap: Double = Double.MAX_VALUE, still: DoubleArray? = null, periods: List<Double?>? = null,
        ) {
            if (still != null && values.all { v -> v.indices.all { kotlin.math.abs(v[it] - still[it]) < 1e-6 } }) return
            val track = GlbTrack.of(values, again = move.name == null, leap, turns, jumps, periods)
            val animation = animations.getOrPut(move.name?.let { "$name $it" } ?: "every ${move.ticks} ticks") { Animation() }
            val input = times.getOrPut(track.ticks) {
                val seconds = track.ticks.map { it.toFloat() / MapAnimations.TICKS_PER_SECOND }
                accessor(floats(seconds), null, FLOAT, "SCALAR", seconds.size, "min" to numbers(seconds.first()), "max" to numbers(seconds.last()))
            }
            val output = accessor(floats(track.values.flatMap { v -> v.map { it.toFloat() } }), null, FLOAT, shape, track.values.size)
            val sampler = add(animation.samplers, json("input" to input, "output" to output, "interpolation" to if (track.jumps) "STEP" else "LINEAR"))
            animation.channels += json("sampler" to sampler, "target" to target)
        }

        private fun ids(nodes: List<Int>) = JsonArray(nodes.map { JsonPrimitive(it) })

        private fun mesh(name: String, parts: List<Pair<Mesh3d, Skin>>): Int? = meshIds.getOrPut(parts.map { (p, skin) -> listOf(Same(p.vertices), p.shading?.let { Same(it.colors) }, materialKey(p, skin)) }) {
            val primitives = parts.mapNotNull { (p, skin) -> primitive(p, skin) }
            if (primitives.isEmpty()) null else add(meshes, json("name" to name, "primitives" to JsonArray(primitives)))
        }

        private class Corners(val attributes: JsonObject, val indices: Int)

        private fun primitive(mesh: Mesh3d, skin: Skin): JsonObject? {
            val bones = skin.mesh.bones
            val c = corners.getOrPut(listOf(Same(mesh.vertices), mesh.shading?.let { Same(it.colors) }, bones?.let(::Same))) { corners(mesh, bones) } ?: return null
            return json("attributes" to c.attributes, "indices" to c.indices, "material" to material(mesh, skin))
        }

        private fun corners(mesh: Mesh3d, bones: Bones?): Corners? {
            val v = mesh.vertices
            val colors = mesh.shading?.colors
            val ids = HashMap<List<Float>, Int>()
            val indices = ArrayList<Int>(v.size / 5)
            for (t in 0 until v.size / 15) {
                val corners = List(3) { c -> List(5) { v[t * 15 + c * 5 + it] + 0f } + (colors?.get(t * 3 + c) ?: WHITE).toFloat() + held(bones, t * 3 + c) } // + 0f turns -0 into 0, so the two are one vertex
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
            if (bones != null) {
                attributes += "JOINTS_0" to accessor(ByteArray(vertices.size * 4) { vertices[it / 4][6 + it % 4].toInt().toByte() }, ARRAY_BUFFER, UNSIGNED_BYTE, "VEC4", vertices.size)
                attributes += "WEIGHTS_0" to accessor(floats(vertices.flatMap { it.subList(10, 14) }), ARRAY_BUFFER, FLOAT, "VEC4", vertices.size)
            }
            return Corners(json(*attributes.toTypedArray()), accessor(order, ELEMENT_ARRAY_BUFFER, UNSIGNED_INT, "SCALAR", indices.size))
        }

        /** The bones of corner [i] and then their shares. */
        private fun held(bones: Bones?, i: Int): List<Float> = if (bones == null) emptyList() else List(8) { k -> if (k < 4) bones.bone[i * 4 + k].toFloat() else bones.share[i * 4 + k - 4] }

        private fun materialKey(mesh: Mesh3d, skin: Skin) = listOf(Same(mesh.image), wrap(mesh.repeatS, mesh.flipS), wrap(mesh.repeatT, mesh.flipT), mesh.opacity, skin.owner)

        private fun material(mesh: Mesh3d, skin: Skin): Int {
            val s = wrap(mesh.repeatS, mesh.flipS)
            val t = wrap(mesh.repeatT, mesh.flipT)
            val moves = skin.mesh.moves
            val place = skin.mesh.texture?.let(TexturePlace::of)
            return materialIds.getOrPut(materialKey(mesh, skin)) {
                val image = imageIds.getOrPut(Same(mesh.image)) { add(images, json("mimeType" to "image/png", "bufferView" to view(encodePng(mesh.image), null))) }
                val sampler = samplers.getOrPut(s to t) { samplers.size }
                val texture = add(textures, json("sampler" to sampler, "source" to image))
                val cover = arrayListOf<Pair<String, Any>>("index" to texture)
                if (place != null) {
                    extensions += TRANSFORM
                    cover += "extensions" to json(TRANSFORM to json("offset" to numbers(place.moveS.toFloat(), place.moveT.toFloat()), "rotation" to place.angle, "scale" to numbers(place.scaleS.toFloat(), place.scaleT.toFloat())))
                }
                val look = arrayListOf<Pair<String, Any>>("baseColorTexture" to json(*cover.toTypedArray()), "metallicFactor" to 0, "roughnessFactor" to 1)
                val fades = moves.any { it.opacities != null }
                if (mesh.opacity < 1f || fades) look += "baseColorFactor" to numbers(1f, 1f, 1f, mesh.opacity)
                val fields = arrayListOf("name" to "material ${materials.size}", "pbrMetallicRoughness" to json(*look.toTypedArray()), "doubleSided" to true)
                if (mesh.translucent || fades) fields += "alphaMode" to "BLEND" else { fields += "alphaMode" to "MASK"; fields += "alphaCutoff" to 0.5 }
                fields += "extensions" to json("KHR_materials_unlit" to json())
                add(materials, json(*fields.toTypedArray()))
            }.also { material ->
                // materials that are shared move only once
                if (moving.add(material)) for (move in moves) {
                    move.textures?.let { slide(skin.name, move, it.map(TexturePlace::of), place!!, material, if (mesh.repeatS) (if (mesh.flipS) 2.0 else 1.0) else null, if (mesh.repeatT) (if (mesh.flipT) 2.0 else 1.0) else null) }
                    move.opacities?.let { all -> channel(skin.name, move, all.map { doubleArrayOf(1.0, 1.0, 1.0, it.toDouble()) }, "VEC4", pointer("/materials/$material/pbrMetallicRoughness/baseColorFactor")) }
                }
            }
        }

        /** The texture of [material] goes through [places]; a repeated one looks the same after [periodS] and [periodT], so it does not jump back there. */
        private fun slide(name: String, move: MeshMove, places: List<TexturePlace>, still: TexturePlace, material: Int, periodS: Double?, periodT: Double?) {
            val at = "/materials/$material/pbrMetallicRoughness/baseColorTexture/extensions/$TRANSFORM"
            val s = TexturePlace.without(places.map { it.moveS }, periodS)
            val t = TexturePlace.without(places.map { it.moveT }, periodT)
            channel(name, move, s.indices.map { doubleArrayOf(s[it], t[it]) }, "VEC2", pointer("$at/offset"), leap = LEAP, still = doubleArrayOf(still.moveS, still.moveT), periods = listOf(periodS, periodT))
            channel(name, move, TexturePlace.without(places.map { it.angle }, TexturePlace.ROUND).map { doubleArrayOf(it) }, "SCALAR", pointer("$at/rotation"), still = doubleArrayOf(still.angle), periods = listOf(TexturePlace.ROUND))
            channel(name, move, places.map { doubleArrayOf(it.scaleS, it.scaleT) }, "VEC2", pointer("$at/scale"), still = doubleArrayOf(still.scaleS, still.scaleT))
        }

        private fun pointer(to: String): JsonObject {
            extensions += POINTER
            return json("path" to "pointer", "extensions" to json(POINTER to json("pointer" to to)))
        }

        private fun wrap(repeat: Boolean, flip: Boolean) = if (!repeat) CLAMP else if (flip) MIRROR else REPEAT

        private fun accessor(bytes: ByteArray, target: Int?, type: Int, shape: String, count: Int, vararg more: Pair<String, Any>): Int =
            add(accessors, json("bufferView" to view(bytes, target), "componentType" to type, "count" to count, "type" to shape, *more))

        private fun view(bytes: ByteArray, target: Int?): Int {
            val at = length
            chunks += bytes.copyOf((bytes.size + 3) and 3.inv())
            length += chunks.last().size
            val fields = arrayListOf<Pair<String, Any>>("buffer" to 0, "byteOffset" to at, "byteLength" to bytes.size)
            if (target != null) fields += "target" to target
            return add(views, json(*fields.toTypedArray()))
        }

        fun file(): ByteArray {
            val fields = arrayListOf<Pair<String, Any>>("asset" to json("version" to "2.0", "generator" to "foxhg"), "scene" to 0)
            val scene = if (nodes.isEmpty()) json() else json("nodes" to ids(roots))
            fields += "scenes" to JsonArray(listOf(scene))
            // an empty list is not valid glTF: it must be left out
            if (nodes.isNotEmpty()) {
                fields += "extensionsUsed" to JsonArray(extensions.map { JsonPrimitive(it) })
                fields += "nodes" to JsonArray(nodes)
                if (skins.isNotEmpty()) fields += "skins" to JsonArray(skins)
                if (animations.isNotEmpty()) fields += "animations" to JsonArray(animations.map { (name, a) -> json("name" to name, "channels" to JsonArray(a.channels), "samplers" to JsonArray(a.samplers)) })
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
    private const val TRANSFORM = "KHR_texture_transform"
    private const val POINTER = "KHR_animation_pointer"

    /** A texture that moves by more than this part of itself in a tick is put there and does not slide. */
    private const val LEAP = 0.3

    /** Colours (0xRRGGBB) as four 16 bit numbers each. glTF multiplies linear light, the DS the stored values, so they are raised to match. */
    private fun linear(colors: List<Int>) = ByteArray(colors.size * 8).also { b ->
        colors.forEachIndexed { i, color ->
            for (k in 0..2) b.putU16(i * 8 + k * 2, LINEAR[color shr (16 - 8 * k) and 0xFF])
            b.putU16(i * 8 + 6, 0xFFFF)
        }
    }

    private val LINEAR = IntArray(256) { i -> (i / 255.0).let { if (it <= 0.04045) it / 12.92 else ((it + 0.055) / 1.055).pow(2.4) }.let { (it * 0xFFFF).roundToInt() } }

    private fun numbers(values: DoubleArray) = numbers(*FloatArray(values.size) { values[it].toFloat() })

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
