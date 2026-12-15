package me.zerot2.talaria.ui.bots

import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import me.zerot2.talaria.TestViewModels
import me.zerot2.talaria.auth.FakeDashboard.Companion.json
import me.zerot2.talaria.auth.SignedInFixture
import me.zerot2.talaria.bots.BotAdmin
import me.zerot2.talaria.bots.BotMetaNotSaved
import me.zerot2.talaria.chat.FakeGateway
import me.zerot2.talaria.chat.FakeRpcError
import me.zerot2.talaria.net.newHttpClient
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class BotManageViewModelTest {
    private val fixture = SignedInFixture()
    private val server = fixture.dashboard
    private val gateway = FakeGateway().also { server.gateway = it }
    private val admin = BotAdmin(fixture.api, fixture.session, newHttpClient())

    private val models = TestViewModels()

    /** What `ui_meta["hermes-bots"]` holds for alice; Hermes Desktop gave her a colour of its own. */
    @Volatile private var meta = """{"title":"Alice","color":"hsl(30 68% 58%)","custom":true}"""
    @Volatile private var description = "Reads papers"
    @Volatile private var failReads = false
    @Volatile private var refuse = false

    /** Holds the answer to the first roster read until it is counted down. */
    private var firstRead: CountDownLatch? = null
    private val firstReadStarted = CountDownLatch(1)
    private val reads = AtomicInteger()

    @Before
    fun setUp() {
        models.setUp()
        server.api["/api/profiles/alice/soul"] = { json(200, """{"content":"Be kind."}""") }
        server.routes["/api/profiles/alice/description"] = { asked ->
            description = (Json.parseToJsonElement(asked.body.utf8()) as JsonObject)["description"].toString().trim('"').trim()
            json(200, """{"ok":true,"description":"$description","description_auto":false}""")
        }
        gateway.handler = { method, params ->
            when (method) {
                "profiles.list" -> {
                    if (failReads) throw FakeRpcError(5000, "busy")
                    // Made before waiting, as the server would have read it.
                    val answer = """{"profiles":[{"name":"alice","description":"$description","ui_meta_revisions":{"hermes-bots":1},"ui_meta":{"hermes-bots":$meta}}]}"""
                    if (reads.getAndIncrement() == 0) firstRead?.let { release ->
                        firstReadStarted.countDown()
                        check(release.await(15, TimeUnit.SECONDS))
                    }
                    answer
                }
                "profiles.configure" -> if (refuse) """{"ok":true,"applied":{"ui_meta":false}}""" else {
                    meta = ((params["ui_meta"] as JsonObject)["hermes-bots"]).toString()
                    """{"ok":true,"applied":{"ui_meta":true}}"""
                }
                else -> "{}"
            }
        }
    }

    @After
    fun tearDown() {
        try { models.tearDown() } finally { server.close() }
    }

    private fun waitUntil(what: String, condition: () -> Boolean) {
        val deadline = System.currentTimeMillis() + 5_000
        while (!condition()) {
            if (System.currentTimeMillis() > deadline) throw AssertionError("Timed out waiting until $what")
            Thread.sleep(10)
        }
    }

    private fun model() = models.track(BotManageViewModel(admin, null, "alice", "alice") { null })

    @Test
    fun theDetailsAreReadFirstAndAFailedReadIsTriedAgain() {
        failReads = true
        val model = model()
        waitUntil("the read has failed") { model.details == false }
        assertEquals("nothing unread is shown as stored", "", model.description)
        assertEquals("", model.color)

        failReads = false
        model.readDetails()
        assertNull("reading again", model.details)
        waitUntil("the details are read") { model.details == true }
        assertEquals("Alice", model.title)
        assertEquals("hsl(30 68% 58%)", model.color)
        assertFalse(model.hidden)
        assertEquals("Reads papers", model.description)
    }

    @Test
    fun aNameSavedWhileTheDetailsAreReadIsKept() {
        firstRead = CountDownLatch(1)
        val model = model()
        try {
            // Rename also requests profiles.list. Hold the details request before starting it.
            assertTrue(firstReadStarted.await(5, TimeUnit.SECONDS))
            waitUntil("the personality is read") { model.soul != null && !model.busy }
            assertNull(model.details)
            model.rename("Alicia")
            waitUntil("the name is saved") { !model.busy && model.title == "Alicia" }
        } finally {
            firstRead!!.countDown()
        }
        waitUntil("the details are read") { model.details == true }
        assertEquals("Alicia", model.title)
        assertEquals("hsl(30 68% 58%)", model.color)
    }

    @Test
    fun aColourHidingAndADescriptionShowOnThePageOnceSaved() {
        val model = model()
        waitUntil("the page is ready") { model.details == true && !model.busy }

        model.chooseColor("#dd4b4b")
        waitUntil("the colour is saved") { !model.busy && model.color == "#dd4b4b" }
        assertTrue(meta.contains("\"color\":\"#dd4b4b\""))

        // Automatic takes away any stored colour: a null one, as Hermes Desktop resets it.
        model.chooseColor(null)
        waitUntil("the colour is taken away") { !model.busy && model.color == "" }
        assertTrue(meta.contains("\"color\":null"))

        model.hide(true)
        waitUntil("the bot is hidden") { !model.busy && model.hidden }
        assertTrue(meta.contains("\"hidden\":true"))
        model.hide(false)
        waitUntil("the bot is shown again") { !model.busy && !model.hidden }
        assertTrue(meta.contains("\"hidden\":false"))

        model.saveDescription("  Summarises papers \n")
        waitUntil("the description is saved") { !model.busy && model.description == "Summarises papers" }
        assertEquals("Summarises papers", description)

        // A change that keeps losing to another client leaves the page as it was and says so.
        refuse = true
        model.chooseColor("#4b94dd")
        waitUntil("the refusal is shown") { !model.busy && model.error != null }
        assertTrue(model.error is BotMetaNotSaved)
        assertEquals("", model.color)
    }
}
