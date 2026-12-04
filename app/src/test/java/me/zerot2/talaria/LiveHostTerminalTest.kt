package me.zerot2.talaria

import java.util.UUID
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import me.zerot2.talaria.management.HostTerminal
import me.zerot2.talaria.net.SocketFrame
import org.junit.Assert.assertTrue
import org.junit.Test

class LiveHostTerminalTest {
    @Test fun authenticatedWebappRunsAndClosesItsOwnShell() = runBlocking {
        val host = AuthorityTestHost.login("home")
        val terminal = HostTerminal(host.session, host.http, "default")
        var id: String? = null
        try {
            terminal.open(null, 80, 24).use { socket ->
                val suffix = UUID.randomUUID().toString().replace("-", "")
                val marker = "TALARIA_TERMINAL_$suffix"
                val output = StringBuilder()
                withTimeout(15_000) {
                    for (frame in socket.incoming) {
                        val details = HostTerminal.details(frame)
                        if (details?.terminalId != null && id == null) {
                            id = details.terminalId
                            socket.send("printf '%s%s\\n' 'TALARIA_TERMINAL_' '$suffix'\r")
                        }
                        if (frame is SocketFrame.Bytes) output.append(frame.value.utf8())
                        if (marker in output) break
                    }
                }
                assertTrue("The host shell printed a marker distinct from the echoed command", marker in output)
            }
        } finally {
            try { id?.let { assertTrue(terminal.end(it)) } }
            finally { host.session.signOut() }
        }
    }
}
