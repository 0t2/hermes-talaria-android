package me.zerot2.talaria.integration

/** What a key combination on a hardware keyboard asks for. */
enum class Shortcut {
    NewChat, Search, Account, Help,

    // These mean something only in a chat.
    Send, Stop, TextLarger, TextSmaller, TextReset;

    /** Whether it acts on the chat on screen, rather than on the app. */
    val inChat: Boolean get() = this >= Send
}

/**
 * The shortcut a key press means, or null. [keyCode] is Android's key code.
 *
 * Every one needs Ctrl, and none takes Alt: Alt with a letter types a character on many layouts.
 * Shift is allowed only where the plain key cannot be typed without it on some keyboards
 * (`+` and `?`). Plain Enter stays a new line, and Esc stays Back.
 */
fun shortcutFor(keyCode: Int, ctrl: Boolean, shift: Boolean, alt: Boolean = false): Shortcut? {
    if (!ctrl || alt) return null
    return when (keyCode) {
        KEY_N -> Shortcut.NewChat.takeUnless { shift }
        KEY_F -> Shortcut.Search.takeUnless { shift }
        KEY_COMMA -> Shortcut.Account.takeUnless { shift }
        KEY_SLASH -> Shortcut.Help
        KEY_ENTER, KEY_NUMPAD_ENTER -> Shortcut.Send.takeUnless { shift }
        KEY_PERIOD -> Shortcut.Stop.takeUnless { shift }
        KEY_EQUALS, KEY_PLUS, KEY_NUMPAD_ADD -> Shortcut.TextLarger
        KEY_MINUS, KEY_NUMPAD_SUBTRACT -> Shortcut.TextSmaller.takeUnless { shift }
        KEY_0, KEY_NUMPAD_0 -> Shortcut.TextReset.takeUnless { shift }
        else -> null
    }
}

// android.view.KeyEvent's codes, written out so that the mapping has no Android class in it.
const val KEY_0 = 7
const val KEY_F = 34
const val KEY_N = 42
const val KEY_COMMA = 55
const val KEY_PERIOD = 56
const val KEY_ENTER = 66
const val KEY_MINUS = 69
const val KEY_EQUALS = 70
const val KEY_SLASH = 76
const val KEY_PLUS = 81
const val KEY_NUMPAD_0 = 144
const val KEY_NUMPAD_SUBTRACT = 156
const val KEY_NUMPAD_ADD = 157
const val KEY_NUMPAD_ENTER = 160
