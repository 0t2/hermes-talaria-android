package me.zerot2.talaria.ops

import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import java.time.LocalDate
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withTimeout
import me.zerot2.talaria.auth.FakeDashboard
import me.zerot2.talaria.auth.FakeDashboard.Companion.json
import me.zerot2.talaria.auth.HermesException
import me.zerot2.talaria.auth.SignedInFixture
import me.zerot2.talaria.ui.host.GatewayRestart
import me.zerot2.talaria.ui.host.HostStatusViewModel
import me.zerot2.talaria.ui.host.UsageViewModel
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class HostApiTest {
    private val fixture = SignedInFixture()
    private val server = fixture.dashboard
    private val host = HostApi(fixture.api)
    private val mainThread = Executors.newSingleThreadExecutor()

    /** Stands in for the app's scope, which outlives the screen. */
    private val app = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    private class Call(val method: String, val path: String, val query: Map<String, String?>)

    private val calls = CopyOnWriteArrayList<Call>()

    private fun on(path: String, answer: (FakeDashboard.Asked) -> mockwebserver3.MockResponse) {
        server.routes[path] = { asked ->
            calls += Call(asked.method, path, asked.url.queryParameterNames.associateWith { asked.url.queryParameter(it) })
            answer(asked)
        }
    }

    private fun waitUntil(what: String, condition: () -> Boolean) {
        val deadline = System.currentTimeMillis() + 5_000
        while (!condition()) {
            if (System.currentTimeMillis() > deadline) throw AssertionError("Timed out waiting until $what")
            Thread.sleep(10)
        }
    }

    @Before
    fun setUp() = Dispatchers.setMain(mainThread.asCoroutineDispatcher())

    @After
    fun tearDown() {
        app.cancel()
        Dispatchers.resetMain()
        mainThread.shutdownNow()
        server.close()
    }

    /** Trimmed from Hermes 1.0.0; 0.23.6 sends the same fields, without a few the app does not read. */
    private val running = """{"version":"1.0.0","release_date":"2026.11.30","import_keep_host":1,"gateway_running":true,
        "gateway_state":"running","gateway_platforms":{"telegram":{"state":"connected","error_message":null},
        "discord":{"state":"error","error_message":"Bad token","needs_attention":true},"odd":"not an object"},
        "gateway_exit_reason":null,"active_agents":2,"gateway_busy":true,"active_sessions":5,
        "components":{"gateway":{"status":"ok","state":"running"},"dashboard":{"status":"ok"},"storage":{"status":"degraded"},
        "platforms":{"status":"degraded","configured":2,"connected":1}},"overall":"degraded",
        "memory":{"pressure":"ok","gateway_rss_mb":412.5,"system_total_mb":16000,"system_available_mb":9000,"swap_used_mb":null},
        "disk":{"pressure":"elevated","total_mb":100000,"free_mb":8000,"used_percent":92.0},
        "profiles":["default","work"],"gateway_mode":"multiplex","install_id":"x"}"""

    @Test
    fun theStatusIsReadForTheMachineAndToleratesWhatItDoesNotKnow() = runBlocking {
        on("/api/status") { json(200, running) }
        val status = host.status()
        assertEquals("1.0.0", status.version)
        assertTrue(status.gatewayRunning)
        assertEquals("multiplex", status.gatewayMode)
        assertEquals("", status.exitReason)
        assertEquals(2, status.activeAgents)
        assertEquals(5, status.activeSessions)
        assertEquals(listOf("discord", "telegram"), status.platforms.map { it.name })
        assertEquals(listOf(false, true), status.platforms.map { it.healthy })
        assertEquals("Bad token", status.platforms.first().error)
        assertEquals(listOf("platforms", "storage"), status.degradedParts)
        assertEquals(92.0, status.disk!!.usedPercent!!, 0.0)
        assertEquals("elevated", status.disk!!.pressure)
        assertEquals(412.5, status.memory!!.gatewayMb!!, 0.0)
        // About the machine, as on the web client: no profile is named.
        assertNull(calls.single().query["profile"])
    }

    @Test
    fun aStoppedGatewaySaysWhy() = runBlocking {
        on("/api/status") { json(200, """{"version":"0.23.6","gateway_running":false,"gateway_state":null,"gateway_exit_reason":"signal 15","components":{},"overall":"ok"}""") }
        val status = host.status()
        assertFalse(status.gatewayRunning)
        assertEquals("", status.gatewayState)
        assertEquals("signal 15", status.exitReason)
        assertTrue(status.platforms.isEmpty())
        assertNull(status.disk)
    }

    @Test
    fun usageIsReadForTheProfileAndPeriodAsked() = runBlocking {
        on("/api/analytics/usage") {
            json(200, """{"daily":[{"day":"2026-12-08","input_tokens":1200,"output_tokens":300,"cache_read_tokens":50,"reasoning_tokens":0,
                "estimated_cost":0.012,"actual_cost":0,"sessions":2,"api_calls":7}],
                "by_model":[{"model":"m1","input_tokens":1200,"output_tokens":300,"estimated_cost":0.012,"sessions":2,"api_calls":7},
                {"model":"","input_tokens":0,"output_tokens":0,"estimated_cost":null,"sessions":1,"api_calls":0}],
                "by_task":[],"totals":{"total_input":1200,"total_output":300,"total_cache_read":50,"total_reasoning":0,
                "total_estimated_cost":0.012,"total_actual_cost":0,"total_sessions":3,"total_api_calls":7},
                "period_days":30,"skills":{},"tools":[]}""")
        }
        val usage = host.usage(30, "work")
        assertEquals(mapOf("days" to "30", "profile" to "work"), calls.single().query)
        assertEquals(1500L, usage.daily.single().tokens)
        assertEquals(listOf("m1", ""), usage.byModel.map { it.model })
        assertEquals(0.0, usage.byModel[1].estimatedCost, 0.0)
        assertTrue(usage.totals.estimated)
        assertEquals(0.012, usage.totals.cost, 1e-9)
        assertEquals(30, usage.periodDays)
        // The profile the dashboard runs as is asked for by naming none.
        host.usage(7, null)
        assertNull(calls.last().query["profile"])
    }

    @Test
    fun daysWithoutChatsAreFilledInOnlyWhenEveryRowFallsInThePeriod() {
        val today = LocalDate.of(2026, 12, 10)
        val filled = fillDays(listOf(UsageDay("2026-12-08", input = 5), UsageDay("2026-12-10", output = 1)), 7, today)
        // Hermes counts the last 7 × 24 hours: 8 dates, the first from the hour the period starts.
        assertEquals((3..10).map { "2026-12-%02d".format(it) }, filled.map { it.day })
        assertEquals(listOf(0L, 0L, 0L, 0L, 0L, 5L, 0L, 1L), filled.map { it.tokens })
        // A chat on that first, partial day is filled in with the others.
        val partial = fillDays(listOf(UsageDay("2026-12-03", input = 2), UsageDay("2026-12-10", output = 1)), 7, today)
        assertEquals((3..10).map { "2026-12-%02d".format(it) }, partial.map { it.day })
        assertEquals(listOf(2L, 0L, 0L, 0L, 0L, 0L, 0L, 1L), partial.map { it.tokens })
        // A host in another time zone already wrote tomorrow's date: its rows are shown as they came.
        val ahead = listOf(UsageDay("2026-12-11", input = 3))
        assertEquals(ahead, fillDays(ahead, 7, today))
        assertTrue(fillDays(emptyList(), 30, today).isEmpty())
    }

    /** A running gateway in its life [bootId], as `/api/status` reports it; null for a gateway that has not written one. */
    private fun life(bootId: String?, running: Boolean = true, state: String = "running") =
        """{"version":"1.0.0","gateway_running":$running,"gateway_state":"$state","components":{},"overall":"ok",
        "memory":{"pressure":"ok","boot_id":${bootId?.let { "\"$it\"" } ?: "null"}}}"""

    @Test
    fun onS6TheOldGatewayWindingDownIsNotTakenForTheNewOne() {
        // The Docker image: the job only sends SIGTERM and ends; the old gateway keeps its PID file while it drains.
        on("/api/gateway/restart") { json(200, """{"ok":true,"pid":42,"name":"gateway-restart"}""") }
        on("/api/actions/gateway-restart/status") { json(200, """{"running":false,"exit_code":0,"lines":["s6-svc -t"]}""") }
        val answers = listOf(life("A")) + List(15) { life("A", state = "draining") } +
            listOf(life("A"), life(null), life("A", running = false), life("B", state = "starting"))
        val reads = AtomicInteger()
        on("/api/status") { json(200, answers[minOf(reads.getAndIncrement(), answers.lastIndex)]) }
        val back = AtomicInteger()
        val model = HostStatusViewModel(host, onGatewayBack = { back.incrementAndGet() }, outliving = app, pollMillis = 10)
        model.restartGateway()
        waitUntil("the old gateway was read draining") { reads.get() >= 3 }
        assertEquals(GatewayRestart.Stage.Waiting, model.restart!!.stage)
        assertEquals(0, back.get())
        waitUntil("the gateway is back") { model.restart?.stage == GatewayRestart.Stage.Back }
        assertEquals("B", model.status!!.memory!!.bootId)
        assertTrue("only the new life counts", reads.get() >= answers.size)
        Thread.sleep(50)
        assertEquals(1, back.get())
    }

    @Test
    fun withoutAServiceManagerTheJobThatBecameTheGatewayDoesNotHoldTheRestartUp() {
        // The job runs the new gateway itself: it never ends.
        on("/api/gateway/restart") { json(200, """{"ok":true,"pid":42,"name":"gateway-restart"}""") }
        on("/api/actions/gateway-restart/status") { json(200, """{"running":true,"exit_code":null,"lines":["Gateway running"]}""") }
        val answers = listOf(life("A"), life("A"), life(null, running = false), life("B"))
        val reads = AtomicInteger()
        on("/api/status") { json(200, answers[minOf(reads.getAndIncrement(), answers.lastIndex)]) }
        val back = AtomicInteger()
        val model = HostStatusViewModel(host, onGatewayBack = { back.incrementAndGet() }, outliving = app, pollMillis = 10)
        model.restartGateway()
        waitUntil("the gateway is back") { model.restart?.stage == GatewayRestart.Stage.Back }
        assertEquals(1, back.get())
        assertFalse(model.restart!!.busy)
        assertEquals(listOf("Gateway running"), model.restart!!.lines)
    }

    @Test
    fun aHostThatDoesNotAnswerMakesTheRestartLateAtTheDeadline() {
        on("/api/gateway/restart") { json(200, """{"ok":true,"name":"gateway-restart"}""") }
        val failing = java.util.concurrent.atomic.AtomicBoolean(true)
        on("/api/actions/gateway-restart/status") { json(502, "") }
        on("/api/status") { if (failing.get()) json(502, "") else json(200, life("B")) }
        val back = AtomicInteger()
        val model = HostStatusViewModel(host, onGatewayBack = { back.incrementAndGet() }, outliving = app, pollMillis = 10, backWithinMillis = 300)
        model.restartGateway()
        waitUntil("the restart is late") { model.restart?.stage == GatewayRestart.Stage.Late }
        assertFalse("OK and Restart are offered again", model.restart!!.busy)
        assertTrue(calls.count { it.path == "/api/actions/gateway-restart/status" } > 1)
        assertEquals(0, back.get())
        failing.set(false)
        model.refresh()
        waitUntil("the gateway is back") { model.restart?.stage == GatewayRestart.Stage.Back }
        assertEquals(1, back.get())
    }

    @Test
    fun leavingTheScreenDoesNotStopTheRestartOrTheWakeUp() {
        on("/api/gateway/restart") { json(200, """{"ok":true,"name":"gateway-restart"}""") }
        val ended = java.util.concurrent.atomic.AtomicBoolean(false)
        on("/api/actions/gateway-restart/status") { json(200, """{"running":${!ended.get()},"exit_code":${if (ended.get()) "0" else "null"}}""") }
        val newLife = java.util.concurrent.atomic.AtomicBoolean(false)
        on("/api/status") { json(200, life(if (newLife.get()) "B" else "A")) }
        val back = AtomicInteger()
        val store = ViewModelStore()
        val model = ViewModelProvider.create(store, viewModelFactory {
            initializer { HostStatusViewModel(host, onGatewayBack = { back.incrementAndGet() }, outliving = app, pollMillis = 10) }
        })[HostStatusViewModel::class]
        mainThread.submit { model.restartGateway() }.get()
        waitUntil("the restart is under way") { model.restart?.stage == GatewayRestart.Stage.Restarting }
        // The screen is left: its view model is cleared.
        mainThread.submit { store.clear() }.get()
        ended.set(true)
        newLife.set(true)
        waitUntil("waiting connections are told") { back.get() == 1 }
        assertEquals(GatewayRestart.Stage.Back, model.restart!!.stage)
    }

    @Test
    fun aRestartIsFollowedUntilTheGatewayRunsAgainAndConnectionsAreToldOnce() {
        on("/api/gateway/restart") { json(200, """{"ok":true,"pid":42,"name":"gateway-restart"}""") }
        val polls = AtomicInteger()
        on("/api/actions/gateway-restart/status") {
            if (polls.incrementAndGet() < 2) json(200, """{"name":"gateway-restart","running":true,"exit_code":null,"pid":42,"lines":["stopping"]}""")
            else json(200, """{"name":"gateway-restart","running":false,"exit_code":0,"pid":42,"lines":["stopping","started"]}""")
        }
        val reads = AtomicInteger()
        on("/api/status") {
            if (reads.incrementAndGet() < 3) json(200, """{"gateway_running":false,"gateway_state":"stopped"}""") else json(200, running)
        }
        val back = AtomicInteger()
        val model = HostStatusViewModel(host, onGatewayBack = { back.incrementAndGet() }, outliving = app, pollMillis = 10)
        model.restartGateway()
        waitUntil("the gateway is back") { model.restart?.stage == GatewayRestart.Stage.Back }
        assertEquals(1, back.get())
        assertEquals(listOf("stopping", "started"), model.restart!!.lines)
        assertTrue(model.status!!.gatewayRunning)
        val restart = calls.single { it.path == "/api/gateway/restart" }
        assertEquals("POST", restart.method)
        assertNull("the dashboard's own gateway, as on the web client", restart.query["profile"])
        model.dismissRestart()
        assertNull(model.restart)
    }

    @Test
    fun aRestartTheServerForgotIsStillWaitedFor() {
        on("/api/gateway/restart") { json(200, """{"ok":true,"pid":42}""") }
        // A restarted dashboard no longer knows the job: 404. The job's name was not given either.
        on("/api/actions/gateway-restart/status") { json(404, """{"detail":"Unknown action"}""") }
        val reads = AtomicInteger()
        on("/api/status") { json(200, life(if (reads.incrementAndGet() == 1) "A" else "B")) }
        val back = AtomicInteger()
        val model = HostStatusViewModel(host, onGatewayBack = { back.incrementAndGet() }, outliving = app, pollMillis = 10)
        model.restartGateway()
        waitUntil("the gateway is back") { model.restart?.stage == GatewayRestart.Stage.Back }
        assertEquals(1, back.get())
    }

    @Test
    fun aFailedRestartSaysSoAndReconnectsNothing() {
        on("/api/gateway/restart") { json(200, """{"ok":true,"pid":42,"name":"gateway-restart"}""") }
        on("/api/actions/gateway-restart/status") { json(200, """{"running":false,"exit_code":3,"lines":["refused"]}""") }
        on("/api/status") { json(200, """{"gateway_running":false}""") }
        val back = AtomicInteger()
        val model = HostStatusViewModel(host, onGatewayBack = { back.incrementAndGet() }, outliving = app, pollMillis = 10)
        model.restartGateway()
        waitUntil("the restart failed") { model.restart?.stage == GatewayRestart.Stage.Failed }
        assertEquals(3, model.restart!!.exitCode)
        assertEquals(0, back.get())

        on("/api/gateway/restart") { json(500, """{"detail":"Failed to restart gateway"}""") }
        model.dismissRestart()
        model.restartGateway()
        waitUntil("the refusal is shown") { model.restart?.error != null }
        assertEquals(GatewayRestart.Stage.Failed, model.restart!!.stage)
        assertTrue(model.restart!!.error is HermesException.Server)
    }

    @Test
    fun aGatewayThatTakesLongIsSaidToBeLateAndCountedBackWhenItComes() {
        on("/api/gateway/restart") { json(200, """{"ok":true,"name":"gateway-restart"}""") }
        on("/api/actions/gateway-restart/status") { json(200, """{"running":false,"exit_code":0}""") }
        val up = java.util.concurrent.atomic.AtomicBoolean(false)
        on("/api/status") { json(200, if (up.get()) running else """{"gateway_running":false}""") }
        val back = AtomicInteger()
        val model = HostStatusViewModel(host, onGatewayBack = { back.incrementAndGet() }, outliving = app, pollMillis = 10, backWithinMillis = 300)
        model.restartGateway()
        waitUntil("the gateway is late") { model.restart?.stage == GatewayRestart.Stage.Late }
        assertEquals(0, back.get())
        up.set(true)
        model.refresh()
        waitUntil("the gateway is back") { model.restart?.stage == GatewayRestart.Stage.Back }
        assertEquals(1, back.get())
    }

    @Test
    fun anAnswerForThePeriodPickedBeforeNeverReplacesTheOneForThePeriodPickedNow() {
        on("/api/analytics/usage") { asked ->
            val days = asked.url.queryParameter("days")!!.toInt()
            if (days == 7) Thread.sleep(400)
            json(200, """{"daily":[],"by_model":[],"totals":{},"period_days":$days}""")
        }
        val model = UsageViewModel(host, "work")
        waitUntil("the first read is under way") { calls.isNotEmpty() }
        mainThread.submit { model.choose(90) }.get()
        waitUntil("the period picked now is shown") { model.usage?.periodDays == 90 }
        Thread.sleep(600)
        assertEquals(90, model.usage!!.periodDays)
        assertEquals(90, model.days)
        assertTrue(calls.all { it.query["profile"] == "work" })
    }

    @Test
    fun theGatewayComingBackWakesEveryConnectionWaitingToReconnect() = runBlocking {
        val session = fixture.session
        session.networkAvailable = flowOf()
        val woken = async(start = CoroutineStart.UNDISPATCHED) { withTimeout(2_000) { session.networkAvailable.first() } }
        // Said again until heard: the collector subscribes once its flow has started.
        while (!woken.isCompleted) {
            session.gatewayRestarted()
            delay(10)
        }
        woken.await()
        // The network's own signal still comes through.
        session.networkAvailable = flowOf(Unit)
        withTimeout(2_000) { session.networkAvailable.first() }
    }
}
