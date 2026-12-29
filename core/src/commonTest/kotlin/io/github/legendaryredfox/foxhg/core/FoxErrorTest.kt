package io.github.legendaryredfox.foxhg.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class FoxErrorTest {
    @Test
    fun theEnglishMessageIsTheTemplateWithItsArguments() {
        val e = foxErr(FoxErrorCode.CSV_FIELD_COUNT, 7, 3, 5)
        assertEquals("Line 7 has 3 fields, expected 5", e.message)
        assertEquals(FoxErrorCode.CSV_FIELD_COUNT, e.error?.code)
        assertEquals("The bag \$1 %2\$s holds at most 9 different items", foxErr(FoxErrorCode.SAVE_BAG_FULL, "The bag \$1 %2\$s", 9).message, "an argument is never read as a template")
        assertEquals("Cannot read a.nds: ?", foxErr(FoxErrorCode.FILE_CANNOT_READ, "a.nds", null).message)
    }

    @Test
    fun anErrorInsideAnErrorIsItsReason() {
        val e = foxErr(FoxErrorCode.SCRIPT_LINE, 4, foxErr(FoxErrorCode.SCRIPT_UNKNOWN_COMMAND, "Jmp"))
        assertEquals("Line 4: unknown command 'Jmp'", e.message)
        assertEquals("Line 4: plain", foxErr(FoxErrorCode.SCRIPT_LINE, 4, FoxResult.Err("plain")).message)
        assertNull(FoxResult.Err("plain").error)
    }

    @Test
    fun everyTemplateNumbersItsArgumentsFromOneWithoutGaps() {
        for (code in FoxErrorCode.entries) {
            val used = Regex("""%(\d+)""").findAll(code.template).map { it.groupValues[1].toInt() }.toSortedSet().toList()
            assertEquals((1..used.size).toList(), used, code.name)
        }
        assertEquals(FoxErrorCode.entries.size, FoxErrorCode.entries.map { it.template }.toSet().size, "one code per text")
    }
}
