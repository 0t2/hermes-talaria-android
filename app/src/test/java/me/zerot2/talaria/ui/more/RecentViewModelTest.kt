package me.zerot2.talaria.ui.more

import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import me.zerot2.talaria.TestViewModels
import me.zerot2.talaria.auth.FakeDashboard
import me.zerot2.talaria.auth.HermesException
import me.zerot2.talaria.auth.SignedInFixture
import me.zerot2.talaria.ops.Board
import me.zerot2.talaria.ops.ChatRef
import me.zerot2.talaria.ops.FOCUS_BOARD
import me.zerot2.talaria.ops.KanbanTask
import me.zerot2.talaria.ops.OpsApi
import me.zerot2.talaria.ops.RecentApi
import me.zerot2.talaria.ops.TaskDetail
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class RecentViewModelTest {
    private val models = TestViewModels()

    @Before fun setUp() = models.setUp()
    @After fun tearDown() = models.tearDown()

    private suspend fun until(done: () -> Boolean) = withTimeout(5_000) { while (!done()) delay(5) }
    private suspend fun <T> onMain(block: suspend () -> T): T = withContext(Dispatchers.Main) { block() }

    private class Api(var tasks: List<KanbanTask>?) : RecentApi {
        var down = false
        override suspend fun boards() = tasks?.let { listOf(Board("main", "Main")) }
        override suspend fun cards(board: String) = tasks.orEmpty()
        override suspend fun task(board: String, id: String): TaskDetail {
            if (down) throw HermesException.Server(503, "down")
            return TaskDetail(tasks.orEmpty().first { it.id == id })
        }
    }

    private val now = System.currentTimeMillis() / 1000
    private val done = KanbanTask("t_1", "Done one", status = "done", createdAt = now - 900, completedAt = now - 60, sessionId = "s1", createdBy = "writer")

    @Test fun anOpenedMatterGetsItsCourseAndItsChatAndStaysWhenItLeavesTheList() = runBlocking {
        val api = Api(listOf(done))
        val model = models.track(RecentViewModel(api) { profile, _ -> profile == "default" })
        onMain { model.refresh().join() }
        assertTrue(model.loaded && model.available)
        onMain { model.open(model.snapshot!!.matters.single(), "main") }
        until { model.open?.full == true && model.chat != null && !model.reading }
        assertEquals(ChatRef("default", "s1"), model.chat)

        api.tasks = emptyList()
        onMain { model.refresh().join() }
        assertEquals("main/t_1", model.open?.key)
        assertEquals(0, model.snapshot!!.matters.size)
        onMain { model.close() }
        assertNull(model.open)
        assertNull(model.chat)
    }

    @Test fun aCourseThatCannotBeReadSaysSoAndCanBeReadAgain() = runBlocking {
        val api = Api(listOf(done)).apply { down = true }
        val model = models.track(RecentViewModel(api) { _, _ -> false })
        onMain { model.refresh().join() }
        onMain { model.open(model.snapshot!!.matters.single(), "main") }
        until { model.courseError != null }
        assertFalse(model.reading)
        api.down = false
        onMain { model.readCourse() }
        until { model.open?.full == true }
        assertNull(model.courseError)
    }

    @Test fun aMatterAskedForBeforeAnythingWasReadOpensWhenItIs() = runBlocking {
        val api = Api(emptyList())
        val told = CopyOnWriteArrayList<Int?>()
        val model = models.track(RecentViewModel(api, told = { told += it?.matters?.size }) { _, _ -> false })
        onMain { model.openByKey("main/t_1", "main") }
        assertNull(model.open)
        api.tasks = listOf(done)
        onMain { model.refresh().join() }
        assertEquals("main/t_1", model.open?.key)
        onMain { model.close() }
        onMain { model.openByKey("main/t_1", "main") }
        assertEquals("at once, now that it is known", "main/t_1", model.open?.key)

        // One that is gone leaves the list, and does not open later.
        onMain { model.openByKey("main/gone", "main"); model.refresh().join() }
        api.tasks = listOf(done, done.copy(id = "gone"))
        onMain { model.refresh().join() }
        assertNull(model.open)
        assertEquals(listOf<Int?>(1, 1, 2), told)
    }

    @Test fun withoutTheKanbanPluginThereIsNothingToShow() = runBlocking {
        val model = models.track(RecentViewModel(Api(null)) { _, _ -> false })
        onMain { model.refresh().join() }
        assertTrue(model.loaded)
        assertFalse(model.available)
        assertNull(model.snapshot)
        assertNull(model.error)
    }

    @Test fun boardsOpensOnRecentUntilABoardIsPickedAndTheDataBoardIsNotListed() = runBlocking<Unit> {
        val owner = SignedInFixture()
        try {
            val root = "/api/plugins/kanban"
            val read = CopyOnWriteArrayList<String?>()
            owner.dashboard.api["$root/boards"] = {
                FakeDashboard.json(200, """{"boards":[{"slug":"default"},{"slug":"ops"},{"slug":"$FOCUS_BOARD"}],"current":"$FOCUS_BOARD"}""")
            }
            owner.dashboard.api["$root/board"] = { url ->
                read += url.queryParameter("board")
                FakeDashboard.json(200, """{"columns":[{"name":"todo","tasks":[]}],"assignees":[],"latest_event_id":0}""")
            }
            val picks = CopyOnWriteArrayList<String?>()
            val api = OpsApi(owner.api) { null }
            val model = models.track(BoardViewModel(api, null) { picks += it })
            until { model.loaded }
            assertTrue(model.recent)
            assertEquals(listOf("default", "ops"), model.boards.map { it.slug })
            // A new task made from the Recent page goes to a real board.
            assertEquals("default", model.board)
            assertEquals(emptyList<String?>(), read)

            onMain { model.showBoard("ops") }
            until { model.loaded && model.columns.isNotEmpty() }
            assertFalse(model.recent)
            assertEquals(listOf("ops"), read)
            onMain { model.showRecent() }
            assertTrue(model.recent)
            assertEquals(listOf("ops", null), picks)

            val again = models.track(BoardViewModel(api, "ops") {})
            until { again.loaded }
            assertFalse(again.recent)
            assertNotNull(again.columns.singleOrNull())
        } finally { owner.dashboard.close() }
    }
}
