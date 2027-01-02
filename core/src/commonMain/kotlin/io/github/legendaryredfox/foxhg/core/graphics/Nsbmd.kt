package io.github.legendaryredfox.foxhg.core.graphics

import io.github.legendaryredfox.foxhg.core.FoxResult
import io.github.legendaryredfox.foxhg.core.u16
import io.github.legendaryredfox.foxhg.core.u32

/**
 * NSBMD / BMD0: a Nitro 3D model, read as triangles. Only the first model of the file is read. Each [Shape] is the
 * display list (the DS geometry command stream) of one polygon group, already placed by its node and scaled by
 * the model's position scale, so the coordinates are in model units (16 per map tile for map and building models).
 * Parts that always face the viewer (billboards) face the camera of the game. Animations are files of their own (see [MapAnimations]); the textures
 * are in the file's own TEX0 block (see [Nsbtx]) or in a separate texture archive, found through the material names.
 */
class Nsbmd private constructor(val materials: List<Material>, private val joints: List<Joint>, private val commands: List<Command>, private val geometry: List<Geometry>) {
    class Material(
        val name: String,
        val textureName: String?,
        val paletteName: String?,
        val repeatS: Boolean,
        val repeatT: Boolean,
        val flipS: Boolean,
        val flipT: Boolean,
        /** Polygon alpha 1..31; 31 is opaque. The game does not draw materials with 0. */
        val alpha: Int,
        /** The lights that shine on it, bit 0 the first one. */
        val lights: Int,
        /** The colours it reflects and gives off (RGB555). */
        val diffuse: Int,
        val ambient: Int,
        val specular: Int,
        val emission: Int,
        /** Whether its corners have the diffuse colour where the shape sets none. */
        val diffuseIsVertexColor: Boolean,
        /** Where its texture lies on the faces; null when it lies as the corners say. An animation ([Nsbta]) takes its place. */
        val textureMatrix: TextureMatrix? = null,
    ) {
        /** The same material with other colours. */
        fun with(alpha: Int, diffuse: Int, ambient: Int, specular: Int, emission: Int) = Material(
            name, textureName, paletteName, repeatS, repeatT, flipS, flipT, alpha, lights, diffuse, ambient, specular, emission, diffuseIsVertexColor, textureMatrix,
        )
    }

    /**
     * Triangles of one material: per vertex x, y, z (model units) and s, t (texels), 15 floats per triangle. Per vertex too, [colors] has the
     * colour the model gives it (RGB555) or [LIT] where its colour comes from the light on its normal, x, y, z in [normals].
     */
    class Shape(val material: Int, val triangles: FloatArray, val colors: IntArray, val normals: FloatArray) {
        val triangleCount: Int get() = triangles.size / 15
    }

    /** The triangles of a shape as its display list has them: per corner three numbers in [places] and [normals], two in [texture], and in [slots] the stored matrix it uses, or [CURRENT]. */
    private class Geometry(val places: DoubleArray, val texture: FloatArray, val colors: IntArray, val normals: DoubleArray, val slots: IntArray)

    /** What the game does to draw the model, one step after the other. Matrices are kept in numbered slots. */
    private sealed interface Command {
        class Show(val visible: Boolean) : Command
        class Restore(val slot: Int) : Command
        class Hang(val node: Int, val store: Int?, val restore: Int?) : Command
        class Face(val upright: Boolean, val store: Int?, val restore: Int?) : Command
        class Mix(val store: Int, val parts: List<Part>) : Command
        class Draw(val shape: Int, val material: Int) : Command
    }

    /** A node a skin hangs on: the slot with its matrix, its share of 1 and the matrix back to it (see [Placement.mixed]). */
    private class Part(val slot: Int, val share: Double, val back: DoubleArray)

    /** The parts of the model as it is made. */
    val shapes: List<Shape> = posed { _, joint -> joint }

    /** The parts of the model in [frame] of [animation]. */
    fun posed(animation: Nsbca, frame: Int): List<Shape> = posed { node, joint -> animation.at(node, joint, frame) }

