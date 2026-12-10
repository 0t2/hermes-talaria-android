package me.zerot2.talaria.capabilities

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * Which of an MCP server's tools the agent gets, as Hermes 1.0.0 stores it in the server's
 * `tools`: an [include] list lets only those through, an [exclude] list keeps those out. Include
 * wins over exclude, as on the server. An entry is a tool's exact name, or a pattern with `*`,
 * `?` or `[` matched against the whole name.
 */
data class McpToolFilter(val include: List<String>? = null, val exclude: List<String> = emptyList()) {
    /** Whether the agent gets the tool called [tool]. */
    fun allows(tool: String): Boolean = if (include != null) include.matches(tool) else !exclude.matches(tool)

    /**
     * Whether a switch can turn [tool] on or off by its name alone: not when a pattern of the list
     * in force decides it, since only removing the pattern would change that, and it covers others.
     */
    fun switchable(tool: String): Boolean = (include ?: exclude).none { it != tool && isPattern(it) && glob(it, tool) }

    /**
     * The filter to save for [tool] turned [on]. An include list is edited where the server has
     * one; otherwise the exclude list, which leaves every other tool, and every tool the server
     * adds later, as it is. An exclude list that ends up empty means no filter at all.
     */
    fun with(tool: String, on: Boolean): McpToolFilter = if (include != null) {
        copy(include = if (on) (include + tool).distinct() else include - tool)
    } else {
        copy(exclude = if (on) exclude - tool else (exclude + tool).distinct())
    }

    companion object {
        /**
         * The tool filter in a server's `tools` (`GET /api/mcp/servers`), or null when there is none.
         * The same object can hold other switches (`prompts`, `resources`): they are not read.
         */
        fun of(tools: JsonElement?): McpToolFilter? {
            val filter = tools as? JsonObject ?: return null
            val include = names(filter["include"])
            val exclude = names(filter["exclude"]).orEmpty()
            return if (include == null && exclude.isEmpty()) null else McpToolFilter(include, exclude)
        }

        /** A list of names, or one name on its own as the config file allows; null when not given. */
        private fun names(value: JsonElement?): List<String>? = when (value) {
            is JsonArray -> value.mapNotNull { (it as? JsonPrimitive)?.takeIf { name -> name.isString }?.content }
            is JsonPrimitive -> if (value.isString) listOf(value.content) else null
            else -> null
        }

        private fun isPattern(entry: String): Boolean = entry.any { it == '*' || it == '?' || it == '[' }

        private fun List<String>.matches(tool: String): Boolean = tool in this || any { isPattern(it) && glob(it, tool) }

        /** Python's `fnmatch.fnmatchcase`: `*`, `?`, `[set]` and `[!set]`, case-sensitive, over the whole name. */
        internal fun glob(pattern: String, name: String): Boolean {
            val regex = StringBuilder()
            var i = 0
            while (i < pattern.length) {
                when (val c = pattern[i]) {
                    '*' -> regex.append(".*")
                    '?' -> regex.append('.')
                    '[' -> {
                        var j = i + 1
                        if (j < pattern.length && pattern[j] == '!') j++
                        if (j < pattern.length && pattern[j] == ']') j++
                        while (j < pattern.length && pattern[j] != ']') j++
                        if (j >= pattern.length) {
                            regex.append("\\[")
                        } else {
                            var set = pattern.substring(i + 1, j).replace("\\", "\\\\")
                            set = if (set.startsWith("!")) "^" + set.substring(1) else if (set.startsWith("^")) "\\" + set else set
                            regex.append('[').append(set).append(']')
                            i = j
                        }
                    }
                    else -> regex.append(Regex.escape(c.toString()))
                }
                i++
            }
            return Regex(regex.toString(), RegexOption.DOT_MATCHES_ALL).matches(name)
        }
    }
}
