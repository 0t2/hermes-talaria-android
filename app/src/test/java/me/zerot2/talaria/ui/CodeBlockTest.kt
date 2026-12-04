package me.zerot2.talaria.ui

import dev.snipme.highlights.model.SyntaxLanguage
import me.zerot2.talaria.ui.transcript.highlight
import me.zerot2.talaria.ui.transcript.syntaxOf
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CodeBlockTest {
    @Test
    fun aFenceIsColouredByTheLanguageItNames() {
        assertEquals(SyntaxLanguage.KOTLIN, syntaxOf("kotlin"))
        assertEquals(SyntaxLanguage.KOTLIN, syntaxOf(" Kt "))
        assertEquals(SyntaxLanguage.PYTHON, syntaxOf("python title=\"a.py\""))
        assertEquals(SyntaxLanguage.SHELL, syntaxOf("bash"))
        assertEquals(SyntaxLanguage.TYPESCRIPT, syntaxOf("tsx"))
        assertEquals("no grammar of its own, but made of strings and numbers like any other", SyntaxLanguage.DEFAULT, syntaxOf("json"))
        for (plain in listOf(null, "", "text", "log", "diff", "markdown", "mermaid")) assertNull(plain, syntaxOf(plain))
    }

    @Test
    fun colouringKeepsTheTextAndAddsSpans() {
        val code = "fun greet(name: String) = \"Hello, \$name\" // hi\n"
        val coloured = highlight(code, SyntaxLanguage.KOTLIN, dark = true)
        assertEquals(code, coloured.text)
        assertTrue(coloured.spanStyles.isNotEmpty())
        assertTrue(coloured.spanStyles.all { it.start in 0..code.length && it.end in it.start..code.length })
        assertEquals("", highlight("", SyntaxLanguage.KOTLIN, dark = false).text)
    }
}
