package io.github.legendaryredfox.foxhg.core.script

import io.github.legendaryredfox.foxhg.core.FoxResult
import io.github.legendaryredfox.foxhg.core.nds.GameVersion.HEARTGOLD
import io.github.legendaryredfox.foxhg.core.nds.GameVersion.SOULSILVER
import kotlin.test.Test
import kotlin.test.assertEquals

class ScriptPathsTest {
    private fun file(text: String): ScriptFile = (ScriptText.parse(text.trimIndent()) as FoxResult.Ok).value

    private fun ScriptFile.itemSetting(value: Long): Int =
        items.indexOfFirst { (it as? ScriptItem.Instruction)?.command?.let { c -> c.id == 0x29 && c.args[1] == value } == true }

    private fun versions(text: String, vararg values: Long) = file(text).let { f -> ScriptPaths(f).let { p -> values.map { p.versionsOf(f.itemSetting(it)) } } }

    private val both = setOf(HEARTGOLD, SOULSILVER)

    @Test
    fun aNotEqualTestSplitsTheGamesAndTheyMeetAgain() {
        val text = """
            script_1:
                SetVar 16384, 1
                GetGameVersion 32780
                CompareVarToValue 32780, 7
                GoToIf 5, function_1
                SetVar 16384, 2
                GoTo function_2

            function_1:
                SetVar 16384, 3

            function_2:
                SetVar 16384, 4
                End
        """
        assertEquals(listOf(both, setOf(HEARTGOLD), setOf(SOULSILVER), both), versions(text, 1, 2, 3, 4))
    }

    @Test
    fun anEqualTestForSoulSilverSendsItAwayAndCallsComeBack() {
        val text = """
            script_1:
                GetGameVersion 16384
                CompareVarToValue 16384, 8
                GoToIf 1, function_1
                Call function_2
                End

            function_1:
                GetGameVersion 16384
                CompareVarToValue 16384, 8
                CallIf 1, function_3
                SetVar 16384, 4
                End

            function_2:
                SetVar 16384, 5
                Return

            function_3:
                SetVar 16384, 6
                Return
        """
        assertEquals(listOf(setOf(SOULSILVER), setOf(HEARTGOLD), setOf(SOULSILVER)), versions(text, 4, 5, 6))
    }

    @Test
    fun aTestOfAnotherVariableOrValueTellsNothing() {
        val text = """
            script_1:
                GetGameVersion 16384
                CompareVarToValue 16385, 8
                GoToIf 1, function_1
                SetVar 16384, 1
                End

            function_1:
                SetVar 16384, 2
                End
        """
        assertEquals(listOf(both, both), versions(text, 1, 2))
    }

    @Test
    fun codeBothGamesReachByAnotherWayIsOfBoth() {
        val text = """
            script_1:
                GetGameVersion 16384
                CompareVarToValue 16384, 7
                GoToIf 1, function_1
                End

            script_2:
                GoTo function_1

            function_1:
                SetVar 16384, 2
                End
        """
        assertEquals(listOf(both), versions(text, 2))
    }

    @Test
    fun aJumpNothingRunsDoesNotOpenAWay() {
        val text = """
            script_1:
                GetGameVersion 16384
                CompareVarToValue 16384, 7
                GoToIf 5, function_1
                GoTo function_2
                GoTo function_1

            function_1:
                SetVar 16384, 1
                End

            function_2:
                SetVar 16384, 2
                End

            function_3:
                SetVar 16384, 3
                End
        """
        assertEquals(listOf(setOf(SOULSILVER), setOf(HEARTGOLD), both), versions(text, 1, 2, 3))
    }
}
