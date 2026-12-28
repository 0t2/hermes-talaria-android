package me.zerot2.talaria.ui.notifications

import me.zerot2.talaria.notify.NO_CHAT
import me.zerot2.talaria.notify.Note
import me.zerot2.talaria.notify.NoteKind
import me.zerot2.talaria.ui.GroupRoute
import me.zerot2.talaria.ui.InboxRoute
import me.zerot2.talaria.ui.TranscriptRoute
import org.junit.Assert.assertEquals
import org.junit.Test

/** A note in the list of recent notifications opens what its notification opened. */
class NoteRouteTest {
    private fun route(note: Note) = attentionRoute(note.kind, noteProfile(note), note.target, note.title, note.room)

    @Test
    fun aChatOfTheDashboardsOwnProfileStaysThatProfilesWhicheverIsInUseNow() {
        val note = Note(NoteKind.Reply, "d-1", profile = "", target = "c-1", title = "Deploy")
        // An empty name is the dashboard's own profile; no name at all would be the one in use by now.
        assertEquals(TranscriptRoute("c-1", "Deploy", ""), route(note))
        assertEquals(TranscriptRoute("c-1", "Deploy", ""), route(note.copy(kind = NoteKind.Request)))
    }

    @Test
    fun aChatOfANamedProfileOpensUnderThatProfile() {
        assertEquals(TranscriptRoute("c-2", "Alice", "alice"), route(Note(NoteKind.Reply, "d-1", profile = "alice", target = "c-2", title = "Alice")))
    }

    @Test
    fun aReportOpensInTheInboxItsNotificationNamed() {
        // Filed for the profile in use: its notification names no profile either.
        assertEquals(InboxRoute(null, "run-1"), route(Note(NoteKind.Report, "d-1", profile = "", target = "run-1", title = "Brief")))
        assertEquals(InboxRoute("alice", "run-2"), route(Note(NoteKind.Report, "d-1", profile = "alice", target = "run-2", title = "Brief")))
    }

    @Test
    fun aMessageOpensTheChatHermesKeepsItInWhereThereIsOne() {
        val note = Note(NoteKind.Message, "d-1", profile = "alice", target = "push_1", title = "Hermes")
        assertEquals(TranscriptRoute("push_1", "Hermes", "alice"), route(note))
        assertEquals(null, route(note.copy(target = NO_CHAT + 12)))
    }

    @Test
    fun aGroupChatOpensItsRoom() {
        assertEquals(GroupRoute("room-1", "Team"), route(Note(NoteKind.Room, "d-1", target = "room-1", room = true, title = "Team")))
    }
}
