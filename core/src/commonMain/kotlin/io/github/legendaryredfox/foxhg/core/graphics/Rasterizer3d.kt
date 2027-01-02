package io.github.legendaryredfox.foxhg.core.graphics

import io.github.legendaryredfox.foxhg.core.data.map.AreaLight
import io.github.legendaryredfox.foxhg.core.data.map.Building
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tan

/**
 * Where the viewer stands: it looks at ([targetX], [targetY], [targetZ]) from [distance] away, turned [yaw] radians
 * around the vertical axis (0 = from the south, looking north) and tilted [pitch] radians up from the ground (pi/2 is
 * straight down). Units are map tiles; y is up.
 */
class Camera3d(
    val yaw: Double = 0.0,
    val pitch: Double = 0.9,
    val distance: Double = 38.0,
    val targetX: Double = 0.0,
    val targetY: Double = 0.0,
    val targetZ: Double = 0.0,
    /** Vertical field of view in radians. */
    val fov: Double = 0.7,
    /** How far away [with] lets it go. */
    val reach: Double = 150.0,
) {
    fun with(
        yaw: Double = this.yaw,
        pitch: Double = this.pitch,
        distance: Double = this.distance,
        targetX: Double = this.targetX,
        targetZ: Double = this.targetZ,
    ) = Camera3d(yaw, pitch.coerceIn(0.05, Math_PI_2), distance.coerceIn(2.0, reach), targetX, targetY, targetZ, fov, reach)

    /** Where the viewer's eye is: x, y and z. */
    val eye: DoubleArray get() = doubleArrayOf(targetX + distance * sin(yaw) * cos(pitch), targetY + distance * sin(pitch), targetZ + distance * cos(yaw) * cos(pitch))

    /** Whether a ball around ([x], [y], [z]) can be in a picture that is [aspect] times as wide as high. */
    fun sees(x: Double, y: Double, z: Double, radius: Double, aspect: Double): Boolean {
        val (ex, ey, ez) = eye
        val forward = (-(x - ex) * sin(yaw) * cos(pitch)) - (y - ey) * sin(pitch) - (z - ez) * cos(yaw) * cos(pitch)
        if (forward < -radius) return false
        val right = (x - ex) * cos(yaw) - (z - ez) * sin(yaw)
        val up = -(x - ex) * sin(yaw) * sin(pitch) + (y - ey) * cos(pitch) - (z - ez) * cos(yaw) * sin(pitch)
        val high = tan(fov / 2)
        val wide = high * aspect
        return abs(up) <= forward * high + radius * sqrt(1 + high * high) && abs(right) <= forward * wide + radius * sqrt(1 + wide * wide)
    }

    /** The camera moved over the ground by ([right], [forward]) tiles, as seen from where it looks now. */
    fun panned(right: Double, forward: Double): Camera3d = with(
        targetX = targetX + right * cos(yaw) - forward * sin(yaw),
        targetZ = targetZ - right * sin(yaw) - forward * cos(yaw),
    )

    private companion object {
        const val Math_PI_2 = 1.5707963267948966
    }
}

/**
 * The colour of every corner of a mesh, which its texture is multiplied with: [source] and [normals] are those of [Nsbmd.Shape], and the corners
 * the model leaves to the light get theirs from [light], with the colours of the area or, with [ownColors], of the [material].
 */
class Shading(private val source: IntArray, private val normals: FloatArray, private val material: Nsbmd.Material, private val light: AreaLight?, private val ownColors: Boolean) {
    /** 0xRRGGBB per corner. */
    val colors: IntArray by lazy {
        IntArray(source.size) { i ->
            if (source[i] != Nsbmd.LIT) Nclr.rgb555(source[i]) and 0xFFFFFF
            else if (light == null) 0xFFFFFF
            else {
                val x = normals[i * 3].toDouble()
                val y = normals[i * 3 + 1].toDouble()
                val z = normals[i * 3 + 2].toDouble()
                if (ownColors) light.shade(x, y, z, material.lights, material.diffuse, material.ambient, material.specular, material.emission)
                else light.shade(x, y, z, material.lights)
            }
        }
    }

    companion object {
        private val PLAIN = Nsbmd.Material("", null, null, false, false, false, false, 31, 0, 0, 0, 0, 0, false)

        /** Leaves the texture of [corners] corners as it is. */
        fun plain(corners: Int) = Shading(IntArray(corners) { 0x7FFF }, FloatArray(corners * 3), PLAIN, null, false)
    }

