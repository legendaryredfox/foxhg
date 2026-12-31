package io.github.legendaryredfox.foxhg.core.save

import io.github.legendaryredfox.foxhg.core.FoxErrorCode
import io.github.legendaryredfox.foxhg.core.FoxResult
import io.github.legendaryredfox.foxhg.core.data.growth.GrowthCurve
import io.github.legendaryredfox.foxhg.core.data.learnset.Learnset
import io.github.legendaryredfox.foxhg.core.data.personal.PersonalData
import io.github.legendaryredfox.foxhg.core.foxErr
import io.github.legendaryredfox.foxhg.core.putU16
import io.github.legendaryredfox.foxhg.core.putU32
import io.github.legendaryredfox.foxhg.core.text.Charmap
import kotlin.random.Random

/** What the ROM says about a species, as a new Pokemon of it needs it. [movePp] gives the PP of a move number. */
class SpeciesFacts(val name: String, val personal: PersonalData, val curve: GrowthCurve, val learnset: Learnset, val movePp: (Int) -> Int)

/** Where and when a Pokemon was met: a location name number (`MAPSEC_*`) and a date. */
data class MetData(val location: Int, val year: Int, val month: Int, val day: Int)

/**
 * Makes a Pokemon the way the game's `GiveMon` does (decomp `CreateBoxMon`, `InitBoxMonMoveset`, `BoxMonSetTrainerMemo`, `Mail_Init`): caught by the
 * player of the save in a Poke Ball, with the last four moves its species knows at the level, no EVs and full HP. Checked against the three Pokemon the
 * game itself gave in a real save, which come out the same byte for byte except three mail fields the game leaves uninitialized.
 */
object NewPokemon {
    const val MALE = 0
    const val FEMALE = 1
    const val GENDERLESS = 2

    /** The largest species number a save can hold (Arceus); the records after it are eggs and forms. */
    const val MAX_SPECIES = 493

    /** Gender ratios of the personal data that do not depend on the personality value. */
    private const val ALL_MALE = 0
    private const val ALL_FEMALE = 254
    private const val NO_GENDER = 255

    private const val POKE_BALL = 4

    /** The "encounter type" the game stores for a gift. */
    private const val GIFT_TERRAIN = 24

    /** The last location Diamond and Pearl know (Battle Park); a later one is stored there as [FARAWAY_PLACE]. */
    private const val LAST_DP_LOCATION = 111
    private const val FARAWAY_PLACE = 3002

    /** The gender a Pokemon with this gender [ratio] gets from its [personality]. */
    fun genderOf(ratio: Int, personality: Long): Int = when (ratio) {
        ALL_MALE -> MALE
        ALL_FEMALE -> FEMALE
        NO_GENDER -> GENDERLESS
        else -> if (ratio > (personality and 0xFF).toInt()) FEMALE else MALE
    }

    /** True when the species can be either male or female. */
    fun hasBothGenders(ratio: Int): Boolean = ratio != ALL_MALE && ratio != ALL_FEMALE && ratio != NO_GENDER

    /**
     * A random personality value with the wanted [nature] (0 to 24) and [gender] (null for any), shiny for [trainerId] or not. The gender only counts
     * for a species that has both.
     */
    fun personality(trainerId: Long, ratio: Int, nature: Int?, gender: Int?, shiny: Boolean, random: Random): Long {
        require(nature == null || nature in 0..24) { "a nature is 0 to 24" }
        val wanted = gender.takeIf { hasBothGenders(ratio) }
        require(wanted == null || wanted == MALE || wanted == FEMALE) { "a gender is male or female" }
        val trainerHalves = ((trainerId ushr 16) xor (trainerId and 0xFFFF)).toInt()
        while (true) {
            val low = random.nextInt(0x10000)
            // the four halves XORed together are below 8 for a shiny Pokemon
            val high = if (shiny) low xor trainerHalves xor random.nextInt(8) else random.nextInt(0x10000)
            val value = (high.toLong() shl 16) or low.toLong()
            if (nature != null && (value % 25).toInt() != nature) continue
            if (wanted != null && genderOf(ratio, value) != wanted) continue
            if (Pokemon.isShiny(trainerId, value) != shiny) continue
            return value
        }
    }

    /** The moves a species knows when it is met at [level]: the last four it learned, oldest first, none twice. */
    fun movesAt(learnset: Learnset, level: Int): List<Int> {
        val moves = ArrayList<Int>()
        for (entry in learnset.entries) {
            if (entry.level > level) break
            if (entry.move in moves) continue
            if (moves.size == 4) moves.removeAt(0)
            moves += entry.move
        }
        return moves
    }

