package me.zerot2.talaria.ops

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import kotlin.math.abs
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.doubleOrNull
import me.zerot2.talaria.auth.HermesException
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

// The Recent page's logic, with no screen in it: what is stuck, under way or done lately, one row
// per matter, and the course of a matter as steps. The web client's recent.ts is its twin: change
// one with the other, and their tests too.
//
// Two sources, both read through Hermes's own board routes:
//   - the cards of every board (`GET /board`), and `GET /tasks/{id}` for the ones whose course is needed;
//   - Multica issues, which the optional Focus plugin writes as a few data cards on a board of its own.
//     Without that board the page is made of the cards alone.
// Event kinds and payloads are Hermes's (hermes_cli/kanban_db.py, table task_events, 1.0.0).

/** The board that only carries Focus's data. It is not listed among the boards. */
internal const val FOCUS_BOARD = "talaria-focus"

/** Finished matters stay this long, in seconds; stuck ones and those under way always show. */
internal const val KEEP_DONE = 7 * 86_400L

/** Focus's part is called old after this many seconds. */
internal const val STALE_AFTER = 30 * 60L
private const val AT_ONCE = 4

internal enum class MatterState { Stuck, Doing, Done }

internal enum class StepKind { Opened, Started, Said, Handed, Stuck, Resumed, Failed, Done }

/** @param outcome how a failed run ended, as Hermes names it */
internal data class RecentStep(val at: Long, val kind: StepKind, val by: String = "", val text: String = "", val outcome: String? = null)

internal data class ChatRef(val profile: String, val id: String)

internal data class RecentIssue(
    val id: String,
    val code: String,
    val title: String,
    val url: String,
    val state: MatterState,
    val at: Long,
    val card: String?,
    val chat: ChatRef?,
    val steps: List<RecentStep>,
    /** The addresses its agents wrote; null when Focus does not tell. */
    val links: List<FoundLink>?,
)

internal data class FoundLink(val at: Long, val url: String)

/** An address in the work that may be its result: a page to look at, or a pull request. */
internal data class ResultLink(val url: String, val label: String, val pull: Boolean)

internal data class CardRef(val board: String, val boardName: String, val id: String)

/** A number shown as a badge. [url] is empty when nothing tells where the issue is. */
internal data class IssueBadge(val code: String, val url: String)

/** The chat Hermes stored with a card. It names no profile, only who made the card. */
internal data class CardSession(val id: String, val by: String)

internal data class Matter(
    val key: String,
    val title: String,
    val state: MatterState,
    /** The last real step, epoch seconds. */
    val at: Long,
    /** What it waits for, or its last step. */
    val line: RecentStep,
    /** Oldest first. */
    val steps: List<RecentStep>,
    /** False while the card's own course has not been read: the steps are only what the board told. */
    val full: Boolean,
    val card: CardRef?,
    val issues: List<IssueBadge>,
    /** The chat it was ordered in, when Focus is certain of it. */
    val chat: ChatRef?,
    val session: CardSession?,
    val links: List<ResultLink> = emptyList(),
)

/**
 * @param issuesAt when Focus last read Multica; null without its data
 * @param partial something could not be read; what could is here
 */
internal data class RecentSnapshot(val matters: List<Matter>, val issuesAt: Long?, val partial: Boolean)

// ---- Text ----------------------------------------------------------------------------------------

/**
 * JSON as the web client's parser takes it, or null. kotlinx also accepts bare words, which would
 * turn "[Draft]" into a list.
 */
private fun strictJson(text: String): JsonElement? {
    val root = try { Json.parseToJsonElement(text) } catch (_: SerializationException) { return null }
    val waiting = ArrayDeque(listOf(root))
    while (waiting.isNotEmpty()) when (val node = waiting.removeLast()) {
        is JsonObject -> waiting.addAll(node.values)
        is JsonArray -> waiting.addAll(node)
        is JsonNull -> Unit
        is JsonPrimitive -> if (!node.isString && node.content != "true" && node.content != "false" && !NUMBER.matches(node.content)) return null
    }
    return root
}

private val NUMBER = Regex("""-?(0|[1-9][0-9]*)(\.[0-9]+)?([eE][+-]?[0-9]+)?""")

private fun JsonElement?.words(): String = (this as? JsonPrimitive)?.takeIf { it.isString }?.content.orEmpty()

// Word edges are spelled out: Android's \b and \w take in every script, and an issue number may stand
// right beside Chinese or Japanese.
private val COMMAND_MARK = Regex("^(?:BLOCKED|SCHEDULED|UNBLOCK|CHANGES REQUESTED): ")
private val UNTIL_MARK = Regex("""(?<![A-Za-z0-9_])SCHEDULED_UNTIL=\S+\s*""")
private val HEADING_MARK = Regex("""^#{1,6}\s+""", RegexOption.MULTILINE)
private val BOLD_MARK = Regex("""\*\*(\S(?:[^*\n]*\S)?)\*\*""")
private val INNER_KEYS = listOf("reason", "question", "summary", "text", "message")

