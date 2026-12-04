package me.zerot2.talaria

import android.content.Intent
import android.os.SystemClock
import android.view.accessibility.AccessibilityNodeInfo
import androidx.activity.compose.setContent
import androidx.compose.runtime.mutableStateOf
import androidx.test.platform.app.InstrumentationRegistry
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import me.zerot2.talaria.chat.SessionRow
import me.zerot2.talaria.ui.chats.ChatListActions
import me.zerot2.talaria.ui.chats.ChatListContent
import me.zerot2.talaria.ui.chats.ChatListState
import me.zerot2.talaria.ui.chats.ChatProject
import me.zerot2.talaria.ui.chats.ProjectAction
import me.zerot2.talaria.ui.chats.ProjectFilter
import me.zerot2.talaria.ui.components.BotChoices
import me.zerot2.talaria.ui.theme.TalariaTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The project chips over the chat list: placeholders until the projects are read, the default project first,
 * choosing one filters the list in place, and the menu edits it. The portrait at the top right switches the bot.
 */
class ProjectChipsTest {
    private val test = InstrumentationRegistry.getInstrumentation()
    private val context = test.targetContext

    private val made = ChatProject("p1", "Talaria", path = "/work/talaria", sessionCount = 1)
    private val found = ChatProject("auto:/work/blog", "blog", path = "/work/blog", isAuto = true, sessionCount = 1)
    private val none = ChatProject("__no_project__", "Home", isNoProject = true, sessionCount = 1)

    @Test fun choosingAProjectShowsItsChatsAndTheMenuEditsIt() {
        val activity = test.startActivitySync(Intent(context, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as MainActivity
        val now = System.currentTimeMillis() / 1000.0
        val inProject = SessionRow("in", title = "Project chat", lastActive = now)
        val elsewhere = SessionRow("out", title = "Other chat", lastActive = now - 10)
        val chosen = mutableStateOf<ChatProject?>(null)
        val loaded = mutableStateOf(false)
        val asked = AtomicReference<Pair<ProjectAction, String>?>(null)
        val newProject = AtomicReference(false)
        val started = AtomicInteger()
        val switched = AtomicReference<String?>(null)
        try {
            test.runOnMainSync { activity.setContent {
                TalariaTheme {
                    ChatListContent(
                        state = ChatListState(chats = listOf(inProject, elsewhere), loaded = true),
                        actions = ChatListActions(onNewChat = { started.incrementAndGet() }),
                        projects = ProjectFilter(
                            chips = if (loaded.value) listOf(made, found, none) else emptyList(),
                            defaultId = made.id,
                            selected = chosen.value,
                            chats = chosen.value?.let { listOf(inProject) },
                            onSelect = { id -> chosen.value = listOf(made, found, none).firstOrNull { it.id == id } },
                            onNew = { newProject.set(true) },
                            onAction = { action, project -> asked.set(action to project.id) },
                            loaded = loaded.value,
                        ),
                        bots = BotChoices("alice", listOf("alice", "bob"), mapOf("alice" to "Alice", "bob" to "Bob")) { switched.set(it) },
                        onOpenChat = {},
                    )
                }
            } }
            val all = context.getString(R.string.project_all)
            await("Placeholders while the projects are read") { find(all) != null && find(context.getString(R.string.projects_loading)) != null }
            test.runOnMainSync { loaded.value = true }
            await("Every chat once they are") { find("Talaria") != null && find("Project chat") != null && find("Other chat") != null }
            assertTrue("No placeholders left", find(context.getString(R.string.projects_loading)) == null)
            assertTrue("The default project is marked", find(context.getString(R.string.project_default)) != null)
            // The last chips can be scrolled out of sight on a narrow screen: the row scrolls to them.
            var row = find("blog")
            while (row != null && !row.isScrollable) row = row.parent
            row?.performAction(AccessibilityNodeInfo.ACTION_SCROLL_FORWARD)
            await("The chats in no project have a chip of their own") { find(context.getString(R.string.project_unassigned)) != null }
            row?.performAction(AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD)
            await("Back at the first chips") { find("Talaria") != null }

            click(context.getString(R.string.chat_new))
            await("New chat started") { started.get() == 1 }

            // The portrait at the top right names the bot in use and switches to another.
            click(context.getString(R.string.bot_switch, "Alice"))
            click("Bob")
            await("Switched") { switched.get() == "bob" }

            click("Talaria")
            await("Only the project's chats") { find("Project chat") != null && find("Other chat") == null }

            // The menu at the top right edits the chosen project.
            click(context.getString(R.string.action_more))
            await("Default can be cleared") { find(context.getString(R.string.project_default_unset)) != null }
            assertTrue(find(context.getString(R.string.project_archive_action)) != null)
            click(context.getString(R.string.project_edit))
            await("Edit asked") { asked.get() == ProjectAction.Edit to "p1" }

            // A project Hermes found can only be made the default.
            click("blog")
            click(context.getString(R.string.action_more))
            await("Default offered") { find(context.getString(R.string.project_default_set)) != null }
            assertTrue("A found project cannot be edited", find(context.getString(R.string.project_edit)) == null)
            assertTrue("A found project cannot be archived", find(context.getString(R.string.project_archive_action)) == null)
            click(context.getString(R.string.project_default_set))
            await("Default asked") { asked.get() == ProjectAction.SetDefault to "auto:/work/blog" }

            click(all)
            await("Every chat again") { find("Other chat") != null }
            // The + after the chips can be scrolled out of sight; the menu always has the entry.
            click(context.getString(R.string.action_more))
            click(context.getString(R.string.project_new))
            await("New project asked") { newProject.get() }
            assertEquals(null, chosen.value)
        } finally { test.runOnMainSync { activity.finish() } }
    }

    private fun clickable(label: String): AccessibilityNodeInfo? {
        var target = find(label)
        while (target != null && !target.isClickable) target = target.parent
        return target
    }

    private fun click(label: String) {
        await(label) { find(label) != null }
        assertTrue(label, clickable(label)?.performAction(AccessibilityNodeInfo.ACTION_CLICK) == true)
    }

    private fun find(text: String): AccessibilityNodeInfo? =
        findNode(test.uiAutomation.rootInActiveWindow, text)

    private fun findNode(node: AccessibilityNodeInfo?, text: String): AccessibilityNodeInfo? {
        if (node == null) return null
        val matches = listOf(node.text, node.contentDescription).any { value ->
            value?.lineSequence()?.any { it == text } == true
        }
        if (node.isVisibleToUser && matches) return node
        return (0 until node.childCount).firstNotNullOfOrNull { findNode(node.getChild(it), text) }
    }

    private fun await(label: String, condition: () -> Boolean) {
        val until = SystemClock.uptimeMillis() + 8000
        while (SystemClock.uptimeMillis() < until) {
            test.waitForIdleSync()
            if (condition()) return
            SystemClock.sleep(30)
        }
        throw AssertionError(label)
    }
}
