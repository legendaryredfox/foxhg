package io.github.legendaryredfox.foxhg.core.save

import io.github.legendaryredfox.foxhg.core.data.learnset.Learnset
import io.github.legendaryredfox.foxhg.core.data.learnset.LearnsetEntry
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class NewPokemonTest {
    @Test
    fun thePersonalityHasTheNatureTheGenderAndTheShininessAskedFor() {
        val random = Random(1)
        for (trainer in listOf(0L, 0xF8C16569L, 0xFFFFFFFFL)) for (ratio in listOf(31, 127, 225)) for (shiny in listOf(false, true)) {
            for (gender in listOf(NewPokemon.MALE, NewPokemon.FEMALE)) for (nature in 0..24) {
                val value = NewPokemon.personality(trainer, ratio, nature, gender, shiny, random)
                assertTrue(value in 0..0xFFFFFFFFL)
                assertEquals(nature, (value % 25).toInt())
                assertEquals(gender, NewPokemon.genderOf(ratio, value))
                assertEquals(shiny, Pokemon.isShiny(trainer, value))
            }
        }
    }

    @Test
    fun aSpeciesWithOneGenderIgnoresTheOneAskedFor() {
        for ((ratio, gender) in listOf(0 to NewPokemon.MALE, 254 to NewPokemon.FEMALE, 255 to NewPokemon.GENDERLESS)) {
            val value = NewPokemon.personality(1, ratio, null, if (gender == NewPokemon.MALE) NewPokemon.FEMALE else NewPokemon.MALE, false, Random(2))
            assertEquals(gender, NewPokemon.genderOf(ratio, value))
        }
    }

    @Test
    fun theMovesAreTheLastFourLearnedWithNoneTwice() {
        val learnset = Learnset(listOf(LearnsetEntry(1, 1), LearnsetEntry(2, 1), LearnsetEntry(3, 5), LearnsetEntry(2, 6), LearnsetEntry(4, 7), LearnsetEntry(5, 9), LearnsetEntry(6, 20)))
        assertEquals(listOf(1, 2), NewPokemon.movesAt(learnset, 1))
        assertEquals(listOf(1, 2, 3, 4), NewPokemon.movesAt(learnset, 8))
        assertEquals(listOf(2, 3, 4, 5), NewPokemon.movesAt(learnset, 19))
        assertEquals(listOf(3, 4, 5, 6), NewPokemon.movesAt(learnset, 100))
    }
}
