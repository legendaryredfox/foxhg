package io.github.legendaryredfox.foxhg.core.data.map

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class AreaLightTest {
    private fun part(end: Int, diffuse: String = "0,0,0,", ambient: String = "0,0,0,", emission: String = "0,0,0,") =
        listOf("$end,", "1,31,16,0,0,-4096,0,", "0,0,0,0,0,0,0,", "1,0,0,31,0,4096,0,", "0,0,0,0,0,0,0,", diffuse, ambient, "0,0,0,", emission, "").joinToString("\r\n")

    private fun lights(vararg parts: String) = AreaLights.parse((parts.joinToString("\r\n") + "\r\nEOF\r\n").encodeToByteArray())

    @Test
    fun aPartOfTheDayLastsUntilItsTimeAndTheFirstOneIsForTheRest() {
        val file = assertNotNull(lights(part(100, emission = "1,0,0,"), part(200, emission = "2,0,0,")))
        assertEquals(listOf(200, 400), file.ends)
        assertEquals(listOf(1, 1, 2, 2, 1), listOf(0, 199, 200, 399, 400).map { file.at(it).emission })
    }

    @Test
    fun aFaceGetsTheLightThatFallsOnIt() {
        val light = assertNotNull(lights(part(1, diffuse = "31,31,31,", ambient = "0,0,0,", emission = "1,1,1,"))).at(0)
        fun five(color: Int) = listOf(16, 8, 0).map { ((color shr it and 0xFF) * 31 + 127) / 255 }
        // from above: 31 * 31 / 32 + 1 is 31, 16 * 31 / 32 + 1 is 16.5 and the DS drops the half
        assertEquals(listOf(31, 16, 1), five(light.shade(0.0, 1.0, 0.0, 1)))
        assertEquals(listOf(1, 1, 1), five(light.shade(0.0, -1.0, 0.0, 1)), "the other side only gives off its own")
        assertEquals(listOf(1, 1, 1), five(light.shade(0.0, 1.0, 0.0, 2)), "a light that is off")
    }

    @Test
    fun aDirectionOf4096IsMinusOneLikeOnTheDs() {
        val file = part(1, diffuse = "31,31,31,", emission = "1,1,1,")
        fun blue(text: String, up: Double) = assertNotNull(lights(text)).at(0).shade(0.0, up, 0.0, 4) and 0xFF
        // ten bits with a sign: 4096 in the file turns around, a little less does not
        assertEquals(listOf(255, 8), listOf(blue(file, 1.0), blue(file, -1.0)), "4096 shines down like -4096")
        val less = file.replace("0,4096,0", "0,4088,0")
        assertEquals(listOf(8, 30 * 255 / 31), listOf(blue(less, 1.0), blue(less, -1.0)), "4088 shines up")
    }

    @Test
    fun somethingElseIsNotALightFile() {
        assertNull(AreaLights.parse(ByteArray(0)))
        assertNull(AreaLights.parse("EOF".encodeToByteArray()))
        assertNull(AreaLights.parse("1,\n2,\n".encodeToByteArray()))
        assertNull(lights(part(1).replace("4096", "x")))
    }
}
