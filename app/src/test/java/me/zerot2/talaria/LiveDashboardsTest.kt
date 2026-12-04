package me.zerot2.talaria

import java.io.File
import java.nio.file.Files
import kotlinx.coroutines.runBlocking
import me.zerot2.talaria.auth.Dashboard
import me.zerot2.talaria.auth.Dashboards
import me.zerot2.talaria.auth.MemoryDashboardStore
import me.zerot2.talaria.auth.SessionState
import me.zerot2.talaria.net.ServerAddress
import me.zerot2.talaria.net.newHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

/**
 * Against the test container of docs/dev-environment.md. One server reached by two names is two
 * dashboards to the app: each gets a row, tokens and a profile of its own.
 *
 * Two password sign-ins: mind the dashboard's ten per minute.
 */
class LiveDashboardsTest {
    private val url = System.getenv("TALARIA_LIVE_URL").orEmpty()

    @Test
    fun twoDashboardsKeepToThemselves() = runBlocking {
        assumeTrue("set TALARIA_LIVE_URL to run", url.isNotEmpty())
        val first = ServerAddress.parse(url)
        val second = ServerAddress.parse(url.replace("127.0.0.1", "localhost"))
        assumeTrue("the test server must be reached as 127.0.0.1", first != second)
        val username = System.getenv("HERMES_DASHBOARD_BASIC_AUTH_USERNAME").orEmpty()
        val password = System.getenv("HERMES_DASHBOARD_BASIC_AUTH_PASSWORD").orEmpty()
        val folder = Files.createTempDirectory("live-dashboards").toFile()
        val store = MemoryDashboardStore()
        val http = newHttpClient()
        val dashboards = Dashboards(store, http, make = { record, own -> Dashboard(record, own, http, File(folder, "c/${record.id}"), File(folder, "s/${record.id}")) })
        try {
            dashboards.restore()
            val a = dashboards.signIn(first, username, password)
            val b = dashboards.signIn(second, username, password)
            assertNotEquals(a.id, b.id)
            assertEquals(2, store.all.dashboards.size)
            assertEquals(b.id, dashboards.active?.id)
            val tokenA = store.all.dashboards.first { it.id == a.id }.tokens!!.accessToken
            val tokenB = store.all.dashboards.first { it.id == b.id }.tokens!!.accessToken
            assertNotEquals(tokenA, tokenB)

            // Each answers for itself, and a profile picked on one is not picked on the other.
            assertTrue(a.chats.sessions(offset = 0).total >= 0)
            assertTrue(b.chats.sessions(offset = 0).total >= 0)
            a.session.setProfile("work")
            assertEquals("work", store.all.dashboards.first { it.id == a.id }.profile)
            assertEquals("", store.all.dashboards.first { it.id == b.id }.profile)

            // Signing out of one tells the server, keeps the row, and leaves the other working.
            assertTrue("the server was told", dashboards.signOut(a.id))
            assertNull(store.all.dashboards.first { it.id == a.id }.tokens)
            assertTrue(a.session.state.value is SessionState.SignedOut)
            assertTrue(b.session.state.value is SessionState.SignedIn)
            assertTrue(b.chats.sessions(offset = 0).total >= 0)

            assertTrue("the server was told", dashboards.remove(b.id))
            assertEquals(listOf(a.id), store.all.dashboards.map { it.id })
        } finally {
            folder.deleteRecursively()
        }
    }
}
