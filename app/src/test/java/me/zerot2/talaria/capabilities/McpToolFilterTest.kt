package me.zerot2.talaria.capabilities

import me.zerot2.talaria.net.HermesJson
import kotlinx.serialization.json.JsonElement
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class McpToolFilterTest {
    private fun filterOf(text: String) = McpToolFilter.of(HermesJson.decodeFromString<JsonElement>(text))

    @Test
    fun readsTheFilterAsTheServerStoresItAndIgnoresOtherSwitches() {
        assertNull(filterOf("null"))
        assertNull(filterOf("""{"prompts":false,"resources":true}"""))
        // An empty exclude list is no filter at all, as the server normalises it.
        assertNull(filterOf("""{"exclude":[]}"""))
        assertEquals(McpToolFilter(exclude = listOf("write")), filterOf("""{"exclude":["write"],"prompts":false}"""))
        // An empty include list lets nothing through, and is a filter.
        assertEquals(McpToolFilter(include = emptyList()), filterOf("""{"include":[]}"""))
        // The config file may hold one name on its own.
        assertEquals(McpToolFilter(include = listOf("read")), filterOf("""{"include":"read"}"""))
        // Include wins over exclude.
        assertFalse(filterOf("""{"include":["read"],"exclude":["read"]}""")!!.allows("write"))
        assertTrue(filterOf("""{"include":["read"],"exclude":["read"]}""")!!.allows("read"))
    }

    @Test
    fun aSwitchEditsTheExcludeListUnlessThereIsAnIncludeList() {
        val none = McpToolFilter()
        assertTrue(none.allows("write"))
        val off = none.with("write", on = false)
        assertEquals(McpToolFilter(exclude = listOf("write")), off)
        assertFalse(off.allows("write"))
        assertTrue("a tool added to the server later is still let through", off.allows("new_tool"))
        assertEquals("back on: the exclude list is empty, which is no filter", McpToolFilter(), off.with("write", on = true))

        val only = McpToolFilter(include = listOf("read"))
        assertEquals(McpToolFilter(include = listOf("read", "write")), only.with("write", on = true))
        assertEquals("the last one off leaves an include list that lets nothing through", McpToolFilter(include = emptyList()), only.with("read", on = false))
        assertEquals("on twice stays one entry", only, only.with("read", on = true))
    }

    @Test
    fun aToolDecidedByAPatternCannotBeSwitchedByName() {
        val excluded = McpToolFilter(exclude = listOf("write_*", "delete"))
        assertFalse(excluded.allows("write_file"))
        assertFalse(excluded.switchable("write_file"))
        assertTrue(excluded.switchable("delete"))
        assertTrue(excluded.switchable("read"))

        val included = McpToolFilter(include = listOf("get_?", "list"))
        assertTrue(included.allows("get_a"))
        assertFalse(included.allows("get_ab"))
        assertFalse(included.switchable("get_a"))
        assertTrue("off a pattern's reach, a name can be added", included.switchable("get_ab"))
    }

    @Test
    fun patternsMatchTheWholeNameAsPythonsFnmatchcaseDoes() {
        assertTrue(McpToolFilter.glob("read_*", "read_file"))
        assertFalse(McpToolFilter.glob("read_*", "Read_file"))
        assertFalse(McpToolFilter.glob("read", "read_file"))
        assertTrue(McpToolFilter.glob("[rw]ead", "wead"))
        assertFalse(McpToolFilter.glob("[!rw]ead", "read"))
        assertTrue(McpToolFilter.glob("a.b", "a.b"))
        assertFalse("a dot is a dot", McpToolFilter.glob("a.b", "axb"))
        assertTrue("an unclosed bracket is a bracket", McpToolFilter.glob("a[b", "a[b"))
    }
}
