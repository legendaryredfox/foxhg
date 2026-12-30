package io.github.legendaryredfox.foxhg.app

import io.github.legendaryredfox.foxhg.app.resources.*
import io.github.legendaryredfox.foxhg.core.data.battledisplay.BattleDisplay
import io.github.legendaryredfox.foxhg.core.data.battletower.BattleTowerSet
import io.github.legendaryredfox.foxhg.core.data.bugcontest.BugContestTable
import io.github.legendaryredfox.foxhg.core.data.encounter.EncounterGroup
import io.github.legendaryredfox.foxhg.core.data.event.EventKind
import io.github.legendaryredfox.foxhg.core.data.event.OverworldEvent
import io.github.legendaryredfox.foxhg.core.data.event.Spawnable
import io.github.legendaryredfox.foxhg.core.data.evolution.EvolutionMethod
import io.github.legendaryredfox.foxhg.core.data.growth.GrowthCurve
import io.github.legendaryredfox.foxhg.core.data.item.ItemData
import io.github.legendaryredfox.foxhg.core.data.mapheader.MapHeader
import io.github.legendaryredfox.foxhg.core.data.move.MoveData
import io.github.legendaryredfox.foxhg.core.data.photo.PhotoLocation
import io.github.legendaryredfox.foxhg.core.data.research.UsageKind
import io.github.legendaryredfox.foxhg.core.data.rocksmash.RockSmashSite
import io.github.legendaryredfox.foxhg.core.data.safari.SafariZoneFile
import io.github.legendaryredfox.foxhg.core.data.trainer.TrainerFlagBulk
import io.github.legendaryredfox.foxhg.core.data.trainerclass.TrainerClassGenders
import io.github.legendaryredfox.foxhg.core.nds.Banner
import io.github.legendaryredfox.foxhg.core.save.BagPocket
import io.github.legendaryredfox.foxhg.core.script.LevelScript
import java.nio.file.Files
import java.nio.file.Path
import java.util.Locale
import kotlin.io.path.name
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import org.jetbrains.compose.resources.StringArrayResource

/** The string files of the app languages (docs/spec.md section 12): the same keys and the same placeholders everywhere, and the language choice. */
class AppLanguageTest {
    private val resources = Path.of("src/jvmMain/composeResources")

    private fun strings(dir: String): Map<String, String> {
        val text = Files.readString(resources.resolve(dir).resolve("strings.xml"))
        val plain = Regex("""<string name="([^"]+)">(.*?)</string>""", RegexOption.DOT_MATCHES_ALL).findAll(text).associate { it.groupValues[1] to it.groupValues[2] }
        // a plural is one entry whose text is all its forms, so the placeholders of every form count
        val plurals = Regex("""<plurals name="([^"]+)">(.*?)</plurals>""", RegexOption.DOT_MATCHES_ALL).findAll(text).associate { it.groupValues[1] to it.groupValues[2] }
        return plain + plurals
    }

    /** The lists of the game (natures, pockets, evolution methods...), each with its entries in order. */
    private fun lists(dir: String): Map<String, List<String>> {
        val text = Files.readString(resources.resolve(dir).resolve("strings.xml"))
        return Regex("""<string-array name="([^"]+)">(.*?)</string-array>""", RegexOption.DOT_MATCHES_ALL).findAll(text)
            .associate { list -> list.groupValues[1] to Regex("""<item>(.*?)</item>""", RegexOption.DOT_MATCHES_ALL).findAll(list.groupValues[2]).map { it.groupValues[1] }.toList() }
    }

    private fun placeholders(text: String) = Regex("""%\d+\$[sd]""").findAll(text).map { it.value }.toSortedSet().toList()

    @Test
    fun everyLanguageHasTheKeysOfEnglishAndNoOthers() {
        val english = strings("values")
        assertTrue(english.isNotEmpty())
        val dirs = Files.list(resources).use { list -> list.map { it.name }.filter { it.startsWith("values-") }.sorted().toList() }
        assertEquals(listOf("values-es", "values-pt-rBR", "values-zh-rCN"), dirs, "one folder for each app language")
        for (dir in dirs) {
            val other = strings(dir)
            assertEquals(english.keys, other.keys, "$dir has the keys of English")
            for ((key, text) in other) {
                assertTrue(text.isNotBlank(), "$dir $key is empty")
                assertEquals(placeholders(english.getValue(key)), placeholders(text), "$dir $key has the placeholders of English")
            }
        }
    }

    @Test
    fun everyLanguageHasTheSameListsWithTheSameNumberOfEntries() {
        val english = lists("values")
        assertTrue(english.isNotEmpty())
        for (dir in listOf("values-es", "values-pt-rBR", "values-zh-rCN")) {
            val other = lists(dir)
            assertEquals(english.keys, other.keys, "$dir has the lists of English")
            for ((key, entries) in other) {
                assertEquals(english.getValue(key).size, entries.size, "$dir $key has one entry for each one of English")
                assertTrue(entries.none { it.isBlank() }, "$dir $key has an empty entry")
                assertEquals(entries.size, entries.toSet().size, "$dir $key repeats a name, so two choices would look the same")
            }
        }
    }

