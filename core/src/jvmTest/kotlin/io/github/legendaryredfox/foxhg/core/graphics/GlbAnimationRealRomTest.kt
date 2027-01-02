package io.github.legendaryredfox.foxhg.core.graphics

import io.github.legendaryredfox.foxhg.core.FoxResult
import io.github.legendaryredfox.foxhg.core.TestRoms
import io.github.legendaryredfox.foxhg.core.data.map.Building
import io.github.legendaryredfox.foxhg.core.nds.FileRomSource
import io.github.legendaryredfox.foxhg.core.project.RomProject
import io.github.legendaryredfox.foxhg.core.u32
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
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
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** The animations in the files of [GlbWriter]: a small player runs them and has to find what [MapScenes.scene] shows at the same tick. */
class GlbAnimationRealRomTest {
    private fun png(image: RgbaImage): ByteArray {
        val picture = BufferedImage(image.width, image.height, BufferedImage.TYPE_INT_ARGB)
        picture.setRGB(0, 0, image.width, image.height, image.argb, 0, image.width)
        return ByteArrayOutputStream().also { ImageIO.write(picture, "png", it) }.toByteArray()
    }

    /** A triangle with the corners x, y, z, s, t of each corner, how much shines through and its picture. */
    private class Triangle(val corners: DoubleArray, val opacity: Double, val picture: Int, val periods: List<Double?>)

    private class Player(bytes: ByteArray) {
        private val size = bytes.u32(12).toInt()
        val json = Json.parseToJsonElement(bytes.decodeToString(20, 20 + size)).jsonObject
        private val start = 28 + size
        private val data = bytes
        private fun list(name: String) = json[name]?.jsonArray?.map { it.jsonObject } ?: emptyList()
        private fun JsonObject.int(name: String) = this[name]!!.jsonPrimitive.int
        private val nodes = list("nodes")
        private val materials = list("materials")
        private val meshes = list("meshes")
        private val accessors = list("accessors")
        private val views = list("bufferViews")
        private val textures = list("textures")
        private val samplers = list("samplers")
        private val numbers = HashMap<Int, IntArray>()
        val names = list("animations").map { it["name"]!!.jsonPrimitive.content }

        private fun words(accessor: Int): IntArray = numbers.getOrPut(accessor) {
            val view = views[accessors[accessor].int("bufferView")]
            IntArray(view.int("byteLength") / 4) { data.u32(start + view.int("byteOffset") + it * 4).toInt() }
        }

        private val decimals = HashMap<Int, DoubleArray>()
        private fun floats(accessor: Int) = decimals.getOrPut(accessor) { words(accessor).let { w -> DoubleArray(w.size) { Float.fromBits(w[it]).toDouble() } } }

        /** What the channels set at [tick]: "node path" or a pointer, with the values. Animations named in [running] run from there on, those with a period always. */
        fun values(tick: Int, running: Map<String, Int>): Map<String, DoubleArray> {
            val out = HashMap<String, DoubleArray>()
            for (animation in list("animations")) {
                val name = animation["name"]!!.jsonPrimitive.content
                val at = running[name] ?: if (name.startsWith("every ")) tick.mod(name.split(" ")[1].toInt()) else continue
                val own = animation["samplers"]!!.jsonArray.map { it.jsonObject }
                for (channel in animation["channels"]!!.jsonArray.map { it.jsonObject }) {
                    val sampler = own[channel.int("sampler")]
                    val target = channel["target"]!!.jsonObject
                    val path = target["path"]!!.jsonPrimitive.content
                    val times = floats(sampler.int("input"))
                    val all = floats(sampler.int("output"))
                    val wide = all.size / times.size
                    val seconds = at / 30.0
                    val next = times.indexOfFirst { it > seconds + 1e-4 }
                    fun key(i: Int) = DoubleArray(wide) { all[i * wide + it] }
                    val value = when {
                        next < 0 -> key(times.lastIndex)
                        next == 0 -> key(0)
                        sampler["interpolation"]!!.jsonPrimitive.content == "STEP" -> key(next - 1)
                        else -> GlbTrack.between(key(next - 1), key(next), (seconds - times[next - 1]) / (times[next] - times[next - 1]), path == "rotation")
                    }
                    out[if (path == "pointer") target["extensions"]!!.jsonObject["KHR_animation_pointer"]!!.jsonObject["pointer"]!!.jsonPrimitive.content else "${target.int("node")} $path"] = value
                }
            }
            return out
        }

