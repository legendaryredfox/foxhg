package io.github.legendaryredfox.foxhg.core.data

import io.github.legendaryredfox.foxhg.core.TestRoms
import io.github.legendaryredfox.foxhg.core.game.HgssEnglishLayout
import io.github.legendaryredfox.foxhg.core.FoxResult
import io.github.legendaryredfox.foxhg.core.data.eggmove.EggMoveGroup
import io.github.legendaryredfox.foxhg.core.data.eggmove.EggMoves
import io.github.legendaryredfox.foxhg.core.data.csv.Csv
import io.github.legendaryredfox.foxhg.core.data.event.EventCsv
import io.github.legendaryredfox.foxhg.core.data.event.EventFile
import io.github.legendaryredfox.foxhg.core.data.event.EventKind
import io.github.legendaryredfox.foxhg.core.data.event.OverworldEvent
import io.github.legendaryredfox.foxhg.core.data.event.OverworldSprites
import io.github.legendaryredfox.foxhg.core.data.event.Spawnable
import io.github.legendaryredfox.foxhg.core.data.event.Trigger
import io.github.legendaryredfox.foxhg.core.data.event.Warp
import io.github.legendaryredfox.foxhg.core.data.evolution.EvolutionData
import io.github.legendaryredfox.foxhg.core.data.evolution.EvolutionMethod
import io.github.legendaryredfox.foxhg.core.data.evolution.TradeEvolutions
import io.github.legendaryredfox.foxhg.core.data.learnset.Learnset
import io.github.legendaryredfox.foxhg.core.data.learnset.LearnsetEntry
import io.github.legendaryredfox.foxhg.core.data.item.ItemData
import io.github.legendaryredfox.foxhg.core.data.trade.NpcTrade
import io.github.legendaryredfox.foxhg.core.graphics.Icons
import io.github.legendaryredfox.foxhg.core.data.map.FixedPos
import io.github.legendaryredfox.foxhg.core.graphics.Camera3d
import io.github.legendaryredfox.foxhg.core.graphics.Render3d
import io.github.legendaryredfox.foxhg.core.graphics.MapScenes
import io.github.legendaryredfox.foxhg.core.sound.Sounds
import io.github.legendaryredfox.foxhg.core.data.map.Collision
import io.github.legendaryredfox.foxhg.core.data.map.MapFile
import io.github.legendaryredfox.foxhg.core.data.map.MapUsages
import io.github.legendaryredfox.foxhg.core.data.map.TileTypes
import io.github.legendaryredfox.foxhg.core.data.move.MoveData
import io.github.legendaryredfox.foxhg.core.data.tmhm.TmHmTable
import io.github.legendaryredfox.foxhg.core.data.fly.FlyTable
import io.github.legendaryredfox.foxhg.core.data.hiddenitem.HiddenItems
import io.github.legendaryredfox.foxhg.core.data.mapheader.MapHeaderTable
import io.github.legendaryredfox.foxhg.core.data.battledisplay.BattleDisplay
import io.github.legendaryredfox.foxhg.core.data.battledisplay.BattleDisplayTable
import io.github.legendaryredfox.foxhg.core.data.bugcontest.BugContestTable
import io.github.legendaryredfox.foxhg.core.data.growth.GrowthCurve
import io.github.legendaryredfox.foxhg.core.data.personal.PersonalData
import io.github.legendaryredfox.foxhg.core.data.personal.PersonalTable
import io.github.legendaryredfox.foxhg.core.data.personal.TmHmBulk
import io.github.legendaryredfox.foxhg.core.data.battletower.BattleTowerSet
import io.github.legendaryredfox.foxhg.core.data.battletower.BattleTowerTrainer
import io.github.legendaryredfox.foxhg.core.data.mart.BadgeMartEntry
import io.github.legendaryredfox.foxhg.core.data.mart.MartGrowth
import io.github.legendaryredfox.foxhg.core.data.mart.Marts
import io.github.legendaryredfox.foxhg.core.patch.PatchTarget
import io.github.legendaryredfox.foxhg.core.patch.dspre.DsprePatches
import io.github.legendaryredfox.foxhg.core.u32
import io.github.legendaryredfox.foxhg.core.data.learnset.LearnsetBulk
import io.github.legendaryredfox.foxhg.core.data.pickup.PickupTable
import io.github.legendaryredfox.foxhg.core.data.typechart.TypeChart
import io.github.legendaryredfox.foxhg.core.data.typechart.TypeEntry
import io.github.legendaryredfox.foxhg.core.data.trainer.TrainerFlagBulk
import io.github.legendaryredfox.foxhg.core.data.trainer.TrainerTable
import io.github.legendaryredfox.foxhg.core.data.headbutt.HeadbuttEncounter
import io.github.legendaryredfox.foxhg.core.data.headbutt.HeadbuttFile
import io.github.legendaryredfox.foxhg.core.data.headbutt.HeadbuttTree
import io.github.legendaryredfox.foxhg.core.data.rocksmash.RockSmashItems
import io.github.legendaryredfox.foxhg.core.data.safari.SafariEncounter
import io.github.legendaryredfox.foxhg.core.data.safari.SafariZoneFile
import io.github.legendaryredfox.foxhg.core.data.rocksmash.RockSmashSite
import io.github.legendaryredfox.foxhg.core.data.starter.Starters
import io.github.legendaryredfox.foxhg.core.narc.Narc
import io.github.legendaryredfox.foxhg.core.data.trainerclass.TrainerClassGenders
import io.github.legendaryredfox.foxhg.core.script.ScriptEntry
import io.github.legendaryredfox.foxhg.core.script.ScriptText
import io.github.legendaryredfox.foxhg.core.text.TextArchive
import io.github.legendaryredfox.foxhg.core.data.trainerclass.TrainerClassPrizes
import io.github.legendaryredfox.foxhg.core.nds.FileRomSource
import io.github.legendaryredfox.foxhg.core.project.RomProject
import java.nio.file.Files
import java.nio.file.Path
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

/** Needs roms/heartgold.nds (or FOXHG_ROM); passes with a notice when absent. */
class RealRomRecordsTest {
    private val romPath: Path = TestRoms.heartGoldEnglish

    private fun withProject(block: (RomProject) -> Unit) {
        if (!Files.exists(romPath)) {
            println("SKIPPED: no ROM at ${romPath.toAbsolutePath()}")
            return
        }
        FileRomSource(romPath).use { source -> block((RomProject.open(source) as FoxResult.Ok).value) }
    }

    private fun <T> NarcRecords<T>.assertNarcRoundTrips(project: RomProject) {
        assertContentEquals(project.read(path), toNarc().toBytes(), "$path must re-serialize unchanged")
    }

    private fun <T> FoxResult<T>.ok(): T = (this as? FoxResult.Ok)?.value ?: error((this as FoxResult.Err).message)

    @Test
    fun learnsetsRoundTripAndMatchTheGame() = withProject { project ->
        val table = Learnset.load(project).ok()
        println("learnsets=${table.records.size} longest=${table.records.maxOf { it.entries.size }}")
        table.assertNarcRoundTrips(project)
        // Bulbasaur: Tackle (33) at level 1, Growl (45) at level 3.
        assertEquals(listOf(LearnsetEntry(33, 1), LearnsetEntry(45, 3)), table.records[1].entries.take(2))
        assertTrue(table.records.size >= 496)
    }

    @Test
    fun evolutionsRoundTripAndMatchTheGame() = withProject { project ->
        val table = EvolutionData.load(project).ok()
        table.assertNarcRoundTrips(project)
        val bulbasaur = table.records[1].slots[0]
        assertEquals(listOf(EvolutionMethod.LEVEL.id, 16, 2), listOf(bulbasaur.method, bulbasaur.param, bulbasaur.target))
        assertEquals(EvolutionMethod.TRADE.id, table.records[64].slots[0].method) // Kadabra -> Alakazam
        assertEquals(65, table.records[64].slots[0].target)
        val unknown = table.records.flatMap { it.slots }.filter { it.method != 0 && it.known == null }
        assertEquals(emptyList(), unknown, "every method in the ROM should be a known one")

        val (converted, changes) = TradeEvolutions.convert(table.records, 36)
        println("trade evolutions converted=${changes.size}")
        assertTrue(changes.size >= 10)
        assertTrue(converted.none { r -> r.slots.any { it.known?.isTrade == true } })
    }

    @Test
    fun movesRoundTripAndMatchTheGame() = withProject { project ->
        val table = MoveData.load(project).ok()
        table.assertNarcRoundTrips(project)
        val pound = table.records[1]
        assertEquals(listOf(0, 40, 0, 100, 35), listOf(pound.category, pound.power, pound.type, pound.accuracy, pound.pp))
        assertEquals(471, table.records.size, "3 more records than the 468 named moves")
    }

    @Test
    fun itemsRoundTripAndMatchTheGame() = withProject { project ->
        val table = ItemData.load(project).ok()
        table.assertNarcRoundTrips(project)
        val pokeBall = table.records[4]
        assertEquals(200, pokeBall.price)
        assertEquals(1, pokeBall.battleUseFunc, "Poké Ball is a ball")
        assertEquals(ItemData.SIZE, table.records.first().toBytes().size)
    }

    @Test
    fun npcTradesRoundTripAndMatchTheGame() = withProject { project ->
        val table = NpcTrade.load(project).ok()
        table.assertNarcRoundTrips(project)
        assertEquals(13, table.records.size)
        val species = project.names!!.species
        val names = project.names!!.tradeNames
        assertEquals("ONIX", species[table.records[0].giveSpecies])
        assertEquals("BELLSPROUT", species[table.records[0].askSpecies])
        assertEquals("Rocky", names[0])
        assertEquals("Rudy", names[13])
        assertEquals("BELDUM", species[table.records[12].giveSpecies])
        assertTrue(table.records.all { it.toBytes().size == NpcTrade.SIZE })
    }

