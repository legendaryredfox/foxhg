package io.github.legendaryredfox.foxhg.core.graphics

/**
 * How a [MovingMesh] changes over [ticks] ticks of [MapAnimations.TICKS_PER_SECOND] a second, with what does not change left out. Without a [name] it
 * starts at once and again and again, else it runs when it is asked for and stays at its end.
 */
class MeshMove(
    val name: String?,
    val ticks: Int,
    /** Where the mesh stands in each tick, as [MovingMesh.places]. */
    val places: List<List<PartPlace>>? = null,
    /** Where its texture lies in each tick. */
    val textures: List<TextureMatrix>? = null,
    val opacities: List<Float>? = null,
    /** Which of [MovingMesh.looks] is to be seen in each tick. */
    val looks: List<Int>? = null,
)

/**
 * A mesh of a scene with everything it does, for a file that keeps the animations ([GlbWriter]). [looks] are the same triangles with the pictures the
 * mesh can have, the first one is that at the start; they stand at the same place. With [places] the corners are those of a part of a model that
 * stands there, at the first of them or for a skin where [bones] says, in a model whose x, y and z axes are [axes] (nine numbers; null when it is neither scaled nor turned). With a [texture]
 * the texture coordinates are those before that matrix.
 */
class MovingMesh(val looks: List<Mesh3d>, val moves: List<MeshMove> = emptyList(), val places: List<PartPlace>? = null, val axes: DoubleArray? = null, val texture: TextureMatrix? = null, val bones: Bones? = null) {
    constructor(still: Mesh3d) : this(listOf(still))

    val tag: Int get() = looks[0].tag

    private fun with(axes: DoubleArray?, change: (Mesh3d) -> Mesh3d) = MovingMesh(looks.map(change), moves, places, axes, texture, bones)

    /** This mesh [x], [y], [z] further on, as thing [tag]. */
    fun moved(x: Float, y: Float, z: Float, tag: Int) = with(axes) { it.moved(x, y, z, tag) }

    /** This mesh, a part of a model at the origin, in a model that stands at ([x], [y], [z]) scaled by [scale] and turned by [rotation] (see [Mesh3d.shaped]), as thing [tag]. */
    fun standing(x: Double, y: Double, z: Double, scale: DoubleArray, rotation: LongArray?, tag: Int): MovingMesh {
        if (rotation == null && scale.all { it == 1.0 }) return with(axes) { it.placed(x, y, z, tag) }
        if (places == null) return with(axes) { it.shaped(scale, rotation).placed(x, y, z, tag) }
        val unit = Mesh3d(looks[0].image, FloatArray(15) { if (it % 6 == 0) 1f else 0f }, false, false, false, false).shaped(scale, rotation).vertices
        // the corners stay as the part has them, the light falls on them as they stand
        return with(DoubleArray(9) { unit[it / 3 * 5 + it % 3].toDouble() }) { it.shadedLike(it.shaped(scale, rotation)).placed(x, y, z, tag) }
    }
}