        private fun JsonElement?.doubles(or: DoubleArray): DoubleArray = (this as? JsonArray)?.let { a -> DoubleArray(a.size) { a[it].jsonPrimitive.float.toDouble() } } ?: or

        /** The triangles by the name of the thing they belong to. */
        fun triangles(tick: Int, running: Map<String, Int> = emptyMap(), only: Set<String>? = null): Map<String, List<Triangle>> {
            val set = values(tick, running)
            val out = HashMap<String, MutableList<Triangle>>()
            above.clear()
            for (root in json["scenes"]!!.jsonArray[0].jsonObject["nodes"]!!.jsonArray.map { it.jsonPrimitive.int }) {
                val name = nodes[root]["name"]!!.jsonPrimitive.content.removeSuffix(" skin")
                if (only != null && name !in only) continue
                walk(root, set, emptyList(), out.getOrPut(name) { ArrayList() })
            }
            return out
        }

        /** The places of the nodes seen so far; the files have the bones of a skin before it. */
        private val above = HashMap<Int, List<(DoubleArray) -> Unit>>()

        private fun walk(index: Int, set: Map<String, DoubleArray>, around: List<(DoubleArray) -> Unit>, out: MutableList<Triangle>) {
            val node = nodes[index]
            val matrix = node["matrix"]?.let { it.doubles(DoubleArray(16)) }
            val move = set["$index translation"] ?: node["translation"].doubles(DoubleArray(3))
            val turn = set["$index rotation"] ?: node["rotation"].doubles(doubleArrayOf(0.0, 0.0, 0.0, 1.0))
            val scale = set["$index scale"] ?: node["scale"].doubles(doubleArrayOf(1.0, 1.0, 1.0))
            if (scale.all { it == 0.0 }) return
            val (x, y, z, w) = turn
            val place = { v: DoubleArray ->
                if (matrix != null) { val (a, b, c) = v; for (k in 0..2) v[k] = matrix[k] * a + matrix[4 + k] * b + matrix[8 + k] * c + matrix[12 + k] }
                else {
                    val a = v[0] * scale[0]; val b = v[1] * scale[1]; val c = v[2] * scale[2]
                    v[0] = (1 - 2 * (y * y + z * z)) * a + 2 * (x * y - z * w) * b + 2 * (x * z + y * w) * c + move[0]
                    v[1] = 2 * (x * y + z * w) * a + (1 - 2 * (x * x + z * z)) * b + 2 * (y * z - x * w) * c + move[1]
                    v[2] = 2 * (x * z - y * w) * a + 2 * (y * z + x * w) * b + (1 - 2 * (x * x + y * y)) * c + move[2]
                }
            }
            val places = listOf(place) + around
            above[index] = places
            val bones = node["skin"]?.jsonPrimitive?.int?.let { list("skins")[it] }
            val joints = bones?.get("joints")?.jsonArray?.map { it.jsonPrimitive.int }
            val backs = bones?.let { floats(it.int("inverseBindMatrices")) }
            node["mesh"]?.let { mesh ->
                for (primitive in meshes[mesh.jsonPrimitive.int]["primitives"]!!.jsonArray.map { it.jsonObject }) {
                    val material = primitive.int("material")
                    val look = materials[material]["pbrMetallicRoughness"]!!.jsonObject
                    val cover = look["baseColorTexture"]!!.jsonObject
                    val transform = cover["extensions"]?.jsonObject?.get("KHR_texture_transform")?.jsonObject
                    val at = "/materials/$material/pbrMetallicRoughness"
                    val slide = "$at/baseColorTexture/extensions/KHR_texture_transform"
                    val offset = set["$slide/offset"] ?: transform?.get("offset").doubles(DoubleArray(2))
                    val angle = set["$slide/rotation"]?.get(0) ?: transform?.get("rotation")?.jsonPrimitive?.float?.toDouble() ?: 0.0
                    val size = set["$slide/scale"] ?: transform?.get("scale").doubles(doubleArrayOf(1.0, 1.0))
                    val opacity = (set["$at/baseColorFactor"] ?: look["baseColorFactor"].doubles(doubleArrayOf(1.0, 1.0, 1.0, 1.0)))[3]
                    if (opacity == 0.0) continue
                    val attributes = primitive["attributes"]!!.jsonObject
                    val positions = floats(attributes.int("POSITION"))
                    val coordinates = floats(attributes.int("TEXCOORD_0"))
                    val texture = textures[cover.int("index")]
                    val periods = samplers[texture.int("sampler")].let { s -> listOf("wrapS", "wrapT").map { when (s.int(it)) { 10497 -> 1.0; 33648 -> 2.0; else -> null } } }
                    for (three in words(primitive.int("indices")).toList().chunked(3)) {
                        val corners = DoubleArray(15)
                        three.forEachIndexed { k, i ->
                            val v = DoubleArray(3) { positions[i * 3 + it] }
                            if (joints == null) for (p in places) p(v)
                            else {
                                val (a, b, c) = v
                                v.fill(0.0)
                                for (j in 0..3) {
                                    val share = floats(attributes.int("WEIGHTS_0"))[i * 4 + j]
                                    if (share == 0.0) continue
                                    val bone = words(attributes.int("JOINTS_0"))[i] ushr j * 8 and 0xFF
                                    val at = DoubleArray(3) { k -> backs!![bone * 16 + k] * a + backs[bone * 16 + 4 + k] * b + backs[bone * 16 + 8 + k] * c + backs[bone * 16 + 12 + k] }
                                    for (p in above.getValue(joints[bone])) p(at)
                                    for (k in 0..2) v[k] += share * at[k]
                                }
                            }
                            v.copyInto(corners, k * 5)
                            val s = coordinates[i * 2] * size[0]
                            val t = coordinates[i * 2 + 1] * size[1]
                            corners[k * 5 + 3] = cos(angle) * s + sin(angle) * t + offset[0]
                            corners[k * 5 + 4] = -sin(angle) * s + cos(angle) * t + offset[1]
                        }
                        out += Triangle(corners, opacity, texture.int("source"), periods)
                    }
                }
            }
            for (child in node["children"]?.jsonArray ?: JsonArray(emptyList())) walk((child as JsonPrimitive).int, set, places, out)
        }
    }