/**
 * Text a person can read: marks of Markdown are dropped, and a message made for programs gives the
 * reason inside it or nothing.
 */
internal fun readable(value: String?): String {
    var text = value?.trim().orEmpty()
    if (text.startsWith("[swarm:blackboard]")) return ""
    fun forPrograms() = text.startsWith('{') || text.startsWith('[')
    if (forPrograms()) {
        // "[Draft] …" or "{x} …" is no JSON but ordinary words.
        strictJson(text)?.let { raw ->
            text = INNER_KEYS.firstNotNullOfOrNull { key -> (raw as? JsonObject)?.get(key).words().trim().ifEmpty { null } }.orEmpty()
            if (forPrograms()) return ""
        }
    }
    return text
        // How Hermes's own command marks a reason it also keeps as a comment (`_commented` in hermes_cli/kanban.py).
        .replace(COMMAND_MARK, "")
        .replace(UNTIL_MARK, "")
        .replace(HEADING_MARK, "")
        .replace(BOLD_MARK, "$1")
        .trim()
}

// Possessive, so that a long text costs no stack.
private val QUESTION = Regex("""[^。！？\n]*+？|(?:[^.!?。！？\n]|[.!?](?=\S))*+\?(?=\s|$)""")

/** The last question in a text, for the one line of a row; the text itself when it asks nothing. */
internal fun questionIn(text: String): String {
    val start = text.take(4000)
    if ('?' !in start && '？' !in start) return text
    return QUESTION.findAll(start).map { it.value.trim() }.filter { it.length > 3 }.lastOrNull() ?: text
}

private val SPACES = Regex("""\s+""")

internal fun oneLine(text: String): String = text.replace(SPACES, " ").trim().take(300)

/** Whether a step's text is folded to a few lines at first. */
internal fun isLong(text: String): Boolean = text.length > 160 || text.count { it == '\n' } >= 3

/** Links in the data come from agents: only an address a browser can open safely becomes one. */
internal fun safeLink(url: String?): HttpUrl? {
    val link = url?.toHttpUrlOrNull() ?: return null
    if (link.username.isNotEmpty() || link.password.isNotEmpty()) return null
    return link.takeIf { it.isHttps || it.host == "localhost" }
}

/** As the web client's: one that the text cuts off is of no use. */
private val ADDRESS = Regex("""https://[^\s<>"'`()\[\]{}|*\\，。；：、！？（）【】「」《》…]+(?!…)(?=[\s<>"'`()\[\]{}|*\\，。；：、！？（）【】「」《》]|$)""")
private val PULL = Regex("^.*/(?:pulls?|merge_requests)/([0-9]+)(?=/|$)")

private fun addressesIn(steps: List<RecentStep>): List<FoundLink> =
    steps.flatMap { step -> ADDRESS.findAll(step.text).map { FoundLink(step.at, it.value.trimEnd('.', ',', ';', ':', '!', '?')) } }

/** The newest first, each once. Issues, and what lies beside them in Multica, are no results. */
internal fun resultLinks(found: List<FoundLink>, issues: List<IssueBadge>): List<ResultLink> {
    fun HttpUrl.place() = if (port == 443) host else "$host:$port"
    val own = issues.mapNotNullTo(HashSet()) { safeLink(it.url)?.place() }
    return found.sortedByDescending { it.at }.mapNotNull { one ->
        val link = safeLink(one.url)?.takeIf { it.isHttps && it.place() !in own && "/issues/" !in it.encodedPath } ?: return@mapNotNull null
        val pull = PULL.find(link.encodedPath)
        if (pull != null) ResultLink("https://${link.place()}${pull.value}", "PR #${pull.groupValues[1]}", true)
        else ResultLink(link.toString(), link.place().removePrefix("www."), false)
    }.distinctBy { it.url }.take(5)
}

/** What a row has room for: the newest page and the newest pull request. */
internal fun rowLinks(links: List<ResultLink>): List<ResultLink> = listOfNotNull(links.firstOrNull { !it.pull }, links.firstOrNull { it.pull })

// ---- Focus's data cards --------------------------------------------------------------------------

private val STATES = mapOf("stuck" to MatterState.Stuck, "doing" to MatterState.Doing, "done" to MatterState.Done)
private val ISSUE_STEPS = mapOf(
    "opened" to StepKind.Opened, "started" to StepKind.Started, "said" to StepKind.Said, "handed" to StepKind.Handed,
    "stuck" to StepKind.Stuck, "failed" to StepKind.Failed, "done" to StepKind.Done,
)

private fun isTime(at: Long) = at > 0 && at < 100_000_000_000L