    /** The same corners in another light. */
    fun under(light: AreaLight?, ownColors: Boolean) = Shading(source, normals, material, light, ownColors)

    /** The same corners in the same light with the colours of [material]. */
    internal fun of(material: Nsbmd.Material) = Shading(source, normals, material, light, true)

    /** The same light on the corners after [turn] has changed each normal. */
    internal fun turned(turn: (DoubleArray) -> Unit): Shading {
        val out = FloatArray(normals.size)
        val n = DoubleArray(3)
        for (i in 0 until normals.size / 3) {
            for (k in 0..2) n[k] = normals[i * 3 + k].toDouble()
            turn(n)
            for (k in 0..2) out[i * 3 + k] = n[k].toFloat()
        }
        return Shading(source, out, material, light, ownColors)
    }
}

/**
 * Triangles that share a texture: per vertex x, y, z (tiles, y up) and s, t (0..1 over the texture, outside it when
 * the texture repeats), 15 floats per triangle.
 */
class Mesh3d(
    val image: RgbaImage,
    val vertices: FloatArray,
    val repeatS: Boolean,
    val repeatT: Boolean,
    val flipS: Boolean,
    val flipT: Boolean,
    /** Added to every vertex, so one model can stand in several places without a copy. */
    val offsetX: Float = 0f,
    val offsetY: Float = 0f,
    val offsetZ: Float = 0f,
    /** What the pixels of this mesh stand for in [Render3d.tagAt]: -1 terrain, 0 and up the building with that number. */
    val tag: Int = -1,
    /** The colours of the corners; null for a fixed light on the faces. */
    val shading: Shading? = null,
    /** 1 is opaque; less lets what is behind shine through, like a shadow on the ground. */
    val opacity: Float = 1f,
) {
    /** Whether something can be seen through it: all of it or some texels. */
    val translucent: Boolean get() = opacity < 1f || image.hasPartialAlpha

    private fun copy(vertices: FloatArray, x: Float, y: Float, z: Float, tag: Int, shading: Shading?) =
        Mesh3d(image, vertices, repeatS, repeatT, flipS, flipT, x, y, z, tag, shading, opacity)

    /** The same triangles with [image] on them, placed by [matrix]; the coordinates are for a texture of the size this mesh has now. */
    fun textured(image: RgbaImage, matrix: TextureMatrix?): Mesh3d {
        if (image === this.image && matrix == null) return this
        val wide = this.image.width.toDouble() / image.width
        val high = this.image.height.toDouble() / image.height
        if (matrix == null && wide == 1.0 && high == 1.0) return Mesh3d(image, vertices, repeatS, repeatT, flipS, flipT, offsetX, offsetY, offsetZ, tag, shading, opacity)
        val out = vertices.copyOf()
        for (i in 3 until out.size step 5) {
            val s = vertices[i] * wide
            val t = vertices[i + 1] * high
            out[i] = (if (matrix == null) s else matrix.ss * s + matrix.st * t + matrix.s1).toFloat()
            out[i + 1] = (if (matrix == null) t else matrix.ts * s + matrix.tt * t + matrix.t1).toFloat()
        }
        return Mesh3d(image, out, repeatS, repeatT, flipS, flipT, offsetX, offsetY, offsetZ, tag, shading, opacity)
    }

    /** The same triangles with the colours and the alpha of [material] instead of those the area gives to all. */
    internal fun colored(material: Nsbmd.Material) = Mesh3d(image, vertices, repeatS, repeatT, flipS, flipT, offsetX, offsetY, offsetZ, tag, shading?.of(material), material.alpha / 31f)

    /** The same triangles with the colours of the corners of [other]. */
    internal fun shadedLike(other: Mesh3d) = copy(vertices, offsetX, offsetY, offsetZ, tag, other.shading)

    /** The same triangles in another light. */
    fun lit(light: AreaLight?, ownColors: Boolean) = copy(vertices, offsetX, offsetY, offsetZ, tag, shading?.under(light, ownColors))

    /** This mesh [x], [y], [z] further on, as thing [tag]. */
    fun moved(x: Float, y: Float, z: Float, tag: Int) = copy(vertices, offsetX + x, offsetY + y, offsetZ + z, tag, shading)

    /** The same triangles standing at ([x], [y], [z]) as thing [tag]. */
    fun placed(x: Double, y: Double, z: Double, tag: Int) = copy(vertices, x.toFloat(), y.toFloat(), z.toFloat(), tag, shading)

    /**
     * The triangles of this mesh scaled by [scale] (x, y, z) and then turned by [rotation] the way the game does it: around x, y and z in this
     * order, each the low 16 bits of the number as a part of a turn; null for no turn.
     */
    fun shaped(scale: DoubleArray, rotation: LongArray?): Mesh3d {
        val sines = DoubleArray(3) { sin(Building.degrees(rotation?.get(it) ?: 0L) * PI / 180) }
        val cosines = DoubleArray(3) { cos(Building.degrees(rotation?.get(it) ?: 0L) * PI / 180) }
        fun turn(v: DoubleArray) {
            val (x, y, z) = v
            val y1 = y * cosines[0] - z * sines[0]
            val z1 = y * sines[0] + z * cosines[0]
            val x2 = x * cosines[1] + z1 * sines[1]
            v[0] = x2 * cosines[2] - y1 * sines[2]
            v[1] = x2 * sines[2] + y1 * cosines[2]
            v[2] = -x * sines[1] + z1 * cosines[1]
        }
        val out = vertices.copyOf()
        val v = DoubleArray(3)
        for (i in 0 until vertices.size / 5) {
            for (k in 0..2) v[k] = vertices[i * 5 + k] * scale[k]
            turn(v)
            for (k in 0..2) out[i * 5 + k] = v[k].toFloat()
        }
        return copy(out, offsetX, offsetY, offsetZ, tag, if (rotation == null) shading else shading?.turned(::turn))
    }
}