    @Test
    fun eggMovesRoundTrip() = withProject { project ->
        val table = EggMoves.load(project).ok()
        table.assertNarcRoundTrips(project)
        assertEquals(1, table.records.size)
        val eggs = table.records.single()
        assertEquals(198, eggs.groups.size)
        assertEquals(listOf(113, 130, 219, 204, 80, 345, 320, 174, 275, 267, 133), eggs.groups.first().moves.take(11))
        assertTrue(!eggs.overLimit)
        val first = eggs.groups.first()
        assertEquals(eggs, eggs.withMoves(first.species, first.moves))
        assertEquals(eggs.groups.size - 1, eggs.withMoves(first.species, emptyList()).groups.size)
    }

    @Test
    fun tmHmTableMatchesTheGameAndRoundTrips() = withProject { project ->
        val table = TmHmTable.load(project).ok()
        assertEquals(100, table.moves.size)
        val moves = project.names!!.moves
        assertEquals("Focus Punch", moves[table.moves[0]], "TM01")
        assertEquals("Cut", moves[table.moves[92]], "HM01")
        val plain = project.readArm9().ok()
        assertContentEquals(plain, table.applyTo(plain, HgssEnglishLayout), "unchanged table must not touch the ARM9")
        TmHmTable.save(project, table.with(0, 1)).ok()
        assertEquals(1, TmHmTable.load(project).ok().moves[0])
        assertTrue(project.editedArm9 != null)
    }

    @Test
    fun moveAndItemCsvRoundTripThroughTheRom() = withProject { project ->
        val moves = MoveData.load(project).ok().records
        val moveNames = project.names!!.moves
        val moveCsv = MoveData.CSV.export(moves) { moveNames.getOrElse(it) { "" } }
        assertEquals(moves, MoveData.CSV.import(moveCsv, moves).ok())
        val items = ItemData.load(project).ok().records
        val itemNames = project.names!!.items
        val itemCsv = ItemData.CSV.export(items) { itemNames.getOrElse(it) { "" } }
        assertEquals(items, ItemData.CSV.import(itemCsv, items).ok())
    }

    @Test
    fun trainerClassGendersMatchTheGame() = withProject { project ->
        val table = TrainerClassGenders.load(project).ok()
        val names = project.names!!.trainerClasses
        assertEquals(128, table.genders.size)
        assertEquals(listOf("Youngster" to 0, "Lass" to 1), listOf(2, 3).map { names[it] to table.genders[it] })
        val plain = project.readArm9().ok()
        assertContentEquals(plain, table.applyTo(plain, HgssEnglishLayout))
        TrainerClassGenders.save(project, table.with(2, 1)).ok()
        assertEquals(1, TrainerClassGenders.load(project).ok().genders[2])
    }

    @Test
    fun flyTableMatchesTheGameAndSavesBack() = withProject { project ->
        val table = FlyTable.load(project).ok()
        val loc = project.names!!.locations
        val headers = (MapHeaderTable.load(project) as FoxResult.Ok).value
        val flyTo = table.entries.map { loc[headers[it.flyHeader].locationName] }
        assertEquals(30, table.entries.size)
        assertEquals(listOf("New Bark Town", "Cherrygrove City", "Violet City"), flyTo.take(3))
        assertEquals(695 to 397, table.entries[0].let { it.flyX to it.flyY })
        assertEquals(24, table.entries.count { it.isFlyPoint && it.flyHeader == it.unlockHeader && it.flyX == it.unlockX }, "most towns unlock where Fly lands")
        assertTrue(table.entries.all { it.flyHeader < headers.size && it.blackoutHeader < headers.size && it.unlockHeader < headers.size })
        val plain = project.readArm9().ok()
        assertContentEquals(plain, table.applyTo(plain, HgssEnglishLayout), "an unedited table writes back the same ARM9")

        FlyTable.save(project, table.with(0, table.entries[0].copy(flyX = 700, isFlyPoint = false))).ok()
        assertEquals(700 to false, FlyTable.load(project).ok().entries[0].let { it.flyX to it.isFlyPoint })
        project.revertAll()
    }

    @Test
    fun hiddenItemsMatchTheGameAndSaveBack() = withProject { project ->
        val table = HiddenItems.load(project).ok()
        val items = project.names!!.items
        assertEquals(231, table.entries.size)
        assertEquals(231, table.capacity, "the vanilla table is full")
        assertEquals(listOf("Potion" to 0, "Nugget" to 1, "Nugget" to 225), table.entries.take(3).map { items[it.item] to it.index })
        assertEquals(8000, table.entries[0].script)
        assertEquals(231, table.entries.map { it.index }.toSet().size, "every spot has its own index")
        assertTrue(table.entries.all { it.quantity >= 1 && it.unknown3 == 0 && it.unknown4 == 0 })
        val plain = project.readArm9().ok()
        assertContentEquals(plain, table.applyTo(plain, HgssEnglishLayout), "an unedited table writes back the same ARM9")

        HiddenItems.save(project, table.with(0, table.entries[0].copy(item = 3, quantity = 5))).ok()
        assertEquals(3 to 5, HiddenItems.load(project).ok().entries[0].let { it.item to it.quantity })
        HiddenItems.save(project, HiddenItems.load(project).ok().removed(230)).ok()
        val shorter = HiddenItems.load(project).ok()
        assertEquals(230, shorter.entries.size)
        val after = project.readArm9().ok()
        val slot = 0xFA558 + 230 * 8
        assertTrue((0 until 8).all { after[slot + it] == 0.toByte() }, "the dropped slot is cleared")
        project.revertAll()
    }

    @Test
    fun startersMatchTheGameFollowEditsAndRevertCleanly() = withProject { project ->
        assertEquals(Starters.VANILLA, Starters.load(project).ok())
        val names = project.names!!
        val before = project.read("a/0/1/2")!!

        val report = Starters.change(project, Starters(listOf(1, 4, 7), heldItem = 17, level = 12)).ok()
        assertEquals(Starters(listOf(1, 4, 7), 17, 12), Starters.load(project).ok())
        assertEquals(7, report.rivalScriptsPatched, "all seven rival scripts follow")
        assertTrue(report.textPatched && report.chooserPatched)

        val scripts = Narc.parse(project.read("a/0/1/2")!!).ok().files
        for (id in HgssEnglishLayout.rivalScriptFiles) {
            val d = scripts[id]
            val at = (0..d.size - 13).first { i -> d[i] == 0xCE.toByte() && d[i + 1] == 0.toByte() && d[i + 2] == 0x0C.toByte() && d[i + 3] == 0x80.toByte() && d[i + 8] == 1.toByte() }
            assertEquals(4, d[at + 17 + (d[at + 13].toInt() and 0xFF) + 4].toInt(), "script $id compares the second branch with the new second species")
        }
        val text = TextArchive.load(project).ok().records[190]
        assertTrue(text.entries[1].text().contains(names.species[1]), text.entries[1].text())
        assertTrue(text.entries[2].text().contains(names.species[4]) && text.entries[2].text().contains("Fire-type"))
        assertTrue(text.entries[6].text().contains(names.species[7]) && text.entries[6].text().contains("Water-type"))
        assertTrue(!text.entries[1].text().contains("CHIKORITA"))

        Starters.change(project, Starters.VANILLA).ok()
        assertEquals(Starters.VANILLA, Starters.load(project).ok())
        assertContentEquals(before, project.read("a/0/1/2")!!, "the scripts are back to the original bytes")
        assertTrue(!project.isDirty, "changing the starters back leaves nothing edited: ${project.editedPaths} ${project.editedOverlays} ${project.editedArm9 != null}")

        assertTrue(Starters.change(project, Starters(listOf(0, 4, 7), 0, 5)) is FoxResult.Err)
        assertTrue(Starters.change(project, Starters(listOf(1, 4, 7), 300, 5)) is FoxResult.Err)
        assertTrue(!project.isDirty, "a refused change writes nothing")
    }

    @Test
    fun safariZoneRoundTripsAndEditsSaveBack() = withProject { project ->
        val files = NarcRecords.load(project, SafariZoneFile.SPEC).ok()
        println("SAFARI files ${files.records.size} " + files.records.map { f -> f.groups.map { it.objectSlots } + (if (f.stub) "stub" else "") })
        assertEquals(SafariZoneFile.NAMES.size, files.records.size, "one file per kind of area")
        files.assertNarcRoundTrips(project)
        val speciesCount = project.names!!.species.size
        for (f in files.records.filter { !it.stub }) {
            for (g in f.groups) {
                val all = g.morning + g.day + g.night + g.morningObject + g.dayObject + g.nightObject
                assertTrue(all.all { it.species < speciesCount }, "real species")
                assertTrue(g.required.all { it.type < SafariZoneFile.OBJECT_TYPES.size } && g.optional.all { it.type < SafariZoneFile.OBJECT_TYPES.size })
            }
        }
        val edited = files.records[0].let { it.withGroup(0, it.groups[0].withBase(1, 2, SafariEncounter(16, 9))) }
        files.with(0, edited).save(project).ok()
        assertEquals(edited, NarcRecords.load(project, SafariZoneFile.SPEC).ok().records[0])
        assertEquals(edited, SafariZoneFile.parse(edited.toBytes()).ok())
        project.revertAll()
        assertTrue(!project.isDirty)
    }

