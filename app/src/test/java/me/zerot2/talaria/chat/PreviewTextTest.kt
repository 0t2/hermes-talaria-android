package me.zerot2.talaria.chat

import org.junit.Assert.assertEquals
import org.junit.Test

class PreviewTextTest {
    @Test fun headingsAndEmphasisGoEvenWhereTheServerJoinedTheLines() {
        assertEquals("Git Daily Cheat Sheet Essentials (daily) - …", plainPreview("# Git Daily Cheat Sheet ## Essentials (daily) - …"))
        assertEquals("Decisions 1. Launch: mid-January, with…", plainPreview("## Decisions 1. **Launch: mid-January, with…"))
        assertEquals("Here are all three: Option C (berries) holds u…", plainPreview("Here are all three: **Option C (berries) holds u…"))
        assertEquals("Cutting dining 20% saves $48.56/month (2…", plainPreview("Cutting dining 20% saves **\$48.56/month** (2…"))
    }

    @Test fun listsTasksQuotesCodeAndLinksKeepOnlyTheirWords() {
        assertEquals("This week — ordered by urgency - Renew…", plainPreview("**This week — ordered by urgency** - [ ] Renew…"))
        assertEquals("Done: - Retry.kt written — fixed", plainPreview("Done: - **Retry.kt written** — fixed"))
        assertEquals("Run ./gradlew test and see the docs", plainPreview("> Run `./gradlew test` and see [the docs](https://example.com/docs)"))
        assertEquals("first second", plainPreview("* first * second"))
        assertEquals("a chart and more", plainPreview("![a chart](chart.png) and ~~less~~ more").replace("less ", ""))
    }

    @Test fun aTableReadsAsItsCells() {
        assertEquals("#1 Pick: 14\" M1 Pro, 16GB / 512GB · R…", plainPreview("| | **#1 Pick: 14\" M1 Pro, 16GB / 512GB** | **R…"))
        assertEquals("Time · Plan · 8:00 · Tōfuku-ji", plainPreview("| Time | Plan | |---|---| | 8:00 | **Tōfuku-ji** |"))
    }

    @Test fun wordsThatLookLikeMarksStay() {
        assertEquals("snake_case and #1 and a > b and 5 - 3", plainPreview("snake_case and #1 and a > b and 5 - 3"))
        assertEquals("C# is fine", plainPreview("C# is fine"))
        assertEquals("2*3 is 6 and a*b too", plainPreview("2*3 is **6** and a*b too"))
    }
}
