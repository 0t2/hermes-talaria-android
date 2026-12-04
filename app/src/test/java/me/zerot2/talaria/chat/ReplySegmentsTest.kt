package me.zerot2.talaria.chat

import me.zerot2.talaria.chat.ReplySegment.Attachment
import me.zerot2.talaria.chat.ReplySegment.Fold
import me.zerot2.talaria.chat.ReplySegment.Markdown
import me.zerot2.talaria.chat.ReplySegment.Math
import me.zerot2.talaria.chat.ReplySegment.Page
import me.zerot2.talaria.chat.ReplySegment.Preview
import org.junit.Assert.assertEquals
import org.junit.Test

class ReplySegmentsTest {
    @Test
    fun plainMarkdownIsOnePiece() {
        val text = "# Title\n\nSome **bold** text.\n\n- a\n- b"
        assertEquals(listOf(Markdown(text)), replySegments(text))
        assertEquals(emptyList<ReplySegment>(), replySegments("  \n\n"))
    }

    @Test
    fun aPreviewDirectiveNamesAPageToDraw() {
        assertEquals(
            listOf(Markdown("Here is the chart:"), Preview("reports/chart.html"), Markdown("Tell me what to change.")),
            replySegments("Here is the chart:\n\n::preview{file=\"reports/chart.html\"}\n\nTell me what to change."),
        )
        assertEquals(listOf(Preview("/tmp/a b.htm")), replySegments("::preview{file='/tmp/a b.htm'}"))
        assertEquals("after prose on the same line", listOf(Markdown("See"), Preview("x.html"), Markdown("for more.")), replySegments("See ::preview{file=\"x.html\"} for more."))
        assertEquals("other attributes do not matter", listOf(Preview("x.html")), replySegments("::preview{title=\"T\" file=\"x.html\"}"))
    }

    @Test
    fun whatOnlyLooksLikeAPreviewStaysText() {
        for (text in listOf(
            "std::preview{file=\"x.html\"}",
            "a::preview{file=\"x.html\"}",
            "::preview{}",
            "::preview{title=\"no file\"}",
            "::preview{profile=\"x.html\"}",
            "Use `::preview{file=\"x.html\"}` to show a page.",
            "> ::preview{file=\"x.html\"}",
            "| a | ::preview{file=\"x.html\"} |",
            "```\n::preview{file=\"x.html\"}\n```",
            "~~~~\n::preview{file=\"x.html\"}\n~~~\nstill code\n~~~~",
            "::preview{file=\"${"a".repeat(2050)}.html\"}",
        )) {
            assertEquals(text.take(40), listOf(Markdown(text)), replySegments(text))
        }
    }

    @Test
    fun aPreviewOfAnotherKindOfFileIsAnAttachment() {
        assertEquals(listOf(Attachment("out/plot.png")), replySegments("::preview{file=\"out/plot.png\"}"))
        assertEquals(listOf(Attachment("notes.md")), replySegments("::preview{file=\"notes.md\"}"))
    }

    @Test
    fun formulasOnLinesOfTheirOwnAreCutOut() {
        assertEquals(
            listOf(Markdown("The sum:"), Math("\\sum_{i=1}^n i = \\frac{n(n+1)}{2}"), Markdown("as claimed.")),
            replySegments("The sum:\n$$\n\\sum_{i=1}^n i = \\frac{n(n+1)}{2}\n$$\nas claimed."),
        )
        assertEquals(listOf(Math("E = mc^2")), replySegments("\$\$E = mc^2\$\$"))
        assertEquals(listOf(Math("a\nb")), replySegments("\\[\na\nb\n\\]"))
        assertEquals(listOf(Math("x^2")), replySegments("  \\[ x^2 \\]"))
    }

    @Test
    fun whatIsNotAFinishedFormulaStaysText() {
        for (text in listOf(
            "$$\nx = 1",
            "It costs $5 and $10.",
            "Inline \$\$x\$\$ in a sentence stays where it is.",
            "```\n$$\nx\n$$\n```",
            "$$$$",
            "\\[\nnever closed",
        )) {
            assertEquals(text, listOf(Markdown(text)), replySegments(text))
        }
    }

    @Test
    fun aFormulaAtTheEndOfAReplyInProgressWaits() {
        val text = "So:\n$$\nx = 1\n$$"
        assertEquals(listOf(Markdown("So:"), Markdown("$$\nx = 1\n$$")), replySegments(text, streaming = true))
        assertEquals(listOf(Markdown("So:"), Math("x = 1")), replySegments(text, streaming = false))
        // Once more text follows, it is finished whatever the reply does next.
        assertEquals(listOf(Markdown("So:"), Math("x = 1"), Markdown("Next")), replySegments("$text\nNext", streaming = true))
    }

