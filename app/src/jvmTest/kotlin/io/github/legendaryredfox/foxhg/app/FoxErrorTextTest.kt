package io.github.legendaryredfox.foxhg.app

import io.github.legendaryredfox.foxhg.core.FoxErrorCode
import io.github.legendaryredfox.foxhg.core.FoxResult
import io.github.legendaryredfox.foxhg.core.foxErr
import java.util.Locale
import kotlin.test.Test
import kotlin.test.assertEquals

/** The errors of `core` in the language of the app. */
class FoxErrorTextTest {
    private fun inLanguage(language: AppLanguage, check: () -> Unit) {
        val before = Locale.getDefault()
        val format = Locale.getDefault(Locale.Category.FORMAT)
        try {
            language.apply()
            check()
        } finally {
            Locale.setDefault(before)
            Locale.setDefault(Locale.Category.FORMAT, format)
        }
    }

    @Test
    fun theEnglishStringsAreTheMessagesOfCore() = inLanguage(AppLanguage.ENGLISH) {
        for (code in FoxErrorCode.entries) {
            val e = foxErr(code, "A", "B", "C", "D", "E")
            assertEquals(e.message, e.text(), code.name)
        }
    }

    @Test
    fun anErrorAndTheReasonInsideItAreTranslated() = inLanguage(AppLanguage.PORTUGUESE_BR) {
        val e = foxErr(FoxErrorCode.SCRIPT_LINE, 4, foxErr(FoxErrorCode.SCRIPT_UNKNOWN_COMMAND, "Jmp"))
        assertEquals("Linha 4: comando desconhecido 'Jmp'", e.text())
        assertEquals("Line 4: unknown command 'Jmp'", e.message, "core stays English")
        assertEquals("NARC: bad header size 3", FoxResult.Err("NARC: bad header size 3").text(), "damage has no code")
    }
}
