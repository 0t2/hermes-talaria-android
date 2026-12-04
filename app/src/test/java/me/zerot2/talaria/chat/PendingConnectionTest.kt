package me.zerot2.talaria.chat

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PendingConnectionTest {
    private fun card(resolved: Boolean) = Json.parseToJsonElement("""{"op_id":"op-1","seq":3,"deadline_at":1900.5,
        "targets":[{"name":"todoist","kind":"mcp","action":"install","state":"pending","resolved":$resolved}]}""") as JsonObject

    @Test fun anOpenTargetIsWhatTheChatListShows() {
        assertEquals(PendingConnection("op-1", "Todoist", "install", 1900.5), card(resolved = false).pendingConnection())
    }

    @Test fun aCardWithEveryTargetAnsweredAsksNothingMore() {
        assertNull(card(resolved = true).pendingConnection())
    }
}