/** A rendered picture and what is at each pixel: see [tagAt] and [pointAt]. */
class Render3d internal constructor(
    val image: RgbaImage,
    private val tags: IntArray,
    private val depth: FloatArray,
    private val basis: DoubleArray, // eye xyz, right xyz, up xyz, forward xyz, focal, cx, cy
) {
    /** The [Mesh3d.tag] drawn at pixel ([x], [y]), or [NOTHING] where nothing was. */
    fun tagAt(x: Int, y: Int): Int = if (x in 0 until image.width && y in 0 until image.height) tags[y * image.width + x] else NOTHING

    /** The place in the world (tiles, y up) that pixel ([x], [y]) shows, or null where nothing was drawn. */
    fun pointAt(x: Int, y: Int): DoubleArray? {
        if (x !in 0 until image.width || y !in 0 until image.height) return null
        val inverse = depth[y * image.width + x].takeIf { it > 0f } ?: return null
        val z = 1.0 / inverse
        val xv = (x + 0.5 - basis[13]) * z / basis[12]
        val yv = -(y + 0.5 - basis[14]) * z / basis[12]
        return DoubleArray(3) { basis[it] + basis[3 + it] * xv + basis[6 + it] * yv + basis[9 + it] * z }
    }

    /** Where the line of sight through the picture point ([x], [y]) (in pixels) meets the level [height]: world x and z, or null when it does not. */
    fun levelAt(x: Double, y: Double, height: Double): DoubleArray? {
        val xv = (x - basis[13]) / basis[12]
        val yv = -(y - basis[14]) / basis[12]
        val ray = DoubleArray(3) { basis[3 + it] * xv + basis[6 + it] * yv + basis[9 + it] }
        val along = (height - basis[1]) / ray[1]
        if (!along.isFinite() || along < 0.2) return null
        return doubleArrayOf(basis[0] + ray[0] * along, basis[2] + ray[2] * along)
    }

    /**
     * Where the world point ([x], [y], [z]) (tiles, y up) falls in this picture: pixel x, pixel y and the distance along
     * the view direction; null when it is behind the camera.
     */
    fun project(x: Double, y: Double, z: Double): DoubleArray? {
        val dx = x - basis[0]; val dy = y - basis[1]; val dz = z - basis[2]
        val zv = dx * basis[9] + dy * basis[10] + dz * basis[11]
        if (zv < 0.2) return null
        val xv = dx * basis[3] + dy * basis[4] + dz * basis[5]
        val yv = dx * basis[6] + dy * basis[7] + dz * basis[8]
        return doubleArrayOf(basis[13] + basis[12] * xv / zv, basis[14] - basis[12] * yv / zv, zv)
    }

    /** Whether the point is in view and not hidden behind something drawn nearer ([tolerance] tiles of slack). */
    fun isVisible(x: Double, y: Double, z: Double, tolerance: Double = 0.5): Boolean {
        val p = project(x, y, z) ?: return false
        val px = p[0].toInt()
        val py = p[1].toInt()
        if (px !in 0 until image.width || py !in 0 until image.height) return false
        val inverse = depth[py * image.width + px]
        return inverse <= 0f || p[2] <= 1.0 / inverse + tolerance
    }

    companion object {
        const val NOTHING = -2
    }
}