    /** What holds the corners of a shape of [loose]: one of the [places], and the matrix from the model as it was made to there, or null where the corners are made for the node. */
    private class Hold(val place: Int, val back: DoubleArray?)

    /** The parts of the model with their corners as their nodes have them; [bones] says which of the [places] hold them. */
    class Loose(val shape: Shape, val bones: Bones)

    fun loose(): List<Loose> = walk({ _, joint -> joint }) { g, material, current, slots ->
        val holds = ArrayList<Hold>()
        val bone = IntArray(g.slots.size * Bones.EACH)
        val share = FloatArray(g.slots.size * Bones.EACH)
        for ((i, slot) in g.slots.withIndex()) {
            val parts = (if (slot == CURRENT) current else slots[slot] ?: current).held.sortedByDescending { it.share }.take(Bones.EACH)
            val whole = parts.sumOf { it.share }
            parts.forEachIndexed { k, part ->
                bone[i * Bones.EACH + k] = holds.indexOfFirst { it.place == part.place && it.back === part.back }.takeIf { it >= 0 } ?: holds.size.also { holds += Hold(part.place, part.back) }
                share[i * Bones.EACH + k] = (part.share / whole).toFloat()
            }
        }
        Loose(drawn(g, material, Standing(Placement.ORIGIN, emptyList()), emptyMap()), Bones(holds.map { it.place }, holds.map { it.back }, bone, share))
    }

    /** Where all nodes stand in [frame] of [animation], or in the model as it is made: what [Bones.places] counts. */
    fun places(animation: Nsbca?, frame: Int): List<PartPlace> {
        val out = ArrayList<PartPlace>()
        walk({ node, joint -> animation?.at(node, joint, frame) ?: joint }, { out += it.apart() }) { _, _, _, _ -> }
        return out
    }

    private fun posed(pose: (Int, Joint) -> Joint): List<Shape> = walk(pose, draw = ::drawn)

    /** A part of a mixed matrix: number [place] of the nodes the commands come by. */
    private class Held(val place: Int, val share: Double, val back: DoubleArray?)

    /** A matrix in use, and the nodes it is made of. */
    private class Standing(val placement: Placement, val held: List<Held>)

    /** Goes through the commands; [draw] gets each shape that is shown with its material, the matrix in use and the stored ones, [stand] the place of each node. */
    private fun <T> walk(pose: (Int, Joint) -> Joint, stand: (Placement) -> Unit = {}, draw: (Geometry, Int, Standing, Map<Int, Standing>) -> T): List<T> {
        val slots = HashMap<Int, Standing>()
        val origin = Standing(Placement.ORIGIN, listOf(Held(0, 1.0, null)))
        stand(Placement.ORIGIN)
        var places = 1
        var current = origin
        var visible = true
        val out = ArrayList<T>()
        fun hang(placement: Placement, store: Int?) {
            current = Standing(placement, listOf(Held(places++, 1.0, null)))
            stand(placement)
            store?.let { slots[it] = current }
        }
        for (c in commands) when (c) {
            is Command.Show -> visible = c.visible
            is Command.Restore -> current = slots[c.slot] ?: origin
            is Command.Hang -> hang((if (c.restore == null) current else slots[c.restore] ?: origin).placement.under(pose(c.node, joints.getOrNull(c.node) ?: Joint.STILL)), c.store)
            is Command.Face -> hang((if (c.restore == null) current else slots[c.restore] ?: origin).placement.facing(c.upright), c.store)
            is Command.Mix -> {
                val from = c.parts.map { it to (slots[it.slot] ?: origin) }
                current = Standing(Placement.mixed(from.map { (part, at) -> Triple(part.share, part.back, at.placement) }), from.map { (part, at) -> Held(at.held[0].place, part.share, part.back) })
                slots[c.store] = current
            }
            is Command.Draw -> geometry.getOrNull(c.shape)?.takeIf { visible }?.let { out += draw(it, c.material, current, slots) }
        }
        return out
    }