    private fun triangles(meshes: List<Mesh3d>, pictures: List<RgbaImage>): List<Triangle> = meshes.flatMap { m ->
        val periods = listOf(if (!m.repeatS) null else if (m.flipS) 2.0 else 1.0, if (!m.repeatT) null else if (m.flipT) 2.0 else 1.0)
        val picture = pictures.indexOfFirst { it === m.image }
        (0 until m.vertices.size / 15).map { t ->
            Triangle(DoubleArray(15) { i -> m.vertices[t * 15 + i] + when (i % 5) { 0 -> m.offsetX; 1 -> m.offsetY; 2 -> m.offsetZ; else -> 0f }.toDouble() }, m.opacity.toDouble(), picture, periods)
        }
    }.filter { it.area() > 1e-6 }

    private fun Triangle.area(): Double {
        val a = DoubleArray(3) { corners[5 + it] - corners[it] }
        val b = DoubleArray(3) { corners[10 + it] - corners[it] }
        return listOf(a[1] * b[2] - a[2] * b[1], a[2] * b[0] - a[0] * b[2], a[0] * b[1] - a[1] * b[0]).sumOf { it * it }
    }

    /** How far the two are apart; the whole texture is set off by the same number of repeats at all corners. */
    private fun apart(a: Triangle, b: Triangle): Double {
        if (a.picture != b.picture || abs(a.opacity - b.opacity) > 0.02) return 1e9
        val shift = DoubleArray(2) { k -> a.periods[k]?.let { p -> ((a.corners[3 + k] - b.corners[3 + k]) / p).roundToInt() * p } ?: 0.0 }
        return a.corners.indices.maxOf { i -> abs(a.corners[i] - b.corners[i] - if (i % 5 >= 3) shift[i % 5 - 3] else 0.0) }
    }

    private fun assertSame(wanted: List<Triangle>, found: List<Triangle>, what: String, near: Double = 0.02) {
        val drawn = found.filter { it.area() > 1e-6 }
        assertEquals(wanted.size, drawn.size, "$what: triangles")
        val left = drawn.toMutableList()
        for (t in wanted) {
            val best = left.minBy { apart(t, it) }
            assertTrue(apart(t, best) < near, "$what: a triangle is ${apart(t, best)} off")
            left.remove(best)
        }
    }

    private fun withScenes(block: (MapScenes) -> Unit) {
        val rom = TestRoms.heartGoldEnglish
        if (!Files.exists(rom)) return println("SKIPPED: no ROM at $rom")
        FileRomSource(rom).use { block(MapScenes((RomProject.open(it) as FoxResult.Ok).value)) }
    }

