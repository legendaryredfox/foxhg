package io.github.legendaryredfox.foxhg.core.graphics

/**
 * Where a texture lies on its faces, for coordinates of 0 to 1 over the texture with t pointing down: a corner at (s, t) shows the texture at
 * ([ss] * s + [st] * t + [s1], [ts] * s + [tt] * t + [t1]).
 */
data class TextureMatrix(val ss: Double, val st: Double, val s1: Double, val ts: Double, val tt: Double, val t1: Double) {
    companion object {
        /** Leaves the texture where the corners say. */
        val NONE = TextureMatrix(1.0, 0.0, 0.0, 0.0, 1.0, 0.0)

        /**
         * The matrix the game makes of a scale, a turn around the middle of the texture (its [sin] and [cos]) and a move, which counts in
         * textures: the convention of Maya, whose t points up, and the only one the models of the maps use.
         */
        fun of(scaleS: Double, scaleT: Double, sin: Double, cos: Double, moveS: Double, moveT: Double) = TextureMatrix(
            ss = scaleS * cos,
            st = scaleS * sin,
            s1 = scaleS * ((1 - sin - cos) / 2 - moveS),
            ts = -scaleT * sin,
            tt = scaleT * cos,
            t1 = 1 + scaleT * ((sin - cos - 1) / 2 + moveT),
        )
    }
}