    @Test
    fun headbuttRoundTripsAndEditsSaveBack() = withProject { project ->
        val files = NarcRecords.load(project, HeadbuttFile.SPEC).ok()
        assertEquals(MapHeaderTable.load(project).ok().size, files.records.size, "one file per map header")
        assertContentEquals(project.read("a/2/5/2")!!, files.toNarc().toBytes(), "an unedited NARC writes back the same bytes")
        val withTrees = files.records.indices.filter { files.records[it].hasTrees }
        assertTrue(withTrees.isNotEmpty() && withTrees.size < files.records.size)
        val speciesCount = project.names!!.species.size
        for (i in withTrees) {
            val f = files.records[i]
            assertTrue((f.normal + f.special).all { it.species < speciesCount && it.minLevel <= it.maxLevel }, "header $i holds real species and a level range")
            assertTrue((f.normalGroups + f.specialGroups).all { g -> g.trees.any { !it.isUnused } }, "header $i has no empty group")
        }
        val edited = files.records[withTrees.first()].withNormal(0, HeadbuttEncounter(16, 3, 7))
            .let { it.copy(normalGroups = it.normalGroups.mapIndexed { n, g -> if (n == 0) g.with(0, HeadbuttTree(40, 41)) else g }) }
        files.with(withTrees.first(), edited).save(project).ok()
        assertEquals(edited, NarcRecords.load(project, HeadbuttFile.SPEC).ok().records[withTrees.first()])
        assertEquals(edited, HeadbuttFile.parse(edited.toBytes()).ok())
        project.revertAll()
        assertTrue(!project.isDirty)
    }

    @Test
    fun battleDisplayRoundTripsAndEditsSaveBack() = withProject { project ->
        val rawOffsets = project.read(project.layout.battleDisplay)!!
        val rawHeights = project.read(project.layout.pokemonHeights)!!
        val table = BattleDisplayTable.load(project).ok()
        assertEquals(494, table.count, "one record per species, egg slot included")
        table.save(project).ok()
        assertTrue(!project.isDirty, "an unedited table writes back the same bytes")
        assertContentEquals(rawOffsets, project.read(project.layout.battleDisplay)!!)
        assertContentEquals(rawHeights, project.read(project.layout.pokemonHeights)!!)
        val all = List(table.count) { table.get(it) }
        println("battle display: y=${all.minOf { it.spriteY }}..${all.maxOf { it.spriteY }} shadowX=${all.minOf { it.shadowX }}..${all.maxOf { it.shadowX }} size=${all.map { it.shadowSize }.toSet()} movement=${all.map { it.movement }.toSet()}")
        println("battle display: bulbasaur=${all[1]} pikachu=${all[25]} mew=${all[151]}")
        assertTrue(all.drop(1).all { d -> d.heights.any { it != null } }, "every real species has a sprite height")

        val edited = all[25].copy(spriteY = -5, shadowX = 3, shadowSize = 2, heights = all[25].heights.map { it?.let { _ -> 77 } })
        val changed = table.with(25, edited)
        changed.save(project).ok()
        val reloaded = BattleDisplayTable.load(project).ok()
        assertEquals(edited, reloaded.get(25))
        assertEquals(all[24], reloaded.get(24), "the neighbours are untouched")
        assertEquals(all[26], reloaded.get(26))
        project.revertAll()
        assertTrue(!project.isDirty)
    }

    @Test
    fun growthRatesRoundTripAndMatchTheGame() = withProject { project ->
        val table = NarcRecords.load(project, GrowthCurve.SPEC).ok()
        table.assertNarcRoundTrips(project)
        assertEquals(8, table.records.size)
        for (curve in table.records) {
            assertEquals(listOf(0, 0), curve.exp.take(2), "no experience is needed at levels 0 and 1")
            assertEquals(emptyList(), curve.problems())
        }
        val (mediumFast, erratic, fluctuating, mediumSlow, fast) = table.records
        val slow = table.records[5]
        assertEquals(1_000_000, mediumFast.exp[100])
        assertEquals(125_000, mediumFast.exp[50], "the guide's example")
        assertEquals(600_000, erratic.exp[100])
        assertEquals(1_640_000, fluctuating.exp[100])
        assertEquals(1_059_860, mediumSlow.exp[100])
        assertEquals(800_000, fast.exp[100])
        assertEquals(1_250_000, slow.exp[100])
        assertEquals(mediumFast, table.records[6], "unused rate 1 equals Medium Fast")
        assertEquals(mediumFast, table.records[7], "unused rate 2 equals Medium Fast")

        val shifted = mediumFast.withLevel(10, mediumFast.exp[10] + 50)
        assertEquals(List(91) { mediumFast.exp[it + 10] + 50 }, shifted.exp.drop(10), "later levels move together")
        assertEquals(mediumFast.exp.take(10), shifted.exp.take(10))
        val alone = mediumFast.withLevel(10, mediumFast.exp[10] + 1000, shiftLater = false)
        assertEquals(mediumFast.exp[11], alone.exp[11], "only the one level moved")
        assertEquals(listOf(11), alone.problems(), "level 11 now needs less than level 10")
        table.with(0, shifted).save(project).ok()
        assertEquals(shifted, NarcRecords.load(project, GrowthCurve.SPEC).ok().records[0])
        project.revertAll()
        assertTrue(!project.isDirty)
    }

    @Test
    fun tmHmBulkEditsKeepOtherBitsAndSaveBack() = withProject { project ->
        val personal = PersonalTable.load(project).ok()
        val evolutions = EvolutionData.load(project).ok().records
        val families = TmHmBulk.families(evolutions)
        val familyOf = { species: Int -> families.first { species in it } }
        assertEquals(listOf(1, 2, 3), familyOf(1), "Bulbasaur, Ivysaur, Venusaur")
        assertEquals(listOf(133, 134, 135, 136, 196, 197, 470, 471), familyOf(133), "Eevee and its evolutions")
        assertEquals(listOf(132), familyOf(132), "Ditto is alone")

        // The first machine: teach it to the Bulbasaur family only, then undo it.
        val before = TmHmBulk.learners(personal, 0)
        val taught = TmHmBulk.set(personal, 0, familyOf(1), learns = true)
        assertTrue(familyOf(1).all { it in TmHmBulk.learners(taught, 0) })
        assertEquals((before + familyOf(1)).toSet(), TmHmBulk.learners(taught, 0).toSet())
        val untouched = (1 until personal.records.size).filter { it !in familyOf(1) }
        assertTrue(untouched.all { taught.records[it] == personal.records[it] }, "other species are not touched")
        assertTrue(TmHmBulk.set(taught, 0, familyOf(1).filter { it !in before }, learns = false).records == personal.records, "undoing restores every byte")

        val copied = TmHmBulk.copy(personal, from = 25, to = familyOf(133))
        assertTrue(familyOf(133).all { s -> (0 until 100).all { copied.records[s].learnsTmHm(it) == personal.records[25].learnsTmHm(it) } })
        assertEquals(personal.records[133].copy(tmHmWords = copied.records[133].tmHmWords).toBytes().toList(), copied.records[133].toBytes().toList(), "only the machine bits change")
        taught.save(project).ok()
        assertEquals(taught.records, PersonalTable.load(project).ok().records)
        project.revertAll()
        assertTrue(!project.isDirty)
    }

    @Test
    fun tmHmCsvCarriesOnlyTheMachinesOverTheRealRecords() = withProject { project ->
        val records = PersonalTable.load(project).ok().records
        val csv = PersonalData.MACHINES_CSV.export(records) { "" }
        assertEquals(2 + TmHmBulk.MACHINES, csv.lines().first().split(',').size, "id, name and one column per machine")
        assertEquals(records, PersonalData.MACHINES_CSV.import(csv, records).ok())

        // The file of today over records whose machines are all cleared and one stat changed: the machines come back, the stat stays.
        val cleared = records.map { r -> (0 until TmHmBulk.MACHINES).fold(r.copy(baseHp = 7)) { acc, m -> acc.withTmHm(m, false) } }
        assertEquals(records.map { it.copy(baseHp = 7) }, PersonalData.MACHINES_CSV.import(csv, cleared).ok())
        assertTrue(PersonalData.MACHINES_CSV.import("id,hp\r\n1,5\r\n", records) is FoxResult.Err, "a stat column is not part of this file")
    }

    @Test
    fun trainerFlagBulkEditsOnlyTheFlagAndSavesBack() = withProject { project ->
        val table = TrainerTable.load(project).ok()
        val doubles = TrainerFlagBulk.withFlagSet(table, TrainerFlagBulk.DOUBLE_BATTLE)
        println("trainers=${table.trainers.size} doubles=${doubles.size} basic=${TrainerFlagBulk.withFlagSet(table, 0).size} expert=${TrainerFlagBulk.withFlagSet(table, 2).size} aiBits=${table.trainers.fold(0L) { a, t -> a or t.header.aiFlags }.toString(2)}")
        assertTrue(doubles.isNotEmpty() && doubles.size < table.trainers.size)
        assertTrue(table.trainers.all { it.header.doubleBattle == 0L || it.header.doubleBattle == 2L }, "the game stores 0 or 2")

        val first = (1 until table.trainers.size).first { table.trainers[it].header.doubleBattle == 0L && !TrainerFlagBulk.has(table.trainers[it], 5) }
        val others = table.trainers.indices.filter { it != first }
        val on = TrainerFlagBulk.set(table, TrainerFlagBulk.DOUBLE_BATTLE, listOf(first), true)
        assertEquals(2L, on.trainers[first].header.doubleBattle)
        assertEquals(table.trainers[first].copy(header = table.trainers[first].header.copy(doubleBattle = 2L)), on.trainers[first], "only the flag changed")
        assertTrue(others.all { on.trainers[it] === table.trainers[it] }, "other trainers are not touched")

        val bit = TrainerFlagBulk.set(table, 5, listOf(first), true)
        assertEquals(table.trainers[first].header.aiFlags or 32L, bit.trainers[first].header.aiFlags, "one AI bit, the others stay")
        assertEquals(table.trainers, TrainerFlagBulk.set(bit, 5, listOf(first), false).trainers, "clearing it restores the trainer")
        val classes = TrainerFlagBulk.byClass(table)
        assertEquals(table.trainers.size, classes.values.sumOf { it.size })

        on.save(project).ok()
        assertEquals(on.trainers, TrainerTable.load(project).ok().trainers)
        project.revertAll()
        assertTrue(!project.isDirty)
    }

