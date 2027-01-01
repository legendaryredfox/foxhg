package io.github.legendaryredfox.foxhg.core.project

import io.github.legendaryredfox.foxhg.core.narc.Narc
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ByteDeltaTest {
    private fun check(old: ByteArray, new: ByteArray): ByteDelta {
        val delta = ByteDelta.between(old, new)
        assertContentEquals(new, delta.forward(old))
        assertContentEquals(old, delta.backward(new))
        assertEquals(old.contentEquals(new), delta.isEmpty)
        return delta
    }

    @Test
    fun anyTwoContentsGoBothWays() {
        val random = Random(1)
        repeat(3000) {
            // few distinct values, so equal runs of every length turn up
            val old = ByteArray(random.nextInt(0, 600)) { random.nextInt(0, 2).toByte() }
            var new = old.copyOf()
            repeat(random.nextInt(0, 4)) {
                val from = random.nextInt(0, new.size + 1)
                val to = minOf(new.size, from + random.nextInt(0, 40))
                new = new.copyOfRange(0, from) + random.nextBytes(random.nextInt(0, 40)) + new.copyOfRange(to, new.size)
            }
            check(old, new)
        }
        check(ByteArray(0), ByteArray(0))
        check(ByteArray(0), ByteArray(5) { 1 })
        check(ByteArray(5) { 1 }, ByteArray(9) { 1 })
    }

    @Test
    fun aSmallChangeInABigFileIsSmall() {
        val old = Random(2).nextBytes(1_000_000)
        val new = old.copyOf().also { it[500_000] = (it[500_000] + 1).toByte() }
        assertEquals(ByteDelta.HUNK_COST + 2, check(old, new).size)
    }

    @Test
    fun aMemberThatGrowsKeepsWhatIsBetweenTheOffsetsAndIt() {
        val old = Random(3).nextBytes(100_000)
        // an offset near the start changes and 20 bytes go in at 60,000
        val new = old.copyOfRange(0, 60_000) + ByteArray(20) { 7 } + old.copyOfRange(60_000, old.size)
        new[40] = (new[40] + 20).toByte()
        val delta = check(old, new)
        assertEquals(2, delta.hunks.size)
        assertTrue(delta.size < 300, "took ${delta.size}")
    }

    @Test
    fun filesPutIntoANarcCostWhatTheyHoldAndNotTheArchive() {
        val random = Random(4)
        val files = List(200) { random.nextBytes(random.nextInt(100, 4000)) }
        val old = Narc(files).toBytes()
        val added = List(6) { random.nextBytes(1000) }
        assertTrue(check(old, Narc(files + added).toBytes()).size < 6 * 1000 + 1500)
        assertTrue(check(Narc(files + added).toBytes(), old).size < 6 * 1000 + 1500, "and taken out again")
        // Another file changed in the same step.
        val changed = files.toMutableList().also { it[50] = random.nextBytes(it[50].size) }
        assertTrue(check(old, Narc(changed + added).toBytes()).size < 6 * 1000 + 10_000)
    }

    @Test
    fun bigContentsWithPartsThatMovedGoBothWays() {
        val random = Random(5)
        repeat(60) {
            val old = random.nextBytes(random.nextInt(50_000, 120_000)).also { b -> if (it % 3 == 0) b.fill(0, 20_000, 40_000) }
            var new = old.copyOf()
            repeat(random.nextInt(1, 5)) {
                val from = random.nextInt(0, new.size)
                val to = minOf(new.size, from + random.nextInt(0, 100))
                new = new.copyOfRange(0, from) + random.nextBytes(random.nextInt(0, 100)) + new.copyOfRange(to, new.size)
            }
            check(old, new)
        }
    }
}