    private fun drawn(g: Geometry, material: Int, current: Standing, slots: Map<Int, Standing>): Shape {
        val triangles = FloatArray(g.slots.size * 5)
        val normals = FloatArray(g.slots.size * 3)
        for (i in g.slots.indices) {
            val at = (if (g.slots[i] == CURRENT) current else slots[g.slots[i]] ?: current).placement
            at.corner(g.places[i * 3], g.places[i * 3 + 1], g.places[i * 3 + 2], triangles, i * 5)
            triangles[i * 5 + 3] = g.texture[i * 2]
            triangles[i * 5 + 4] = g.texture[i * 2 + 1]
            at.normal(g.normals[i * 3], g.normals[i * 3 + 1], g.normals[i * 3 + 2], normals, i * 3)
        }
        return Shape(material, triangles, g.colors, normals)
    }

    companion object {
        /** In [Shape.colors]: the light makes the colour. */
        const val LIT = -1
        private const val WHITE = 0x7FFF
        private const val CURRENT = -1

        fun parse(bytes: ByteArray): FoxResult<Nsbmd> = try {
            read(bytes)
        } catch (e: IndexOutOfBoundsException) {
            FoxResult.Err("NSBMD is truncated or malformed")
        }

        /** The name of the first model of a file, or null when it holds none. */
        fun nameOf(bytes: ByteArray): String? = try {
            (0 until bytes.u16(0xE)).map { bytes.u32(0x10 + it * 4).toInt() }.firstOrNull { bytes.decodeToString(it, it + 4) == "MDL0" }
                ?.let { dictionary(bytes, it + 8).firstOrNull()?.name }?.takeIf { it.isNotBlank() }
        } catch (e: IndexOutOfBoundsException) {
            null
        }

        private fun read(b: ByteArray): FoxResult<Nsbmd> {
            if (b.size < 0x14 || b.decodeToString(0, 4) != "BMD0") return FoxResult.Err("Not an NSBMD file")
            val blocks = b.u16(0xE)
            val mdl0 = (0 until blocks).map { b.u32(0x10 + it * 4).toInt() }.firstOrNull { b.decodeToString(it, it + 4) == "MDL0" }
                ?: return FoxResult.Err("NSBMD has no MDL0 block")
            val d = b.copyOfRange(mdl0, b.size)
            val models = dictionary(d, 8)
            if (models.isEmpty()) return FoxResult.Err("NSBMD holds no model")
            val m = d.u32(models[0].offset).toInt()
            val sbc = m + d.u32(m + 4).toInt()
            val materialSet = m + d.u32(m + 8).toInt()
            val shapeSet = m + d.u32(m + 12).toInt()
            val positionScale = d.s32(m + 0x1C) / 4096.0

            val materials = readMaterials(d, materialSet)
            val commands = readCommands(d, sbc, m + d.u32(m + 16).toInt())
            val materialOf = commands.filterIsInstance<Command.Draw>().associate { it.shape to it.material }
            val geometry = dictionary(d, shapeSet).mapIndexed { i, entry ->
                val struct = shapeSet + d.u32(entry.offset).toInt()
                val list = struct + d.u32(struct + 8).toInt()
                displayList(d, list, d.u32(struct + 12).toInt(), positionScale, materials.getOrNull(materialOf[i] ?: 0)?.takeIf { it.diffuseIsVertexColor }?.diffuse ?: WHITE)
            }
            return FoxResult.Ok(Nsbmd(materials, readNodes(d, m + 0x40), commands, geometry))
        }

        private class Entry(val name: String, val offset: Int)

        /** A Nitro dictionary: 8 byte head, a tree of 4 bytes per entry (and one more), the entry size, then entries and names. */
        private fun dictionary(d: ByteArray, at: Int): List<Entry> {
            val count = d[at + 1].toInt() and 0xFF
            val unitAt = at + 8 + 4 * (count + 1)
            val unit = d.u16(unitAt)
            val data = unitAt + 4
            return (0 until count).map { i ->
                val name = d.decodeToString(data + count * unit + i * 16, data + count * unit + i * 16 + 16).substringBefore('\u0000')
                Entry(name, data + i * unit)
            }
        }

        private fun readMaterials(d: ByteArray, set: Int): List<Material> {
            val entries = dictionary(d, set + 4)
            val textureOf = HashMap<Int, String>()
            val paletteOf = HashMap<Int, String>()
            for ((dictAt, target) in listOf(set + d.u16(set) to textureOf, set + d.u16(set + 2) to paletteOf)) {
                for (entry in dictionary(d, dictAt)) {
                    val v = d.u32(entry.offset)
                    if (v and 0x01000000L != 0L) continue
                    val list = set + (v and 0xFFFF).toInt()
                    for (k in 0 until ((v shr 16) and 0xFF).toInt()) target[d[list + k].toInt() and 0xFF] = entry.name
                }
            }
            return entries.mapIndexed { i, entry ->
                val struct = set + d.u32(entry.offset).toInt()
                val reflects = d.u32(struct + 4).toInt()
                val shines = d.u32(struct + 8).toInt()
                val polygonAttr = d.u32(struct + 0xC)
                val image = d.u32(struct + 0x14)
                Material(
                    name = entry.name,
                    textureName = textureOf[i],
                    paletteName = paletteOf[i],
                    repeatS = image and (1L shl 16) != 0L,
                    repeatT = image and (1L shl 17) != 0L,
                    flipS = image and (1L shl 18) != 0L,
                    flipT = image and (1L shl 19) != 0L,
                    alpha = ((polygonAttr shr 16) and 31).toInt(),
                    lights = (polygonAttr and 15).toInt(),
                    diffuse = reflects and 0x7FFF,
                    ambient = reflects ushr 16 and 0x7FFF,
                    specular = shines and 0x7FFF,
                    emission = shines ushr 16 and 0x7FFF,
                    diffuseIsVertexColor = reflects and 0x8000 != 0,
                    textureMatrix = if (image shr 30 == 1L) readTextureMatrix(d, struct) else null,
                )
            }
        }

        /** The fixed texture matrix at the end of a material: each part is left out when its flag says it does nothing. */
        private fun readTextureMatrix(d: ByteArray, material: Int): TextureMatrix {
            val flags = d.u16(material + 0x1E)
            var p = material + 0x2C
            fun next() = d.s32(p).also { p += 4 }
            val scale = if (flags and 2 == 0) next() to next() else 4096 to 4096
            val turn = if (flags and 4 == 0) next() else 0x10000000 // sine and cosine, 16 bits each
            val move = if (flags and 8 == 0) next() to next() else 0 to 0
            return TextureMatrix.of(scale.first / 4096.0, scale.second / 4096.0, turn.toShort() / 4096.0, (turn shr 16) / 4096.0, move.first / 4096.0, move.second / 4096.0)
        }

        private fun readNodes(d: ByteArray, set: Int): List<Joint> = dictionary(d, set).map { entry ->
            var p = set + d.u32(entry.offset).toInt()
            val flags = d.u16(p); p += 2
            val first = d.s16(p) / 4096.0; p += 2
            var r = doubleArrayOf(first, 0.0, 0.0, 0.0, 1.0, 0.0, 0.0, 0.0, 1.0)
            val t = doubleArrayOf(0.0, 0.0, 0.0)
            val s = doubleArrayOf(1.0, 1.0, 1.0)
            if (flags and 1 == 0) { for (i in 0..2) t[i] = d.s32(p + i * 4) / 4096.0; p += 12 }
            if (flags and 2 == 0) {
                if (flags and 8 != 0) {
                    r = Joint.pivot(flags shr 4, d.s16(p) / 4096.0, d.s16(p + 2) / 4096.0)
                    p += 4
                } else {
                    for (i in 1..8) r[i] = d.s16(p + (i - 1) * 2) / 4096.0
                    p += 16
                }
            }
            if (flags and 4 == 0) for (i in 0..2) s[i] = d.s32(p + i * 4) / 4096.0
            Joint(t, s, r)
        }

        /** The render commands from [start] on. [back] is the table with the matrices back to the nodes, for skins. */
        private fun readCommands(d: ByteArray, start: Int, back: Int): List<Command> {
            val out = ArrayList<Command>()
            var p = start
            var material = 0
            fun next() = d[p++].toInt() and 0xFF
            while (p < d.size) {
                val op = next()
                fun store() = if (op and 0x20 != 0) next() and 31 else null
                fun restore() = if (op and 0x40 != 0) next() and 31 else null
                when (op and 0x1F) {
                    0x00, 0x0B -> {}
                    0x01 -> return out
                    0x02 -> { p++; out += Command.Show(next() and 1 != 0) }
                    0x03 -> out += Command.Restore(next() and 31)
                    0x04 -> material = next()
                    0x05 -> out += Command.Draw(next(), material)
                    0x06 -> { val node = next(); p += 2; out += Command.Hang(node, store(), restore()) }
                    0x07, 0x08 -> { p++; out += Command.Face(op and 0x1F == 8, store(), restore()) }
                    0x09 -> {
                        val slot = next() and 31
                        out += Command.Mix(slot, List(next()) {
                            val from = next() and 31
                            val matrix = back + next() * BACK_NUMBERS * 4
                            Part(from, next() / 256.0, DoubleArray(BACK_NUMBERS) { d.s32(matrix + it * 4) / 4096.0 })
                        })
                    }
                    0x0A -> p += 8
                    0x0C, 0x0D -> p += 2
                    else -> return out // a command we do not know the size of
                }
            }
            return out
        }

        /** The matrix back to a node: 12 numbers for the corners and 9 for the normals. */
        private const val BACK_NUMBERS = 21

        /** Parameter words each geometry command takes (the DS geometry engine's FIFO commands). */
        private val PARAMETERS = IntArray(0x80) { -1 }.also { t ->
            mapOf(
                0x00 to 0, 0x10 to 1, 0x11 to 0, 0x12 to 1, 0x13 to 1, 0x14 to 1, 0x15 to 0, 0x16 to 16, 0x17 to 12, 0x18 to 16, 0x19 to 12,
                0x1A to 9, 0x1B to 3, 0x1C to 3, 0x20 to 1, 0x21 to 1, 0x22 to 1, 0x23 to 2, 0x24 to 1, 0x25 to 1, 0x26 to 1, 0x27 to 1,
                0x28 to 1, 0x29 to 1, 0x2A to 1, 0x2B to 1, 0x30 to 1, 0x31 to 1, 0x32 to 1, 0x33 to 1, 0x34 to 32, 0x40 to 1, 0x41 to 0,
                0x50 to 1, 0x60 to 1, 0x70 to 3, 0x71 to 2, 0x72 to 1,
            ).forEach { (op, n) -> t[op] = n }
        }

        private fun signed10(v: Long): Int = ((v and 0x3FF).toInt()).let { if (it and 0x200 != 0) it - 0x400 else it }

        /** A corner as the shape has it, its colour or [LIT], its normal and the slot of its matrix. */
        private class Corner(val x: Double, val y: Double, val z: Double, val s: Float, val t: Float, val color: Int, val normal: DoubleArray, val slot: Int)

        private fun displayList(d: ByteArray, start: Int, size: Int, positionScale: Double, firstColor: Int): Geometry {
            val corners = ArrayList<Corner>()
            var color = firstColor
            var normal = doubleArrayOf(0.0, 0.0, 0.0)
            val vertex = doubleArrayOf(0.0, 0.0, 0.0)
            var s = 0.0
            var t = 0.0
            var slot = CURRENT
            var primitive = -1
            val strip = ArrayList<Corner>()

            fun place() = Corner(vertex[0] * positionScale, vertex[1] * positionScale, vertex[2] * positionScale, s.toFloat(), t.toFloat(), color, normal, slot)

            fun triangle(a: Corner, b: Corner, c: Corner) {
                corners += a; corners += b; corners += c
            }

            fun shape() = Geometry(
                DoubleArray(corners.size * 3) { i -> corners[i / 3].let { when (i % 3) { 0 -> it.x; 1 -> it.y; else -> it.z } } },
                FloatArray(corners.size * 2) { i -> corners[i / 2].let { if (i % 2 == 0) it.s else it.t } },
                IntArray(corners.size) { corners[it].color },
                DoubleArray(corners.size * 3) { corners[it / 3].normal[it % 3] },
                IntArray(corners.size) { corners[it].slot },
            )

            fun flush() {
                val v = strip
                when (primitive) {
                    0 -> for (i in 0 until v.size - 2 step 3) triangle(v[i], v[i + 1], v[i + 2])
                    1 -> for (i in 0 until v.size - 3 step 4) { triangle(v[i], v[i + 1], v[i + 2]); triangle(v[i], v[i + 2], v[i + 3]) }
                    2 -> for (i in 0 until v.size - 2) if (i % 2 == 0) triangle(v[i], v[i + 1], v[i + 2]) else triangle(v[i + 1], v[i], v[i + 2])
                    3 -> for (i in 0 until v.size - 3 step 2) { triangle(v[i], v[i + 1], v[i + 3]); triangle(v[i], v[i + 3], v[i + 2]) }
                }
                strip.clear()
            }

            var p = start
            val end = start + size
            while (p + 4 <= end) {
                val ops = IntArray(4) { d[p + it].toInt() and 0xFF }
                p += 4
                for (op in ops) {
                    when (op) {
                        0x00 -> {}
                        0x14 -> { slot = (d.u32(p) and 31).toInt(); p += 4 } // the scale that follows is the one all corners get
                        0x20 -> { color = (d.u32(p) and 0x7FFF).toInt(); p += 4 }
                        0x21 -> {
                            val w = d.u32(p); p += 4
                            normal = doubleArrayOf(signed10(w) / 512.0, signed10(w shr 10) / 512.0, signed10(w shr 20) / 512.0)
                            color = LIT
                        }
                        0x22 -> { s = d.s16(p) / 16.0; t = d.s16(p + 2) / 16.0; p += 4 }
                        0x23 -> { vertex[0] = d.s16(p) / 4096.0; vertex[1] = d.s16(p + 2) / 4096.0; vertex[2] = d.s16(p + 4) / 4096.0; p += 8; strip += place() }
                        0x24 -> { val w = d.u32(p); p += 4; vertex[0] = signed10(w) / 64.0; vertex[1] = signed10(w shr 10) / 64.0; vertex[2] = signed10(w shr 20) / 64.0; strip += place() }
                        0x25 -> { vertex[0] = d.s16(p) / 4096.0; vertex[1] = d.s16(p + 2) / 4096.0; p += 4; strip += place() }
                        0x26 -> { vertex[0] = d.s16(p) / 4096.0; vertex[2] = d.s16(p + 2) / 4096.0; p += 4; strip += place() }
                        0x27 -> { vertex[1] = d.s16(p) / 4096.0; vertex[2] = d.s16(p + 2) / 4096.0; p += 4; strip += place() }
                        0x28 -> {
                            val w = d.u32(p); p += 4
                            vertex[0] += signed10(w) / 4096.0; vertex[1] += signed10(w shr 10) / 4096.0; vertex[2] += signed10(w shr 20) / 4096.0
                            strip += place()
                        }
                        0x40 -> { flush(); primitive = (d.u32(p) and 3).toInt(); p += 4 }
                        else -> {
                            val n = PARAMETERS.getOrElse(op) { -1 }
                            if (n < 0) return shape() // an unknown command: its parameters cannot be skipped
                            p += n * 4
                        }
                    }
                }
            }
            flush()
            return shape()
        }

        private fun ByteArray.s16(at: Int): Int = u16(at).toShort().toInt()
        private fun ByteArray.s32(at: Int): Int = u32(at).toInt()
    }
}
