package me.zerot2.talaria

import me.zerot2.talaria.ui.theme.FollowClock
import android.annotation.SuppressLint
import android.content.Intent
import android.os.Bundle
import android.view.KeyEvent
import android.view.KeyboardShortcutGroup
import android.view.KeyboardShortcutInfo
import android.view.Menu
import androidx.fragment.app.FragmentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import me.zerot2.talaria.integration.Incoming
import me.zerot2.talaria.integration.Launch
import androidx.activity.viewModels
import me.zerot2.talaria.integration.Shortcut
import me.zerot2.talaria.integration.shortcutFor
import me.zerot2.talaria.integration.parseLaunch
import me.zerot2.talaria.integration.widget.ChatsWidget
import me.zerot2.talaria.notify.ChatNotifications
import me.zerot2.talaria.ui.TalariaApp
import me.zerot2.talaria.ui.ProtectRecents
import me.zerot2.talaria.ui.theme.TalariaTheme

// A FragmentActivity because the system's unlock prompt (androidx.biometric) needs one to attach to.
open class MainActivity : FragmentActivity() {
    /** What the app was asked to do from outside, until the UI has done it. */
    class Pending : androidx.lifecycle.ViewModel() {
        var requested by mutableStateOf<Launch?>(null)
        var cold by mutableStateOf(false)
    }
    private val pending by viewModels<Pending>()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        // The channels' names are text of the app: made again here, they follow a change of language.
        ChatNotifications.createChannels(this)
        ChatsWidget.publishPreview(this)
        // Android hands a restored activity, and one reopened from Recents, the intent it was first
        // started with again. That request was acted on then; only a fresh start is a request.
        val fromHistory = intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY != 0
        if (savedInstanceState == null && !fromHistory) request(intent, cold = true)
        setContent {
            val preferences = (application as TalariaApplication).container.preferences
            ProtectRecents(preferences.appLock)
            FollowClock(preferences)
            TalariaTheme(palette = preferences.palette, appearance = preferences.shownAppearance, colorMode = preferences.colorMode) {
                TalariaApp(launch = pending.requested, cold = pending.cold, onLaunched = { pending.requested = null },
                    onChooseRunning = { pending.cold = false; pending.requested = it },
                    windowContent = if (this@MainActivity is WindowActivity) {
                        { me.zerot2.talaria.ui.navigation.ChatWindow(this@MainActivity, intent) }
                    } else null)
            }
        }
    }

    // Whatever the app itself opens (a picker, the sign-in page, a share sheet) is not the user leaving it.
    @Suppress("OVERRIDE_DEPRECATION", "DEPRECATION")
    override fun startActivityForResult(intent: Intent, requestCode: Int, options: Bundle?) {
        super.startActivityForResult(intent, requestCode, options)
        if (intent.component?.packageName != packageName) {
            (application as TalariaApplication).container.appLock.expectReturn()
        }
    }

    // A notification that was tapped is gone by now, or goes in a moment: the group's summary follows.
    override fun onResume() {
        super.onResume()
        ChatNotifications.tidy(this)
        window.decorView.postDelayed({ ChatNotifications.tidy(applicationContext) }, 1_500)
    }

    // A notification, a shortcut, a link or a share while the app is open: every one of these is a new request.
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        request(intent)
    }

    /** What a keyboard shortcut does, as the screen now showing decides; false when it means nothing there. */
    var onShortcut: ((Shortcut) -> Boolean)? = null

    /** The key whose press was taken as a shortcut: its release is taken too, so that nothing else acts on half a key. */
    private var shortcutKey = 0

    // Heard here, before any view: a shortcut works with the focus in a text field, on a button, or nowhere.
    // Only the first press counts: a held key does not open ten chats.
    // The library marks its own override of this framework method as internal; overriding Activity's is every app's right.
    @SuppressLint("RestrictedApi")
    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (event.action == KeyEvent.ACTION_DOWN) {
            val shortcut = shortcutFor(event.keyCode, event.isCtrlPressed, event.isShiftPressed, event.isAltPressed)
            if (shortcut != null && event.repeatCount > 0 && shortcutKey == event.keyCode) return true
            if (shortcut != null && event.repeatCount == 0 && onShortcut?.invoke(shortcut) == true) {
                shortcutKey = event.keyCode
                return true
            }
        } else if (event.action == KeyEvent.ACTION_UP && event.keyCode == shortcutKey) {
            shortcutKey = 0
            return true
        }
        return super.dispatchKeyEvent(event)
    }

    // What Android's own list of shortcuts (Meta+/, or Ctrl+/ here) says about this app.
    override fun onProvideKeyboardShortcuts(data: MutableList<KeyboardShortcutGroup>, menu: Menu?, deviceId: Int) {
        super.onProvideKeyboardShortcuts(data, menu, deviceId)
        val ctrl = KeyEvent.META_CTRL_ON
        data += KeyboardShortcutGroup(
            getString(R.string.app_name),
            listOf(
                KeyboardShortcutInfo(getString(R.string.chat_new), KeyEvent.KEYCODE_N, ctrl),
                KeyboardShortcutInfo(getString(R.string.keys_search), KeyEvent.KEYCODE_F, ctrl),
                KeyboardShortcutInfo(getString(R.string.action_send), KeyEvent.KEYCODE_ENTER, ctrl),
                KeyboardShortcutInfo(getString(R.string.action_stop), KeyEvent.KEYCODE_PERIOD, ctrl),
                KeyboardShortcutInfo(getString(R.string.tab_settings), KeyEvent.KEYCODE_COMMA, ctrl),
                KeyboardShortcutInfo(getString(R.string.keys_text_larger), KeyEvent.KEYCODE_EQUALS, ctrl),
                KeyboardShortcutInfo(getString(R.string.keys_text_smaller), KeyEvent.KEYCODE_MINUS, ctrl),
                KeyboardShortcutInfo(getString(R.string.keys_text_reset), KeyEvent.KEYCODE_0, ctrl),
            ),
        )
    }

    private fun request(intent: Intent?, cold: Boolean = false) {
        if (intent == null) return
        val asked = parseLaunch(this, intent) ?: return
        // Words from a link wait where shared content waits: they may be long, and routes are saved in a small space.
        pending.cold = cold
        pending.requested = if (asked is Launch.NewChat && asked.text != null) {
            val inbox = (application as TalariaApplication).container.inbox
            Launch.NewChat(incoming = inbox.put(Incoming(text = asked.text, confirmSend = asked.confirmSend)))
        } else {
            asked
        }
    }
}

/**
 * A second window of the app, for "Open in new window". It is the same activity under another
 * name: Android hands a start of the activity already on top to that one, never making a second,
 * so a second window has to be a different activity. Everything from outside (notifications,
 * links, shortcuts, shares) still goes to [MainActivity].
 */
class WindowActivity : MainActivity()
