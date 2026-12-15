package me.zerot2.talaria.ui.signin

import java.io.File
import java.nio.file.Files
import java.util.concurrent.Executors
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import me.zerot2.talaria.auth.Dashboard
import me.zerot2.talaria.auth.Dashboards
import me.zerot2.talaria.auth.FakeDashboard
import me.zerot2.talaria.auth.HermesException
import me.zerot2.talaria.auth.MemoryDashboardStore
import me.zerot2.talaria.auth.Saved
import me.zerot2.talaria.net.AddressException
import me.zerot2.talaria.net.newHttpClient
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class SignInViewModelTest {
    private val fake = FakeDashboard()
    private val folder: File = Files.createTempDirectory("signin").toFile()
    private val http = newHttpClient()
    private val dashboards = Dashboards(
        store = MemoryDashboardStore(),
        baseHttp = http,
        make = { record, own -> Dashboard(record, own, http, File(folder, "cache/${record.id}"), File(folder, "sends/${record.id}")) },
        onGone = {},
        io = Dispatchers.Unconfined,
        newId = { "id" },
    ).also { runBlocking { it.restore() } }
    private val mainThread = Executors.newSingleThreadExecutor()
    private val shown = ArrayList<String>()
    private var done = 0

    @Before
    fun setUp() = Dispatchers.setMain(mainThread.asCoroutineDispatcher())

    @After
    fun tearDown() {
        Dispatchers.resetMain()
        mainThread.shutdownNow()
        fake.close()
        folder.deleteRecursively()
    }

    private fun onMain(block: () -> Unit) = mainThread.submit(block).get()

    private fun SignInViewModel.browser() = submitInBrowser(show = { shown += it }, done = { done++ })

    private fun waitUntil(what: String, condition: () -> Boolean) {
        val deadline = System.currentTimeMillis() + 5_000
        while (!condition()) {
            if (System.currentTimeMillis() > deadline) throw AssertionError("Timed out waiting until $what")
            Thread.sleep(10)
        }
    }

    @Test
    fun theBrowserIsNotOpenedWithoutAnAddress() {
        val model = SignInViewModel(dashboards)
        for (typed in listOf("", "   ")) {
            onMain {
                model.changeAddress(typed)
                model.browser()
            }
            assertFalse(model.busy)
            assertFalse(model.inBrowser)
            assertNull(model.error)
        }
        assertTrue(shown.isEmpty())
        assertEquals(0, done)
    }

    @Test
    fun anAddressThatCannotBeADashboardIsReportedWithoutOpeningTheBrowser() {
        val model = SignInViewModel(dashboards)
        onMain {
            model.changeAddress("ftp://hermes.example")
            model.browser()
        }
        assertTrue(model.error is AddressException)
        assertFalse(model.busy)
        assertTrue(shown.isEmpty())
        assertEquals(0, done)
    }

    @Test
    fun aDashboardThatOnlyTakesAPasswordSaysSoAndNeverOpensTheBrowser() {
        val model = SignInViewModel(dashboards)
        onMain {
            model.changeAddress(fake.address.value)
            model.browser()
        }
        waitUntil("the attempt ends") { onMainValue { !model.busy && model.error != null } }
        assertTrue(model.error is HermesException.NoBrowserProvider)
        assertFalse(model.inBrowser)
        assertTrue(shown.isEmpty())
        // The browser was never shown, so there is nothing to come back from.
        assertEquals(0, done)
        assertEquals(1, fake.count("/api/auth/providers"))
    }

    @Test
    fun editingASavedEndpointDetachesCredentialsAndRestoringItReusesTheSavedRow() {
        val saved = Saved(id = "saved", address = "https://home.example/one", username = "dev")
        val model = SignInViewModel(dashboards, saved)
        assertTrue(model.reconnecting)
        assertEquals("dev", model.username)
        onMain {
            model.password = "old password"
            model.changeAddress(saved.address + "/")
        }
        assertTrue(model.reconnecting)
        assertEquals("old password", model.password)
        onMain { model.changeAddress("https://home.example/two") }
        assertFalse(model.reconnecting)
        assertEquals("", model.password)
        assertFalse(model.canSubmit)
        onMain {
            model.password = "new password"
            model.changeAddress(saved.address)
        }
        assertTrue(model.reconnecting)
        assertEquals("", model.password)
        assertEquals(saved.address, model.address)
    }

    @Test
    fun editingTheAddressUsesANewLoginForBrowserAndPassword() {
        val model = SignInViewModel(dashboards, Saved(id = "original", address = "https://home.example", username = fake.username))
        onMain {
            model.password = "old password"
            model.changeAddress(fake.address.value)
            model.browser()
        }
        waitUntil("provider lookup finishes") { onMainValue { !model.busy } }
        assertEquals("", model.password)
        assertTrue(model.error is HermesException.NoBrowserProvider)
        onMain {
            model.password = fake.password
            model.submit()
        }
        waitUntil("new sign-in finishes") { onMainValue { !model.busy } }
        assertNull(model.error)
        assertEquals(fake.address.value, dashboards.record("id")?.address)
    }

    private fun <T> onMainValue(block: () -> T): T = mainThread.submit(block).get()
}
