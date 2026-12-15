package me.zerot2.talaria.privateinbox

import me.zerot2.talaria.net.ServerAddress
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PairingTest {
    @Test fun loginUsesTheExactDashboardAndQuotesShellArguments() {
        val server = ServerAddress.parse("https://example.org:8446/")
        assertEquals("talaria login https://example.org:8446 sam", inboxLoginCommand(server, "sam"))
        assertEquals("talaria login https://example.org:8446 'Sam'\\''s account'", inboxLoginCommand(server, "Sam's account"))
        assertNull(inboxLoginCommand(server, "user\nhello"))
        assertNull(inboxLoginCommand(server, ""))
        assertNull(inboxLoginCommand(ServerAddress.parse("https://example.org/prefix"), "sam"))
        assertNull(inboxLoginCommand(ServerAddress.parse("http://192.168.0.1"), "sam"))
    }
}
