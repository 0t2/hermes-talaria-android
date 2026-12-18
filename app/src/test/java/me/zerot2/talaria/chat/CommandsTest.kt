package me.zerot2.talaria.chat

import kotlinx.serialization.json.JsonObject
import me.zerot2.talaria.net.HermesJson
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CommandsTest {
    private fun json(text: String) = HermesJson.decodeFromString<JsonObject>(text)

    @Test
    fun onlyCompleteCommandsGetABadgeAndRun() {
        val catalog = parseCatalog(json("""{"pairs":[["/usage","Usage"],["/pdf","Read"],["/window","Desktop"]],"skills":{"/pdf":{}},"canon":{"/u":"/usage"},"commands":{"/window":{"desktop":"settings"}}}"""))
        for (text in listOf("/", "//note", "/v1/limits： 還剩多少？", "/tmp", "/restart/log", "/us", "/window", "/notfound arg")) {
            assertEquals(text, null, typedCommand(text, catalog))
        }
        assertEquals(null, typedCommand("/usage", null))
        assertEquals("/usage", typedCommand(" /U today", catalog))
        assertEquals("/pdf", typedCommand("/pdf /tmp/file", catalog))
        assertEquals("/restart", typedCommand("/restart", null))
        assertEquals("/model", typedCommand("/model provider/model", null))
        assertEquals("/steer", typedCommand("/steer /v1/limits", null))
    }

    @Test
    fun replyCommandsDistinguishCatalogEntriesFromPaths() {
        val catalog = parseCatalog(json("""{"commands":{"/restart":{"desktop":"messaging"},"/window":{"desktop":"hidden"}},"categories":[{"pairs":[["/usage","Usage"]]}],"canon":{"/stats":"/usage"}}"""))
        assertEquals(ReplyCommand.Restart, replyCommand("/restart", catalog))
        assertEquals(ReplyCommand.Unavailable, replyCommand("/window", catalog))
        assertEquals(ReplyCommand.Draft, replyCommand("/stats", catalog))
        assertEquals(ReplyCommand.Draft, replyCommand("/model", null))
        val links = linkPaths("`/restart` `/usage` `/tmp` `/restart/log.txt` [file](/usage)", catalog)
        assertTrue(links.contains("(talaria-command:/restart)"))
        assertTrue(links.contains("(talaria-command:/usage)"))
        assertTrue(links.contains("(talaria-path:%2Ftmp)"))
        assertTrue(links.contains("(talaria-path:%2Frestart%2Flog.txt)"))
        assertTrue(links.endsWith("[file](/usage)"))
        assertEquals(null, replyCommand("/usage\n/delete", catalog))
        assertEquals(null, replyCommand("/model token", catalog))
        assertEquals(null, replyCommand("/tmp", catalog))
        val supported = parseCatalog(json("""{"categories":[{"pairs":[["/restart","Restart"]]}]}"""))
        assertEquals(ReplyCommand.Restart, replyCommand("/restart", supported))
        assertEquals(ReplyCommand.Restart, replyCommand("/RESTART", null))
        assertEquals(null, replyCommand("/restart --force", catalog))
    }

    @Test
    fun retiredNamesHaveTheServerNoticeBeforeAliasExpansion() {
        val catalog = parseCatalog(json("""{"canon":{"/old":"/new"},"retired":{"/old":"Use /current"}}"""))
        assertEquals("Use /current", catalog.retirementNotice("/OLD"))
        assertEquals(null, catalog.retirementNotice("/current"))
    }

    @Test
    fun theCatalogueOffersWhatSuitsThisClientWithSkillsLast() {
        val catalog = parseCatalog(
            json(
                """{
                "categories":[
                  {"name":"Session","pairs":[["/usage","Show token usage"],["/new","Start a new session"],["/title","Name the session"]]},
                  {"name":"Config","pairs":[["/voice","Voice mode"],["/yolo","Skip approvals"]]}],
                "pairs":[["/usage","Show token usage"],["/new","Start a new session"],["/title","Name the session"],["/voice","Voice mode"],
                         ["/yolo","Skip approvals"],["/pdf","Work with PDFs"],["/maps","Places and routes"]],
                "skills":{"/pdf":{"usage":2,"origin":"bundled"},"/maps":{"usage":9,"origin":"bundled"}},
                "commands":{"/usage":{"desktop":null},"/voice":{"desktop":"composer-voice"},"/yolo":{"desktop":"settings"},"/title":{}},
                "canon":{"/U":"/usage","/t":"/title"}}""",
            ),
        )
        // "/new" is this app's own business; "/voice" and "/yolo" are marked as belonging elsewhere.
        assertEquals(listOf("/usage", "/title", "/maps", "/pdf"), catalog.commands.map { it.name })
        assertEquals("the skill used most comes first", listOf("/maps", "/pdf"), catalog.commands.filter { it.skill }.map { it.name })
        assertEquals("Session", catalog.commands.first().category)
        assertEquals(listOf("/usage"), catalog.matching("/u").map { it.name })
        assertEquals(4, catalog.matching("/").size)
        assertEquals("/usage", catalog.canonical("/u"))
        assertEquals("/unknown", catalog.canonical("/Unknown"))
        assertTrue(catalog.isSkill("/pdf"))
        assertFalse(catalog.isSkill("/usage"))
    }

    @Test
    fun eachKindOfAnswerIsRead() {
        assertEquals(CommandResult.Output("Session Token Usage", "slow"), parseCommandResult(json("""{"output":"Session Token Usage","warning":"slow"}"""), "/usage"))
        assertEquals(CommandResult.Output("done"), parseCommandResult(json("""{"type":"exec","output":"done"}"""), "/x"))
        assertEquals(CommandResult.Send("hello", "hello", "Queued"), parseCommandResult(json("""{"type":"send","message":"hello","notice":"Queued"}"""), "/queue hello"))
        assertEquals(CommandResult.Send("long text", "short"), parseCommandResult(json("""{"type":"send","message":"long text","display":"short"}"""), "/x"))
        // A skill's message is its whole prompt: the bubble shows what the server says to show, else what was typed.
        assertEquals(CommandResult.Send("SKILL PROMPT ...", "/pdf merge a b"), parseCommandResult(json("""{"type":"skill","name":"pdf","message":"SKILL PROMPT ..."}"""), "/pdf merge a b"))
        assertEquals(CommandResult.Send("SKILL PROMPT ...", "Merge PDFs"), parseCommandResult(json("""{"type":"skill","message":"SKILL PROMPT ...","display":"Merge PDFs"}"""), "/pdf"))
        assertEquals(CommandResult.Prefill("the last message"), parseCommandResult(json("""{"type":"prefill","message":"the last message"}"""), "/undo"))
        assertEquals(CommandResult.Alias("/usage"), parseCommandResult(json("""{"type":"alias","target":"/usage"}"""), "/u"))
    }
}
