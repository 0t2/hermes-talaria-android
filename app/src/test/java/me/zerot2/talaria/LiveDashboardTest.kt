package me.zerot2.talaria

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import me.zerot2.talaria.auth.AuthApi
import me.zerot2.talaria.auth.HermesException
import me.zerot2.talaria.auth.MemoryStore
import me.zerot2.talaria.auth.Session
import me.zerot2.talaria.auth.SessionState
import me.zerot2.talaria.auth.SignInFlow
import me.zerot2.talaria.chat.ChatApi
import me.zerot2.talaria.chat.NoticeItem
import me.zerot2.talaria.chat.kanbanTask
import me.zerot2.talaria.chat.SettingsApi
import me.zerot2.talaria.chat.buildTranscript
import me.zerot2.talaria.net.DashboardApi
import me.zerot2.talaria.ops.OpsApi
import me.zerot2.talaria.ops.latestReportRun
import me.zerot2.talaria.ops.isoToEpochSeconds
import me.zerot2.talaria.net.GatewayProbe
import me.zerot2.talaria.net.ServerAddress
import me.zerot2.talaria.net.newHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Assume.assumeTrue
import org.junit.Test

/**
 * Runs the sign-in and session code against a real Hermes dashboard, normally the test container
 * of docs/dev-environment.md. Skipped unless TALARIA_LIVE_URL is set:
 *
 *     set -a; . .dev/test-login.env; set +a
 *     TALARIA_LIVE_URL=http://127.0.0.1:9119 ./gradlew :app:testDebugUnitTest --tests '*LiveDashboardTest' --rerun
 *
 * It makes three password logins, so it fits the server's limit of ten per minute.
 */
class LiveDashboardTest {
    private val url = System.getenv("TALARIA_LIVE_URL").orEmpty()
    private val username = System.getenv("HERMES_DASHBOARD_BASIC_AUTH_USERNAME").orEmpty()
    private val password = System.getenv("HERMES_DASHBOARD_BASIC_AUTH_PASSWORD").orEmpty()

    @Test
    fun theNotificationShelfBorrowsAnOpenGateway() = runBlocking {
        assumeTrue("TALARIA_LIVE_URL is not set", url.isNotEmpty())
        val folder = java.nio.file.Files.createTempDirectory("live-attention").toFile()
        val server = ServerAddress.parse(url)
        val dash = me.zerot2.talaria.auth.Dashboard(
            me.zerot2.talaria.auth.Saved(id = "live-attention", address = url), MemoryStore(), newHttpClient(),
            java.io.File(folder, "cache"), java.io.File(folder, "journal"),
        )
        try {
            dash.session.restore()
            dash.session.signIn(server, username, password)
            val socket = dash.session.withTicket { address, ticket ->
                me.zerot2.talaria.gateway.GatewaySocket.open(dash.socketHttp, address, ticket)
            }
            try {
                val shelf = me.zerot2.talaria.notify.readAttention(dash, changeSocket = socket)
                assertFalse("the test dashboard's session stores and availability are known", shelf.partial)
                assertTrue(socket.call("session.active_list").containsKey("sessions"))
                // Explicitly selecting the host profile must keep its name in report routes.
                dash.session.setProfile("default")
                val named = me.zerot2.talaria.notify.readAttention(dash, changeSocket = socket)
                assertFalse(named.partial)
                val owners = dash.reports.unread.value.orEmpty().map { it.profile }
                for (item in named.items.filter { it.kind == me.zerot2.talaria.notify.NoteKind.Report }) {
                    assertTrue(item.profile != null && item.profile in owners)
                    assertEquals("@${item.profile}", me.zerot2.talaria.management.reportProfileLabel(item.profile))
                    assertEquals(me.zerot2.talaria.ui.InboxRoute(item.profile, item.target),
                        me.zerot2.talaria.ui.notifications.attentionRoute(item.kind, item.profile, item.target, item.title, false))
                }
            } finally {
                socket.close()
            }
        } finally {
            folder.deleteRecursively()
        }
        Unit
    }

