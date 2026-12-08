package me.zerot2.talaria.auth

import java.io.File
import java.nio.file.Files
import java.security.GeneralSecurityException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.builtins.serializer
import me.zerot2.talaria.net.newHttpClient
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class DashboardsTest {
    private val a = FakeDashboard(tokenPrefix = "a-")
    private val b = FakeDashboard(tokenPrefix = "b-")
    private val folder: File = Files.createTempDirectory("dashboards").toFile()
    private val store = MemoryDashboardStore()
    private val http = newHttpClient()
    private val gone = ArrayList<String>()
    private var ids = 0

    private fun registry() = Dashboards(
        store = store,
        baseHttp = http,
        make = { record, own -> Dashboard(record, own, http, File(folder, "cache/${record.id}"), File(folder, "sends/${record.id}")) },
        onGone = { gone += it },
        io = Dispatchers.Unconfined,
        newId = { "id${++ids}" },
    )

    private val ready get() = dashboards.state.value as DashboardsState.Ready
    private val dashboards = registry().also { runBlocking { it.restore() } }

    @After
    fun close() {
        a.close()
        b.close()
        folder.deleteRecursively()
    }

    @Test
    fun theFirstSignInMakesADashboardNamedAfterItsHostAndShowsIt() = runBlocking {
        assertNull(ready.active)
        val first = dashboards.signIn(a.address, a.username, a.password)
        assertEquals(listOf(first), ready.list)
        assertSame(first, dashboards.active)
        val record = ready.records.getValue(first.id)
        assertEquals(a.address.host, record.name)
        assertEquals(a.address.value, record.address)
        assertTrue(first.session.state.value is SessionState.SignedIn)
        // Kept: a new start finds it signed in.
        val again = registry().also { it.restore() }
        assertTrue(again.active!!.session.state.value is SessionState.SignedIn)
    }

    @Test
    fun whatCouldNotBeReadAtStartIsReadBeforeTheFirstChangeAndKept() = runBlocking {
        val first = dashboards.signIn(a.address, a.username, a.password)
        // The next start: the Keystore does not answer, and the app shows itself signed out.
        store.unreadable = 1
        val later = registry().also { it.restore() }
        assertTrue((later.state.value as DashboardsState.Ready).list.isEmpty())

        val second = later.signIn(b.address, b.username, b.password)
        val shown = later.state.value as DashboardsState.Ready
        assertEquals("the dashboard saved before is back beside the new one", setOf(first.id, second.id), shown.records.keys)
        assertTrue(later.byId(first.id)!!.session.state.value is SessionState.SignedIn)
        assertSame(second, later.active)
        assertEquals(setOf(first.id, second.id), store.all.dashboards.map { it.id }.toSet())

        // Signing in to the one saved before is that row again, not a second one.
        store.unreadable = 1
        val again = registry().also { it.restore() }
        val same = again.signIn(a.address, a.username, a.password)
        assertEquals(first.id, same.id)
        assertEquals(2, store.all.dashboards.size)
    }

    @Test
    fun whileTheSavedFileCannotBeReadNothingIsWrittenOverIt() = runBlocking {
        val first = dashboards.signIn(a.address, a.username, a.password)
        val saved = store.all
        val writes = store.writes
        store.unreadable = Int.MAX_VALUE
        val later = registry().also { it.restore() }

        // The new sign-in works for this run, and stays in memory.
        val second = later.signIn(b.address, b.username, b.password)
        assertSame(second, later.active)
        later.rename(second.id, "Beta")
        assertEquals("Beta", later.record(second.id)!!.name)
        assertSame(saved, store.all)
        assertEquals(writes, store.writes)

        // Once the file can be read, the next change saves both.
        store.unreadable = 0
        later.setNotify(second.id, false)
        assertEquals(setOf(first.id, second.id), store.all.dashboards.map { it.id }.toSet())
        assertEquals("Beta", store.all.dashboards.first { it.id == second.id }.name)
        assertEquals(setOf(first.id, second.id), (later.state.value as DashboardsState.Ready).list.map { it.id }.toSet())
    }

    @Test
    fun whatIsKeptCanBeReadWhileItIsBeingWrittenToStorage() = runBlocking {
        val first = dashboards.signIn(a.address, a.username, a.password)
        val writing = java.util.concurrent.CountDownLatch(1)
        val done = java.util.concurrent.CountDownLatch(1)
        store.whileWriting = {
            writing.countDown()
            done.await(10, java.util.concurrent.TimeUnit.SECONDS)
        }
        val change = launch(Dispatchers.Default) { dashboards.rename(first.id, "Alpha") }
        try {
            assertTrue(writing.await(5, java.util.concurrent.TimeUnit.SECONDS))
            // As the main thread does for every notification: it gets the new name without waiting for the write.
            val name = java.util.concurrent.CompletableFuture.supplyAsync { dashboards.record(first.id)?.name to dashboards.several }
            assertEquals("Alpha" to false, name.get(2, java.util.concurrent.TimeUnit.SECONDS))
        } finally {
            done.countDown()
            store.whileWriting = {}
        }
        change.join()
        assertEquals("Alpha", store.all.dashboards.single().name)
    }

    @Test
    fun aChangeMadeWhileAnotherIsBeingWrittenIsNotLost() = runBlocking {
        val first = dashboards.signIn(a.address, a.username, a.password)
        val writing = java.util.concurrent.CountDownLatch(1)
        val done = java.util.concurrent.CountDownLatch(1)
        val held = java.util.concurrent.atomic.AtomicBoolean(true)
        store.whileWriting = {
            if (held.getAndSet(false)) {
                writing.countDown()
                done.await(10, java.util.concurrent.TimeUnit.SECONDS)
            }
        }
        val rename = launch(Dispatchers.Default) { dashboards.rename(first.id, "Alpha") }
        assertTrue(writing.await(5, java.util.concurrent.TimeUnit.SECONDS))
        // The session saves a change of its own meanwhile, from its own thread: kept at once, written after the write under way.
        val profile = launch(Dispatchers.Default) { first.session.setProfile("work") }
        while (dashboards.record(first.id)?.profile != "work") kotlinx.coroutines.delay(10)
        done.countDown()
        rename.join()
        profile.join()
        val kept = store.all.dashboards.single()
        assertEquals("Alpha", kept.name)
        assertEquals("work", kept.profile)
    }

    @Test
    fun aFailedSignInKeepsNothing() = runBlocking {
        val failed = runCatching { dashboards.signIn(a.address, a.username, "wrong") }.exceptionOrNull()
        assertTrue(failed is HermesException.InvalidCredentials)
        assertTrue(ready.list.isEmpty())
        assertEquals(0, store.writes)
    }

    @Test
    fun aSecondDashboardIsAddedBesideTheFirstAndTheAppShowsWhicheverIsPicked() = runBlocking {
        val first = dashboards.signIn(a.address, a.username, a.password)
        val second = dashboards.signIn(b.address, b.username, b.password)
        assertEquals(2, ready.list.size)
        assertSame(second, dashboards.active)
        dashboards.activate(first.id)
        assertSame(first, dashboards.active)
        // An id nobody has changes nothing.
        dashboards.activate("nobody")
        assertSame(first, dashboards.active)
        assertTrue(dashboards.several)
    }

    @Test
    fun aTokenOfOneDashboardNeverReachesTheOther() = runBlocking {
        val first = dashboards.signIn(a.address, a.username, a.password)
        val second = dashboards.signIn(b.address, b.username, b.password)
        a.api["/api/x"] = { FakeDashboard.json(200, "{}") }
        b.api["/api/x"] = { FakeDashboard.json(200, "{}") }
        // Used turn about, and renewed in between: whatever is on screen, each talks to its own server.
        repeat(3) {
            dashboards.activate(first.id)
            assertEquals(200, first.dashboard.get("/api/x").status)
            dashboards.activate(second.id)
            assertEquals(200, second.dashboard.get("/api/x").status)
            a.rejectAccessTokens()
            b.rejectAccessTokens()
        }
        assertTrue(a.seen.isNotEmpty() && b.seen.isNotEmpty())
        assertTrue(a.seen.none { "b-" in it.authorization.orEmpty() || "b-" in it.cookie.orEmpty() })
        assertTrue(b.seen.none { "a-" in it.authorization.orEmpty() || "a-" in it.cookie.orEmpty() })
        // And each keeps its own tokens in the file.
        assertTrue(store.all.dashboards.first { it.id == first.id }.tokens!!.accessToken.startsWith("a-"))
        assertTrue(store.all.dashboards.first { it.id == second.id }.tokens!!.accessToken.startsWith("b-"))
    }

    @Test
    fun theSameDashboardAndUserSignedInTwiceIsOneRow() = runBlocking {
        val first = dashboards.signIn(a.address, a.username, a.password)
        dashboards.rename(first.id, "Home")
        first.session.setProfile("work")
        val again = dashboards.signIn(a.address, a.username, a.password)
        assertEquals(first.id, again.id)
        assertEquals(1, ready.list.size)
        val record = ready.records.getValue(first.id)
        // The row keeps what the user gave it.
        assertEquals("Home", record.name)
        assertEquals("work", record.profile)
    }

    @Test
    fun renamingAndMutingChangeTheRowAndNotTheConnection() = runBlocking {
        val first = dashboards.signIn(a.address, a.username, a.password)
        dashboards.rename(first.id, "  Home  ")
        dashboards.setNotify(first.id, false)
        assertEquals("Home", ready.records.getValue(first.id).name)
        assertFalse(ready.records.getValue(first.id).notify)
        assertSame(first, dashboards.byId(first.id))
        // A name taken away is the host again.
        dashboards.rename(first.id, " ")
        assertEquals(a.address.host, ready.records.getValue(first.id).name)
        // A renewal after the rename does not bring the old name back.
        a.rejectAccessTokens()
        a.api["/api/x"] = { FakeDashboard.json(200, "{}") }
        dashboards.rename(first.id, "Home")
        first.dashboard.get("/api/x")
        assertEquals("Home", store.all.dashboards.single().name)
        assertFalse(store.all.dashboards.single().notify)
    }

    @Test
    fun signingOutKeepsTheRowAndDropsWhatWasKept() = runBlocking {
        val first = dashboards.signIn(a.address, a.username, a.password)
        first.cache.write("scope", "key", String.serializer(), "kept")
        assertTrue(dashboards.signOut(first.id))
        assertEquals(listOf(first.id), gone)
        val record = ready.records.getValue(first.id)
        assertNull(record.tokens)
        assertEquals(a.address.value, record.address)
        assertEquals(a.username, record.username)
        assertTrue(first.session.state.value is SessionState.SignedOut)
        assertNull(first.cache.read("scope", "key", String.serializer()))
        // Signing in again is the same row.
        val again = dashboards.signIn(a.address, a.username, a.password, into = first.id)
        assertEquals(first.id, again.id)
        assertEquals(1, ready.list.size)
    }

    @Test
    fun anOldClientCannotRestoreTokensAfterItsReplacementSignsOut() = runBlocking {
        val first = dashboards.signIn(a.address, a.username, a.password)
        dashboards.setHeaders(first.id, emptyList())
        val replacement = dashboards.byId(first.id)!!
        replacement.session.setProfile("work")
        first.session.setProfile("stale")
        assertEquals("work", store.all.dashboards.single().profile)
        assertTrue(dashboards.signOut(first.id))
        first.session.restore()
        assertTrue(first.session.state.value is SessionState.SignedOut)
        assertTrue(runCatching { first.session.wsTicket() }.exceptionOrNull() is HermesException.SessionExpired)
        assertNull(store.all.dashboards.single().tokens)
    }

    @Test
    fun aPendingSignInCannotUndoASignOutOrReplaceNewHeaders() = runBlocking {
        val first = dashboards.signIn(a.address, a.username, a.password)
        suspend fun finishAfter(change: suspend () -> Unit): Throwable? = coroutineScope {
            val reached = CountDownLatch(1)
            val release = CountDownLatch(1)
            a.routes["/api/auth/me"] = {
                reached.countDown()
                check(release.await(10, TimeUnit.SECONDS))
                FakeDashboard.json(200, """{"user_id":"dev"}""")
            }
            val attempt = async(Dispatchers.IO) {
                runCatching { dashboards.signIn(a.address, a.username, a.password, into = first.id) }.exceptionOrNull()
            }
            try {
                assertTrue(reached.await(5, TimeUnit.SECONDS))
                change()
            } finally {
                release.countDown()
            }
            attempt.await()
        }
        assertTrue(finishAfter { dashboards.signOut(first.id) } is HermesException.SessionExpired)
        assertNull(dashboards.record(first.id)!!.tokens)
        val updated = listOf(ExtraHeader("X-Proxy-Key", "updated"))
        assertTrue(finishAfter { dashboards.setHeaders(first.id, updated) } is HermesException.SessionExpired)
        assertEquals(updated, dashboards.record(first.id)!!.headers)
        assertNull(dashboards.record(first.id)!!.tokens)
        assertNull(finishAfter { dashboards.rename(first.id, "Home") })
        assertNotNull(dashboards.record(first.id)!!.tokens)
        assertEquals("Home", dashboards.record(first.id)!!.name)
    }

    @Test
    fun signingInAsAnotherUserKeepsTheOriginalDashboardIdentitySeparate() = runBlocking {
        val first = dashboards.signIn(a.address, a.username, a.password)
        dashboards.signOut(first.id)
        a.username = "another"
        val second = dashboards.signIn(a.address, a.username, a.password, into = first.id)
        assertNotEquals(first.id, second.id)
        assertEquals("dev", dashboards.record(first.id)!!.username)
        assertNull(dashboards.record(first.id)!!.tokens)
        assertEquals("another", dashboards.record(second.id)!!.username)
    }

    @Test
    fun signingOutSaysSoWhenTheServerCouldNotBeTold() = runBlocking {
        val first = dashboards.signIn(a.address, a.username, a.password)
        a.close()
        assertFalse(dashboards.signOut(first.id))
        assertNull(ready.records.getValue(first.id).tokens)
    }

    @Test
    fun removingForgetsTheDashboardAndShowsAnother() = runBlocking {
        val first = dashboards.signIn(a.address, a.username, a.password)
        val second = dashboards.signIn(b.address, b.username, b.password)
        dashboards.remove(second.id)
        assertEquals(listOf(first), ready.list)
        assertSame(first, dashboards.active)
        assertNull(dashboards.byId(second.id))
        assertEquals(listOf(first.id), store.all.dashboards.map { it.id })
        dashboards.remove(first.id)
        assertNull(dashboards.active)
        assertTrue(store.all.dashboards.isEmpty())
    }

    @Test
    fun aRenewalThatArrivesAfterRemovalDoesNotBringTheDashboardBack() = runBlocking {
        val first = dashboards.signIn(a.address, a.username, a.password)
        a.api["/api/x"] = { FakeDashboard.json(200, "{}") }
        val session = first.session
        val api = first.dashboard
        a.close()
        dashboards.remove(first.id)
        assertTrue(store.all.dashboards.isEmpty())
        val written = store.writes
        // Whatever a screen on its way out still does with the old objects writes nothing.
        runCatching { api.get("/api/x") }
        runCatching { session.setProfile("work") }
        assertTrue(store.all.dashboards.isEmpty())
        assertEquals(written, store.writes)
    }

    @Test
    fun withSeveralSavedTheAppCanBeToldToAskWhichOne() = runBlocking {
        dashboards.signIn(a.address, a.username, a.password)
        val second = dashboards.signIn(b.address, b.username, b.password)
        val last = registry().also { it.restore() }
        assertEquals(second.id, last.active?.id)
        val asking = registry().also { it.restore(askWhich = true) }
        assertNull(asking.active)
        assertEquals(2, (asking.state.value as DashboardsState.Ready).list.size)
        asking.activate(second.id)
        assertEquals(second.id, asking.active?.id)
        // With one dashboard there is nothing to ask.
        dashboards.remove(second.id)
        assertNotNull(registry().also { it.restore(askWhich = true) }.active)
    }

    @Test
    fun whatIsSavedNeverShowsItsSecretsAsText() = runBlocking {
        val first = dashboards.signIn(a.address, a.username, a.password, headers = emptyList())
        dashboards.setHeaders(first.id, listOf(ExtraHeader("X-Proxy-Key", "s3cret-value")))
        val text = store.all.toString() + ready.records.toString() + ExtraHeader("X-Proxy-Key", "s3cret-value")
        assertFalse(text, "s3cret-value" in text)
        assertFalse(text, "a-access" in text || "a-refresh" in text)
        assertTrue("X-Proxy-Key" in text)
        // Changing the headers makes the dashboard's connections anew.
        assertNotEquals(first, dashboards.byId(first.id))
        assertTrue(dashboards.byId(first.id)!!.session.state.value is SessionState.SignedIn)
    }
}