private fun JsonElement?.number(): Double? = (this as? JsonPrimitive)?.takeIf { !it.isString }?.doubleOrNull

private fun JsonElement?.time(): Long? = number()?.toLong()?.takeIf(::isTime)

private fun readIssue(raw: JsonElement): RecentIssue? {
    val row = raw as? JsonObject ?: return null
    val id = row["id"].words().ifEmpty { return null }
    val at = row["at"].time() ?: return null
    val state = STATES[row["state"].words()] ?: return null
    val chat = row["chat"] as? JsonObject
    val steps = (row["steps"] as? JsonArray).orEmpty().mapNotNull { entry ->
        val step = entry as? JsonObject ?: return@mapNotNull null
        RecentStep(
            at = step["at"].time() ?: return@mapNotNull null,
            kind = ISSUE_STEPS[step["kind"].words()] ?: return@mapNotNull null,
            by = step["by"].words(),
            text = readable(step["text"].words()),
        )
    }
    val code = row["code"].words()
    return RecentIssue(
        id = id, code = code, title = row["title"].words().ifEmpty { code }, url = row["url"].words(), state = state, at = at,
        card = row["card"].words().ifEmpty { null },
        chat = chat?.get("chat_id").words().ifEmpty { null }?.let { ChatRef(chat?.get("profile").words().ifEmpty { "default" }, it) },
        steps = steps,
        links = (row["links"] as? JsonArray)?.mapNotNull { entry ->
            val link = entry as? JsonObject
            link?.get("at").time()?.let { FoundLink(it, link?.get("url").words()) }
        },
    )
}

/** @param broken a data card could not be read at all */
internal data class FocusData(val issues: List<RecentIssue> = emptyList(), val at: Long? = null, val broken: Boolean = false)

