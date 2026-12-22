package me.zerot2.talaria.chat

import me.zerot2.talaria.net.HermesJson
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PathLinksTest {
    @Test
    fun betweenBackticksAPathIsTakenAtItsWord() {
        for (path in listOf("docs/guide.md", "/srv/app/main.py", "~/notes.txt", "src/app/", "./run.sh", "../shared", "a/b/c", "main.py", "file:///srv/a.md", "/opt/data")) {
            assertTrue(path, looksLikePath(path, inCode = true))
        }
        for (other in listOf("owner/repo", "and/or", "example.com/a.html", "github.com/a/b", "https://example.com/a/b.md", "git status", "x", "a//b", "foo()", "1/2", "user@host", "key: value/other thing here")) {
            assertFalse(other, looksLikePath(other, inCode = true))
        }
    }

    @Test
    fun inRunningTextAPathNeedsAFolderAndAKnownFileType() {
        for (path in listOf("docs/guide.md", "/srv/app/main.py", "~/notes.txt", "src/main/App.kt")) assertTrue(path, looksLikePath(path, inCode = false))
        for (other in listOf("main.py", "src/app/", "a/b/c", "and/or", "owner/repo", "example.com/a.html", "24/7", "I/O")) assertFalse(other, looksLikePath(other, inCode = false))
    }

    @Test
    fun pathsInAReplyBecomeLinks() {
        assertEquals(
            "I wrote [`docs/guide.md`](talaria-path:docs%2Fguide.md) and [src/main/App.kt](talaria-path:src%2Fmain%2FApp.kt).",
            linkPaths("I wrote `docs/guide.md` and src/main/App.kt."),
        )
        assertEquals("See [/srv/my app/a.txt](talaria-path:%2Fsrv%2Fmy%20app%2Fa.txt)".replace("[/srv/my app/a.txt]", "[`/srv/my app/a.txt`]"), linkPaths("See `/srv/my app/a.txt`"))
        assertEquals("Saved to [~/out/report.pdf](talaria-path:%7E%2Fout%2Freport.pdf), done.", linkPaths("Saved to ~/out/report.pdf, done."))
    }

    @Test
    fun whatIsALinkOrCodeAlreadyIsLeftAlone() {
        for (text in listOf(
            "See [the guide](docs/guide.md) for more.",
            "Visit https://example.com/docs/guide.md today.",
            "![chart](out/chart.png)",
            "<https://example.com/a/b.md>",
            "```\ncat docs/guide.md\n```",
            "    indented/code/file.py",
            "Run `git status` or `owner/repo`, and/or 24/7.",
            "no slash here",
        )) {
            assertEquals(text, text, linkPaths(text))
        }
    }

    @Test
    fun aTappedLinkIsAPathOrGoesToTheWeb() {
        assertEquals("docs/my guide.md", pathOfLink(pathLink("docs/my guide.md")))
        assertEquals("file:///srv/a.md", pathOfLink("file:///srv/a.md"))
        assertEquals("a link written as a plain path", "docs/guide.md", pathOfLink("docs/guide.md"))
        assertEquals("/srv/app", pathOfLink("/srv/app"))
        for (web in listOf("https://example.com/a.md", "http://10.0.0.1/x", "mailto:a@b.c", "tel:123", "#section", "//example.com/a.md", "intent://x")) assertNull(web, pathOfLink(web))
    }

    private fun rows(json: String): List<MessageRow> = HermesJson.decodeFromString<MessagePage>("""{"messages":$json}""").messages

    @Test
    fun overlappingPagesKeepOnlyTheNewestMentionAndCountRowsOnce() {
        val messages = rows("""[
            {"id":1,"role":"assistant","content":"https://example.com/a and https://example.com/b"},
            {"id":2,"role":"tool","content":"ok"},
            {"id":3,"role":"assistant","content":"https://example.com/a"},
            {"id":4,"role":"assistant","content":"https://example.com/c and https://example.com/d"}
        ]""")
        val pages = ArtifactPages()
        pages.add(messages.takeLast(3))
        assertEquals(3, pages.offset)
        pages.add(messages.take(3))
        assertEquals(4, pages.offset)
        assertEquals(artifactsOf(messages), pages.items())
    }

    @Test
    fun aChatsFilesAreListedOnceEachAtTheirNewestMention() {
        val artifacts = artifactsOf(rows("""[
          {"id": 1, "role": "user", "content": "look at this\n@image:attachments/photo.jpg\n@file:`attachments/notes.txt`\n--- Attached Context ---\nthe notes"},
          {"id": 2, "role": "assistant", "content": null, "tool_calls": [
            {"id": "c1", "function": {"name": "write_file", "arguments": "{\"path\":\"out/report.md\",\"content\":\"x\"}"}},
            {"id": "c2", "function": {"name": "terminal", "arguments": "{\"command\":\"ls out/other.md\"}"}}]},
          {"id": 3, "role": "tool", "content": "ok", "tool_call_id": "c1"},
          {"id": 4, "role": "assistant", "content": "Done, see https://example.com/docs.\n\n::preview{file=\"out/chart.html\"}\n\nMEDIA:/opt/data/out/report.pdf\n**MEDIA:~/pics/plot.png**"},
          {"id": 5, "role": "assistant", "content": "secret", "display_kind": "hidden", "tool_calls": [{"id": "c3", "function": {"name": "write_file", "arguments": {"path": "hidden.txt"}}}]},
          {"id": 6, "role": "assistant", "content": null, "tool_calls": [{"id": "c4", "function": {"name": "patch", "arguments": {"path": "out/report.md"}}}]},
          {"id": 7, "role": "assistant", "content": "Updated. Docs again: https://example.com/docs."}
        ]"""))
        assertEquals(
            listOf(
                Artifact("https://example.com/docs", ArtifactSource.Link, 7),
                Artifact("out/report.md", ArtifactSource.Written, 6),
                Artifact("out/chart.html", ArtifactSource.Page, 4),
                Artifact("~/pics/plot.png", ArtifactSource.Sent, 4),
                Artifact("/opt/data/out/report.pdf", ArtifactSource.Sent, 4),
                Artifact("attachments/notes.txt", ArtifactSource.Attached, 1),
                Artifact("attachments/photo.jpg", ArtifactSource.Attached, 1),
            ),
            artifacts,
        )
        assertEquals("example.com/docs", artifacts.first().name)
        assertTrue(artifacts.single { it.target == "~/pics/plot.png" }.isPicture)
        assertEquals("report.pdf", artifacts.single { it.target.endsWith(".pdf") }.name)
    }

    @Test
    fun mediaLinesAreReadTheWayTheServerReadsThem() {
        val (body, media) = splitMedia("Here:\nMEDIA:/a/b.png\nMEDIA: \"~/c d.pdf\"\n**MEDIA:/e.mp3**\nMEDIA:relative.txt\nend")
        assertEquals(listOf("/a/b.png", "~/c d.pdf", "/e.mp3"), media)
        assertEquals("Here:\nMEDIA:relative.txt\nend", body)
    }

    @Test fun websitePreviewsRestoreTheTitleAndHostWithoutBecomingFileReads() {
        val page = rows("""[
          {"id":1,"role":"assistant","tool_calls":[{"function":{"name":"desktop_preview","arguments":{"action":"open","url":"http://localhost:3010","label":"Fleet"}}}]},
          {"id":2,"role":"assistant","tool_calls":[{"function":{"name":"close_preview","arguments":{"url":"http://localhost:3020"}}}]},
          {"id":3,"role":"assistant","tool_calls":[{"function":{"name":"open_preview","arguments":{"url":"javascript:void(0)"}}}]}
        ]""")
        assertEquals(GatewayPreview("http://localhost:3010/", "Fleet", replayed = true), storedPreview(page)?.offer())
        assertTrue(artifactsOf(page).isEmpty())
        val close = rows("""[{"id":4,"role":"assistant","tool_calls":[{"function":{"name":"close_preview","arguments":{"url":"http://localhost:3010/"}}}]}]""")
        assertNull(storedPreview(page + close)?.offer())
    }

    @Test fun previousPreviewsAreLocalTapTargetsAndClosingOneDoesNotHideAnother() {
        val page = rows("""[
          {"id":1,"role":"assistant","tool_calls":[{"function":{"name":"write_file","arguments":{"path":"old.html"}}}]},
          {"id":2,"role":"assistant","tool_calls":[{"function":{"name":"desktop_preview","arguments":{"action":"open","url":"file:///tmp/a%20page.html"}}}]},
          {"id":3,"role":"assistant","tool_calls":[{"function":{"name":"desktop_preview","arguments":{"action":"close","url":"old.html"}}}]},
          {"id":4,"role":"assistant","tool_calls":[{"function":{"name":"open_preview","arguments":{"url":"https://user@example.org/wrong.html"}}}]},
          {"id":5,"role":"assistant","display_kind":"hidden","tool_calls":[{"function":{"name":"open_preview","arguments":{"url":"hidden.html"}}}]}
        ]""")
        assertEquals("old.html", storedPreview(page.take(1))?.offer()?.file)
        assertEquals(GatewayPreview("/tmp/a page.html", "", replayed = true), storedPreview(page.reversed())?.offer())
        assertEquals(Artifact("/tmp/a page.html", ArtifactSource.Page, 2), artifactsOf(page).first())
        val close = rows("""[{"id":6,"role":"assistant","tool_calls":[{"function":{"name":"desktop_preview","arguments":{"action":"close"}}}]}]""")
        assertNull(storedPreview(page + close)?.offer())
    }

    @Test fun devicePreviewsUseBrowserLoopbackFormsWithoutTreatingLanHostsAsThisDevice() {
        fun local(host: String) = checkNotNull(GatewayPreview("http://$host:3010/demo", "").website).isDevicePreview()
        for (host in listOf("localhost", "DEV.localhost.", "127.0.0.1", "127.1", "127.5.6.7", "0177.0.0.1",
            "0x7f000001", "2130706433", "[::1]", "[::ffff:127.0.0.1]", "0.0.0.0", "[::]")) {
            assertTrue(host, local(host))
        }
        for (host in listOf("localhost.example", "notlocalhost", "127.example.com", "192.168.1.2",
            "10.0.2.2", "100.64.1.2", "host.ts.net", "[::ffff:192.168.1.1]")) {
            assertFalse(host, local(host))
        }
    }

    @Test fun groupedPreviewsKeepCallOrderAndDismissingOneDoesNotHideALaterUseOfTheSamePort() {
        val page = rows("""[
          {"id":1,"role":"assistant","tool_calls":[{"function":{"name":"tool_call","arguments":{"calls":[
            {"name":"open_preview","arguments":{"url":"earlier.html"}},
            {"name":"desktop_preview","arguments":{"action":"open","url":"http://127.0.0.1:8888","label":"Fleet"}},
            {"name":"close_preview","arguments":{"url":"earlier.html"}}
          ]}}}]},
          {"id":2,"role":"assistant","tool_calls":[{"function":{"name":"terminal","arguments":{"calls":[
            {"name":"open_preview","arguments":{"url":"ignored.html"}}
          ]}}}]},
          {"id":3,"role":"assistant","tool_calls":[{"function":{"name":"open_preview","arguments":{"url":"http://127.0.0.1:8888"}}}]}
        ]""")
        val first = checkNotNull(storedPreview(page.take(2)))
        assertEquals("Fleet", first.label)
        assertTrue(checkNotNull(first.offer()?.website).isDevicePreview())
        assertEquals("earlier.html", artifactsOf(page).single().target)
        val dismissed = first.copy(closed = true)
        assertTrue(dismissed.hides(first))
        assertFalse(dismissed.hides(checkNotNull(storedPreview(page))))
    }
}
