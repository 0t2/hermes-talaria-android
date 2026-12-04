package me.zerot2.talaria

import android.content.Context
import androidx.core.content.edit
import androidx.test.platform.app.InstrumentationRegistry
import java.util.UUID
import me.zerot2.talaria.ui.chats.CategorizedChat
import me.zerot2.talaria.ui.chats.ChatCategories
import org.junit.Assert.*
import org.junit.Test

class ChatCategoriesTest {
    @Test fun persistsOrderingAndMovesChatsWithoutMixingProfilesOrAccounts() {
        val test = InstrumentationRegistry.getInstrumentation()
        val context = test.targetContext
        val dashboard = UUID.randomUUID().toString()
        val primary = CategorizedChat("default", "same-id")
        val other = CategorizedChat("work", "same-id")
        test.runOnMainSync {
            val store = ChatCategories(context, dashboard, "a")
            try {
                store.add("First", primary)
                store.add("Second", other)
                store.add("first", null)
                val (first, second) = store.categories
                assertEquals(2, store.categories.size)
                store.file(other, first.id)
                store.move(second.id, -1)
                store.rename(first.id, "Projects")
                val saved = ChatCategories(context, dashboard, "a")
                assertEquals(listOf("Second", "Projects"), saved.categories.map { it.name })
                assertEquals(listOf(primary, other), saved.categories.last().chats)
                assertTrue(saved.categories.first().chats.isEmpty())
                assertTrue(ChatCategories(context, dashboard, "b").categories.isEmpty())
                assertTrue(ChatCategories(context, "other-dashboard", "a").categories.isEmpty())
                val continued = primary.copy(id = "continued")
                saved.advance(primary, continued.copy(profile = other.profile))
                assertEquals(listOf(primary, other), saved.categories.last().chats)
                saved.advance(primary, continued)
                assertEquals(listOf(continued, other), saved.categories.last().chats)
                saved.file(continued, second.id)
                saved.advance(other, continued.copy(profile = other.profile))
                assertEquals(listOf(continued), saved.categories.first().chats)
                assertEquals(listOf(other.copy(id = "continued")), saved.categories.last().chats)
                saved.file(primary, first.id)
                saved.advance(primary, continued)
                assertEquals(listOf(continued), saved.categories.first().chats)
                saved.remove(first.id)
                assertEquals(listOf("Second"), saved.categories.map { it.name })
            } finally {
                context.getSharedPreferences("chat-categories", Context.MODE_PRIVATE).edit { remove("$dashboard\na") }
            }
        }
    }
}
