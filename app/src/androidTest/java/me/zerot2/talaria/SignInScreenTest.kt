package me.zerot2.talaria

import android.content.Intent
import android.graphics.Rect
import android.os.Bundle
import android.os.ParcelFileDescriptor
import android.view.accessibility.AccessibilityNodeInfo
import androidx.activity.compose.setContent
import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.mutableStateOf
import androidx.test.platform.app.InstrumentationRegistry
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import me.zerot2.talaria.ui.signin.SignInContent
import me.zerot2.talaria.ui.signin.SignInFooter
import me.zerot2.talaria.ui.theme.TalariaTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The sign-in form's other ways in, its footer menu and the wait for the browser, rendered without a view model. */
class SignInScreenTest {
    private val test = InstrumentationRegistry.getInstrumentation()
    private val context = test.targetContext

    private val scans = AtomicInteger()
    private val pastes = AtomicInteger()
    private val browsers = AtomicInteger()
    private val cancels = AtomicInteger()
    private val headerOpens = AtomicInteger()
    private val dashboardOpens = AtomicInteger()
    private val adds = AtomicInteger()
    private val backs = AtomicInteger()
    private val address = mutableStateOf("")

    /** What changes between the cases: which callbacks exist, and whether the browser is being waited for. */
    private data class Setup(
        val newDashboard: Boolean = true,
        val inBrowser: Boolean = false,
        val note: String? = null,
        val missed: String? = null,
        val headerCount: Int = 0,
        val headers: Boolean = true,
        val dashboards: Boolean = true,
    )

    private val setup = mutableStateOf(Setup())

    @Composable
    private fun Form(setup: Setup, address: MutableState<String>) {
        SignInContent(
            address = address.value,
            onAddressChange = { address.value = it },
            username = "",
            onUsernameChange = {},
            password = "",
            onPasswordChange = {},
            // As the view model has it: busy for as long as the browser is waited for.
            busy = setup.inBrowser,
            canSubmit = false,
            onSubmit = {},
            inBrowser = setup.inBrowser,
            onSubmitInBrowser = { browsers.incrementAndGet() },
            onCancelBrowser = { cancels.incrementAndGet() },
            message = null,
            notice = null,
            onBack = if (!setup.newDashboard) ({ backs.incrementAndGet() }) else null,
            onAddDashboard = if (!setup.newDashboard) ({ adds.incrementAndGet() }) else null,
            onScan = if (setup.newDashboard) ({ scans.incrementAndGet() }) else null,
            onPaste = if (setup.newDashboard) ({ pastes.incrementAndGet() }) else null,
            missed = setup.missed,
            note = setup.note,
            footer = {
                SignInFooter(
                    headerCount = setup.headerCount,
                    onGuide = if (setup.newDashboard) ({}) else null,
                    onHeaders = if (setup.headers) ({ headerOpens.incrementAndGet() }) else null,
                    onDashboards = if (setup.dashboards) ({ dashboardOpens.incrementAndGet() }) else null,
                )
            },
        )
    }

    private fun show(first: Setup, steps: suspend () -> Unit) {
        setup.value = first
        val activity = test.startActivitySync(
            Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        ) as MainActivity
        try {
            test.runOnMainSync { activity.setContent { TalariaTheme { Form(setup.value, address) } } }
            runBlocking { withTimeout(20_000) { steps() } }
        } finally {
            test.runOnMainSync { activity.finish() }
        }
    }

    @Test
    fun theOtherWaysInShowTheirNamesAndAnswerATap() = show(Setup()) {
        val scan = context.getString(R.string.connect_scan)
        val paste = context.getString(R.string.connect_paste)
        val browser = context.getString(R.string.signin_browser)
        awaitLabel(context.getString(R.string.signin_or))
        tap(scan)
        tap(paste)
        typeAddress("http://127.0.0.1:9140")
        tap(browser)
        awaitCount(scans, 1)
        awaitCount(pastes, 1)
        awaitCount(browsers, 1)
    }

    @Test
    fun theBrowserWayInAsksForAnAddressBeforeOpeningAnything() = show(Setup()) {
        val browser = context.getString(R.string.signin_browser)
        val needsAddress = context.getString(R.string.signin_browser_needs_address)
        // Never greyed out: pressed without an address, it says where one goes.
        assertTrue("browser button with a blank address", button(awaitLabel(browser)).isEnabled)
        assertNull(find(needsAddress))
        tap(browser)
        awaitLabel(needsAddress)
        assertEquals(0, browsers.get())
        awaitTrue("address field focused") { find(test.uiAutomation.rootInActiveWindow) { it.isEditable }?.isFocused == true }
        // Typing clears the hint; with an address the browser opens.
        typeAddress("http://127.0.0.1:9140")
        awaitTrue("hint gone") { find(needsAddress) == null }
        tap(browser)
        awaitCount(browsers, 1)
    }

