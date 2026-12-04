package me.zerot2.talaria

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import me.zerot2.talaria.ui.ChatPane
import me.zerot2.talaria.ui.PaneStores
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class ChatPanesTest {
    class Marked : ViewModel() {
        var cleared = false
        public override fun onCleared() {
            cleared = true
        }
    }

    private fun PaneStores.modelFor(key: String): Marked =
        ViewModelProvider.create(storeFor(key), ViewModelProvider.NewInstanceFactory())[Marked::class.java]

    @Test
    fun aChatKeepsItsStateForAsLongAsItStaysSelected() {
        val stores = PaneStores()
        val first = stores.modelFor("chat:a")
        stores.keepOnly("chat:a")
        assertSame(first, stores.modelFor("chat:a"))
        assertFalse(first.cleared)
    }

    @Test
    fun selectingAnotherChatThrowsAwayTheStateOfTheOneBefore() {
        val stores = PaneStores()
        val first = stores.modelFor("chat:a")
        // Both exist for the moment in which one leaves the screen and the other enters it.
        val second = stores.modelFor("chat:b")
        assertFalse(first.cleared)
        stores.keepOnly("chat:b")
        assertTrue(first.cleared)
        assertFalse(second.cleared)
        // Coming back to the first is a new start.
        assertNotSame(first, stores.modelFor("chat:a"))
    }

    @Test
    fun closingThePaneOrLeavingTheListClearsEverything() {
        val stores = PaneStores()
        val model = stores.modelFor("chat:a")
        stores.keepOnly(null)
        assertTrue(model.cleared)
        val again = stores.modelFor("chat:a")
        stores.onCleared()
        assertTrue(again.cleared)
    }

    @Test
    fun twoChatsSideBySideEachKeepTheirOwnState() {
        val stores = PaneStores()
        val first = stores.modelFor("chat:a")
        val second = stores.modelFor("chat:b")
        stores.keepOnly(setOf("chat:a", "chat:b"))
        assertFalse(first.cleared || second.cleared)
        assertNotSame(first, second)
        // The second is closed: only its state goes.
        stores.keepOnly(setOf("chat:a"))
        assertTrue(second.cleared)
        assertFalse(first.cleared)
        assertSame(first, stores.modelFor("chat:a"))
    }

    @Test
    fun aChatInAPaneIsKnownAsTheSameChatOnAScreenOfItsOwnWouldBe() {
        assertEquals("chat:s1:null:null", ChatPane("s1", "Title", "default").key)
        // Two new chats are two chats.
        assertNotEquals(ChatPane(null, "", "default", fresh = "x").key, ChatPane(null, "", "default", fresh = "y").key)
        // What it is called, and what waits to be typed into it, do not make it another chat.
        assertEquals(ChatPane("s1", "A", "default").key, ChatPane("s1", "B", "default", incoming = "t").key)
    }
}