    @Test
    fun battleTowerRoundTripsAndEditsSaveBack() = withProject { project ->
        val trainers = NarcRecords.load(project, BattleTowerTrainer.SPEC).ok()
        val sets = NarcRecords.load(project, BattleTowerSet.SPEC).ok()
        trainers.assertNarcRoundTrips(project)
        sets.assertNarcRoundTrips(project)
        val names = project.names!!
        println("battle tower: trainers=${trainers.records.size} sets=${sets.records.size} names=${names.battleTowerNames.size} messages=${names.battleTowerMessages.size} firstName=${names.battleTowerNames.take(3)} setSpecies=${sets.records.take(3)}")
        assertEquals(315, trainers.records.size)
        assertEquals(951, sets.records.size)
        assertTrue(trainers.records.all { t -> t.trainerClass < names.trainerClasses.size && t.setIds.all { it < sets.records.size } }, "every set number exists")
        assertTrue(sets.records.drop(1).all { s -> s.species in 1 until names.species.size && s.nature < 25 && s.moves.all { it < names.moves.size } && s.evFlags < 64 })
        assertEquals(trainers.records.size, names.battleTowerNames.size, "one name per trainer file")
        assertEquals(trainers.records.size * 3, names.battleTowerMessages.size, "three messages per trainer")

        val trainer = trainers.records[5]
        val editedTrainer = trainer.addSet(7).withSet(0, 9).removeSet(1)
        val editedSet = sets.records[1].withMove(2, 33).withEv(3, !sets.records[1].hasEv(3)).copy(nature = 3)
        trainers.with(5, editedTrainer).save(project).ok()
        sets.with(1, editedSet).save(project).ok()
        assertEquals(editedTrainer, NarcRecords.load(project, BattleTowerTrainer.SPEC).ok().records[5])
        assertEquals(editedSet, NarcRecords.load(project, BattleTowerSet.SPEC).ok().records[1])
        assertEquals(BattleTowerTrainer.sizeFor(editedTrainer.setIds.size), editedTrainer.toBytes().size, "the file grows and shrinks with the list")
        project.revertAll()
        assertTrue(!project.isDirty)
    }

    @Test
    fun martsRoundTripAndMatchTheDecomp() = withProject { project ->
        val arm9 = (project.readArm9() as FoxResult.Ok).value
        val marts = Marts.load(project).ok()
        assertContentEquals(arm9, marts.applyTo(arm9, null).first, "an unedited table writes back the same bytes")
        assertEquals(MartGrowth.NEEDS_EXPANSION, marts.growth, "no synthetic overlay before the ARM9 expansion")
        assertEquals(Marts.VANILLA_CAPACITY, marts.specials.map { it.size }, "the capacities are the retail list sizes")
        val items = project.names!!.items
        fun names(mart: Int) = marts.specials[mart].map { items[it] }
        assertEquals(30, marts.specials.size)
        assertEquals(listOf("Air Mail", "Heal Ball"), names(0), "the decomp's _020FBA54")
        assertEquals(listOf("Potion", "Super Potion", "Hyper Potion", "Max Potion", "Revive", "Antidote", "Parlyz Heal", "Burn Heal", "Ice Heal", "Awakening", "Full Heal"), names(3))
        assertEquals(listOf("TinyMushroom", "Poké Ball", "Potion"), names(28))
        assertEquals(19, marts.badge.size)
        assertEquals(listOf("Poké Ball", "Potion", "Antidote", "Parlyz Heal"), Marts.badgeItems(marts.badge, 0).map { items[it] }, "no badges: tier 1")
        assertEquals(19, Marts.badgeItems(marts.badge, 8).size, "eight badges: everything")
        assertEquals(listOf(1, 2, 2, 3, 3, 4, 4, 5, 6, 6), (0..9).map { Marts.tierFor(it) })

        val potion = items.indexOf("Potion")
        val ball = items.indexOf("Poké Ball")
        val edited = marts.withItem(0, 1, ball).withRemoved(3, 0).withBadge(0, BadgeMartEntry(potion, 6))
        assertEquals(listOf(items.indexOf("Air Mail"), ball), edited.specials[0])
        assertEquals(10, edited.specials[3].size)
        assertTrue(edited.canAdd(3) && !edited.canAdd(0), "a shorter list can take an item back, a full one cannot before the expansion")
        assertEquals(edited, edited.withAdded(0, potion), "a full list takes nothing")
        val added = edited.withAdded(3, potion)
        assertEquals(marts.specials[3].drop(1) + potion, added.specials[3])

        val written = added.applyTo(arm9, null).first
        val changed = arm9.indices.filter { arm9[it] != written[it] }
        assertTrue(changed.isNotEmpty() && changed.all { it in 0xFBA54..0xFBC80 || it in HgssEnglishLayout.badgeMart until HgssEnglishLayout.badgeMart + 4 * 19 }, "only the mart bytes change")
        added.save(project).ok()
        assertEquals(added.specials, Marts.load(project).ok().specials)
        assertEquals(added.badge, Marts.load(project).ok().badge)
        project.revertAll()
        assertTrue(!project.isDirty)
    }

    @Test
    fun martsGrowIntoTheSyntheticOverlayAndShrinkBack() = withProject { project ->
        val potion = project.names!!.items.indexOf("Potion")
        val tooLong = Marts.load(project).ok().withAdded(0, potion)
        assertEquals(Marts.load(project).ok(), tooLong, "no room before the expansion")
        DsprePatches.arm9Expansion.apply(project).ok()
        val base = Marts.load(project).ok()
        assertEquals(MartGrowth.AVAILABLE, base.growth)
        val beforeArm9 = (project.readArm9() as FoxResult.Ok).value
        val beforeSynth = (PatchTarget.SyntheticOverlay.read(project) as FoxResult.Ok).value
        assertContentEquals(beforeArm9, base.applyTo(beforeArm9, beforeSynth).first)
        assertContentEquals(beforeSynth, base.applyTo(beforeArm9, beforeSynth).second, "nothing moved, so the overlay is as it was")

        var grown = base
        repeat(6) { grown = grown.withAdded(0, potion + it) }
        grown = grown.withAdded(28, potion)
        assertEquals(8, grown.specials[0].size)
        assertTrue(grown.isMoved(0) && grown.isMoved(28) && !grown.isMoved(1))
        assertEquals(2 * (8 + 1) + 2 * (4 + 1), grown.areaBytes)
        grown.save(project).ok()
        val loaded = Marts.load(project).ok()
        assertEquals(grown.specials, loaded.specials, "the moved lists read back through the repointed table")
        assertEquals(MartGrowth.AVAILABLE, loaded.growth)
        val arm9 = (project.readArm9() as FoxResult.Ok).value
        assertEquals(HgssEnglishLayout.syntheticOverlayAddress + HgssEnglishLayout.martArea, arm9.u32(HgssEnglishLayout.specialMartPointers).toInt(), "mart 0 now points into the synthetic overlay")
        assertEquals(HgssEnglishLayout.arm9Base + Marts.VANILLA_ADDRESSES[1], arm9.u32(HgssEnglishLayout.specialMartPointers + 4).toInt(), "an untouched mart keeps its pointer")

        // Cut them back to their old size: the pointers return to the ARM9 and the mart area is empty again.
        var shrunk = loaded
        repeat(6) { shrunk = shrunk.withRemoved(0, shrunk.specials[0].lastIndex) }
        shrunk = shrunk.withRemoved(28, shrunk.specials[28].lastIndex)
        shrunk.save(project).ok()
        assertContentEquals(beforeArm9, (project.readArm9() as FoxResult.Ok).value, "the ARM9 is as it was")
        assertContentEquals(beforeSynth, (PatchTarget.SyntheticOverlay.read(project) as FoxResult.Ok).value, "the overlay is as it was")
        project.revertAll()
        assertTrue(!project.isDirty)
    }