class DashboardStoreTest {
    private val folder: File = Files.createTempDirectory("store").toFile()
    private val file = File(folder, "dashboards.bin")
    private val legacy = File(folder, "session.bin")

    /** Not secret, only reversible, and it notices bytes that are not its own. */
    private val sealer = object : Sealer {
        override fun seal(plain: ByteArray) = byteArrayOf(7) + plain.map { (it.toInt() xor 0x5A).toByte() }

        override fun open(sealed: ByteArray): ByteArray {
            if (sealed.isEmpty() || sealed[0] != 7.toByte()) throw GeneralSecurityException("not sealed here")
            return sealed.drop(1).map { (it.toInt() xor 0x5A).toByte() }.toByteArray()
        }
    }
    private val store = FileDashboardStore(file, legacy, sealer) { "new-id" }

    private fun old(saved: Saved) = legacy.writeBytes(sealer.seal(me.zerot2.talaria.net.HermesJson.encodeToString(Saved.serializer(), saved).encodeToByteArray()))

    @After
    fun clean() {
        folder.deleteRecursively()
    }

    @Test
    fun nothingSavedIsAnEmptyList() {
        assertEquals(SavedDashboards(), store.read())
        assertFalse(file.exists())
    }

    @Test
    fun whatIsWrittenIsReadBack() {
        val all = SavedDashboards(activeId = "x", dashboards = listOf(Saved(id = "x", name = "Home", address = "https://h.example", headers = listOf(ExtraHeader("A", "b")))))
        store.write(all)
        assertEquals(all, store.read())
        assertFalse("the file is not plain text", "h.example" in file.readBytes().decodeToString())
    }

