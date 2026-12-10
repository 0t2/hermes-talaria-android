package me.zerot2.talaria.cache

import java.io.File
import java.nio.file.Files
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.serializer
import me.zerot2.talaria.chat.MessageRow
import me.zerot2.talaria.chat.SessionRow
import me.zerot2.talaria.chat.buildTranscript
import me.zerot2.talaria.net.HermesJson
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DiskCacheTest {
    private val directory: File = Files.createTempDirectory("talaria-cache").toFile()
    private val strings = String.serializer()

    @Test
    fun readsBackWhatWasWrittenForTheSameOwnerOnly() = runBlocking {
        val cache = DiskCache(directory)
        assertNull(cache.read("alice", "chats", strings))
        cache.write("alice", "chats", strings, "hers")
        cache.write("bob", "chats", strings, "his")
        assertEquals("hers", cache.read("alice", "chats", strings))
        assertEquals("his", cache.read("bob", "chats", strings))
        assertNull(cache.read("alice", "chat:1", strings))

        cache.clear()
        assertNull(cache.read("alice", "chats", strings))
    }

    @Test
    fun chatRowsSurviveTheRoundTrip() = runBlocking {
        val cache = DiskCache(directory)
        val chats = listOf(SessionRow("a", "telegram", null, "hi", null, 1.5, 3, unread = true, pinned = false))
        assertTrue(me.zerot2.talaria.integration.RecentChats.writeIfChanged(cache, "me", chats))
        assertEquals(false, me.zerot2.talaria.integration.RecentChats.writeIfChanged(cache, "me", chats))
        assertEquals(chats, me.zerot2.talaria.integration.RecentChats.read(cache, "me"))

        val rows = HermesJson.decodeFromString(
            ListSerializer(MessageRow.serializer()),
            """[{"id":1,"role":"user","content":"look\n@image:/opt/data/images/a.png"},
                {"id":2,"role":"assistant","content":null,"reasoning":"hm","tool_calls":[{"id":"c1","function":{"name":"terminal","arguments":"{\"command\":\"ls\"}"}}]},
                {"id":3,"role":"tool","content":"{\"exit_code\":0}","tool_call_id":"c1"}]""",
        )
        cache.write("me", "chat:1", ListSerializer(MessageRow.serializer()), rows)
        val read = cache.read("me", "chat:1", ListSerializer(MessageRow.serializer()))!!
        assertEquals(buildTranscript(rows), buildTranscript(read))
    }

    @Test
    fun aDamagedEntryIsJustAbsent() = runBlocking {
        val cache = DiskCache(directory)
        cache.write("me", "chats", strings, "fine")
        directory.listFiles()!!.single().writeText("{ not json")
        assertNull(cache.read("me", "chats", strings))
    }

    @Test
    fun theOldestEntriesGoWhenThereAreTooMany() = runBlocking {
        val cache = DiskCache(directory, maxEntries = 3)
        for (i in 1..5) {
            cache.write("me", "chat:$i", strings, "v$i")
            Thread.sleep(15) // file times must differ
        }
        assertEquals(3, directory.listFiles()!!.size)
        assertNull(cache.read("me", "chat:1", strings))
        assertTrue(cache.read("me", "chat:5", strings) == "v5")
    }
}
