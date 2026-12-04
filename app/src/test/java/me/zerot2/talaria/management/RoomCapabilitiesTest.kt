package me.zerot2.talaria.management

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Test

class RoomCapabilitiesTest {
    @Test fun discoveryIsAlwaysReachableAndEachSnapshotReplacesThePreviousMenu() {
        fun routes(snapshot: String?) = advertisedRoomOperations(snapshot?.let { Json.parseToJsonElement(it).jsonObject })
            .map { it.route }.toSet()
        assertEquals(setOf("groups.capabilities"), routes(null))
        assertEquals(setOf("groups.capabilities", "groups.list", "groups.peer.register"), routes(
            """{"methods":["groups.list","groups.peer.invite","groups.peer.register"],"driver":true,"room_link":{"enabled":false}}"""))
        assertEquals(setOf("groups.capabilities","groups.promote","groups.demote"), routes(
            """{"methods":["groups.promote","groups.demote","groups.peer.register"],"driver":false}"""))
    }
}
