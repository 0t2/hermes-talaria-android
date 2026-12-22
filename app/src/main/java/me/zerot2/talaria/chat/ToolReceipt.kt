package me.zerot2.talaria.chat

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/** A snapshot at the time of a successful write, never a request to run the tool again. */
internal sealed interface ToolReceipt {
    data class Job(
        val action: String, val id: String, val name: String, val schedule: String?, val next: String?,
        val delivery: List<String>, val paused: Boolean, val offline: Boolean,
    ) : ToolReceipt
    data class Task(
        val id: String, val board: String?, val title: String, val assignee: String?,
        val status: String?, val waitingOn: String?,
    ) : ToolReceipt
    data class Memory(val user: Boolean, val actions: Map<String, Int>, val pending: Boolean, val unchanged: Boolean) : ToolReceipt
}

private val receiptId = Regex("[a-zA-Z0-9_-]{1,128}")
private val taskHeader = Regex("""^\[kanban] Task (t_[a-zA-Z0-9_-]{1,126})(?=\s|$)""")

internal fun NoticeItem.kanbanTask(): ToolReceipt.Task? {
    if (kind != "internal_notification") return null
    val id = taskHeader.find(detail.trimStart())?.groupValues?.get(1) ?: return null
    val board = detail.lineSequence().map { it.trim() }.filter { it.startsWith("Board:") }
        .singleOrNull()?.substringAfter(':')?.trim()?.takeIf(receiptId::matches) ?: return null
    return ToolReceipt.Task(id, board, id, null, null, null)
}

private fun JsonObject.field(key: String) = string(key)?.trim()?.takeIf { it.isNotEmpty() }
private fun JsonObject.flag(key: String) = (this[key] as? JsonPrimitive)?.takeUnless { it.isString }?.let { bool(key) }

internal fun ToolItem.receipt(): ToolReceipt? {
    if (running || result == null || name !in receiptTools) return null
    val data = parseJson(result) as? JsonObject ?: return null
    if (data["error"] != null && data["error"] !is JsonNull) return null
    val outer = parseJson(arguments) as? JsonObject ?: return null
    // A single wrapped job call returns the same result as a direct call. Never guess for a batch.
    val args = if (name == "tool_call") {
        val call = (outer["calls"] as? JsonArray)?.singleOrNull() as? JsonObject ?: return null
        if (call.field("name") != "cronjob_manage") return null
        call["arguments"] as? JsonObject ?: return null
    } else outer
    if (name == "kanban_create") {
        if (data.flag("ok") != true) return null
        val id = data.field("task_id")?.takeIf(receiptId::matches) ?: return null
        val board = args.field("board")
        if (board != null && !receiptId.matches(board)) return null
        return ToolReceipt.Task(id, board, args.field("title") ?: return null, args.field("assignee"),
            data.field("status"), data.field("gated_by").takeIf { data.flag("gated") == true })
    }
    if (data.flag("success") != true) return null
    if (name == "memory") {
        // A staged write also says success. Never put the old or proposed memory text on the card.
        val pending = data.flag("staged") == true || data.flag("proposal_staged") == true || data.field("pending_id") != null
        if (!pending && (data.flag("done") != true || data.containsKey("staged") || data.containsKey("proposal_staged"))) return null
        val target = data.field("target") ?: args.field("target")
        if (target != "user" && target != "memory") return null
        val changes = (args["operations"] as? JsonArray)?.takeIf { it.isNotEmpty() } ?: listOf(args)
        val actions = changes.map {
            val action = (it as? JsonObject)?.field("action")
            if (action != "add" && action != "patch" && action != "remove") return null
            action
        }.groupingBy { it }.eachCount()
        return ToolReceipt.Memory(target == "user", actions, pending, data.field("message")?.startsWith("Entry already exists") == true)
    }
    val action = args.field("action") ?: return null
    if (action !in listOf("create", "update", "pause", "resume", "remove")) return null
    val removed = action == "remove"
    val job = data[if (removed) "removed_job" else "job"] as? JsonObject ?: return null
    val id = job.field(if (removed) "id" else "job_id")?.takeIf(receiptId::matches) ?: return null
    if (listOfNotNull(data.field("job_id"), args.field("job_id")).any { it != id }) return null
    val delivery = (job["deliver"] as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.takeIf { p -> p.isString }?.content }
        ?: listOfNotNull(job.field("deliver"))
    val paused = action == "pause" || job.flag("enabled") == false || job.field("state") == "paused"
    return ToolReceipt.Job(action, id, job.field("name") ?: id, job.field("schedule"),
        job.field("next_run_at").takeUnless { paused || removed }, delivery, paused, data.flag("gateway_running") == false)
}

private val receiptTools = setOf("cronjob_manage", "kanban_create", "memory", "tool_call")