    private fun name(tag: Int) = if (tag < 0) "terrain" else "building $tag"

    /** The file of [map] and its pictures in the order the file has them. */
    private fun file(scenes: MapScenes, map: Int, buildings: List<Building> = scenes.maps[map].buildings): Pair<Player, List<RgbaImage>> {
        val pictures = ArrayList<RgbaImage>()
        val bytes = GlbWriter.writeMoving(scenes.movingScene(map, buildings)!!, ::name) { pictures += it; png(it) }
        System.getenv("FOXHG_DUMP_DIR")?.let { Files.write(Path.of(it, "moving$map.glb"), bytes) }
        return Player(bytes) to pictures
    }

    @Test
    fun theFileMovesLikeTheSceneForEveryKindOfAnimatedBuilding() = withScenes { scenes ->
        val seen = HashSet<Pair<Boolean, Int>>()
        var maps = 0
        var things = 0
        for (map in scenes.maps.indices) {
            val fresh = scenes.maps[map].buildings.withIndex().filter { (_, b) ->
                val own = scenes.startable(map, b.modelId.toInt())
                (!own.isEmpty || own.started.isNotEmpty()) && (scenes.isOutdoor(map) to b.modelId.toInt()) !in seen
            }.distinctBy { it.value.modelId }
            if (fresh.isEmpty() || !scenes.hasScene(map)) continue
            fresh.mapTo(seen) { scenes.isOutdoor(map) to it.value.modelId.toInt() }
            maps++
            val (player, pictures) = file(scenes, map)
            val names = fresh.map { name(it.index) }.toSet()
            for (tick in listOf(0, 7, 125)) {
                val scene = scenes.scene(map, tick = tick)!!.groupBy { it.tag }
                val found = player.triangles(tick, only = names)
                for ((i, b) in fresh) {
                    assertSame(triangles(scene[i].orEmpty(), pictures), found[name(i)].orEmpty(), "map $map building $i (model ${b.modelId}) tick $tick", if (b.modelId.toInt() == SHORT_SKIN) 0.05 else 0.02)
                    things++
                }
            }
            for ((i, b) in fresh) {
                val own = scenes.startable(map, b.modelId.toInt())
                for (s in own.started.indices) for (tick in listOf(0, 5, own.started[s].frames - 1)) {
                    val called = "${name(i)} ${if (own.isDoor) listOf("open", "close")[s] else "animation ${s + 1}"}"
                    val scene = scenes.scene(map, tick = 0, started = mapOf(i to listOf(MapAnimations.Started(s, tick))))!!.filter { it.tag == i }
                    assertSame(triangles(scene, pictures), player.triangles(0, mapOf(called to tick), setOf(name(i)))[name(i)].orEmpty(), "map $map $called (model ${b.modelId}) tick $tick")
                    things++
                }
            }
        }
        println("animations in glb: ${seen.size} models on $maps maps, $things comparisons")
        assertTrue(seen.size > 100, "${seen.size} models")
    }

    @Test
    fun theWaterAndFlowersOfAFileMoveLikeThoseOfTheScene() = withScenes { scenes ->
        for (map in listOf(0, 14)) {
            val (player, pictures) = file(scenes, map)
            assertTrue("every 360 ticks" in player.names && "every 108 ticks" in player.names, player.names.toString())
            for (tick in listOf(0, 41, 359)) assertSame(triangles(scenes.scene(map, tick = tick)!!.filter { it.tag < 0 }, pictures), player.triangles(tick, only = setOf("terrain")).getValue("terrain"), "map $map tick $tick")
        }
    }

    @Test
    fun aTurnedAndScaledWindmillStillTurns() = withScenes { scenes ->
        val buildings = scenes.maps[0].buildings.map { if (it.modelId.toInt() == WINDMILL) it.copy(scaleX = Building.scale(2.0), scaleZ = Building.scale(0.5)) else it }
        val i = buildings.indexOfFirst { it.modelId.toInt() == WINDMILL }
        val (player, pictures) = file(scenes, 0, buildings)
        for (tick in listOf(0, 33)) assertSame(triangles(scenes.scene(0, buildings, tick = tick)!!.filter { it.tag == i }, pictures), player.triangles(tick, only = setOf(name(i))).getValue(name(i)), "tick $tick")
    }

    private companion object {
        const val WINDMILL = 27

        /** The shares of a corner of this skin add up to 255 of 256, which the game leaves so and glTF does not allow. */
        const val SHORT_SKIN = 146
    }
}