    @Test
    fun typeChartRoundTripsAndMatchesTheGame() = withProject { project ->
        val overlay = (project.readOverlay(HgssEnglishLayout.typeChartOverlay) as FoxResult.Ok).value
        val chart = TypeChart.load(project).ok()
        assertContentEquals(overlay, chart.applyTo(overlay), "an unedited table writes back the same bytes")
        println("type chart: main=${chart.main.size} foresight=${chart.foresight.size} slots=${chart.slotsUsed}")
        assertEquals(108, chart.main.size)
        assertEquals(listOf(TypeEntry(0, 7, 0), TypeEntry(1, 7, 0)), chart.foresight, "Normal and Fighting against Ghost")
        assertEquals(HgssEnglishLayout.typeChartSlots, chart.slotsUsed, "the table is full")
        val types = project.names!!.types
        fun type(name: String) = types.indexOfFirst { it.equals(name, ignoreCase = true) }.also { assertTrue(it >= 0, "no type $name in $types") }
        assertEquals(listOf(0, 1, 2, 3, 4, 5, 6, 7, 8, 10, 11, 12, 13, 14, 15, 16, 17), listOf("Normal", "Fighting", "Flying", "Poison", "Ground", "Rock", "Bug", "Ghost", "Steel", "Fire", "Water", "Grass", "Electric", "Psychic", "Ice", "Dragon", "Dark").map { type(it) }, "the type numbers of the decomp")
        assertEquals(20, chart.multiplier(type("Fire"), type("Grass")))
        assertEquals(5, chart.multiplier(type("Fire"), type("Water")))
        assertEquals(0, chart.multiplier(type("Electric"), type("Ground")))
        assertEquals(0, chart.multiplier(type("Normal"), type("Ghost")))
        assertEquals(10, chart.multiplier(type("Normal"), type("Fire")))
        assertTrue(chart.isForesightPart(type("Fighting"), type("Ghost")))
        assertTrue((chart.main + chart.foresight).all { it.multiplier in listOf(0, 5, 20) }, "only the three non-neutral multipliers")

        // The table is full: a new pair has no room, but freeing one makes room.
        val fire = type("Fire"); val fighting = type("Fighting"); val grass = type("Grass")
        assertEquals(chart, chart.with(type("Normal"), type("Fire"), 20), "no free slot")
        val freed = chart.with(fire, grass, 10)
        assertEquals(10, freed.multiplier(fire, grass))
        assertEquals(HgssEnglishLayout.typeChartSlots - 1, freed.slotsUsed)
        val moved = freed.with(type("Normal"), type("Fire"), 5).with(fighting, type("Ghost"), 20).with(fighting, type("Ghost"), 0)
        assertEquals(5, moved.multiplier(type("Normal"), type("Fire")))
        val electricImmuneGhost = freed.with(type("Electric"), type("Ghost"), 0)
        assertEquals(0, electricImmuneGhost.multiplier(type("Electric"), type("Ghost")))
        assertTrue(!electricImmuneGhost.isForesightPart(type("Electric"), type("Ghost")), "only Normal and Fighting immunities depend on Foresight")
        assertTrue(moved.isForesightPart(fighting, type("Ghost")), "a Ghost immunity returns to the Foresight part")
        val written = moved.applyTo(overlay)
        val changed = overlay.indices.filter { overlay[it] != written[it] }
        assertTrue(changed.isNotEmpty() && changed.all { it in HgssEnglishLayout.typeChartOffset until HgssEnglishLayout.typeChartOffset + 3 * (HgssEnglishLayout.typeChartSlots + 1) }, "only the table changes")
        moved.save(project).ok()
        assertEquals(moved, TypeChart.load(project).ok())
        project.revertAll()
        assertTrue(!project.isDirty)
    }

    @Test
    fun learnsetBulkEditsAndCsvRoundTripOverTheRealLearnsets() = withProject { project ->
        val table = Learnset.load(project).ok()
        val records = table.records
        val names = project.names!!

        // The CSV of the untouched table reads back as exactly the same learnsets (empty ones stay as they are).
        val csv = LearnsetBulk.export(records, { names.species.getOrElse(it) { "" } }, { names.moves.getOrElse(it) { "" } })
        assertEquals(records, LearnsetBulk.import(csv, records).ok(), "export then import changes nothing")
        assertEquals(records.sumOf { it.entries.size } + 1, csv.trim().lines().size, "one row per move and a header")

        val tackle = 33
        val scratchless = (1..493).filter { s -> records[s].entries.none { it.move == tackle } && records[s].entries.size < Learnset.MAX_ENTRIES }
        val taught = LearnsetBulk.teach(records, scratchless, tackle, 7)
        assertEquals(scratchless.size, taught.changed)
        assertTrue(scratchless.all { s -> taught.records[s].entries.any { it.move == tackle && it.level == 7 } })
        fun sorted(l: Learnset) = l.entries.map { it.level } == l.entries.map { it.level }.sorted()
        assertTrue(scratchless.filter { sorted(records[it]) }.all { sorted(taught.records[it]) }, "a list sorted by level stays sorted")
        assertEquals(records.indices.filter { it !in scratchless }.map { records[it] }, records.indices.filter { it !in scratchless }.map { taught.records[it] }, "other species are untouched")
        assertEquals(0, LearnsetBulk.teach(taught.records, scratchless, tackle, 7).changed, "teaching twice changes nothing")

        val forgotten = LearnsetBulk.forget(taught.records, 1..493, tackle)
        assertTrue(forgotten.records.drop(1).take(493).all { l -> l.entries.none { it.move == tackle } })
        val swapped = LearnsetBulk.replace(records, 1..493, tackle, 1)
        assertTrue(swapped.records.drop(1).take(493).all { l -> l.entries.none { it.move == tackle } })
        val replaced = (1..493).first { s -> records[s].entries.any { it.move == tackle } && records[s].entries.none { it.move == 1 } }
        assertEquals(records[replaced].entries.map { if (it.move == tackle) it.copy(move = 1) else it }, swapped.records[replaced].entries, "same levels, other move")

        assertTrue(LearnsetBulk.import("species,level,move\n1,0,33\n", records) is FoxResult.Err, "level 0 is rejected")
        assertTrue(LearnsetBulk.import("species,level,move\n9999,5,33\n", records) is FoxResult.Err)
        assertTrue(LearnsetBulk.import("species,level\n1,5\n", records) is FoxResult.Err)
        val one = LearnsetBulk.import("species,level,move\n25,5,33\n25,9,45\n", records).ok()
        assertEquals(listOf(LearnsetEntry(33, 5), LearnsetEntry(45, 9)), one[25].entries)
        assertEquals(records[24], one[24])

        taught.records.let { table.withAll(it) }.save(project).ok()
        assertEquals(taught.records, Learnset.load(project).ok().records)
        project.revertAll()
        assertTrue(!project.isDirty)
    }

    @Test
    fun personalDataCsvRoundTripsOverTheRealRecords() = withProject { project ->
        val table = PersonalTable.load(project).ok()
        val names = project.names!!.species
        val csv = PersonalData.CSV.export(table.records) { names.getOrElse(it) { "Form $it" } }
        assertEquals(table.records, PersonalData.CSV.import(csv, table.records).ok(), "export then import changes nothing (the padding and tutor bits stay)")
        val header = csv.lines().first().split(',')
        assertEquals(2 + 29 + 100, header.size, "id, name, 29 fields and 100 machine columns")

        // Edit two cells in the text: Pikachu's HP and the first TM (a bit that is on or off).
        val lines = csv.trimEnd().lines().toMutableList()
        val hp = header.indexOf("hp")
        val tm = header.indexOf("tm01")
        val cells = lines[26].split(',').toMutableList()
        assertEquals("25", cells[0])
        cells[hp] = "99"
        cells[tm] = if (cells[tm] == "1") "0" else "1"
        lines[26] = cells.joinToString(",")
        val edited = PersonalData.CSV.import(lines.joinToString("\r\n"), table.records).ok()
        assertEquals(99, edited[25].baseHp)
        assertEquals(!table.records[25].learnsTmHm(0), edited[25].learnsTmHm(0))
        assertEquals(table.records[25].copy(baseHp = 99).withTmHm(0, !table.records[25].learnsTmHm(0)), edited[25])
        assertEquals(table.records[24], edited[24])
        assertTrue(PersonalData.CSV.import(csv.replaceFirst(",type1", ",nonsense"), table.records) is FoxResult.Err, "an unknown column rejects the file")
        val badType = lines.toMutableList().also { l -> l[26] = l[26].split(',').toMutableList().also { it[header.indexOf("type1")] = "40" }.joinToString(",") }
        assertTrue(PersonalData.CSV.import(badType.joinToString("\r\n"), table.records) is FoxResult.Err, "type 40 is out of range")
        table.withAll(edited).save(project).ok()
        assertEquals(edited, PersonalTable.load(project).ok().records)
        project.revertAll()
        assertTrue(!project.isDirty)
    }

    @Test
    fun evolutionAndEggMoveCsvRoundTripOverTheRealData() = withProject { project ->
        val names = project.names!!
        val evolutions = EvolutionData.load(project).ok().records
        val csv = EvolutionData.CSV.export(evolutions) { names.species.getOrElse(it) { "Form $it" } }
        assertEquals(evolutions, EvolutionData.CSV.import(csv, evolutions).ok(), "export then import changes nothing")
        val header = csv.lines().first().split(',')
        assertEquals(2 + 21, header.size, "id, name and three columns for each of the seven slots")
        val lines = csv.trimEnd().lines().toMutableList()
        val ivysaur = lines[3].split(',').toMutableList() // line 0 is the header, then ids 0, 1, 2
        assertEquals("2", ivysaur[0])
        assertEquals(listOf("32", "3"), listOf(ivysaur[header.indexOf("param1")], ivysaur[header.indexOf("target1")]), "Ivysaur: level 32, Venusaur")
        ivysaur[header.indexOf("param1")] = "30"
        lines[3] = ivysaur.joinToString(",")
        val edited = EvolutionData.CSV.import(lines.joinToString("\r\n"), evolutions).ok()
        assertEquals(evolutions[2].with(0, evolutions[2].slots[0].copy(param = 30)), edited[2])
        assertEquals(evolutions[1], edited[1])
        assertTrue(EvolutionData.CSV.import(csv.replaceFirst("method2", "bogus"), evolutions) is FoxResult.Err)

        val eggs = EggMoves.load(project).ok().records.single()
        val eggCsv = EggMoves.toCsv(eggs, { names.species.getOrElse(it) { "" } }, { names.moves.getOrElse(it) { "" } })
        assertEquals(eggs, EggMoves.fromCsv(eggCsv, eggs).ok(), "export then import changes nothing")
        assertEquals(eggs.groups.sumOf { it.moves.size } + 1, eggCsv.trim().lines().size)
        val withNew = EggMoves.fromCsv("species,move\n999,33\n999,45\n", eggs).ok()
        assertEquals(listOf(33, 45), withNew.movesOf(999))
        assertEquals(eggs.groups + EggMoveGroup(999, listOf(33, 45)), withNew.groups, "the vanilla groups stay and the new species goes last, in species order")
        assertTrue(EggMoves.fromCsv("species,move\n5,9999\n", eggs) is FoxResult.Err, "move out of range")
        assertTrue(EggMoves.fromCsv("species,move\n0,33\n", eggs) is FoxResult.Err, "species 0 is not a species")
        val tooMany = "species,move\n" + (1..17).joinToString("") { "5,$it\n" }
        assertTrue(EggMoves.fromCsv(tooMany, eggs) is FoxResult.Err, "17 egg moves for one species")
    }