    /** A new Pokemon of [species] with random IVs, owned by [player]; [nature] and [gender] null leave them to chance. */
    fun create(
        species: Int, level: Int, facts: SpeciesFacts, player: PlayerData, met: MetData,
        nature: Int? = null, gender: Int? = null, shiny: Boolean = false, random: Random = Random.Default,
    ): FoxResult<Pokemon> = build(
        species, level, facts, player, met,
        personality(player.trainerId, facts.personal.genderRatio, nature, gender, shiny, random),
        List(6) { random.nextInt(32) },
    )

    /** The Pokemon with a given [personality] and [ivs] (HP, Attack, Defense, Speed, Sp. Atk, Sp. Def): everything else follows from the arguments. */
    fun build(species: Int, level: Int, facts: SpeciesFacts, player: PlayerData, met: MetData, personality: Long, ivs: List<Int>): FoxResult<Pokemon> {
        if (species !in 1..MAX_SPECIES) return foxErr(FoxErrorCode.SAVE_NEW_SPECIES, MAX_SPECIES)
        if (level !in 1..100) return foxErr(FoxErrorCode.LEVEL_RANGE)
        require(ivs.size == 6 && ivs.all { it in 0..31 }) { "six IVs of 0 to 31" }
        val name = when (val r = Charmap.HGSS.encode(facts.name)) {
            is FoxResult.Ok -> r.value
            is FoxResult.Err -> return r
        }
        if (name.size > 10) return foxErr(FoxErrorCode.SAVE_NICKNAME_LENGTH)
        val personal = facts.personal

        val b = ByteArray(Pokemon.BLOCKS_SIZE)
        // block A
        b.putU16(0x00, species)
        b.putU32(0x04, player.trainerId)
        b.putU32(0x08, facts.curve.exp[level].toLong())
        b[0x0C] = personal.baseFriendship.toByte()
        b[0x0D] = (if (personal.ability2 != 0 && personality and 1L == 1L) personal.ability2 else personal.ability1).toByte()
        b[0x0F] = player.language.toByte()
        // block B
        movesAt(facts.learnset, level).forEachIndexed { i, move -> b.putU16(0x20 + 2 * i, move); b[0x28 + i] = facts.movePp(move).toByte() }
        b.putU32(0x30, ivs.foldIndexed(0L) { i, word, iv -> word or (iv.toLong() shl (5 * i)) })
        b[0x38] = (genderOf(personal.genderRatio, personality) shl 1).toByte()
        b.putU16(0x3E, met.location)
        // block C: the species name, without the nickname flag
        name.forEachIndexed { i, code -> b.putU16(0x40 + 2 * i, code) }
        b.putU16(0x40 + 2 * name.size, PlayerData.END)
        b[0x57] = player.version.toByte()
        // block D
        val trainer = player.nameCodes.takeWhile { it != PlayerData.END }.take(PlayerData.MAX_NAME)
        trainer.forEachIndexed { i, code -> b.putU16(0x60 + 2 * i, code) }
        b.putU16(0x60 + 2 * trainer.size, PlayerData.END)
        b[0x73] = (met.year - 2000).coerceIn(0, 99).toByte(); b[0x74] = met.month.toByte(); b[0x75] = met.day.toByte()
        b.putU16(0x78, if (met.location <= LAST_DP_LOCATION) met.location else FARAWAY_PLACE)
        b[0x7B] = POKE_BALL.toByte()
        b[0x7C] = (level or ((player.gender and 1) shl 7)).toByte()
        b[0x7D] = GIFT_TERRAIN.toByte()
        b[0x7E] = POKE_BALL.toByte()

        val base = listOf(personal.baseHp, personal.baseAttack, personal.baseDefense, personal.baseSpeed, personal.baseSpAttack, personal.baseSpDefense)
        return FoxResult.Ok(Pokemon.of(personality, b, partyPart(level, player)).recalculated(base))
    }

    /** The party data before the stats: the level and an empty mail, which is mostly 0xFF. */
    private fun partyPart(level: Int, player: PlayerData): ByteArray = ByteArray(Pokemon.PARTY_SIZE).also { p ->
        p[4] = level.toByte()
        p[0x19] = player.language.toByte(); p[0x1A] = player.version.toByte()
        p.fill(0xFF.toByte(), 0x1B, 0x32) // the mail type, the author's name and the three icons
        for (message in 0 until 3) {
            val at = 0x34 + 8 * message
            p.putU16(at, 0xFFFF); p.putU16(at + 4, 0xFFFF); p.putU16(at + 6, 0xFFFF)
        }
    }
}