    /** The editors pick from a list by position, so a list out of the order of `core` would write another value to the ROM. */
    @Test
    fun theEnglishListsAreTheListsOfCoreInTheSameOrder() {
        val expected: Map<StringArrayResource, List<String>> = mapOf(
            Res.array.list_banner_languages to Banner.Language.entries.map { it.label },
            Res.array.list_natures to BattleTowerSet.NATURES,
            Res.array.list_stats to BattleTowerSet.EV_STATS,
            Res.array.list_bag_pockets to BagPocket.entries.map { it.label },
            Res.array.list_item_pockets to ItemData.FIELD_POCKETS,
            Res.array.list_battle_pockets to ItemData.BATTLE_POCKETS,
            Res.array.list_battle_use to ItemData.BATTLE_USE,
            Res.array.list_move_categories to MoveData.CATEGORIES,
            Res.array.list_growth_rates to GrowthCurve.NAMES,
            Res.array.list_trainer_flags to TrainerFlagBulk.NAMES,
            Res.array.list_trainer_class_genders to TrainerClassGenders.NAMES,
            Res.array.list_sprite_heights to BattleDisplay.HEIGHT_NAMES,
            Res.array.list_rock_smash_tables to RockSmashSite.TABLE_NAMES,
            Res.array.list_safari_groups to SafariZoneFile.GROUPS,
            Res.array.list_safari_areas to SafariZoneFile.NAMES,
            Res.array.list_safari_object_types to SafariZoneFile.OBJECT_TYPES,
            Res.array.list_times_of_day to SafariZoneFile.TIMES,
            Res.array.list_sign_types to Spawnable.TYPES,
            Res.array.list_overworld_types to OverworldEvent.TYPES.values.toList(),
            Res.array.list_event_kinds to EventKind.entries.map { it.label },
            Res.array.list_level_script_types to LevelScript.TYPES.toSortedMap().values.toList(),
            Res.array.list_photo_icons to PhotoLocation.ICONS,
            Res.array.list_bug_contest_sets to BugContestTable.SET_NAMES,
            Res.array.list_encounter_groups to EncounterGroup.entries.map { it.label },
            Res.array.list_map_permissions to MapHeader.Permission.entries.map { it.label },
            Res.array.list_usage_kinds to UsageKind.entries.map { it.label },
            Res.array.list_evolution_methods to EvolutionMethod.entries.map { it.label },
        )
        for ((resource, names) in expected) assertEquals(names, trList(resource), resource.key)
        // the badges are named only by the app: eight for each region, in the order of the bits of the save
        val badges = setOf(Res.array.list_johto_badges, Res.array.list_kanto_badges)
        for (resource in badges) assertEquals(8, trList(resource).size, resource.key)
        assertEquals(lists("values").keys, (expected.keys + badges).map { it.key }.toSet(), "every list is checked here")
    }

    @Test
    fun everyLanguageOfTheSettingsHasAFolder() {
        for (language in AppLanguage.entries.filter { it != AppLanguage.SYSTEM && it != AppLanguage.ENGLISH }) {
            val folder = "values-" + language.language + if (language.region.isEmpty()) "" else "-r" + language.region
            assertTrue(Files.isDirectory(resources.resolve(folder)), "$language reads $folder")
        }
    }

    @Test
    fun systemFollowsTheLanguageOfTheMachineAndFallsBackToEnglish() {
        assertEquals(AppLanguage.PORTUGUESE_BR, AppLanguage.SYSTEM.resolved(Locale.forLanguageTag("pt-BR")))
        assertEquals(AppLanguage.PORTUGUESE_BR, AppLanguage.SYSTEM.resolved(Locale.forLanguageTag("pt")), "no country: the one Portuguese we have")
        assertEquals(AppLanguage.SPANISH, AppLanguage.SYSTEM.resolved(Locale.forLanguageTag("es-MX")))
        assertEquals(AppLanguage.CHINESE_SIMPLIFIED, AppLanguage.SYSTEM.resolved(Locale.forLanguageTag("zh-CN")))
        assertEquals(AppLanguage.ENGLISH, AppLanguage.SYSTEM.resolved(Locale.forLanguageTag("de-DE")))
        assertEquals(AppLanguage.SPANISH, AppLanguage.SPANISH.resolved(Locale.forLanguageTag("zh-CN")), "a chosen language wins")
    }

    @Test
    fun theMessageHelpKeepsItsBackslashEscapesAsTyped() {
        val text = tr(Res.string.message_editor_commands_help)
        assertTrue("\\n next line, \\r new box, \\f clear" in text, text)
    }

    @Test
    fun theSettingsFileKeepsTheLanguage() {
        val store = testSettings()
        store.save(AppSettings(language = AppLanguage.CHINESE_SIMPLIFIED))
        assertEquals(AppLanguage.CHINESE_SIMPLIFIED, store.load().language)
        assertEquals(AppLanguage.PORTUGUESE_BR, AppLanguage.fromTag("klingon"), "an unknown tag is the standard language")
        assertEquals(AppLanguage.PORTUGUESE_BR, AppSettings().language, "a new install starts in Brazilian Portuguese")
        assertEquals(AppLanguage.SYSTEM, AppLanguage.fromTag("system"))
    }
}
