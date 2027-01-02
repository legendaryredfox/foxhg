package io.github.legendaryredfox.foxhg.core.data.map

import io.github.legendaryredfox.foxhg.core.FoxResult
import io.github.legendaryredfox.foxhg.core.TestRoms
import io.github.legendaryredfox.foxhg.core.graphics.MapScenes
import io.github.legendaryredfox.foxhg.core.graphics.Mesh3d
import io.github.legendaryredfox.foxhg.core.nds.FileRomSource
import io.github.legendaryredfox.foxhg.core.project.RomProject
import java.nio.file.Files
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** The plates of [Bdhc] and [SurfacePlate] against the maps of the ROM. */
class WalkingSurfaceRealRomTest {
    private fun withProject(test: (RomProject) -> Unit) {
        val rom = TestRoms.heartGoldEnglish
        if (!Files.exists(rom)) return println("SKIPPED: no ROM at $rom")
        FileRomSource(rom).use { test((RomProject.open(it) as FoxResult.Ok).value) }
    }

    private fun surfaceOf(map: MapFile) = (map.walkingSurface() as FoxResult.Ok).value

    /** The heights at which [mesh] has something at ([x], [z]). */
    private fun hits(mesh: Mesh3d, x: Double, z: Double): List<Double> {
        val v = mesh.vertices
        return (0 until v.size / 15).mapNotNull { t ->
            fun at(corner: Int, part: Int) = v[t * 15 + corner * 5 + part].toDouble() + when (part) { 0 -> mesh.offsetX; 1 -> mesh.offsetY; else -> mesh.offsetZ }
            val turned = (at(1, 2) - at(2, 2)) * (at(0, 0) - at(2, 0)) + (at(2, 0) - at(1, 0)) * (at(0, 2) - at(2, 2))
            if (abs(turned) < 1e-9) return@mapNotNull null
            val a = ((at(1, 2) - at(2, 2)) * (x - at(2, 0)) + (at(2, 0) - at(1, 0)) * (z - at(2, 2))) / turned
            val b = ((at(2, 2) - at(0, 2)) * (x - at(2, 0)) + (at(0, 0) - at(2, 0)) * (z - at(2, 2))) / turned
            if (a < 0 || b < 0 || a + b > 1) null else a * at(0, 1) + b * at(1, 1) + (1 - a - b) * at(2, 1)
        }
    }

    @Test
    fun theSectionMadeFromThePlatesIsThatOfTheGame() = withProject { project ->
        var same = 0
        val maps = (MapFile.load(project) as FoxResult.Ok).value.records
        maps.forEachIndexed { i, map ->
            val original = surfaceOf(map)
            val made = (Bdhc.of(original.surface) as FoxResult.Ok).value
            assertEquals(original.surface, made.surface, "map $i")
            assertEquals(original.stripes, made.stripes, "map $i")
            assertEquals(original.plateIndices, made.plateIndices, "map $i")
            if (made.toBytes().contentEquals(map.bdhc)) same++
        }
        // the others store a slope or a height twice
        assertTrue(same > 600, "$same of ${maps.size} maps to the byte")
    }

    @Test
    fun theHeightsOfFlatAndSlopedPlatesAreThoseOfTheTerrain() = withProject { project ->
        val scenes = MapScenes(project)
        val near = IntArray(2)
        val all = IntArray(2)
        for (i in scenes.maps.indices step 5) {
            if (!scenes.hasScene(i)) continue
            val surfaces = scenes.scene(i)!!
            for (plate in surfaceOf(scenes.maps[i]).surface) for (tz in 0..31) for (tx in 0..31) {
                val x = tx - 15.5
                val z = tz - 15.5
                if (!plate.contains(x, z)) continue
                val kind = if (plate.normal.x == 0 && plate.normal.z == 0) 0 else 1
                val found = surfaces.flatMap { hits(it, x, z) }
                if (found.isEmpty()) continue // places nobody gets to have no terrain
                all[kind]++
                if (found.any { abs(it - plate.heightAt(x, z)!!) < 0.5 }) near[kind]++
            }
        }
        println("tiles of flat plates on the terrain: ${near[0]} of ${all[0]}, of sloped ones ${near[1]} of ${all[1]}")
        assertTrue(all[1] > 500 && near[0] > all[0] * 0.75 && near[1] > all[1] * 0.85)
    }
}
