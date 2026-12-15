package me.zerot2.talaria.ui.files

import me.zerot2.talaria.chat.MARKDOWN_TYPES
import me.zerot2.talaria.chat.isTextPath
import me.zerot2.talaria.chat.looksLikePath
import me.zerot2.talaria.ops.TextFile
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DocumentPreviewTest {
    @Test fun replyPathsIncludeTextAndMarkdownVariants() {
        for (type in MARKDOWN_TYPES + listOf("csv", "tsv", "log", "kt", "txt", "json")) {
            val path = "docs/spec.${type.uppercase()}"
            assertTrue(isTextPath(path))
            assertTrue(looksLikePath(path, inCode = false))
        }
        assertTrue(isTextPath("folder/README"))
        assertFalse(isTextPath("a.md.zip"))
    }

    @Test fun quotedFieldsPreserveLineBreaksAndTrailingEmptyCells() {
        val text = "\uFEFFname,comment,x\r\n\"a,b\",\"line\n\"\"two\"\"\",\r\n"
        assertEquals(listOf(listOf("name", "comment", "x"), listOf("a,b", "line\n\"two\"", "")),
            tableRows("csv", TextFile(text)))
        assertEquals(listOf(listOf("one", "two"), listOf("=1+2", "")),
            tableRows("tsv", TextFile("one\ttwo\r=1+2\t")))
    }

    @Test fun ambiguousAndExpensiveGridsKeepTheSource() {
        for (text in listOf("", "one", "a,\"b", "\"a\"b,c", "a,b\nc", "a,".repeat(33),
            "a,b\n".repeat(501), "a," + "b".repeat(4097))) {
            assertNull(tableRows("csv", TextFile(text)))
        }
        assertNull(tableRows("csv", TextFile("a,b", truncated = true)))
        assertNull(tableRows("csv", TextFile("a,b", binary = true)))
        assertNull(tableRows("txt", TextFile("a,b")))
    }
}