    @Test
    fun aPasteOrScanThatFoundNothingSaysSo() = show(Setup()) {
        val missed = context.getString(R.string.connect_paste_nothing)
        awaitLabel(context.getString(R.string.signin_browser))
        assertNull(find(missed))
        test.runOnMainSync { setup.value = Setup(missed = missed) }
        test.waitForIdleSync()
        awaitLabel(missed)
        // Wait for the browser UI before checking that the previous UI has gone.
        test.runOnMainSync { setup.value = Setup(missed = missed, inBrowser = true) }
        test.waitForIdleSync()
        awaitLabel(context.getString(R.string.sign_in_browser_waiting))
        assertNull(find(missed))
    }

    @Test
    fun savedSignInAllowsEditingAndOffersBackAndAdd() {
        address.value = "https://old.example"
        show(Setup(newDashboard = false)) {
            typeAddress("https://new.example")
            tap(context.getString(R.string.dashboards_add), scrollForm = false)
            awaitCount(adds, 1)
            tap(context.getString(R.string.action_back), scrollForm = false)
            awaitCount(backs, 1)
        }
    }

    @Test
    fun signingInAgainToASavedDashboardOffersOnlyTheBrowser() = show(Setup(newDashboard = false, headers = false, dashboards = false)) {
        awaitLabel(context.getString(R.string.signin_browser))
        assertNull(find(context.getString(R.string.connect_scan)))
        assertNull(find(context.getString(R.string.connect_paste)))
        // No guide, no headers and nowhere else to go: the footer is empty.
        assertNull(find(context.getString(R.string.guide_open)))
        assertNull(find(context.getString(R.string.signin_advanced)))
    }

    @Test
    fun advancedListsTheHeadersWithTheirCountAndTheSavedDashboards() = show(Setup(headerCount = 2)) {
        val advanced = context.getString(R.string.signin_advanced)
        val headers = context.getString(R.string.headers_count, 2)
        val saved = context.getString(R.string.dashboards_saved)
        awaitLabel(context.getString(R.string.guide_open))
        assertNull("menu items stay hidden until Advanced is opened", find(saved))
        tap(advanced)
        awaitLabel(saved, scrollForm = false)
        tap(headers, scrollForm = false)
        awaitCount(headerOpens, 1)
        // Choosing closes the menu.
        awaitTrue("menu closed") { find(saved) == null }
        tap(advanced)
        tap(saved, scrollForm = false)
        awaitCount(dashboardOpens, 1)

        // No headers typed yet: the item has no count.
        test.runOnMainSync { setup.value = Setup(headerCount = 0) }
        tap(advanced)
        awaitLabel(context.getString(R.string.headers_title), scrollForm = false)
        assertNull(find(headers))
    }

    @Test
    fun advancedLeavesOutWhatIsNotOffered() = show(Setup(headers = false)) {
        val advanced = context.getString(R.string.signin_advanced)
        tap(advanced)
        awaitLabel(context.getString(R.string.dashboards_saved), scrollForm = false)
        assertNull(find(context.getString(R.string.headers_title)))
        dismissMenu()

        test.runOnMainSync { setup.value = Setup(dashboards = false) }
        tap(advanced)
        awaitLabel(context.getString(R.string.headers_title), scrollForm = false)
        assertNull(find(context.getString(R.string.dashboards_saved)))
        dismissMenu()

        test.runOnMainSync { setup.value = Setup(headers = false, dashboards = false) }
        awaitTrue("Advanced gone") { find(advanced) == null }
        assertNotNull(find(context.getString(R.string.guide_open)))
    }

    @Test
    fun theHeadersNoteIsShownWhenGiven() = show(Setup()) {
        val note = context.getString(R.string.headers_browser_note)
        awaitLabel(context.getString(R.string.signin_browser))
        assertNull(find(note))
        test.runOnMainSync { setup.value = Setup(note = note) }
        awaitLabel(note)
    }

    @Test
    fun waitingForTheBrowserOffersCancelInsteadOfTheOtherWaysIn() = show(Setup(inBrowser = true)) {
        awaitLabel(context.getString(R.string.sign_in_browser_waiting))
        assertNull(find(context.getString(R.string.signin_or)))
        assertNull(find(context.getString(R.string.signin_browser)))
        assertNull(find(context.getString(R.string.connect_scan)))
        assertNull(find(context.getString(R.string.connect_paste)))
        tap(context.getString(R.string.action_cancel))
        awaitCount(cancels, 1)

        // The wait over, the other ways in come back.
        test.runOnMainSync { setup.value = Setup() }
        test.waitForIdleSync()
        awaitLabel(context.getString(R.string.signin_browser))
        assertNull(find(context.getString(R.string.sign_in_browser_waiting)))
        assertNull(find(context.getString(R.string.action_cancel)))
    }

