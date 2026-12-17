package me.zerot2.talaria

import android.accessibilityservice.AccessibilityServiceInfo
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Rect
import android.os.Build
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import android.view.accessibility.AccessibilityNodeInfo
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect as ComposeRect
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.test.platform.app.InstrumentationRegistry
import java.util.concurrent.atomic.AtomicReference
import me.zerot2.talaria.chat.OutgoingImage
import me.zerot2.talaria.ui.PickedImage
import me.zerot2.talaria.ui.transcript.WaitingBubble
import me.zerot2.talaria.ui.transcript.WaitingMessage
import me.zerot2.talaria.chat.SessionRow
import me.zerot2.talaria.ui.LocalOpenPicture
import me.zerot2.talaria.ui.chats.ChatListActions
import me.zerot2.talaria.ui.chats.ChatListContent
import me.zerot2.talaria.ui.chats.ChatListState
import me.zerot2.talaria.ui.transcript.MessagePhotos
import me.zerot2.talaria.ui.theme.AppAppearance
import me.zerot2.talaria.ui.theme.AppPalette
import me.zerot2.talaria.ui.theme.TalariaTheme
import me.zerot2.talaria.ui.theme.resolvedColors
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AppearanceParityTest {
    private val test = InstrumentationRegistry.getInstrumentation()
    private val context = test.targetContext

    @Test fun everyInboxSortsChatsIntoTheSameSections() {
        val activity = test.startActivitySync(Intent(context, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as MainActivity
        val appearance = mutableStateOf(AppAppearance.Classic)
        val state = mutableStateOf(ChatListState())
        val opened = AtomicReference("")
        val pinned = context.getString(R.string.shelf_pinned)
        val today = context.getString(R.string.chats_today)
        val earlier = context.getString(R.string.chats_earlier)
        val headings = listOf(pinned, today, earlier)
        try {
            test.runOnMainSync { activity.setContent {
                TalariaTheme(appearance = appearance.value) {
                    ChatListContent(state = state.value, actions = ChatListActions(), onOpenChat = { opened.set(it.id) })
                }
            } }
            val now = System.currentTimeMillis() / 1000.0
            for (theme in AppAppearance.entries) {
                // One chat active now and one long ago, so each falls under its own day.
                val recent = SessionRow("recent", title = "${theme.key} recent", lastActive = now)
                val old = SessionRow("old", title = "${theme.key} old", startedAt = 1.0)
                val model = ChatListState(chats = listOf(recent, old), loaded = true)
                test.runOnMainSync { appearance.value = theme; state.value = model }
                await("${theme.key}: no pinned section without a pin") { find(pinned) == null && find(today) != null }
                verifyRow(today, recent, opened)
                verifyRow(earlier, old, opened)
                test.runOnMainSync { state.value = model.copy(chats = listOf(recent, old.copy(pinned = true))) }
                verifyRow(pinned, old, opened)
                await("${theme.key}: a pinned chat leaves Earlier") { find(earlier) == null }
            }
            val normal = state.value
            for (other in listOf(normal.copy(archived = true), normal.copy(platforms = true), normal.copy(chats = emptyList()))) {
                test.runOnMainSync { state.value = other }
                await("A dedicated or empty list has no day sections") { headings.all { find(it) == null } }
            }
        } finally { test.runOnMainSync { activity.finish() } }
    }

    private fun verifyRow(heading: String, chat: SessionRow, opened: AtomicReference<String>) {
        opened.set("")
        await("${chat.title} under $heading") { find(heading) != null && find(chat.title!!) != null }
        var row = find(chat.title!!)
        while (row != null && !row.isClickable) row = row.parent
        assertNotNull(chat.title, row)
        assertTrue(row!!.performAction(AccessibilityNodeInfo.ACTION_CLICK))
        await("Open chat ${chat.title}") { opened.get() == chat.id }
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

    @Test fun wallpaperAccentFollowsEachThemeLightOrDarkSurface() {
        if (Build.VERSION.SDK_INT < 31) {
            assertFalse(AppPalette.Wallpaper in AppPalette.offered)
            return
        }
        for (theme in AppAppearance.entries) for (dark in listOf(false, true)) {
            val system = if (dark) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
            val colors = AppPalette.Wallpaper.resolvedColors(context, theme, dark)
            assertEquals(theme.key, system.primary, colors.primary)
            assertEquals(theme.key, system.onPrimary, colors.onPrimary)
            if (theme != AppAppearance.Classic) {
                assertEquals(theme.key, AppPalette.Default.resolvedColors(context, theme, dark).surface, colors.surface)
            }
        }
    }

    @Test fun photoStackShowsTheCountAndOpensTheSelectedPath() {
        val activity = test.startActivitySync(Intent(context, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as MainActivity
        val theme = mutableStateOf(AppAppearance.Classic)
        val images = listOf("/photos/first.png", "/photos/second.png", "3.png", "4.png", "5.png")
        val paths = mutableStateOf(images.take(2))
        val opened = AtomicReference("")
        val bounds = AtomicReference(ComposeRect.Zero)
        val count = context.resources.getQuantityString(R.plurals.photo_stack_more, 1, 1)
        try {
            test.runOnMainSync { activity.setContent {
                TalariaTheme(appearance = theme.value) {
                    Column(Modifier.safeDrawingPadding()) {
                        CompositionLocalProvider(LocalOpenPicture provides { opened.set(it) }) {
                            Box(Modifier.onGloballyPositioned { bounds.set(it.boundsInWindow()) }) {
                                MessagePhotos(paths.value)
                            }
                        }
                    }
                }
            } }
            for (appearance in listOf(AppAppearance.Classic, AppAppearance.ZeroT2)) {
                opened.set("")
                test.runOnMainSync { theme.value = appearance; paths.value = images.take(2) }
                await("Two photos in ${appearance.key}") { find(context.getString(R.string.photo_stack_open, 2, 2, "second.png")) != null }
                assertTrue(find(count) == null)
                val stack = bounds.get()
                tapAt((stack.left + stack.width * .85).toInt(), (stack.top + stack.height * .45).toInt())
                await("Open second photo") { opened.get() == images[1] }

                for (size in 3..5) {
                    val last = minOf(4, size)
                    test.runOnMainSync { paths.value = images.take(size) }
                    click(context.getString(R.string.photo_stack_open, last, size, "$last.png"))
                    await("Open tile $last of $size") { opened.get() == images[last - 1] }
                    if (size == 5) await("One extra photo") { find(count) != null }
                    else assertTrue(find(count) == null)
                }
                test.runOnMainSync { paths.value = images.take(1) }
                click(context.getString(R.string.photo_stack_open, 1, 1, "first.png"))
                await("Open single photo from its placeholder") { opened.get() == images[0] }
            }
        } finally { test.runOnMainSync { activity.finish() } }
    }

    @Test fun queuedPhotosOpenIndividuallyAndOnlyTheBackdropClosesThePreview() {
        val activity = test.startActivitySync(Intent(context, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as MainActivity
        val picks = listOf("first.jpg", "second.jpg").map {
            PickedImage(OutgoingImage(it, byteArrayOf()), Bitmap.createBitmap(600, 100, Bitmap.Config.ARGB_8888))
        }
        val queued = WaitingMessage("one", "queued", picks)
        val second = context.getString(R.string.photo_stack_open, 2, 2, "second.jpg")
        val automation = test.uiAutomation
        val originalFlags = automation.serviceInfo.flags
        try {
            automation.serviceInfo = automation.serviceInfo.apply {
                flags = originalFlags or AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS
            }
            test.runOnMainSync { activity.setContent {
                TalariaTheme {
                    Box(Modifier.safeDrawingPadding()) {
                        WaitingBubble(queued, onEdit = null, onRemove = { error("Unexpected withdrawal") })
                    }
                }
            } }
            tap(second)
            await("Selected queued image") { find("second.jpg") != null }
            val bounds = Rect().also(requireNotNull(find("second.jpg"))::getBoundsInScreen)
            tapAt(bounds.centerX(), bounds.centerY())
            SystemClock.sleep(500)
            assertNotNull(find("second.jpg"))
            tapAt(bounds.centerX(), bounds.bottom - bounds.height() / 5)
            // On Android 9 the active accessibility window can be null after
            // a dialog closes. Check both the queue and the photo across windows.
            await("Back to queue") {
                val roots = automation.windows.mapNotNull { it.root }.filter { it.packageName == context.packageName }
                roots.any { findNode(it, second) != null } && roots.none { findNode(it, "second.jpg") != null }
            }
        } finally {
            automation.serviceInfo = automation.serviceInfo.apply { flags = originalFlags }
            test.runOnMainSync { activity.finish() }
        }
    }

    private fun click(label: String) {
        await(label) { find(label) != null }
        var target = find(label)
        while (target != null && !target.isClickable) target = target.parent
        assertTrue(label, target?.performAction(AccessibilityNodeInfo.ACTION_CLICK) == true)
    }

    private fun tap(label: String) {
        await(label) { find(label) != null }
        val rect = Rect().also(requireNotNull(find(label))::getBoundsInScreen)
        tapAt(rect.centerX(), rect.centerY())
    }

    private fun tapAt(x: Int, y: Int) {
        val output = test.uiAutomation.executeShellCommand("input tap $x $y")
        ParcelFileDescriptor.AutoCloseInputStream(output).use { it.readBytes() }
    }
}