/**
 * A software renderer: perspective projection, a depth buffer, perspective correct texture mapping and the colours of [Shading], or for a mesh
 * without them flat shading from a fixed light (faces turned towards it are brighter). Translucent pixels are blended over the opaque ones,
 * the nearest of them only: the game draws one layer too where the polygons have the same id, as almost all do, so shadows that overlap do not get
 * darker. They leave [Render3d.tagAt] and [Render3d.pointAt] to what is behind them, if anything. Pixels nothing was drawn on stay transparent.
 * Slow compared to a GPU but pure JVM, and fast enough for one map.
 */
object Rasterizer3d {
    private const val NEAR = 0.2f
    private const val VERTEX = 8
    private val LIGHT = floatArrayOf(0.35f, 0.85f, 0.4f).let { l -> val n = sqrt(l[0] * l[0] + l[1] * l[1] + l[2] * l[2]); floatArrayOf(l[0] / n, l[1] / n, l[2] / n) }

    /** Draws [meshes]; the pixels of the mesh tagged [highlight] get an orange tint. */
    fun render(meshes: List<Mesh3d>, camera: Camera3d, width: Int, height: Int, highlight: Int = Render3d.NOTHING): Render3d {
        val pixels = IntArray(width * height)
        val tags = IntArray(width * height) { Render3d.NOTHING }
        val depth = FloatArray(width * height) // 1 / distance along the view direction; bigger is nearer, 0 is nothing

        val (eyeX, eyeY, eyeZ) = camera.eye
        var fx = camera.targetX - eyeX
        var fy = camera.targetY - eyeY
        var fz = camera.targetZ - eyeZ
        val fl = sqrt(fx * fx + fy * fy + fz * fz)
        fx /= fl; fy /= fl; fz /= fl
        // right = forward x up(0,1,0)
        var rx = -fz
        var rz = fx
        val rl = sqrt(rx * rx + rz * rz)
        rx /= rl; rz /= rl
        // up = right x forward
        val ux = -rz * fy
        val uy = rz * fx - rx * fz
        val uz = rx * fy
        val focal = (height / 2.0 / tan(camera.fov / 2)).toFloat()
        val cx = width / 2f
        val cy = height / 2f

        // A clipped vertex: view space x, y, z, texture s, t and red, green, blue.
        val poly = FloatArray(VERTEX * 8)
        val clipped = FloatArray(VERTEX * 8)

        // The opaque pixels first, then the others into a layer of their own.
        val target = Target(width, height, pixels, depth, tags)
        val layer = if (meshes.any { it.translucent }) Target(width, height, IntArray(width * height), FloatArray(width * height), IntArray(width * height) { Render3d.NOTHING }) else null
        for (pass in if (layer == null) 0..0 else 0..1) for (mesh in meshes) {
            if (pass == 1 && !mesh.translucent || pass == 0 && mesh.opacity < 1f) continue
            val colors = mesh.shading?.colors
            val v = mesh.vertices
            for (t in 0 until v.size / 15) {
                val o = t * 15
                // The face normal in world space, for shading.
                val ax = v[o + 5] - v[o]; val ay = v[o + 6] - v[o + 1]; val az = v[o + 7] - v[o + 2]
                val bx = v[o + 10] - v[o]; val by = v[o + 11] - v[o + 1]; val bz = v[o + 12] - v[o + 2]
                var nx = ay * bz - az * by
                var ny = az * bx - ax * bz
                var nz = ax * by - ay * bx
                val nl = sqrt(nx * nx + ny * ny + nz * nz)
                if (nl < 1e-9f) continue
                nx /= nl; ny /= nl; nz /= nl
                val shade = 0.6f + 0.4f * abs(nx * LIGHT[0] + ny * LIGHT[1] + nz * LIGHT[2])

                for (k in 0 until 3) {
                    val dx = v[o + k * 5] + mesh.offsetX - eyeX.toFloat()
                    val dy = v[o + k * 5 + 1] + mesh.offsetY - eyeY.toFloat()
                    val dz = v[o + k * 5 + 2] + mesh.offsetZ - eyeZ.toFloat()
                    val at = k * VERTEX
                    poly[at] = dx * rx.toFloat() + dz * rz.toFloat()
                    poly[at + 1] = dx * ux.toFloat() + dy * uy.toFloat() + dz * uz.toFloat()
                    poly[at + 2] = dx * fx.toFloat() + dy * fy.toFloat() + dz * fz.toFloat()
                    poly[at + 3] = v[o + k * 5 + 3]
                    poly[at + 4] = v[o + k * 5 + 4]
                    val color = colors?.get(t * 3 + k)
                    for (c in 0..2) poly[at + 5 + c] = if (color == null) shade else (color shr (16 - 8 * c) and 0xFF) / 255f
                }
                val count = clipNear(poly, clipped)
                if (count < 3) continue
                for (i in 1 until count - 1) fill(mesh, clipped, 0, i, i + 1, focal, cx, cy, if (pass == 0) target else layer!!, if (pass == 0) null else depth, mesh.tag == highlight)
            }
        }
        if (layer != null) for (i in pixels.indices) {
            val over = layer.pixels[i]
            if (over == 0) continue
            if (pixels[i] == 0) { pixels[i] = over; depth[i] = layer.depth[i]; tags[i] = layer.tags[i] } else pixels[i] = blend(over, pixels[i])
        }
        val basis = doubleArrayOf(eyeX, eyeY, eyeZ, rx, 0.0, rz, ux, uy, uz, fx, fy, fz, focal.toDouble(), cx.toDouble(), cy.toDouble())
        return Render3d(RgbaImage(width, height, pixels), tags, depth, basis)
    }