    @Test
    fun pickupRoundTripsAndEditsSaveBack() = withProject { project ->
        val overlay = (project.readOverlay(HgssEnglishLayout.pickupOverlay) as FoxResult.Ok).value
        val table = PickupTable.load(project).ok()
        assertContentEquals(overlay, table.applyTo(overlay, HgssEnglishLayout), "an unedited table writes back the same bytes")
        val items = project.names!!.items
        println("pickup: divisor=${table.divisor} weights=${table.weights} common=${table.common.map { items[it] }} rare=${table.rare.map { items[it] }}")
        assertTrue((table.common + table.rare).all { it in 1 until items.size }, "every entry is a real item")
        assertEquals(10, table.divisor)
        assertEquals(listOf(30, 40, 50, 60, 70, 80, 90, 94, 98), table.weights)
        assertEquals(listOf(30, 10, 10, 10, 10, 10, 10, 4, 4), table.commonRolls())
        assertEquals(listOf(1, 1), table.rareRolls())
        assertEquals(0, table.missRolls())

        val edited = table.withCommon(0, 17).withRare(2, 18).copy(divisor = 5).withWeight(0, 20)
        edited.save(project).ok()
        assertEquals(edited, PickupTable.load(project).ok())
        project.revertAll()
        assertTrue(!project.isDirty)
    }

    @Test
    fun bugContestMatchesTheGuideAndSavesBack() = withProject { project ->
        val raw = project.read(project.layout.bugContest)!!
        val table = BugContestTable.load(project).ok()
        assertContentEquals(raw, table.toBytes(), "an unedited table writes back the same bytes")
        val names = project.names!!.species
        fun slot(set: Int, i: Int) = table.sets[set][i].let { listOf(names[it.species], it.minLevel, it.maxLevel, it.rate, it.score) }
        assertEquals(listOf("CATERPIE", 7, 18, 80, 60), slot(0, 0), "the guide's Set 0, slot 0")
        assertEquals(listOf("PINSIR", 13, 14, 0, 100), slot(0, 9))
        assertEquals(listOf(20, 20, 10, 10, 10, 10, 5, 5, 5, 5), BugContestTable.effectiveRates(table.sets[0]))
        for (set in table.sets) {
            assertEquals(listOf(80, 60, 50, 40, 30, 20, 15, 10, 5, 0), set.map { it.rate }, "all four sets share the rates")
            assertEquals(emptyList(), BugContestTable.problems(set))
            assertEquals(100, BugContestTable.effectiveRates(set).sum())
        }

        val edited = table.with(2, 3, table.sets[2][3].copy(rate = 50, species = 13))
        edited.save(project).ok()
        assertEquals(edited, BugContestTable.load(project).ok())
        assertEquals(1, BugContestTable.problems(edited.sets[2]).size, "equal rates hide a slot")
        assertTrue(BugContestTable.problems(edited.sets[2]).first().startsWith("Slot 4"))
        project.revertAll()
        assertTrue(!project.isDirty)
    }

    @Test
    fun rockSmashMatchesTheGuideAndSavesBack() = withProject { project ->
        val sites = NarcRecords.load(project, RockSmashSite.SPEC).ok()
        assertEquals(MapHeaderTable.load(project).ok().size, sites.records.size, "one file per map header")
        assertEquals(mapOf(0 to 538, 1 to 1, 2 to 1), sites.records.groupingBy { it.type }.eachCount())
        assertTrue(sites.records.all { it.odds in 0..100 })
        assertContentEquals(project.read("a/2/5/3")!!, sites.toNarc().toBytes(), "an unedited NARC writes back the same bytes")

        val items = RockSmashItems.load(project).ok()
        val names = project.names!!.items
        fun table(t: Int) = items.tables[t].map { names[it] }
        assertEquals(listOf("Max Ether", "Revive", "Heart Scale", "Red Shard", "Blue Shard", "Green Shard", "Yellow Shard", "Star Piece"), table(RockSmashSite.DEFAULT))
        assertEquals(listOf("Red Shard", "Yellow Shard", "Helix Fossil", "Max Ether", "Blue Shard", "Green Shard", "Old Amber", "Max Revive"), table(RockSmashSite.RUINS_OF_ALPH), "HeartGold's table")
        assertEquals(listOf("Max Ether", "Pearl", "Big Pearl", "Red Shard", "Yellow Shard", "Claw Fossil", "Claw Fossil", "Rare Bone"), table(RockSmashSite.CLIFF_CAVE))
        val plain = project.readOverlay(1).ok()
        assertContentEquals(plain, items.applyTo(plain, HgssEnglishLayout))

        sites.with(5, RockSmashSite(77, RockSmashSite.CLIFF_CAVE)).save(project).ok()
        RockSmashItems.save(project, items.with(RockSmashSite.DEFAULT, 0, 3)).ok()
        assertEquals(RockSmashSite(77, 2), NarcRecords.load(project, RockSmashSite.SPEC).ok().records[5])
        assertEquals(3, RockSmashItems.load(project).ok().tables[0][0])
        assertEquals(setOf(1), project.editedOverlays)
        project.revertAll()
        assertTrue(!project.isDirty)
    }

    @Test
    fun trainerClassPrizesMatchTheGameAndSurviveAnOverlayEdit() = withProject { project ->
        val table = TrainerClassPrizes.load(project).ok()
        assertEquals(129, table.entries.size)
        assertEquals(listOf(4, 40, 15), listOf(2, 32, 24).map { table.multiplierOf(it) }, "Youngster, Rich Boy, Ace Trainer")
        val plain = project.readOverlay(12).ok()
        assertContentEquals(plain, table.applyTo(plain, HgssEnglishLayout))
        TrainerClassPrizes.save(project, table.withEntry(2, 9)).ok()
        assertEquals(9, TrainerClassPrizes.load(project).ok().entries[2].multiplier)
        assertEquals(setOf(12), project.editedOverlays)
    }

    @Test
    fun nameListsFollowMessageEdits() = withProject { project ->
        assertEquals("Great Ball", project.names!!.items[3])
        val table = TextArchive.load(project).ok()
        val renamed = table.records[222].withText(3, "Mega Ball").ok()
        table.with(222, renamed).save(project).ok()
        assertEquals("Mega Ball", project.names!!.items[3], "the lists are rebuilt after the text changed")
        project.revertAll()
        assertEquals("Great Ball", project.names!!.items[3], "and again after a revert")
    }

    @Test
    fun eventFilesRoundTripAndMatchTheGame() = withProject { project ->
        val table = EventFile.load(project).ok()
        table.assertNarcRoundTrips(project)
        val files = table.records
        assertEquals(491, files.size)
        assertEquals(7, files.count { it.isEmpty })
        assertEquals(listOf(1034, 2667, 1317, 195), listOf(files.sumOf { it.spawnables.size }, files.sumOf { it.overworlds.size }, files.sumOf { it.warps.size }, files.sumOf { it.triggers.size }))
        assertTrue(files.all { it.trailing.isEmpty() }, "no bytes after the last record in vanilla")
        assertEquals(10, files.flatMap { it.overworlds }.count { it.isAlias })
    }

    @Test
    fun eventListsExportToCsvAndImportBackToTheSameBytes() = withProject { project ->
        val files = EventFile.load(project).ok().records
        fun <T> check(csv: io.github.legendaryredfox.foxhg.core.data.csv.RecordCsv<T>, of: (EventFile) -> List<T>, with: (EventFile, List<T>) -> EventFile) {
            for (file in files) {
                val list = of(file)
                val back = csv.import(csv.export(list) { "" }, list).ok()
                assertEquals(list, back)
                assertContentEquals(file.toBytes(), with(file, back).toBytes())
            }
        }
        check(OverworldEvent.CSV, { it.overworlds }) { f, l -> f.copy(overworlds = l) }
        check(Warp.CSV, { it.warps }) { f, l -> f.copy(warps = l) }
        check(Trigger.CSV, { it.triggers }) { f, l -> f.copy(triggers = l) }
        check(Spawnable.CSV, { it.spawnables }) { f, l -> f.copy(spawnables = l) }

        // An edited cell changes only that field of that row; a value out of range rejects the file.
        val warps = files.first { it.warps.size > 1 }.warps
        val lines = Warp.CSV.export(warps) { "" }.lines().toMutableList()
        val cells = lines[2].split(",").toMutableList()
        cells[2] = "7" // "x" is the third column after id and name
        lines[2] = cells.joinToString(",")
        val edited = Warp.CSV.import(lines.joinToString("\r\n"), warps).ok()
        assertEquals(warps.mapIndexed { i, w -> if (i == 1) w.copy(x = 7) else w }, edited)
        lines[2] = cells.also { it[2] = "70000" }.joinToString(",")
        assertTrue(Warp.CSV.import(lines.joinToString("\r\n"), warps) is FoxResult.Err)
    }

