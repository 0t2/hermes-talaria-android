package me.zerot2.talaria.ui.chats

import java.util.concurrent.Executors
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import me.zerot2.talaria.auth.SignedInFixture
import me.zerot2.talaria.cache.DiskCache
import me.zerot2.talaria.chat.FakeGateway
import me.zerot2.talaria.management.Management
import me.zerot2.talaria.net.newHttpClient
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ChatProjectsViewModelTest {
    private val fixture = SignedInFixture()
    private val gateway = FakeGateway().also { fixture.dashboard.gateway = it }
    private val mainThread = Executors.newSingleThreadExecutor()
    private lateinit var model: ChatProjectsViewModel

    /**
     * The tree as Hermes answers it: a project the user made, one found from a git root, one found with no chats,
     * and the chats in none, with when each was last active and which project is the default.
     */
    private var active: String? = null
    private var projects = """
        {"id":"p1","label":"Talaria","path":"/work/talaria","sessionCount":2,"lastActive":10},
        {"id":"auto:/work/blog","label":"blog","path":"/work/blog","isAuto":true,"sessionCount":1,"lastActive":30},
        {"id":"auto:/work/empty","label":"empty","path":"/work/empty","isAuto":true,"sessionCount":0},
        {"id":"__no_project__","label":"Home","isNoProject":true,"sessionCount":3,"lastActive":20}"""
    private val tree get() = """{"projects":[$projects],"active_id":${active?.let { "\"$it\"" } ?: "null"}}"""

    @Before
    fun setUp() {
        Dispatchers.setMain(mainThread.asCoroutineDispatcher())
        gateway.handler = { method, params ->
            when (method) {
                "projects.tree" -> tree
                "projects.project_sessions" -> {
                    val id = (params["project_id"] as JsonPrimitive).content
                    """{"project":{"id":"$id","label":"Talaria","repos":[{"path":"/work/talaria","groups":[
                        {"sessions":[{"id":"a","last_active":10},{"id":"old","last_active":5,"archived":true}]},
                        {"sessions":[{"id":"b","last_active":20},{"id":"a","last_active":10}]}
                    ]}]}}"""
                }
                "projects.create" -> {
                    projects = """{"id":"p2","label":"Notes","path":"/work/notes","sessionCount":0}"""
                    if ((params["use"] as JsonPrimitive).content == "true") active = "p2"
                    """{"project":{"id":"p2","slug":"notes","name":"Notes","created_at":1}}"""
                }
                "projects.set_active" -> {
                    active = (params["id"] as? JsonPrimitive)?.content
                    """{"active_id":${active?.let { "\"$it\"" } ?: "null"}}"""
                }
                "projects.get" -> """{"project":{"id":"p1","name":"Talaria","primary_path":"/work/talaria","created_at":1,
                    "folders":[{"path":"/work/talaria","is_primary":true},{"path":"/work/docs"}]}}"""
                else -> """{"ok":true}"""
            }
        }
        model = ChatProjectsViewModel(Management(fixture.api, fixture.session, newHttpClient(), "research"))
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
        mainThread.shutdownNow()
        fixture.dashboard.close()
    }

    private fun waitUntil(what: String, condition: () -> Boolean) {
        val deadline = System.currentTimeMillis() + 5_000
        while (!condition()) {
            if (System.currentTimeMillis() > deadline) throw AssertionError("Timed out waiting until $what")
            Thread.sleep(10)
        }
    }

    @Test fun chipsPutTheDefaultProjectFirstThenTheRestByTheirLatestChat() {
        model.load()
        waitUntil("the tree is read") { model.loaded }
        assertEquals(listOf("auto:/work/blog", "__no_project__", "p1"), model.chips.map { it.id })
        assertFalse("Hermes found it; it is not stored", model.chips[0].editable)
        assertTrue(model.chips[2].editable)
        assertEquals("research", gateway.calls("projects.tree").last()["profile"]?.let { (it as JsonPrimitive).content })

        active = "p1"
        model.load()
        waitUntil("the default is read") { model.activeId == "p1" }
        assertEquals(listOf("p1", "auto:/work/blog", "__no_project__"), model.chips.map { it.id })
    }

    @Test fun theTreeReadLastTimeStandsAtOnceUntilHermesAnswers() {
        val cache = DiskCache(java.nio.file.Files.createTempDirectory("talaria-projects").toFile())
        val scope = "dashboard\nuser\nresearch"
        active = "p1"
        val first = ChatProjectsViewModel(Management(fixture.api, fixture.session, newHttpClient(), "research"), cache, scope)
        first.load()
        waitUntil("the tree is read and kept") { first.answered && runBlocking { cache.read(scope, PROJECTS_KEY, ProjectTree.serializer()) } != null }

        // Next time, before anything is asked of Hermes: the chips as they were, the default first.
        val asked = gateway.calls("projects.tree").size
        val next = ChatProjectsViewModel(Management(fixture.api, fixture.session, newHttpClient(), "research"), cache, scope)
        waitUntil("the kept tree is shown") { next.loaded }
        assertFalse("Hermes has not answered yet", next.answered)
        assertEquals(asked, gateway.calls("projects.tree").size)
        assertEquals(listOf("p1", "auto:/work/blog", "__no_project__"), next.chips.map { it.id })
        assertEquals("/work/talaria", next.newChatFolder)

        // Hermes' answer replaces it.
        projects = """{"id":"p1","label":"Talaria","path":"/work/talaria","sessionCount":2}"""
        next.load()
        waitUntil("Hermes answers") { next.answered }
        assertEquals(listOf("p1"), next.chips.map { it.id })

        // Another profile's tree is not shown.
        val other = ChatProjectsViewModel(Management(fixture.api, fixture.session, newHttpClient(), "other"), cache, "dashboard\nuser\nother")
        Thread.sleep(200)
        assertFalse(other.loaded)
    }

    @Test fun aScreenThatNeedsTheTreeAsksForItOnceAndARefreshDoesNotStartOver() {
        model.loadOnce()
        model.refresh()
        model.loadOnce()
        waitUntil("the tree is read") { model.answered }
        Thread.sleep(100)
        assertEquals("One request while one was on its way", 1, gateway.calls("projects.tree").size)
        model.loadOnce()
        Thread.sleep(100)
        assertEquals("Not asked again once answered", 1, gateway.calls("projects.tree").size)
        model.refresh()
        waitUntil("a refresh asks again") { gateway.calls("projects.tree").size == 2 }
    }

    @Test fun aNewChatStartsInTheChosenProjectElseTheDefaultElseHermesDefault() {
        model.load()
        waitUntil("the tree is read") { model.loaded }
        assertNull("No default: Hermes' own default folder", model.newChatFolder)
        model.select("auto:/work/blog")
        assertEquals("/work/blog", model.newChatFolder)
        model.select("__no_project__")
        assertNull(model.newChatFolder)
        active = "p1"
        model.select(null)
        model.load()
        waitUntil("the default is read") { model.activeId == "p1" }
        assertEquals("/work/talaria", model.newChatFolder)
    }

    @Test fun choosingAProjectShowsItsChatsOnceNewestFirstWithoutArchivedOrForgottenOnes() {
        model.load()
        waitUntil("the tree is read") { !model.loading }
        assertNull(model.selectedChats)
        model.select("p1")
        waitUntil("the project's chats are read") { model.selectedChats != null }
        assertEquals("p1", model.selected?.id)
        assertEquals(listOf("b", "a"), model.selectedChats?.map { it.id })
        model.forget("b")
        waitUntil("the archived chat is hidden") { model.selectedChats?.map { it.id } == listOf("a") }
        model.select(null)
        waitUntil("every chat is shown again") { model.selected == null && model.selectedChats == null }
    }

    @Test fun aChosenProjectThatIsGoneGoesBackToEveryChat() {
        model.load()
        waitUntil("the tree is read") { !model.loading }
        model.select("auto:/work/blog")
        projects = """{"id":"p1","label":"Talaria","path":"/work/talaria","sessionCount":2}"""
        model.load()
        waitUntil("the choice is dropped") { model.selectedId == null }
    }

    @Test fun aNewProjectGetsItsFolderAsPrimaryAndIsChosen() {
        var created: String? = null
        model.create(" Notes ", "/work/notes") { created = it }
        waitUntil("the project is made") { created != null }
        assertEquals("p2", created)
        assertEquals("p2", model.selectedId)
        assertEquals(
            Json.parseToJsonElement("""{"name":"Notes","folders":["/work/notes"],"primary_path":"/work/notes","use":false,"profile":"research"}"""),
            gateway.calls("projects.create").single(),
        )
        waitUntil("the tree is read again") { model.projects.map { it.id } == listOf("p2") }
        assertEquals("p2", model.selectedId)
        assertNull(model.activeId)
    }

    @Test fun theSheetNamesANewProjectAfterItsFolderAndCanMakeItTheDefault() {
        model.openSheet()
        model.pickFolder("/work/notes/")
        assertEquals("notes", model.draft?.name)
        model.pickFolder("/work/other")
        assertEquals("A name the folder gave follows the folder", "other", model.draft?.name)
        model.editSheet(model.draft!!.copy(name = "Notes", makeDefault = true))
        model.pickFolder("/work/notes")
        assertEquals("A name the user typed stays", "Notes", model.draft?.name)
        model.submitSheet()
        waitUntil("the sheet closes") { model.draft == null }
        assertEquals(JsonPrimitive(true), gateway.calls("projects.create").single()["use"])
        waitUntil("the new project is the default") { model.activeId == "p2" && model.chips.firstOrNull()?.id == "p2" }
    }

    @Test fun editingAProjectRenamesItMovesItToOneFolderAndSetsTheDefault() {
        model.load()
        waitUntil("the tree is read") { model.loaded }
        val project = model.projects.first { it.id == "p1" }
        model.openSheet(project)
        assertEquals(ProjectDraft(project, "Talaria", "/work/talaria", makeDefault = false), model.draft)
        model.editSheet(model.draft!!.copy(name = "Talaria app", folder = "/work/app", makeDefault = true))
        model.submitSheet()
        waitUntil("the sheet closes") { model.draft == null }
        assertEquals(JsonPrimitive("Talaria app"), gateway.calls("projects.update").single()["name"])
        val added = gateway.calls("projects.add_folder").single()
        assertEquals(JsonPrimitive("/work/app"), added["path"])
        assertEquals(JsonPrimitive(true), added["is_primary"])
        assertEquals(listOf("/work/talaria", "/work/docs"), gateway.calls("projects.remove_folder").map { (it["path"] as JsonPrimitive).content })
        assertEquals(JsonPrimitive("p1"), gateway.calls("projects.set_active").single()["id"])
        assertEquals("p1", model.activeId)
    }

    @Test fun theDefaultIsSetAndClearedAndAFoundProjectIsStoredToBecomeIt() {
        model.load()
        waitUntil("the tree is read") { model.loaded }
        model.setDefault(model.projects.first { it.id == "p1" })
        waitUntil("p1 is the default") { model.activeId == "p1" && !model.busy }
        model.setDefault(null, makeDefault = false)
        waitUntil("no default") { model.activeId == null && !model.busy }
        assertEquals(listOf(true, false), gateway.calls("projects.set_active").map { it.containsKey("id") })

        model.select("auto:/work/blog")
        model.setDefault(model.projects.first { it.id == "auto:/work/blog" })
        waitUntil("the found project is stored as the default") { model.activeId == "p2" && !model.busy }
        val created = gateway.calls("projects.create").single()
        assertEquals(JsonPrimitive("blog"), created["name"])
        assertEquals(JsonPrimitive(true), created["use"])
        assertEquals("The chips stay on it under its new ID", "p2", model.selectedId)
    }
}