    /** The opaque colour [under] with [over] on it, as opaque as its alpha. */
    fun blend(over: Int, under: Int): Int {
        val a = over ushr 24
        fun part(shift: Int) = ((over shr shift and 0xFF) * a + (under shr shift and 0xFF) * (255 - a) + 127) / 255 shl shift
        return (0xFF shl 24) or part(16) or part(8) or part(0)
    }

    private class Target(val width: Int, val height: Int, val pixels: IntArray, val depth: FloatArray, val tags: IntArray)

    /** Cuts the triangle in [src] (three vertices of [VERTEX] floats) at the near plane; returns the vertex count of the polygon left in [dst]. */
    private fun clipNear(src: FloatArray, dst: FloatArray): Int {
        var n = 0
        for (i in 0 until 3) {
            val a = i * VERTEX
            val b = ((i + 1) % 3) * VERTEX
            val aIn = src[a + 2] >= NEAR
            val bIn = src[b + 2] >= NEAR
            if (aIn) { for (k in 0 until VERTEX) dst[n * VERTEX + k] = src[a + k]; n++ }
            if (aIn != bIn) {
                val f = (NEAR - src[a + 2]) / (src[b + 2] - src[a + 2])
                for (k in 0 until VERTEX) dst[n * VERTEX + k] = src[a + k] + (src[b + k] - src[a + k]) * f
                n++
            }
        }
        return n
    }