    @Test
    fun signInRenewConnectAndSignOut() = runBlocking {
        assumeTrue("TALARIA_LIVE_URL is not set", url.isNotEmpty())
        val server = ServerAddress.parse(url)
        val http = newHttpClient()
        val api = AuthApi(http)
        val store = MemoryStore()
        var now = System.currentTimeMillis() / 1000
        val session = Session(api, store, SignInFlow(api), Dispatchers.Unconfined) { now }
        session.restore()

        // A wrong password is refused, and the same started sign-in then accepts the right one.
        try {
            session.signIn(server, username, "$password-wrong")
            fail("A wrong password was accepted")
        } catch (_: HermesException.InvalidCredentials) {
        }
        session.signIn(server, username, password)
        assertTrue(session.state.value is SessionState.SignedIn)
        val first = store.saved.tokens!!
        assertEquals("basic", first.provider)
        assertTrue("expires_at should be in the future", first.expiresAt > now)
        assertEquals(username, session.authorized { s, token -> api.me(s, token).userId })

        // The chat socket opens with a ticket. From Hermes 1.0 a dashboard hands its chats to the gateway
        // (unless `dashboard.sessions` is `legacy`), and says so here; before that it ran them itself.
        val ready = GatewayProbe(http).check(server, session.wsTicket())
        println("The chat socket's sessions are run by the gateway: ${ready.sessionAuthority}")

        // A ticket works once.
        val ticket = session.wsTicket()
        GatewayProbe(http).check(server, ticket)
        try {
            GatewayProbe(http).check(server, ticket)
            fail("A used ticket opened a second socket")
        } catch (e: HermesException.Server) {
            println("Used ticket refused with status ${e.status}")
        }

        // The chat list and a transcript decode from what the real server sends.
        val chats = ChatApi(DashboardApi(http, session))
        val list = chats.sessions(offset = 0)
        assertTrue("total should cover the rows returned", list.total >= list.sessions.size)
        list.sessions.firstOrNull()?.let { chat ->
            assertTrue("a listed chat has an id and a time", chat.id.isNotEmpty() && (chat.lastActive ?: chat.startedAt) > 0)
            val page = chats.messages(chat.id, offset = 0)
            assertTrue("a listed chat has stored messages", page.messages.isNotEmpty())
            assertEquals(page.messages.map { it.id }.sorted(), page.messages.map { it.id })
            val items = buildTranscript(page.messages)
            assertTrue("its transcript shows something", items.isNotEmpty())
            assertEquals(items.size, items.map { it.key }.toSet().size)
            println("Read ${list.sessions.size} of ${list.total} chats; the first has ${page.messages.size} rows shown as ${items.size} items")
        } ?: println("The dashboard has no chats; list and transcript decoding was not exercised")
        try {
            chats.messages("no-such-chat", offset = 0)
            fail("A missing chat returned messages")
        } catch (e: HermesException.Server) {
            assertEquals(404, e.status)
        }

        // Profiles and models: every profile lists its chats and its models; saving the default
        // model it already has is accepted.
        var profile: String? = null
        val settings = SettingsApi(DashboardApi(http, session)) { profile }
        assertTrue("the server names its active profile", settings.ownProfile().isNotBlank())
        val shell = DashboardApi(http, session).get("/talaria-qa/browser-route")
        assertEquals(200, shell.status)
        assertTrue(shell.headers["Content-Type"].orEmpty().contains("text/html"))
        val profiles = settings.profiles()
        assertTrue("there is at least the default profile", profiles.any { it.name == "default" })
        for (candidate in profiles) {
            profile = candidate.name
            val options = settings.modelOptions()
            val ofProfile = ChatApi(DashboardApi(http, session)) { profile }.sessions(offset = 0)
            println("Profile ${candidate.name}: model ${options.provider}/${options.model}, ${options.providers.sumOf { it.models.size }} models offered, ${ofProfile.total} chats")
            if (options.model.isNotEmpty()) {
                assertTrue("the current model is among those offered", options.providers.any { it.slug == options.provider && options.model in it.models })
                val saved = settings.setDefaultModel(options.provider, options.model)
                assertTrue("saving the current default is accepted", saved.ok && !saved.confirmRequired)
            }
        }
        profile = "no-such-profile"
        try {
            settings.modelOptions()
            fail("An unknown profile was accepted")
        } catch (e: HermesException.Server) {
            println("Unknown profile refused with ${e.status}: ${e.detail}")
        }

        // Scheduled jobs: create, list, pause, resume, edit, run history, delete.
        profile = null
        val ops = OpsApi(DashboardApi(http, session)) { profile }
        val job = ops.createCronJob("Talaria live test", "Say hello.", "every day at 9am")
        println("Cron job ${job.id}: '${job.scheduleDisplay}' state=${job.state} next=${job.nextRunAt} (${isoToEpochSeconds(job.nextRunAt)})")
        try {
            assertTrue(job.enabled && isoToEpochSeconds(job.nextRunAt)!! > now)
            assertTrue(ops.cronJobs().any { it.id == job.id && !it.running })
            ops.setCronJobEnabled(job.id, false)
            assertEquals("paused", ops.cronJobs().first { it.id == job.id }.state)
            ops.setCronJobEnabled(job.id, true)
            val edited = ops.updateCronJob(job.id, "Talaria live test 2", "Say hi.", "every 2h")
            assertEquals("Talaria live test 2", edited.name)
            println("Edited schedule: '${edited.scheduleDisplay}'")
            assertTrue(ops.cronRuns(job.id).isEmpty())
            // "Run now": the request answers when the run is over.
            val started = System.currentTimeMillis()
            ops.runCronJob(job.id)
            // A dashboard that hands its sessions to the gateway (Hermes 1.0) answers at once and the run goes on.
            var ran = ops.cronJobs().first { it.id == job.id }
            println("Run now answered after ${(System.currentTimeMillis() - started) / 1000}s with running=${ran.running}")
            while (ran.running && System.currentTimeMillis() - started < 240_000) {
                kotlinx.coroutines.delay(3_000)
                ran = ops.cronJobs().first { it.id == job.id }
            }
            val runs = ops.cronRuns(job.id)
            println("Run now took ${(System.currentTimeMillis() - started) / 1000}s: last_run_at=${ran.lastRunAt} last_status=${ran.lastStatus} last_error=${ran.lastError} running=${ran.running} runs=${runs.map { it.source + ":" + it.title }}")
            assertTrue("the run is recorded on the job", ran.lastRunAt != null)
            assertEquals("ok", ran.lastStatus)
            assertFalse(ran.running)
            val owner = requireNotNull(ran.profile)
            val scoped = OpsApi(DashboardApi(http, session)) { owner }
            val current = scoped.cronJobs().single { it.id == job.id && it.profile == owner }
            assertEquals("Talaria live test 2", current.name)
            val run = requireNotNull(scoped.cronRuns(job.id).latestReportRun(job.id, owner))
            val report = ChatApi(DashboardApi(http, session)) { owner }.scheduledReport(run.id)
            assertFalse("completed run has a report", report.isNullOrBlank())
            try {
                ops.createCronJob("bad", "x", "whenever the moon is full")
                fail("A nonsense schedule was accepted")
            } catch (e: HermesException.Server) {
                println("Bad schedule refused with ${e.status}: ${e.detail?.take(80)}")
            }
        } finally {
            ops.deleteCronJob(job.id)
        }
        assertTrue(ops.cronJobs().none { it.id == job.id })

        // Kanban: a task is created, shown on the board, commented on, moved and archived.
        val boards = ops.boards()
        if (boards == null) {
            println("The Kanban plugin is off; boards were not exercised")
        } else {
            val board = boards.second
            assertTrue(boards.first.any { it.slug == board })
            // Clear what an earlier, failed run may have left.
            for (leftover in ops.board(board).flatMap { it.tasks }.filter { it.title == "Talaria live test task" }) {
                ops.moveTask(board, leftover.id, "archived")
            }
            ops.createTask(board, "Talaria live test task", "Created by the app's test.")
            var columns = ops.board(board)
            println("Board '$board' columns: ${columns.map { "${it.name}(${it.tasks.size})" }}")
            val task = columns.flatMap { it.tasks }.first { it.title == "Talaria live test task" }
            ops.commentOnTask(board, task.id, "A comment from the test.")
            // Use the live task and board in a notification without blocking a worker.
            val notice = NoticeItem("n", "internal_notification",
                "[kanban] Task ${task.id} blocked; needs attention.\nTitle: ${task.title}\nBoard: $board")
            val target = requireNotNull(notice.kanbanTask())
            val detail = ops.task(requireNotNull(target.board), target.id)
            assertEquals(task.id, detail.task.id)
            assertEquals("Created by the app's test.", detail.task.body)
            assertEquals(listOf("A comment from the test."), detail.comments.map { it.body })
            // The server decides which moves are allowed and says why not; the app shows its words.
            try {
                ops.moveTask(board, task.id, "done")
                fail("Done without saying what was done was accepted")
            } catch (e: HermesException.Server) {
                println("Done without a summary refused with ${e.status}: ${e.detail}")
            }
            ops.moveTask(board, task.id, "done", summary = "Checked by the test.")
            columns = ops.board(board)
            assertEquals("done", columns.first { column -> column.tasks.any { it.id == task.id } }.name)
            ops.moveTask(board, task.id, "archived")
            assertTrue(ops.board(board).none { column -> column.tasks.any { it.title == "Talaria live test task" } })
        }

        // Past the expiry time the session renews itself and keeps working.
        now = first.expiresAt + 1
        assertEquals(username, session.authorized { s, token -> api.me(s, token).userId })
        val second = store.saved.tokens!!
        assertNotEquals(first.accessToken, second.accessToken)
        assertNotEquals(first.refreshToken, second.refreshToken)

        // Signing out revokes the login on the server: neither refresh token works afterwards.
        assertTrue("the server was told", session.signOut())
        assertEquals(SessionState.SignedOut(server.value, username, expired = false), session.state.value)
        for (token in listOf(first, second)) {
            try {
                api.refresh(server, token.refreshToken, token.provider)
                fail("A refresh token survived sign-out")
            } catch (_: HermesException.SessionExpired) {
            }
        }
        try {
            api.me(server, second.accessToken)
            fail("An access token survived sign-out")
        } catch (_: HermesException.SessionExpired) {
        }

        // A dashboard that has moved on still lets the same person sign in again.
        session.signIn(server, username, password)
        assertTrue("the server was told", session.signOut())
    }
}
