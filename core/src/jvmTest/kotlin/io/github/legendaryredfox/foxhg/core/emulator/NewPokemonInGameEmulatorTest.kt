package io.github.legendaryredfox.foxhg.core.emulator

import io.github.legendaryredfox.foxhg.core.FoxResult
import io.github.legendaryredfox.foxhg.core.data.NarcRecords
import io.github.legendaryredfox.foxhg.core.data.growth.GrowthCurve
import io.github.legendaryredfox.foxhg.core.data.learnset.Learnset
import io.github.legendaryredfox.foxhg.core.data.move.MoveData
import io.github.legendaryredfox.foxhg.core.data.personal.PersonalData
import io.github.legendaryredfox.foxhg.core.emulator.EmulatorSupport.available
import io.github.legendaryredfox.foxhg.core.emulator.EmulatorSupport.romPath
import io.github.legendaryredfox.foxhg.core.nds.FileRomSource
import io.github.legendaryredfox.foxhg.core.project.RomProject
import io.github.legendaryredfox.foxhg.core.save.*
import java.nio.file.Files
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertTrue

/** A Pokemon made by [NewPokemon], a shiny level 50 Dragonite, in a party that was empty: the vanilla ROM keeps it as foxhg wrote it (the party screen is in build/emulator-shots). */
class NewPokemonInGameEmulatorTest {
    private fun <T> FoxResult<T>.ok(): T = when (this) {
        is FoxResult.Ok -> value
        is FoxResult.Err -> error(message)
    }

    @Test
    fun theGameLoadsAPokemonMadeByFoxhg() {
        if (!available() || !EmulatorSaves.available("cherrygrove")) return
        val work = Files.createTempDirectory("foxhg-new-pokemon")
        try {
            val original = SaveFile.parse(Files.readAllBytes(EmulatorSaves.cached("cherrygrove"))).ok()
            val dragonite = FileRomSource(romPath).use { source ->
                val project = RomProject.open(source).ok()
                val personal = NarcRecords.load(project, project.layout.personal, PersonalData::parse, PersonalData::toBytes).ok().records[SPECIES]
                val moves = MoveData.load(project).ok().records
                val facts = SpeciesFacts(
                    project.names!!.species[SPECIES], personal, NarcRecords.load(project, GrowthCurve.SPEC).ok().records[personal.growthRate],
                    Learnset.load(project).ok().records[SPECIES],
                ) { moves[it].pp }
                NewPokemon.create(SPECIES, 50, facts, PlayerData.read(original).ok(), MetData(127, 2026, 12, 31), nature = 3, shiny = true, random = Random(5)).ok()
            }
            val withParty = original.withParty(PartyData.read(original).ok().with(0, dragonite)).ok()
            val general = withParty.current(BlockKind.GENERAL)!!
            val flags = SaveChunks.byId(SaveChunks.FLAGS)
            val written = withParty.withChunk(general, flags, SaveVarsFlags.with(withParty.chunk(general, flags), FLAG_GOT_STARTER, true))
            val saves = work.resolve("saves")
            Files.createDirectories(saves)
            Files.write(saves.resolve(romPath.fileName.toString().substringBeforeLast('.') + ".dsv"), written.toFileBytes())

            EmulatorDriver(romPath, saves).use { emu ->
                // Continue, close the saved-game message, open the start menu and choose POKeMON
                emu.run("s1500,START,s200,A*3,s400,A,s500,B,s60,X,s60,A,s120")
                Files.createDirectories(MartInGame.shotDir)
                emu.savePicture(MartInGame.shotDir.resolve("new-pokemon-party.png"))
                // the summary: the first entry of the menu of the Pokemon
                emu.run("A,s60,A,s240")
                emu.savePicture(MartInGame.shotDir.resolve("new-pokemon-summary.png"))
                val halves = listOf((dragonite.personality and 0xFFFF).toInt(), (dragonite.personality shr 16).toInt())
                assertTrue(
                    emu.findU16s(halves).any { emu.read(it, Pokemon.SIZE).contentEquals(dragonite.toBytes()) },
                    "the party in RAM holds the Pokemon as foxhg wrote it",
                )
            }
        } finally {
            work.toFile().deleteRecursively()
        }
    }

    private companion object {
        const val SPECIES = 149
        const val FLAG_GOT_STARTER = 0x6A
    }
}
