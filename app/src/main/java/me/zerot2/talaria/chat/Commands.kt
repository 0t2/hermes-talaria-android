package me.zerot2.talaria.chat

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.longOrNull

// Slash commands: what the server offers and what running one gives back.
// Protocol: docs/features/chat-controls.md, section 2.

/** One command the user can run by typing its [name], which starts with `/`. */
data class SlashCommand(
    val name: String,
    val description: String,
    /** The server's heading for it; empty for a skill. */
    val category: String,
    /** A skill of this Hermes rather than a built-in command. */
    val skill: Boolean,
)

/** The commands of one Hermes profile, as `commands.catalog` lists them. */
class CommandCatalog(
    /** What to offer, in the server's order; skills last, most used first. */
    val commands: List<SlashCommand>,
    private val aliases: Map<String, String>,
    private val retired: Map<String, String> = emptyMap(),
    private val unavailable: Set<String> = emptySet(),
) {
    private val skills = commands.filter { it.skill }.mapTo(HashSet()) { it.name }

    /** Commands whose name starts with what was [typed] so far (with its leading `/`). */
    fun matching(typed: String): List<SlashCommand> {
        val start = typed.lowercase()
        return commands.filter { it.name.lowercase().startsWith(start) }
    }

    /** The command a typed name stands for: itself, or what it is an alias of. */
    fun canonical(name: String): String = aliases[name.lowercase()] ?: name.lowercase()

    fun isSkill(name: String): Boolean = canonical(name) in skills || name in skills

    private val offered = commands.mapTo(HashSet()) { it.name.lowercase() }

    internal fun replyCommand(name: String): ReplyCommand? = when {
        name in offered -> ReplyCommand.Draft
        name in NOT_HERE || name in unavailable -> ReplyCommand.Unavailable
        else -> null
    }

    fun retirementNotice(name: String): String? = retired[name.lowercase()]
}

internal enum class ReplyCommand { Draft, Restart, Unavailable }

/** Share exact draft matching between the badge and Send. An unknown slash word is prose. */
internal fun typedCommand(line: String, catalog: CommandCatalog?): String? {
    val typed = line.trimStart().takeWhile { !it.isWhitespace() }
    if (!typed.startsWith("/") || typed.length == 1 || typed.indexOf('/', 1) >= 0) return null
    if (typed.equals("/restart", true)) return "/restart"
    val name = catalog?.canonical(typed) ?: typed.lowercase()
    return name.takeIf { it in LOCAL_COMMANDS || catalog?.replyCommand(it) == ReplyCommand.Draft }
}

private val LOCAL_COMMANDS = setOf("/model", "/compact", "/compress", "/stop", "/env", "/queue", "/q", "/steer")

// Match standalone command names only. Paths and links with arguments never supply a draft.
private val COMMAND_NAME = Regex("/[A-Za-z0-9_-]+")
internal fun replyCommand(text: String, catalog: CommandCatalog?): ReplyCommand? {
    if (!COMMAND_NAME.matches(text)) return null
    return when (typedCommand(text, catalog)) {
        "/restart" -> ReplyCommand.Restart
        null -> catalog?.replyCommand(catalog.canonical(text))
        else -> ReplyCommand.Draft
    }
}

/** Commands that only make sense in a terminal, or that this app does in its own way. Never offered. */
private val NOT_HERE = setOf("/new", "/quit", "/exit", "/clear", "/reset")

fun parseCatalog(result: JsonObject): CommandCatalog {
    val details = result["commands"] as? JsonObject ?: JsonObject(emptyMap())
    val skillInfo = result["skills"] as? JsonObject ?: JsonObject(emptyMap())

    /** The server marks a command that belongs to another kind of client (a terminal, a settings page). */
    fun forThisClient(name: String): Boolean {
        if (name.lowercase() in NOT_HERE) return false
        val marked = (details[name] as? JsonObject)?.get("desktop") ?: return true
        return marked is JsonNull
    }

    fun pairs(holder: JsonObject): List<Pair<String, String>> = (holder["pairs"] as? JsonArray).orEmpty().mapNotNull { element ->
        val pair = element as? JsonArray ?: return@mapNotNull null
        val name = (pair.getOrNull(0) as? JsonPrimitive)?.content?.takeIf { it.startsWith("/") } ?: return@mapNotNull null
        name to (pair.getOrNull(1) as? JsonPrimitive)?.content.orEmpty()
    }

    val listed = ArrayList<SlashCommand>()
    for (category in (result["categories"] as? JsonArray).orEmpty()) {
        val fields = category as? JsonObject ?: continue
        for ((name, description) in pairs(fields)) {
            if (forThisClient(name) && name !in skillInfo) listed += SlashCommand(name, description, fields.string("name").orEmpty(), skill = false)
        }
    }
    // Skills are only in the flat list. The ones used most come first.
    val descriptions = pairs(result).toMap()
    for ((name, description) in descriptions) {
        if (forThisClient(name) && name !in skillInfo) listed += SlashCommand(name, description, "", skill = false)
    }
    val skills = skillInfo.keys.filter(::forThisClient)
        .sortedByDescending { ((skillInfo[it] as? JsonObject)?.get("usage") as? JsonPrimitive)?.longOrNull ?: 0 }
        .map { SlashCommand(it, descriptions[it].orEmpty(), "", skill = true) }
    val aliases = (result["canon"] as? JsonObject).orEmpty().mapNotNull { (alias, target) ->
        (target as? JsonPrimitive)?.content?.let { alias.lowercase() to it.lowercase() }
    }.toMap()
    val retired = (result["retired"] as? JsonObject).orEmpty().mapNotNull { (name, value) ->
        (value as? JsonPrimitive)?.takeIf { it.isString }?.content?.takeIf { it.isNotBlank() }?.let { name.lowercase() to it }
    }.toMap()
    val unavailable = details.keys.filterNot(::forThisClient).mapTo(HashSet()) { it.lowercase() }
    return CommandCatalog(listed.distinctBy { it.name } + skills, aliases, retired, unavailable)
}

/** What running a command came to. */
sealed interface CommandResult {
    /** One line the command wants shown in passing, or empty. */
    val notice: String

    /** Text to show. It is not part of the conversation and is not stored. */
    data class Output(val text: String, val warning: String = "", override val notice: String = "") : CommandResult

    /**
     * The command stands for a message to the agent. [message] is what is sent; [shown] is what
     * the user's bubble says, which for a skill is never [message] (that is the skill's whole prompt).
     */
    data class Send(val message: String, val shown: String, override val notice: String = "") : CommandResult

    /** The command hands text back for the user to edit and send. */
    data class Prefill(val message: String, override val notice: String = "") : CommandResult

    /** Run [target] instead. */
    data class Alias(val target: String, override val notice: String = "") : CommandResult
}

fun parseCommandResult(result: JsonObject, typed: String): CommandResult {
    val notice = result.string("notice").orEmpty()
    return when (result.string("type")) {
        "send" -> {
            val message = result.string("message").orEmpty()
            CommandResult.Send(message, result.string("display").orEmpty().ifBlank { message }, notice)
        }
        "skill" -> CommandResult.Send(result.string("message").orEmpty(), result.string("display").orEmpty().ifBlank { typed }, notice)
        "prefill" -> CommandResult.Prefill(result.string("message").orEmpty(), notice)
        "alias" -> CommandResult.Alias(result.string("target").orEmpty(), notice)
        // `exec`, `plugin`, or no type at all: plain output.
        else -> CommandResult.Output(result.string("output").orEmpty(), result.string("warning").orEmpty(), notice)
    }
}