    /** Draws the opaque pixels of a triangle on [to], or when there is an [opaque] depth the translucent ones that are not behind it. */
    private fun fill(
        mesh: Mesh3d, p: FloatArray, i0: Int, i1: Int, i2: Int, focal: Float, cx: Float, cy: Float, to: Target, opaque: FloatArray?, highlighted: Boolean,
    ) {
        val width = to.width
        val height = to.height
        val idx = intArrayOf(i0 * VERTEX, i1 * VERTEX, i2 * VERTEX)
        val sx = FloatArray(3) { cx + focal * p[idx[it]] / p[idx[it] + 2] }
        val sy = FloatArray(3) { cy - focal * p[idx[it] + 1] / p[idx[it] + 2] }
        val invZ = FloatArray(3) { 1f / p[idx[it] + 2] }
        val us = FloatArray(3) { p[idx[it] + 3] * invZ[it] }
        val vs = FloatArray(3) { p[idx[it] + 4] * invZ[it] }
        val cs = FloatArray(9) { p[idx[it % 3] + 5 + it / 3] * invZ[it % 3] * 256 }
        val den = (sy[1] - sy[2]) * (sx[0] - sx[2]) + (sx[2] - sx[1]) * (sy[0] - sy[2])
        if (abs(den) < 1e-6f) return
        val x0 = max(0, floor(min(sx[0], min(sx[1], sx[2]))).toInt())
        val x1 = min(width - 1, ceil(max(sx[0], max(sx[1], sx[2]))).toInt())
        val y0 = max(0, floor(min(sy[0], min(sy[1], sy[2]))).toInt())
        val y1 = min(height - 1, ceil(max(sy[0], max(sy[1], sy[2]))).toInt())
        val image = mesh.image
        val aStep = (sy[1] - sy[2]) / den
        val bStep = (sy[2] - sy[0]) / den
        for (y in y0..y1) {
            val py = y + 0.5f
            // the part of the row inside the triangle, a pixel more on both sides: the exact test below decides
            val aRow = (sx[2] - sx[1]).toDouble() * (py - sy[2]) / den - aStep.toDouble() * sx[2]
            val bRow = (sx[0] - sx[2]).toDouble() * (py - sy[2]) / den - bStep.toDouble() * sx[2]
            var from = x0.toDouble()
            var upTo = x1.toDouble()
            for (side in 0..2) {
                val step = when (side) { 0 -> aStep; 1 -> bStep; else -> -aStep - bStep }
                val row = when (side) { 0 -> aRow; 1 -> bRow; else -> 1 - aRow - bRow }
                if (step > 1e-7f) from = max(from, (-1e-4 - row) / step - 1.5) else if (step < -1e-7f) upTo = min(upTo, (-1e-4 - row) / step + 0.5)
            }
            for (x in from.toInt()..ceil(upTo).toInt().coerceAtMost(x1)) {
                val px = x + 0.5f
                val a = ((sy[1] - sy[2]) * (px - sx[2]) + (sx[2] - sx[1]) * (py - sy[2])) / den
                val b = ((sy[2] - sy[0]) * (px - sx[2]) + (sx[0] - sx[2]) * (py - sy[2])) / den
                val c = 1 - a - b
                if (a < -1e-4f || b < -1e-4f || c < -1e-4f) continue
                val iz = a * invZ[0] + b * invZ[1] + c * invZ[2]
                val at = y * width + x
                if (iz <= to.depth[at] || opaque != null && iz <= opaque[at]) continue
                val u = wrap((a * us[0] + b * us[1] + c * us[2]) / iz, mesh.repeatS, mesh.flipS)
                val w = wrap((a * vs[0] + b * vs[1] + c * vs[2]) / iz, mesh.repeatT, mesh.flipT)
                val color = image.argb[min(image.height - 1, (w * image.height).toInt()) * image.width + min(image.width - 1, (u * image.width).toInt())]
                val alpha = ((color ushr 24) * mesh.opacity).toInt()
                if (if (opaque == null) alpha < 0xFF else alpha == 0 || alpha == 0xFF) continue
                to.depth[at] = iz
                to.tags[at] = mesh.tag
                fun part(shift: Int, k: Int) = ((color shr shift and 0xFF) * ((a * cs[k] + b * cs[k + 1] + c * cs[k + 2]) / iz).toInt().coerceIn(0, 256)) shr 8
                var r = part(16, 0)
                var g = part(8, 3)
                var bl = part(0, 6)
                if (highlighted) { r = (r * 6 + 0xFF * 4) / 10; g = (g * 6 + 0xA0 * 4) / 10; bl = (bl * 6 + 0x30 * 4) / 10 }
                to.pixels[at] = (alpha shl 24) or (r shl 16) or (g shl 8) or bl
            }
        }
    }

    private fun wrap(v: Float, repeat: Boolean, flip: Boolean): Float {
        if (!repeat) return v.coerceIn(0f, 0.9999f)
        val whole = floor(v)
        val frac = v - whole
        return if (flip && whole.toInt() % 2 != 0) 1f - frac else frac
    }
}