    @Test
    fun anInstallFromBeforeBecomesOneDashboardStillSignedIn() {
        old(Saved(address = "http://100.64.0.1:9119", username = "jesse", displayName = "Jesse", tokens = TokenSet("access", "refresh"), profile = "work"))
        val all = store.read()
        val only = all.dashboards.single()
        assertEquals("new-id", only.id)
        assertEquals("new-id", all.activeId)
        assertEquals("100.64.0.1", only.name)
        assertEquals("access", only.tokens?.accessToken)
        assertEquals("work", only.profile)
        // Moved, not copied.
        assertTrue(file.exists())
        assertFalse(legacy.exists())
        assertEquals(all, store.read())
    }

    @Test
    fun aSignedOutInstallKeepsItsAddressForTheForm() {
        old(Saved(address = "http://100.64.0.1:9119", username = "jesse"))
        val only = store.read().dashboards.single()
        assertNull(only.tokens)
        assertEquals("jesse", only.username)
    }

    @Test
    fun anInstallThatNeverSignedInBecomesNothing() {
        old(Saved())
        assertTrue(store.read().dashboards.isEmpty())
        assertFalse(legacy.exists())
        assertFalse(file.exists())
    }

    @Test
    fun aDamagedOldFileIsSignedOutAsItAlwaysWas() {
        legacy.writeBytes(byteArrayOf(1, 2, 3))
        assertTrue(store.read().dashboards.isEmpty())
        assertFalse(legacy.exists())
    }

    @Test
    fun bothFilesLeftByAnInterruptedMoveAreSettledForTheNewOne() {
        store.write(SavedDashboards(activeId = "x", dashboards = listOf(Saved(id = "x", address = "https://new.example"))))
        old(Saved(address = "https://old.example", tokens = TokenSet("access")))
        assertEquals("https://new.example", store.read().dashboards.single().address)
        assertFalse(legacy.exists())
    }

    @Test
    fun aDamagedFileIsAnEmptyList() {
        file.writeBytes(byteArrayOf(9, 9, 9))
        assertTrue(store.read().dashboards.isEmpty())
    }
}