    @Test
    fun detailsBecomeAFold() {
        assertEquals(
            listOf(Markdown("Before"), Fold("Full log", "line 1\n\n- item"), Markdown("After")),
            replySegments("Before\n<details>\n<summary>Full log</summary>\n\nline 1\n\n- item\n</details>\nAfter"),
        )
        assertEquals(listOf(Fold("<b>Bold</b> title".replace(Regex("<[^>]+>"), ""), "body")), replySegments("<details><summary><b>Bold</b> title</summary>\nbody\n</details>"))
        assertEquals("no summary", listOf(Fold("", "just a body")), replySegments("<details>\njust a body\n</details>"))
        assertEquals("one line, with a tail", listOf(Fold("s", "b"), Markdown("tail")), replySegments("<details open><summary>s</summary>b</details> tail"))
    }

    @Test
    fun nestedDetailsStayInsideTheOuterOne() {
        val inner = "<details>\n<summary>inner</summary>\ndeep\n</details>"
        assertEquals(listOf(Fold("outer", "top\n$inner\nbottom")), replySegments("<details>\n<summary>outer</summary>\ntop\n$inner\nbottom\n</details>"))
    }

    @Test
    fun unfinishedOrQuotedDetailsStayText() {
        for (text in listOf(
            "<details>\n<summary>never closed</summary>\nbody",
            "```html\n<details>\n<summary>s</summary>\n</details>\n```",
            "The `<details>` tag folds text.",
        )) {
            assertEquals(text, listOf(Markdown(text)), replySegments(text))
        }
    }

    @Test
    fun aPageWrittenIntoTheReplyIsCutOutWhole() {
        val page = "<div class=\"card\">\n  <div>inner</div>\n  <p>text</p>\n</div>"
        assertEquals(listOf(Markdown("Here:"), Page(page), Markdown("Done.")), replySegments("Here:\n\n$page\n\nDone."))
        val document = "<!DOCTYPE html>\n<html>\n<body><div>x</div></body>\n</html>"
        assertEquals(listOf(Page(document)), replySegments(document))
        assertEquals("markup and the script for it are one page", listOf(Page("<div id=\"c\"></div>\n<script>\ndraw()\n</script>")), replySegments("<div id=\"c\"></div>\n<script>\ndraw()\n</script>"))
        assertEquals(listOf(Page("<svg viewBox=\"0 0 1 1\"><rect/></svg>")), replySegments("<svg viewBox=\"0 0 1 1\"><rect/></svg>"))
    }

    @Test
    fun whatIsNotAFinishedPageStaysText() {
        for (text in listOf(
            "<div>\nnever closed",
            "| <div>cell</div> | b |",
            "```html\n<div>x</div>\n```",
            "A <div> in the middle of a line.",
            "<script>\nalert(1)\n</script>",
            "<divider>not a div</divider>",
        )) {
            assertEquals(text, listOf(Markdown(text)), replySegments(text))
        }
    }

    @Test
    fun inlineTagsBecomeTheMarkdownThatMeansTheSame() {
        assertEquals("Press `Ctrl` + `C`, ==carefully==.", inlineTagsAsMarkdown("Press <kbd>Ctrl</kbd> + <kbd>C</kbd>, <mark>carefully</mark>."))
        assertEquals("**bold** *slanted* ~~gone~~ plain", inlineTagsAsMarkdown("<b>bold</b> <em>slanted</em> <del>gone</del> <u>plain</u>"))
        assertEquals("H₂O and x² and e^iπ", inlineTagsAsMarkdown("H<sub>2</sub>O and x<sup>2</sup> and e<sup>iπ</sup>"))
        assertEquals("a<sub>β</sub>", inlineTagsAsMarkdown("a<sub>β</sub>"))
        assertEquals("one  \ntwo  \nthree", inlineTagsAsMarkdown("one<br>two<BR/>three"))
        assertEquals("in a table a break can only be a space", "| a b | c |", inlineTagsAsMarkdown("| a<br>b | c |"))
    }

    @Test
    fun tagsInCodeAndUnknownTagsAreLeftAlone() {
        for (text in listOf(
            "Write `<mark>x</mark>` for a highlight.",
            "```html\n<b>bold</b><br>\n```",
            "<span style=\"color:red\">red</span>",
            "<mark>never closed",
            "no tags at all",
        )) {
            assertEquals(text, text, inlineTagsAsMarkdown(text))
        }
        assertEquals("`<b>` makes **this** bold", inlineTagsAsMarkdown("`<b>` makes <b>this</b> bold"))
    }
}