    @Test
    fun theWholeRomEventExportHasOneRowPerEvent() = withProject { project ->
        val files = EventFile.load(project).ok().records
        for (kind in EventKind.entries) {
            val rows = Csv.parse(EventCsv.export(files, kind) { "file $it" }).ok()
            assertEquals(files.sumOf { it.count(kind) }, rows.size - 1, "rows of $kind")
            assertEquals(listOf("group", "group_name", "index"), rows.first().take(3))
            assertTrue(rows.all { it.size == rows.first().size })
        }
        // The first warp of the first file with warps comes out with its own file number and position.
        val g = files.indexOfFirst { it.warps.isNotEmpty() }
        val warp = files[g].warps.first()
        val row = Csv.parse(EventCsv.export(files, EventKind.WARP) { "file $it" }).ok().first { it[0] == g.toString() }
        assertEquals(listOf(g.toString(), "file $g", "0", warp.x.toString(), warp.y.toString()), row.take(5))
    }

    @Test
    fun scriptFilesRoundTripAndTheirTextToo() = withProject { project ->
        val table = ScriptEntry.load(project).ok()
        table.assertNarcRoundTrips(project)
        val scripts = table.records.filterIsInstance<ScriptEntry.Script>()
        assertEquals(965, table.records.size)
        assertEquals(492, scripts.size, "script files that parse and write back exactly")
        val levels = table.records.filterIsInstance<ScriptEntry.Level>()
        val raw = table.records.filterIsInstance<ScriptEntry.Raw>()
        assertEquals(468, levels.size, "every level script parses and writes back exactly")
        assertEquals(5, raw.size, "3 empty files and 2 odd script files stay raw bytes")
        for (s in scripts) {
            val back = ScriptText.parse(ScriptText.toText(s.file)).ok()
            assertEquals(s.file, back, "text form of a script file must read back to the same file")
        }
        val notes = ScriptText.Messages { "A message" }
        var annotated = 0
        for (s in scripts) {
            val text = ScriptText.toText(s.file, notes)
            if (text.contains("; FLAG_") || text.contains("; VAR_") || text.contains("; \"A message\"")) annotated++
            assertEquals(s.file, ScriptText.parse(text).ok(), "notes do not change what the text means")
        }
        assertTrue(annotated > 300, "most script files carry flags, variables or messages that get a note, got $annotated")
    }

    @Test
    fun mapFilesRoundTripAndMatchTheGame() = withProject { project ->
        val table = MapFile.load(project).ok()
        table.assertNarcRoundTrips(project)
        val maps = table.records
        assertEquals(676, maps.size)
        assertEquals(2859, maps.sumOf { it.buildings.size })
        assertTrue(maps.all { m -> m.buildings.all { it.scaleX == 0x1000L && it.scaleY == 0x1000L && it.scaleZ == 0x1000L } }, "building scales are 1 in vanilla")
        assertEquals("Tall grass", TileTypes.info(2).label)
        assertTrue(TileTypes.info(16).surfable && TileTypes.info(2).encounters)
        val edited = maps[3].withTile(5, 7, type = 2, collision = 0x80)
        assertEquals(listOf(2, 0x80), listOf(edited.type(5, 7), edited.collision(5, 7)))
        assertEquals(maps[3].collision(7, 5), edited.collision(7, 5), "only the (5, 7) tile changed")
        assertContentEquals(MapFile.parse(edited.toBytes()).ok().toBytes(), edited.toBytes())
    }

    @Test
    fun mapPermissionsAreRowMajorAndEveryUsedMapHasAUsage() = withProject { project ->
        val maps = MapFile.load(project).ok().records
        val usages = MapUsages(project)
        val events = EventFile.load(project).ok().records
        val shown = usages.headers.indices.count { h -> usages.mapOf(h)?.let { m -> usages.of(m).any { it.header == h } } == true }
        assertTrue(shown in 500..540, "most map headers show a map (519 in this ROM), $shown do")
        var npcs = 0
        var walkable = 0
        maps.indices.forEach { map ->
            for (u in usages.of(map)) {
                val ev = events.getOrNull(usages.headers[u.header].eventFile) ?: continue
                for (o in ev.overworlds.filter { !it.isAlias && it.x / 32 == u.x && it.y / 32 == u.y }) {
                    npcs++
                    if (!Collision.isBlocked(maps[map].collision(o.x % 32, o.y % 32))) walkable++
                }
            }
        }
        assertTrue(npcs > 1000, "many NPCs sit on a map cell we can find, found $npcs")
        assertTrue(walkable * 100 / npcs >= 90, "NPCs stand on walkable tiles: $walkable of $npcs (row-major axes)")
    }

    @Test
    fun iconsDecodeToRealPictures() = withProject { project ->
        val icons = Icons(project)
        val bulbasaur = icons.pokemon(1)!!
        assertEquals(listOf(32, 32), listOf(bulbasaur.width, bulbasaur.height))
        assertTrue(bulbasaur.opaqueColors >= 4, "an icon has several colours, got ${bulbasaur.opaqueColors}")
        assertTrue(bulbasaur != icons.pokemon(4)!!, "different species have different icons")
        val pokeBall = icons.item(4)!!
        assertEquals(listOf(32, 32), listOf(pokeBall.width, pokeBall.height))
        assertTrue(pokeBall.opaqueColors >= 3)
        assertTrue((1..493).all { icons.pokemon(it) != null }, "every species has an icon")
        assertTrue((1..536).count { icons.item(it) != null } > 500, "nearly every item has an icon")
        // A Poké Ball is red above and white below.
        fun count(rows: IntRange, test: (Int) -> Boolean) = rows.sumOf { y -> (0 until 32).count { x -> pokeBall.argb[y * 32 + x].let { it ushr 24 != 0 && test(it) } } }
        assertTrue(count(4..14) { (it shr 16 and 0xFF) > (it and 0xFF) + 60 } > 20, "the upper half has red")
        assertTrue(count(17..28) { (it and 0xFF) > 150 && (it shr 16 and 0xFF) > 150 && (it shr 8 and 0xFF) > 150 } > 20, "the lower half has white")
    }

    @Test
    fun overworldSpritesDecodeFromTheSpriteTable() = withProject { project ->
        val table = (OverworldSprites.load(project) as FoxResult.Ok).value
        assertEquals(901, table.entries.size)
        assertEquals(0, table.entries[1]!!.spriteFile)
        val icons = Icons(project)
        val boy = icons.overworld(1, 1)!!
        assertEquals(listOf(32, 32), listOf(boy.width, boy.height))
        assertTrue(boy.opaqueColors >= 5, "a character has several colours, got ${boy.opaqueColors}")
        assertTrue(boy != icons.overworld(1, 0)!! && boy != icons.overworld(1, 2)!!, "facings differ")
        assertEquals(null, icons.overworld(60000, 1))
        val missing = table.entries.keys.filter { icons.overworld(it, 1) == null }
        assertTrue(missing.size < 20, "nearly every sprite entry decodes, ${missing.size} do not: ${missing.take(10)}")
        // Every sprite file the table names exists.
        val files = (Narc.parse(project.read(HgssEnglishLayout.overworldSprites)!!) as FoxResult.Ok).value.files.size
        assertTrue(table.entries.values.all { it.spriteFile < files })
    }

    @Test
    fun mapScenesRenderTheTerrainAndBuildings() = withProject { project ->
        val scenes = MapScenes(project)
        val usages = MapUsages(project)
        val maps = MapFile.load(project).ok().records
        val used = maps.indices.filter { usages.of(it).isNotEmpty() }
        val pictures = used.associateWith { scenes.render(it, 4) }
        val missing = pictures.filterValues { it == null }.keys
        assertTrue(missing.size < used.size / 20, "nearly every used map renders, ${missing.size} of ${used.size} do not: ${missing.take(10)}")
        val covered = pictures.values.filterNotNull().map { img -> img.argb.count { it ushr 24 != 0 } * 100 / img.argb.size }
        assertTrue(covered.count { it >= 50 } > covered.size / 2, "most maps are mostly covered by terrain: ${covered.sorted().take(5)}...")
        val first = pictures[0]!!
        assertEquals(listOf(128, 128), listOf(first.width, first.height))
        assertTrue(first.opaqueColors > 30, "New Bark Town has many colours, got ${first.opaqueColors}")
        System.getenv("FOXHG_DUMP_DIR")?.let { dir ->
            for (m in listOf(0, 1, 4, 100, 200, 300)) {
                val img = scenes.render(m, 8) ?: continue
                val out = java.awt.image.BufferedImage(img.width, img.height, java.awt.image.BufferedImage.TYPE_INT_ARGB)
                out.setRGB(0, 0, img.width, img.height, img.argb, 0, img.width)
                javax.imageio.ImageIO.write(out, "png", java.io.File(dir, "map$m.png"))
            }
        }
    }

    @Test
    fun aMapPictureShowsAnEditOnlyAfterRefresh() = withProject { project ->
        val scenes = MapScenes(project)
        val before = scenes.render(0, 4)!!
        val table = NarcRecords.load(project, MapFile.SPEC).ok()
        val map = table.records[0]
        val moved = map.buildings.mapIndexed { i, b -> if (i == 0) b.copy(x = FixedPos.of(b.x.value + 8.0)) else b }
        assertTrue(table.with(0, map.withBuildings(moved)).save(project) is FoxResult.Ok)
        assertEquals(before, scenes.render(0, 4), "the picture is kept until it is told about the edit")
        scenes.refresh(0)
        assertNotEquals(before, scenes.render(0, 4), "a moved building shows in the next picture")
        assertEquals(moved, scenes.maps[0].buildings)
    }