private val FOCUS_KEY = Regex("focus:recent:[0-9]+")
private val FOCUS_BODY = Regex("""^\{\s*"talaria"\s*:\s*"recent"""")

/** Focus's cards as issues. A version or a kind this app does not know is left out without a word. */
internal fun readIssues(tasks: List<KanbanTask>): FocusData {
    val issues = LinkedHashMap<String, RecentIssue>()
    var at: Long? = null
    var broken = false
    for (task in tasks) {
        val body = task.body.orEmpty().trim()
        if (!FOCUS_KEY.matches(task.idempotencyKey.orEmpty()) && !FOCUS_BODY.containsMatchIn(body)) continue
        val raw = strictJson(body)
        if (raw == null) {
            broken = true
            continue
        }
        val page = raw as? JsonObject ?: continue
        if (page["talaria"].words() != "recent" || page["v"].number() != 1.0) continue
        if (page["page"].number() == 0.0) page["at"].time()?.let { at = maxOf(at ?: 0, it) }
        for (entry in (page["items"] as? JsonArray).orEmpty()) {
            val issue = readIssue(entry) ?: continue
            if ((issues[issue.id]?.at ?: 0) <= issue.at) issues[issue.id] = issue
        }
    }
    return FocusData(issues.values.toList(), at, broken)
}

/** The reply of `GET /boards` without the board that only carries data. */
internal fun withoutFocusBoard(reply: JsonElement): JsonElement {
    val boards = (reply as? JsonObject)?.get("boards") as? JsonArray ?: return reply
    return JsonObject(reply + ("boards" to JsonArray(boards.filterNot { (it as? JsonObject)?.get("slug").words() == FOCUS_BOARD })))
}

// ---- A card's state and steps --------------------------------------------------------------------

private val DOING = setOf("running", "ready", "review", "scheduled")
private val FAILED = setOf("gave_up", "crashed", "timed_out", "spawn_failed", "stale")

/** Events that decide where a card stands; a comment or an edit after them changes nothing. */
private val DECIDING = setOf(
    "blocked", "block_loop_detected", "gave_up", "unblocked", "promoted", "promoted_manual", "specified", "decomposed",
    "scheduled", "claimed", "completed", "review_requested", "review_reopened", "changes_requested", "status",
)

/** Notes Hermes writes beside these events name cards, not progress. */
private val BOOKKEEPING = setOf("specified", "decomposed", "reconciled")

/** Null: the card is not begun, put away, or in triage for no trouble, and makes no row. */
internal fun cardState(task: KanbanTask, detail: TaskDetail?): MatterState? = when (task.status) {
    "blocked" -> MatterState.Stuck
    "done" -> MatterState.Done
    in DOING -> MatterState.Doing
    "triage" -> {
        val last = detail?.events?.filter { it.kind in DECIDING }?.sortedBy { it.id }?.lastOrNull()?.kind
        MatterState.Stuck.takeIf { last == "block_loop_detected" || last == "gave_up" }
    }
    else -> null
}

private val StepKind.weight: Int get() = when (this) {
    StepKind.Said -> 0
    StepKind.Opened, StepKind.Started, StepKind.Resumed -> 1
    StepKind.Handed -> 2
    StepKind.Failed -> 3
    StepKind.Stuck -> 4
    StepKind.Done -> 5
}

/** Whether two steps tell the same thing twice: a note repeated as the reason, or one end told by two events. */
private fun repeats(a: RecentStep, b: RecentStep): Boolean {
    val apart = abs(a.at - b.at)
    val covers = b.text in a.text || a.text in b.text
    if (a.kind == b.kind) return apart <= 5 && (covers || a.kind == StepKind.Failed)
    return apart <= 120 && a.text.isNotEmpty() && b.text.isNotEmpty() && covers && (a.kind == StepKind.Said || b.kind == StepKind.Said)
}

/** Steps oldest first, repeats at the same moment told once. */
internal fun mergeSteps(steps: List<RecentStep>): List<RecentStep> {
    val out = mutableListOf<RecentStep>()
    // Within one second the order given stays, but nothing comes before the opening.
    for (step in steps.sortedWith(compareBy({ it.at }, { it.kind != StepKind.Opened }))) {
        var at = out.lastIndex
        while (at >= 0 && step.at - out[at].at <= 120 && !repeats(out[at], step)) at--
        val same = out.getOrNull(at)?.takeIf { step.at - it.at <= 120 }
        if (same == null) {
            out += step
            continue
        }
        val main = if (step.kind.weight >= same.kind.weight) step else same
        val other = if (main === step) same else step
        val text = if (main.kind == other.kind && other.text.length > main.text.length) other.text else main.text.ifEmpty { other.text }
        out.removeAt(at)
        out += main.copy(at = step.at, by = main.by.ifEmpty { other.by }, text = text)
    }
    return out
}

/** What the board alone tells of a card: enough for a finished row, and until its course is read. */
internal fun roughSteps(task: KanbanTask): List<RecentStep> {
    val by = task.assignee.orEmpty()
    val text = readable(task.latestSummary).ifEmpty { readable(task.result) }
    val created = task.createdAt ?: 0
    return buildList {
        add(RecentStep(created, StepKind.Opened))
        task.startedAt?.let { add(RecentStep(it, StepKind.Started, by)) }
        if (task.status == "done") add(RecentStep(task.completedAt ?: task.startedAt ?: created, StepKind.Done, by, text))
        if (task.status == "blocked") {
            add(RecentStep(task.startedAt ?: created, StepKind.Stuck, by, text.ifEmpty { readable(task.lastFailureError) }))
        }
    }.filter { isTime(it.at) }
}

internal fun cardSteps(detail: TaskDetail): List<RecentStep> {
    val task = detail.task
    val events = detail.events.sortedBy { it.id }
    val runs = detail.runs.associateBy { it.id }
    val told = mutableSetOf<Long>()
    val steps = mutableListOf<RecentStep>()
    if (events.none { it.kind == "created" }) steps += RecentStep(task.createdAt ?: 0, StepKind.Opened)
    for (event in events) {
        val payload = event.payload as? JsonObject
        val run = runs[event.runId]
        fun said(key: String) = payload?.get(key).words().ifEmpty { null }
        val summary = run?.summary?.ifEmpty { null }
        val stopped = steps.lastOrNull()?.kind in setOf(StepKind.Stuck, StepKind.Failed, StepKind.Done)
        fun add(kind: StepKind, text: String? = null, by: String = run?.profile.orEmpty(), outcome: String? = null) {
            steps += RecentStep(event.createdAt, kind, by, readable(text), outcome)
            if (event.runId != null && kind != StepKind.Started) told += event.runId
        }
        when (event.kind) {
            "created" -> add(StepKind.Opened, by = "")
            "claimed" -> add(StepKind.Started)
            "blocked", "block_loop_detected" -> add(StepKind.Stuck, if (said("reason") == "initial_status") null else said("reason") ?: summary)
            in FAILED -> add(StepKind.Failed, said("error") ?: run?.error, outcome = event.kind)
            "review_requested" -> add(StepKind.Handed, summary ?: said("summary"))
            "changes_requested" -> add(StepKind.Handed, said("reason") ?: summary)
            "scheduled" -> add(StepKind.Said, said("reason"))
            "completed" -> add(StepKind.Done, summary ?: said("summary") ?: task.result)
            "unblocked", "review_reopened" -> add(StepKind.Resumed, by = "")
            // Hermes also promotes a card that only waited its turn; that is no step.
            "promoted", "promoted_manual" -> if (stopped) add(StepKind.Resumed, said("reason"), by = "")
            "status" -> if (stopped && (said("status") == "ready" || said("status") == "running")) add(StepKind.Resumed, by = "")
            // Everything else (heartbeats, edits, links, a kind added later) is not a step.
        }
    }
    // Hermes clears old events and keeps the runs: how each ended is still a step.
    for (run in detail.runs) {
        val ended = run.endedAt
        if (run.id in told || ended == null) continue
        val outcome = run.outcome ?: run.status
        val kind = when (outcome) {
            "completed" -> StepKind.Done
            "blocked" -> StepKind.Stuck
            "review_requested", "changes_requested" -> StepKind.Handed
            in FAILED -> StepKind.Failed
            else -> continue
        }
        steps += RecentStep(ended, kind, run.profile.orEmpty(), readable(run.summary?.ifEmpty { null } ?: run.error), outcome.takeIf { kind == StepKind.Failed })
    }
    if (task.status == "done" && steps.none { it.kind == StepKind.Done }) steps += roughSteps(task).takeLast(1)
    // A worker writes its note before the event it belongs to, so notes go first within a second.
    val noted = events.filter { it.kind in BOOKKEEPING }.map { it.createdAt }
    val notes = detail.comments.mapNotNull { comment ->
        val by = comment.author.orEmpty()
        val text = readable(comment.body)
        if (text.isEmpty() || by.isEmpty() || noted.any { abs(it - comment.createdAt) <= 1 }) null
        else RecentStep(comment.createdAt, StepKind.Said, by, text)
    }
    return mergeSteps((notes + steps).filter { isTime(it.at) && (it.kind != StepKind.Said || it.text.isNotEmpty()) })
}

// ---- Issue numbers -------------------------------------------------------------------------------
//
// Cards name their issue in the title ("LAB-12 New login") or in a note (`MULTICA_ISSUE=LAB-12`). Much
// else looks the same (SHA-256, DNS-01), so a title counts only with the letters of a workspace that
// Focus's data or such a note has shown.

private val CODE = Regex("(?<![A-Za-z0-9_-])[A-Z][A-Z0-9]{0,9}-[1-9][0-9]*(?![A-Za-z0-9_-])")
private val MARKED = Regex("""(?<![A-Za-z0-9_])MULTICA_ISSUE\s*[=:]\s*([A-Z][A-Z0-9]{0,9}-[1-9][0-9]*)(?![A-Za-z0-9_-])""")
private val CODE_GOES_ON = Regex("^[A-Za-z0-9_-]")
private val AFTER_CODE = Regex("""^[\s:：·|,，、/—–-]+""")

private fun lettersOf(code: String) = code.substringBeforeLast('-')

/** The issues that the notes on a card mark it with. */
internal fun markedCodes(detail: TaskDetail?): List<String> =
    detail?.comments.orEmpty().flatMap { comment -> MARKED.findAll(comment.body).map { it.groupValues[1] } }.distinct()

internal fun titleCodes(title: String, letters: Set<String>): List<String> =
    CODE.findAll(title).map { it.value }.distinct().filter { lettersOf(it) in letters }.toList()

/** The title without the numbers that stand beside it as badges: one at its start, or one in brackets. */
internal fun withoutCodes(title: String, codes: List<String>): String {
    var text = title
    do {
        val before = text
        for (code in codes) {
            if (code.isEmpty()) continue
            val exact = Regex.escape(code)
            text = text.replaceFirst(Regex("""\s*(?:\($exact\)|（$exact）|\[$exact\]|【$exact】)\s*"""), " ").trim()
            if (text.startsWith(code)) {
                val rest = text.substring(code.length)
                if (!CODE_GOES_ON.containsMatchIn(rest)) text = rest.replace(AFTER_CODE, "")
            }
        }
    } while (text != before)
    return text.ifEmpty { title }
}

// ---- Matters -------------------------------------------------------------------------------------

internal class RecentCard(val board: String, val boardName: String, val task: KanbanTask) {
    val key = "$board/${task.id}"
}

/** A card's course as read, and the [markOf] the card had then. */
internal class CardCourse(val mark: List<Any?>, val detail: TaskDetail)

private class Part(val state: MatterState, val at: Long, val line: RecentStep)

/** What stops a matter: its newest question or failure. Otherwise the newest step. */
private fun lineOf(state: MatterState, steps: List<RecentStep>, fallback: RecentStep): RecentStep {
    val stuck = state == MatterState.Stuck
    val step = (if (stuck) steps.lastOrNull { it.kind == StepKind.Stuck || it.kind == StepKind.Failed } else steps.lastOrNull()) ?: fallback
    return step.copy(text = oneLine(if (stuck) questionIn(step.text) else step.text))
}

private fun cardPart(task: KanbanTask, detail: TaskDetail?, steps: List<RecentStep>): Part? {
    val state = cardState(task, detail) ?: return null
    if (state == MatterState.Done) {
        // From the board alone, so that opening a finished row neither moves it nor changes its line.
        val done = roughSteps(task).lastOrNull() ?: return null
        return Part(state, done.at, done.copy(text = oneLine(done.text)))
    }
    val at = steps.lastOrNull()?.at ?: task.createdAt ?: 0
    val kind = if (state == MatterState.Stuck) StepKind.Stuck else StepKind.Started
    return Part(state, at, lineOf(state, steps, RecentStep(at, kind, task.assignee.orEmpty())))
}

private fun issuePart(issue: RecentIssue): Part {
    val kind = when (issue.state) {
        MatterState.Stuck -> StepKind.Stuck
        MatterState.Doing -> StepKind.Started
        MatterState.Done -> StepKind.Done
    }
    return Part(issue.state, issue.at, lineOf(issue.state, issue.steps, RecentStep(issue.at, kind)))
}

/**
 * Every matter from what has been read, newest first: each card is one, and an issue joins the card
 * that ordered it. Links between cards say what waits for what, not what belongs together, so they
 * play no part here.
 */
internal fun buildMatters(cards: List<RecentCard>, courses: Map<String, CardCourse>, issues: List<RecentIssue>, now: Long): List<Matter> {
    class Group(val card: RecentCard?, val issues: MutableList<RecentIssue> = mutableListOf())
    val groups = LinkedHashMap<String, Group>()
    for (card in cards) groups[card.key] = Group(card)
    val byId = cards.associate { it.task.id to it.key }
    val marked = cards.associate { it.key to markedCodes(courses[it.key]?.detail) }
    val letters = (issues.map { it.code } + marked.values.flatten()).filter { it.isNotEmpty() }.mapTo(HashSet(), ::lettersOf)
    val codes = cards.associate { it.key to (titleCodes(it.task.title, letters) + marked.getValue(it.key)).distinct() }
    // Issues of one workspace lie side by side, so a known address tells where another number is.
    val places = issues.filter { it.code.isNotEmpty() && it.url.endsWith("/${it.code}") }.associate { lettersOf(it.code) to it.url.removeSuffix(it.code) }
    fun placeOf(code: String) = places[lettersOf(code)]?.plus(code).orEmpty()
    // An issue whose card Focus is not certain of joins the one open card that is about it alone, so that it is not told twice.
    val about = cards.filter { card ->
        val state = if (codes.getValue(card.key).size == 1) cardState(card.task, courses[card.key]?.detail) else null
        state != null && state != MatterState.Done
    }.groupBy({ codes.getValue(it.key).single() }, { it.key })
    for (issue in issues) {
        val host = if (issue.card != null) byId[issue.card] else about[issue.code]?.singleOrNull()
        groups.getOrPut(host ?: "issue/${issue.id}") { Group(null) }.issues += issue
    }

    return groups.mapNotNull { (key, group) ->
        val task = group.card?.task
        val course = courses[key]
        val steps = mutableListOf<RecentStep>()
        val found = mutableListOf<FoundLink>()
        val parts = mutableListOf<Part>()
        if (task != null) {
            steps += course?.let { cardSteps(it.detail) } ?: roughSteps(task)
            found += addressesIn(steps)
            cardPart(task, course?.detail, steps)?.let { parts += it }
        }
        for (issue in group.issues) {
            steps += issue.steps
            found += issue.links ?: addressesIn(issue.steps)
            parts += issuePart(issue)
        }
        // The states are declared from the one that weighs most.
        val state = parts.minOfOrNull { it.state } ?: return@mapNotNull null
        val at = parts.maxOf { it.at }
        if (state == MatterState.Done && at < now - KEEP_DONE) return@mapNotNull null
        val known = group.issues.mapTo(HashSet()) { it.code }
        val badges = group.issues.map { IssueBadge(it.code, it.url) } + codes[key].orEmpty().filter { it !in known }.map { IssueBadge(it, placeOf(it)) }
        Matter(
            key = key,
            title = withoutCodes(task?.title.orEmpty().ifEmpty { group.issues.firstOrNull()?.title.orEmpty() }, badges.map { it.code }),
            state = state,
            at = at,
            line = parts.filter { it.state == state }.maxBy { it.at }.line,
            steps = mergeSteps(steps),
            full = task == null || course?.mark == markOf(task),
            card = group.card?.let { CardRef(it.board, it.boardName, it.task.id) },
            issues = badges,
            chat = group.issues.firstNotNullOfOrNull { it.chat },
            session = task?.sessionId?.ifEmpty { null }?.let { CardSession(it, task.createdBy.orEmpty()) },
            links = resultLinks(found, badges),
        )
    }.sortedWith(compareByDescending<Matter> { it.at }.thenBy { it.key })
}

// ---- The list ------------------------------------------------------------------------------------

/** @param finished the day's finished matters, told as one line under the rest */
internal class RecentDay(val date: LocalDate, val at: Long, val rows: List<Matter>, val finished: List<Matter>)

internal fun dateOf(at: Long, zone: ZoneId = ZoneId.systemDefault()): LocalDate = Instant.ofEpochSecond(at).atZone(zone).toLocalDate()

/** @param filter only the matters in this state; null for all, where each day's finished ones are folded */
/** @param fold finished matters go under one line, unless they are what was asked for */
internal fun groupDays(
    matters: List<Matter>, filter: MatterState?, zone: ZoneId = ZoneId.systemDefault(), fold: Boolean = filter == null,
): List<RecentDay> =
    matters.filter { filter == null || it.state == filter }.groupBy { dateOf(it.at, zone) }.map { (date, all) ->
        val (finished, rows) = all.partition { fold && it.state == MatterState.Done }
        RecentDay(date, all.first().at, rows, finished)
    }

internal fun isStale(at: Long?, now: Long): Boolean = at != null && now - at > STALE_AFTER

// ---- Reading -------------------------------------------------------------------------------------

/** What the page reads. Failures are [HermesException]s. */
internal interface RecentApi {
    /** Null when the Kanban plugin is off. */
    suspend fun boards(): List<Board>?
    suspend fun cards(board: String): List<KanbanTask>
    suspend fun task(board: String, id: String): TaskDetail
}

internal class OpsRecentApi(private val ops: OpsApi) : RecentApi {
    override suspend fun boards() = ops.boards()?.first
    override suspend fun cards(board: String) = ops.board(board).flatMap { it.tasks }
    override suspend fun task(board: String, id: String) = ops.task(board, id)
}

/** What a card's course depends on. Times that tick by themselves (heartbeat, claim, age) are not in it. */
internal fun markOf(task: KanbanTask): List<Any?> = listOf(
    task.status, task.title, task.assignee, task.startedAt, task.completedAt, task.currentRunId, task.commentCount,
    task.latestSummary, task.lastFailureError, task.consecutiveFailures, task.blockKind, task.blockRecurrences,
)

/** Runs [job] over [items], a few at a time. A job deals with its own failure. */
private suspend fun <T> each(items: List<T>, job: suspend (T) -> Unit) = coroutineScope {
    val next = items.iterator()
    repeat(minOf(AT_ONCE, items.size)) { launch { while (next.hasNext()) job(next.next()) } }
}

/**
 * Reads the boards, and a card's course only when it is needed and has changed since the last look.
 * Call it from one thread; the working out is done on [work].
 */
internal class RecentReader(
    private val api: RecentApi,
    private val work: CoroutineDispatcher = Dispatchers.Default,
    private val now: () -> Long = { System.currentTimeMillis() / 1000 },
) {
    private var boards: Map<String, List<RecentCard>> = emptyMap()
    private var focus = FocusData()
    private var partial = false
    private val courses = HashMap<String, CardCourse>()

    private suspend fun snapshot(): RecentSnapshot {
        val cards = boards.values.flatten()
        val read = HashMap(courses)
        val data = focus
        val some = partial
        return withContext(work) { RecentSnapshot(buildMatters(cards, read, data.issues, now()), data.at, some) }
    }

    private suspend fun course(card: RecentCard) {
        val mark = markOf(card.task)
        if (courses[card.key]?.mark == mark) return
        courses[card.key] = CardCourse(mark, api.task(card.board, card.task.id))
    }

    /**
     * Null when the Kanban plugin is off.
     *
     * @throws HermesException when nothing at all could be read
     */
    suspend fun read(): RecentSnapshot? {
        val listed = api.boards()?.filterNot { it.archived } ?: return null
        val found = HashMap<String, List<RecentCard>>()
        val failures = mutableListOf<HermesException>()
        var data = FocusData()
        each(listed) { board ->
            try {
                val tasks = api.cards(board.slug)
                if (board.slug == FOCUS_BOARD) data = withContext(work) { readIssues(tasks) }
                // The page shows no card's body, which can be long.
                else found[board.slug] = tasks.map { RecentCard(board.slug, board.name.ifBlank { board.slug }, it.copy(body = null)) }
            } catch (e: HermesException) {
                failures += e
                // What the last look saw is better than a gap.
                if (board.slug == FOCUS_BOARD) data = focus.copy(broken = false)
                else boards[board.slug]?.let { found[board.slug] = it }
            }
        }
        if (failures.isNotEmpty() && failures.size == listed.size) throw failures.first()

        boards = listed.mapNotNull { board -> found[board.slug]?.let { board.slug to it } }.toMap()
        focus = data
        var some = failures.isNotEmpty() || data.broken

        val cards = boards.values.flatten()
        courses.keys.retainAll(cards.mapTo(HashSet()) { it.key })
        each(cards.filter { it.task.status == "blocked" || it.task.status == "triage" || it.task.status in DOING }) { card ->
            try {
                course(card)
            } catch (e: HermesException) {
                // Deleted since the board was read: the next look will not have it.
                if ((e as? HermesException.Server)?.status != 404) some = true
            }
        }
        partial = some
        return snapshot()
    }

    /** The full course of one matter, for the row that was opened. @throws HermesException */
    suspend fun open(key: String): RecentSnapshot {
        boards.values.flatten().firstOrNull { it.key == key }?.let { course(it) }
        return snapshot()
    }
}

/**
 * The profile that holds a card's stored chat. The card names only who made it, so each likely one is asked.
 *
 * @param inUse the profile in use
 * @param holds whether a profile has the chat; may throw [HermesException], which means no
 */
internal suspend fun findChat(session: CardSession, inUse: String, holds: suspend (profile: String, id: String) -> Boolean): ChatRef? =
    listOf(session.by, inUse, "default").filter { it.isNotEmpty() }.distinct().firstOrNull { profile ->
        try { holds(profile, session.id) } catch (_: HermesException) { false }
    }?.let { ChatRef(it, session.id) }

/**
 * The message "Ask Hermes" puts in the message field: [words], then what the assistant needs to find the work.
 * The number of an issue stands there twice, the second time in the command that looks it up: so Focus never takes the message for an answer to it.
 */
internal fun Matter.askText(words: String): String {
    val where = issues.map { listOf("Multica", it.code, it.url, "(multica issue get ${it.code})").filter(String::isNotEmpty).joinToString(" ") } +
        listOfNotNull(card?.let { "Kanban ${it.id} (hermes kanban --board ${it.board} show ${it.id})" })
    return "$words\n\n${(listOf(title) + where).joinToString("\n")}\n"
}

private const val ASK_ROWS = 15
private const val ASK_DONE = 86_400L

/** A number in passing, with a hyphen that Focus does not read as an issue's. */
private fun mention(text: String) = text.replace(PASSING, "$1\u2011")
private val PASSING = Regex("([A-Za-z])-(?=\\d)")

/** @param more takes the number of matters that were left out */
internal class SumWords(val ask: String, val states: Map<MatterState, String>, val more: (Int) -> String)

/**
 * The message "Sum up" puts in the message field: the request, then what is stuck, under way and finished in the last day.
 * As in [askText], every issue on a row stands there twice.
 * Together with [mention] that keeps Focus from taking the message for an answer.
 */
internal fun askAllText(matters: List<Matter>, words: SumWords, now: Long, line: (RecentStep) -> String): String {
    val parts = MatterState.entries.mapNotNull { state ->
        val rows = matters.filter { it.state == state && (state != MatterState.Done || it.at > now - ASK_DONE) }
        if (rows.isEmpty()) return@mapNotNull null
        val list = rows.take(ASK_ROWS).map { matter ->
            val issues = matter.issues.filter { it.code.isNotEmpty() }.map { "${it.code} (multica issue get ${it.code})" }
            val where = issues.ifEmpty { listOfNotNull(matter.card?.let { "${it.id} (hermes kanban --board ${it.board} show ${it.id})" }) }
            val said = mention(line(matter.line))
            val short = if (said.codePointCount(0, said.length) > 120) said.substring(0, said.offsetByCodePoints(0, 119)) + "…" else said
            "- " + (listOf(mention(matter.title)) + where + short).filter(String::isNotEmpty).joinToString(" · ")
        } + listOfNotNull((rows.size - ASK_ROWS).takeIf { it > 0 }?.let { "- " + words.more(it) })
        "${words.states.getValue(state)} (${rows.size})\n${list.joinToString("\n")}"
    }
    return (listOf(words.ask) + parts).joinToString("\n\n") + "\n"
}

// ---- What changed since the last visit -----------------------------------------------------------

/** Away for longer than this, the next look is a new visit. */
private const val AWAY = 5 * 60L

@Serializable
internal data class SeenMark(val state: MatterState, val at: Long)

/** What the reader saw: [last] by now, [base] when the visit before this one ended. */
@Serializable
internal data class Seen(val at: Long, val base: Map<String, SeenMark>, val last: Map<String, SeenMark>) {
    fun isNews(matter: Matter): Boolean = base[matter.key].let { it == null || it.state != matter.state || matter.at > it.at }
    fun write(): String = Json.encodeToString(serializer(), this)

    companion object {
        fun read(text: String?): Seen? = try {
            text?.let { Json.decodeFromString(serializer(), it) }
        } catch (_: IllegalArgumentException) {
            null
        }
    }
}

/** Notes that the reader looks at [next] now. The first look of all has nothing to compare with. */
internal fun look(seen: Seen?, next: RecentSnapshot, now: Long): Seen? {
    // What could not be read this time is not gone, and must not come back as news.
    if (next.partial && seen == null) return null
    val kept = if (next.partial) seen?.last.orEmpty() else emptyMap()
    val last = kept + next.matters.associate { it.key to SeenMark(it.state, maxOf(it.at, kept[it.key]?.at ?: 0)) }
    return Seen(now, base = if (seen == null) last else if (now - seen.at > AWAY) seen.last else seen.base, last = last)
}
