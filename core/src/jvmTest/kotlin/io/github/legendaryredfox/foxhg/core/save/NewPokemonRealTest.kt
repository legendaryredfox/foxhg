package io.github.legendaryredfox.foxhg.core.save

import io.github.legendaryredfox.foxhg.core.FoxResult
import io.github.legendaryredfox.foxhg.core.TestRoms
import io.github.legendaryredfox.foxhg.core.data.NarcRecords
import io.github.legendaryredfox.foxhg.core.data.growth.GrowthCurve
import io.github.legendaryredfox.foxhg.core.data.learnset.Learnset
import io.github.legendaryredfox.foxhg.core.data.mapheader.MapHeaderTable
import io.github.legendaryredfox.foxhg.core.data.move.MoveData
import io.github.legendaryredfox.foxhg.core.data.personal.PersonalData
import io.github.legendaryredfox.foxhg.core.nds.FileRomSource
import io.github.legendaryredfox.foxhg.core.project.RomProject
import java.nio.file.Files
import java.nio.file.Path
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** [NewPokemon] with the data of the real ROM, against the Pokemon the game made in a real save. Skips without the ROM. */
class NewPokemonRealTest {
    private fun <T> FoxResult<T>.ok(): T = when (this) {
        is FoxResult.Ok -> value
        is FoxResult.Err -> error(message)
    }

    private fun withRom(block: (RomProject, (Int) -> SpeciesFacts) -> Unit) {
        val path = TestRoms.heartGoldEnglish
        if (!Files.exists(path)) {
            check(System.getenv("FOXHG_REQUIRE_ROM") == null) { "no ROM at $path (FOXHG_REQUIRE_ROM is set)" }
            println("SKIPPED: no ROM at $path"); return
        }
        FileRomSource(path).use { source ->
            val project = RomProject.open(source).ok()
            val personal = NarcRecords.load(project, project.layout.personal, PersonalData::parse, PersonalData::toBytes).ok().records
            val curves = NarcRecords.load(project, GrowthCurve.SPEC).ok().records
            val learnsets = Learnset.load(project).ok().records
            val moves = MoveData.load(project).ok().records
            val names = project.names!!.species
            block(project) { s -> SpeciesFacts(names[s], personal[s], curves[personal[s].growthRate], learnsets[s]) { moves[it].pp } }
        }
    }

    @Test
    fun aPokemonIsMadeAsTheGameMakesIt() = withRom { project, facts ->
        val file = Path.of("build", "emulator-saves", "party.dsv")
        if (!Files.exists(file)) { println("SKIPPED: no party save"); return@withRom }
        val save = SaveFile.parse(Files.readAllBytes(file)).ok()
        val player = PlayerData.read(save).ok()
        val location = MapHeaderTable.load(project).ok()[LocalFieldData.read(save).ok().current.map].locationName
        for (real in PartyData.read(save).ok().members) {
            val met = MetData(location, 2000 + real.blocks[0x73], real.blocks[0x74].toInt(), real.blocks[0x75].toInt())
            val made = NewPokemon.build(real.species, real.level, facts(real.species), player, met, real.personality, real.ivs).ok().withHeldItem(real.heldItem)
            assertContentEquals(real.blocks, made.blocks, "the blocks of species ${real.species}")
            // the game leaves the message numbers of the empty mail as they were in memory
            val stored = real.party.copyOf()
            for (message in 0 until 3) { stored[0x36 + 8 * message] = 0; stored[0x37 + 8 * message] = 0 }
            assertContentEquals(stored, made.party, "the party data of species ${real.species}")
        }
    }

    @Test
    fun everySpeciesCanBeMadeAndReadBack() = withRom { _, facts ->
        val player = PlayerData.parse(ByteArray(PlayerData.SIZE)).ok().copy(trainerId = 0x12345678, version = 7, language = 2, gender = 1).withName("FOX").ok()
        val random = Random(3)
        for (species in 1..NewPokemon.MAX_SPECIES) {
            val f = facts(species)
            val made = NewPokemon.create(species, 50, f, player, MetData(126, 2026, 12, 31), nature = 3, shiny = true, random = random).ok()
            val back = Pokemon.parse(made.toBytes()).ok()
            assertEquals(made, back)
            assertEquals(listOf(species, 50, 3, 126), listOf(back.species, back.level, back.nature, back.blocks[0x3E].toInt()))
            assertEquals(f.name to "FOX", back.nickname to back.otName)
            assertTrue(back.isShiny && !back.hasNickname && !back.isEgg)
            assertEquals(NewPokemon.genderOf(f.personal.genderRatio, back.personality), back.gender)
            assertTrue(back.moves[0] != 0 && back.pp[0] > 0, "${f.name} knows a move")
            assertEquals(species == 292, back.maxHp == 1, "only Shedinja has 1 HP")
            assertTrue(back.maxHp > 0 && back.currentHp == back.maxHp)
            assertEquals(made.blocks.toList(), Pokemon.parseBox(made.toBoxBytes()).ok().blocks.toList())
        }
        assertTrue(NewPokemon.create(494, 5, facts(1), player, MetData(126, 2026, 1, 1)) is FoxResult.Err)
        assertTrue(NewPokemon.create(1, 101, facts(1), player, MetData(126, 2026, 1, 1)) is FoxResult.Err)
    }
}