    @Test
    fun aMapRendersInPerspectiveFromAnyCamera() = withProject { project ->
        val scenes = MapScenes(project)
        val meshes = scenes.scene(0)!!
        assertTrue(meshes.sumOf { it.vertices.size / 15 } > 1000, "New Bark Town has many triangles")
        val top = scenes.render3d(0, Camera3d(pitch = 1.5, distance = 30.0), 480, 360)!!.image
        val low = scenes.render3d(0, Camera3d(yaw = 0.8, pitch = 0.35, distance = 22.0), 480, 360)!!.image
        assertEquals(listOf(480, 360), listOf(top.width, top.height))
        fun covered(img: io.github.legendaryredfox.foxhg.core.graphics.RgbaImage) = img.argb.count { it ushr 24 != 0 } * 100 / img.argb.size
        assertTrue(covered(top) > 40, "seen from above the map fills much of the picture, ${covered(top)}%")
        assertTrue(low.opaqueColors > 30 && top != low)
        assertTrue(scenes.render3d(0, Camera3d(distance = 2.0), 64, 48) != null, "a camera inside the scene does not crash")
        System.getenv("FOXHG_DUMP_DIR")?.let { dir ->
            val views = listOf(
                Camera3d(), Camera3d(yaw = 0.8, pitch = 0.4, distance = 26.0), Camera3d(yaw = 2.5, pitch = 0.25, distance = 20.0),
            )
            val sheet = java.awt.image.BufferedImage(views.size * 480, 360, java.awt.image.BufferedImage.TYPE_INT_ARGB)
            views.forEachIndexed { k, cam ->
                val img = scenes.render3d(0, cam, 480, 360)!!.image
                for (j in 0 until 360) for (i in 0 until 480) sheet.setRGB(k * 480 + i, j, if (img.argb[j * 480 + i] ushr 24 != 0) img.argb[j * 480 + i] else 0xFF87CEEB.toInt())
            }
            javax.imageio.ImageIO.write(sheet, "png", java.io.File(dir, "view3d.png"))
        }
    }

    @Test
    fun clickingTheSceneFindsTheBuildingAndThePointUnderIt() = withProject { project ->
        val scenes = MapScenes(project)
        val map = MapFile.load(project).ok().records[0]
        // Every building position round-trips through the fixed point numbers.
        for (m in MapFile.load(project).ok().records) for (b in m.buildings) {
            assertEquals(b.x, FixedPos.of(b.x.value)); assertEquals(b.y, FixedPos.of(b.y.value)); assertEquals(b.z, FixedPos.of(b.z.value))
        }
        val index = map.buildings.indexOfFirst { it.modelId == 22L } // a house
        assertTrue(index >= 0)
        val house = map.buildings[index]
        val camera = Camera3d(pitch = 1.5, distance = 30.0, targetX = house.x.value, targetZ = house.z.value)
        val picture = scenes.render3d(0, camera, 400, 300, highlight = index)!!
        assertEquals(index, picture.tagAt(200, 150), "the house stands in the middle of the picture")
        val point = picture.pointAt(200, 150)!!
        assertTrue(kotlin.math.abs(point[0] - house.x.value) < 4 && kotlin.math.abs(point[2] - house.z.value) < 4, "the point under the pointer is on the house: ${point.toList()}")
        assertTrue(picture.tagAt(5, 5) == -1 || picture.tagAt(5, 5) == Render3d.NOTHING || picture.tagAt(5, 5) >= 0)
        assertEquals(null, picture.pointAt(-1, 0))
        val moved = scenes.render3d(0, camera, 400, 300, map.buildings.filterIndexed { i, _ -> i != index })!!
        assertTrue(moved.tagAt(200, 150) != index, "a removed building is gone")
        assertTrue(scenes.renderBuilding(0, 22, 96, 96)!!.opaqueColors > 8, "a building model renders alone")
        assertEquals(null, scenes.renderBuilding(0, 100000, 96, 96))
    }

    @Test
    fun theWalkingSurfaceOfEveryMapRoundTripsAndFlatPlatesMatchTheTerrain() = withProject { project ->
        val maps = MapFile.load(project).ok().records
        var plates = 0
        maps.forEachIndexed { i, m ->
            val bdhc = (m.walkingSurface() as? FoxResult.Ok)?.value ?: error("map $i has no readable BDHC")
            assertContentEquals(m.bdhc, bdhc.toBytes(), "map $i writes back exactly")
            plates += bdhc.plates.size
            assertTrue(bdhc.plates.all { it.corner1 < bdhc.points.size && it.corner2 < bdhc.points.size && it.slope < bdhc.slopes.size && it.height < bdhc.heights.size }, "map $i: plates point at real data")
            assertTrue(bdhc.stripes.all { it.first + it.count <= bdhc.plateIndices.size }, "map $i: stripes stay inside the index list")
        }
        assertTrue(plates > 5000, "many plates, $plates")

        // On the surface of New Bark Town the flat plates say where the ground is; the terrain model agrees.
        val bdhc = (maps[0].walkingSurface() as FoxResult.Ok).value
        val ground = MapScenes(project).heightGrid(0)
        var agree = 0
        var tested = 0
        for (plate in bdhc.plates) {
            val h = bdhc.flatHeight(plate) ?: continue
            val r = bdhc.rectangle(plate)!!
            val tx = ((r[0] + r[2]) / 2 + 16).toInt().coerceIn(0, 31)
            val tz = ((r[1] + r[3]) / 2 + 16).toInt().coerceIn(0, 31)
            tested++
            if (kotlin.math.abs(ground[tz * 32 + tx] - h) < 0.3) agree++
        }
        assertTrue(tested > 5 && agree * 100 / tested >= 80, "flat plates sit on the terrain: $agree of $tested")
    }

    @Test
    fun battleSpritesAndFormIconsDecode() = withProject { project ->
        val icons = Icons(project)
        for (record in 1..507) {
            val front = icons.pokemonFront(record)
            val back = icons.pokemonBack(record)
            assertTrue(front != null && back != null, "record $record has battle pictures")
            assertEquals(listOf(80, 80), listOf(front!!.width, front.height))
            assertTrue(front.opaqueColors >= 3 && back!!.opaqueColors >= 3, "record $record: ${front.opaqueColors} and ${back.opaqueColors} colours")
        }
        assertTrue(icons.pokemonFront(25) != icons.pokemonFront(25, shiny = true), "a shiny Pikachu has other colours")
        assertTrue(icons.pokemonFront(25) != icons.pokemonBack(25))
        assertTrue(icons.pokemonFront(386) != icons.pokemonFront(496), "Deoxys attack differs from normal")
        assertEquals(null, icons.pokemonFront(508))
        for (record in 494..507) {
            val icon = icons.pokemon(record)
            assertTrue(icon != null && icon.opaqueColors >= 3, "record $record has an icon")
        }
        assertTrue(icons.pokemon(496) != icons.pokemon(386), "Deoxys attack has its own icon")
        assertTrue(icons.pokemonIcon(201, form = 5) != icons.pokemonIcon(201, form = 0), "Unown letters differ")
        assertEquals(null, icons.pokemon(508))
        System.getenv("FOXHG_DUMP_DIR")?.let { dir ->
            val records = (494..507).toList()
            val sheet = java.awt.image.BufferedImage(records.size * 80, 80 * 3 + 32 + 80, java.awt.image.BufferedImage.TYPE_INT_ARGB)
            fun draw(img: io.github.legendaryredfox.foxhg.core.graphics.RgbaImage?, x: Int, y: Int) {
                if (img != null) for (j in 0 until img.height) for (i in 0 until img.width) if (img.argb[j * img.width + i] ushr 24 != 0) sheet.setRGB(x + i, y + j, img.argb[j * img.width + i])
            }
            records.forEachIndexed { k, r ->
                draw(icons.pokemon(r), k * 80, 0)
                draw(icons.pokemonFront(r), k * 80, 32)
                draw(icons.pokemonBack(r), k * 80, 112)
                draw(icons.pokemonFront(r, shiny = true), k * 80, 192)
            }
            javax.imageio.ImageIO.write(sheet, "png", java.io.File(dir, "forms.png"))
        }
    }

    @Test
    fun trainerClassPicturesDecodeFromTheirCells() = withProject { project ->
        val icons = Icons(project)
        val classes = (0 until 129).map { icons.trainerClass(it) }
        assertTrue(classes.all { it != null }, "every class has a front picture")
        val first = classes[0]!!
        assertEquals(listOf(80, 80), listOf(first.width, first.height))
        assertTrue(first.opaqueColors >= 8, "a trainer has many colours, got ${first.opaqueColors}")
        assertTrue(first != classes[1]!!, "classes differ")
        assertTrue(classes.all { it!!.opaqueColors >= 4 })
        assertEquals(null, icons.trainerClass(1000))
    }

    @Test
    fun soundsRenderCriesEffectsAndMusic() = withProject { project ->
        val sounds = Sounds(project)
        assertEquals(2379, sounds.sdat!!.sequences.size)
        assertEquals("SEQ_PV001", sounds.name(1))
        assertEquals("SEQ_SE_DP_SELECT", sounds.name(1500))
        fun rms(c: io.github.legendaryredfox.foxhg.core.sound.PcmClip) = Math.sqrt(c.samples.sumOf { it.toDouble() * it } / c.samples.size)
        val bulbasaur = sounds.cry(1)!!
        assertTrue(bulbasaur.seconds in 0.5..1.2 && rms(bulbasaur) > 500, "a cry is under a second and audible: ${bulbasaur.seconds}")
        assertTrue(bulbasaur.samples.toList() != sounds.cry(25)!!.samples.toList(), "cries differ per species")
        assertTrue((1..493).all { sounds.cry(it) != null }, "every species has a cry")
        val select = sounds.sequence(1500)!!
        assertTrue(select.seconds in 0.02..2.0 && rms(select) > 200, "a sound effect is short and audible: ${select.seconds}")
        val title = sounds.sequence(1004)!!
        assertTrue(title.seconds > 20 && rms(title) > 500, "music runs for a while and is audible: ${title.seconds}")
        assertEquals(select.samples.toList(), sounds.sequence(1500)!!.samples.toList(), "rendering is deterministic")
    }
}