    private fun find(label: String): AccessibilityNodeInfo? = find(test.uiAutomation.rootInActiveWindow) {
        it.text?.toString() == label || it.contentDescription?.toString() == label
    }

    private fun find(node: AccessibilityNodeInfo?, matches: (AccessibilityNodeInfo) -> Boolean): AccessibilityNodeInfo? {
        if (node == null) return null
        if (matches(node)) return node
        return (0 until node.childCount).firstNotNullOfOrNull { find(node.getChild(it), matches) }
    }

    private fun button(node: AccessibilityNodeInfo): AccessibilityNodeInfo =
        checkNotNull(generateSequence(node) { it.parent }.firstOrNull { it.isClickable }) { "no button around ${node.text}" }

    /**
     * Waits for [label], scrolling the form when it is not there: on a small screen the note and
     * the footer start below the fold, and older Android leaves what is off screen out of the tree.
     */
    private suspend fun awaitLabel(label: String, scrollForm: Boolean = true): AccessibilityNodeInfo {
        var forward = true
        val deadline = System.nanoTime() + 8_000_000_000
        while (true) {
            val root = test.uiAutomation.rootInActiveWindow
            val target = find(root) { it.text?.toString() == label || it.contentDescription?.toString() == label }
            if (target?.isVisibleToUser == true) return target
            check(System.nanoTime() < deadline) {
                "Timed out waiting for the sign-in label '$label' (window ${root?.windowId}, label in tree: ${target != null})"
            }
            // While a menu opens, the form can still be the active window. A swipe then dismisses the menu.
            val scrollable = if (scrollForm) find(root) { it.isVisibleToUser && it.isScrollable } else null
            if (scrollable != null) {
                val actions = scrollable.actionList.map { it.id }
                val supported = if (forward) AccessibilityNodeInfo.ACTION_SCROLL_FORWARD else AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD
                if (supported !in actions) forward = !forward
                // Rapid accessibility scroll actions can be accepted without advancing the form.
                val bounds = Rect().also(scrollable::getBoundsInScreen)
                val x = bounds.centerX()
                val top = bounds.top + bounds.height() / 4
                val bottom = bounds.bottom - bounds.height() / 4
                val from = if (forward) bottom else top
                val to = if (forward) top else bottom
                val swipe = test.uiAutomation.executeShellCommand("input swipe $x $from $x $to 250")
                ParcelFileDescriptor.AutoCloseInputStream(swipe).use { it.readBytes() }
            }
            delay(100)
        }
    }

    private suspend fun awaitTrue(what: String, condition: suspend () -> Boolean) {
        val deadline = System.nanoTime() + 8_000_000_000
        while (!condition()) {
            check(System.nanoTime() < deadline) { "Timed out waiting until $what" }
            delay(50)
        }
    }

    private suspend fun awaitCount(counter: AtomicInteger, expected: Int) {
        val name = mapOf(scans to "scan", pastes to "paste", browsers to "browser", cancels to "cancel", headerOpens to "headers", dashboardOpens to "dashboards")[counter]
        awaitTrue("$name count reaches $expected (address \"${address.value}\")") { counter.get() >= expected }
        test.waitForIdleSync()
        assertEquals(expected, counter.get())
    }

    /** Taps the enabled button carrying [label]; an update can enable it a moment after it appears. */
    private suspend fun tap(label: String, scrollForm: Boolean = true) {
        while (true) {
            val target = button(awaitLabel(label, scrollForm))
            if (target.isEnabled && target.performAction(AccessibilityNodeInfo.ACTION_CLICK)) return
            // Pushed out of sight, by the keyboard for one, a button does not take a click: bring it back first.
            target.performAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SHOW_ON_SCREEN.id)
            delay(50)
        }
    }

    /** Types into the address field, the first field of the form, as the keyboard would. */
    private suspend fun typeAddress(text: String) {
        val arguments = Bundle().apply { putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text) }
        awaitTrue("address field accepts text") {
            // Opening the keyboard can replace the accessibility node between finding it and typing.
            val field = find(test.uiAutomation.rootInActiveWindow) { it.isEditable }
            field?.takeIf { it.isEnabled && it.isVisibleToUser }
                ?.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, arguments) == true
        }
        awaitTrue("address is \"$text\"") { address.value == text }
        // The buttons read the address when drawn: wait until the field shows it before anything is tapped.
        if (text.isNotEmpty()) {
            awaitTrue("field shows \"$text\"") {
                find(test.uiAutomation.rootInActiveWindow) { it.isEditable }?.text?.toString() == text
            }
        }
        test.waitForIdleSync()
    }

    private suspend fun dismissMenu() {
        test.uiAutomation.performGlobalAction(android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_BACK)
        awaitLabel(context.getString(R.string.signin_advanced))
        awaitTrue("menu closed") { find(context.getString(R.string.dashboards_saved)) == null && find(context.getString(R.string.headers_title)) == null }
    }
}
