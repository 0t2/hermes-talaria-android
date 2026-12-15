package me.zerot2.talaria

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import me.zerot2.talaria.auth.AuthApi
import me.zerot2.talaria.auth.MemoryStore
import me.zerot2.talaria.auth.Session
import me.zerot2.talaria.auth.SignInFlow
import me.zerot2.talaria.net.DashboardApi
import me.zerot2.talaria.net.ServerAddress
import me.zerot2.talaria.net.newHttpClient
import me.zerot2.talaria.ops.FilesApi
import me.zerot2.talaria.privateinbox.*
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test

class LivePrivateInboxTest {
    @Test fun encryptedFileOpensOnceOnThePairedClient() = runBlocking {
        val url = System.getenv("TALARIA_LIVE_URL").orEmpty()
        assumeTrue(url.isNotEmpty())
        val http = newHttpClient()
        val auth = AuthApi(http)
        val session = Session(auth, MemoryStore(), SignInFlow(auth), Dispatchers.Unconfined)
        session.restore()
        session.signIn(ServerAddress.parse(url), System.getenv("HERMES_DASHBOARD_BASIC_AUTH_USERNAME").orEmpty(),
            System.getenv("HERMES_DASHBOARD_BASIC_AUTH_PASSWORD").orEmpty())
        val api = DashboardApi(http, session)
        val files = FilesApi(api) { null }
        val folder = files.details().path.trimEnd('/') + "/Talaria-Inbox-v1"
        files.makeFolder(folder)
        val path = "$folder/$NAME"
        val bytes = SAMPLE.encodeToByteArray()
        files.upload(path, "application/octet-stream", bytes.size.toLong(), false, { bytes.inputStream() })
        try {
            val inbox = Inbox(api, { true }, { 2000000010 })
            val device = Device.parse(CODE)
            assertTrue(inbox.list(Device.parse(CODE.replace("AAE", "BAE"))).isEmpty())
            val row = inbox.list(device).single { it.path == path }
            // Selecting, then going back, must leave the one-time message in Files.
            assertNotNull(inbox.choose(device, row).use)
            assertTrue(inbox.list(device).any { it.path == path })
            assertEquals("你好", checkNotNull(inbox.choose(device, row).use)())
            assertTrue(inbox.list(device).none { it.path == path })
            files.upload(path, "application/octet-stream", bytes.size.toLong(), false, { bytes.inputStream() })
            assertEquals("你好\n", inbox.open(device, row).text)
            assertTrue(inbox.list(device).none { it.path == path })
            assertTrue(runCatching { inbox.open(device, row) }.isFailure)
        } finally {
            if (files.details(folder).entries.any { it.path == path }) files.delete(path)
            session.signOut()
        }
    }
}
