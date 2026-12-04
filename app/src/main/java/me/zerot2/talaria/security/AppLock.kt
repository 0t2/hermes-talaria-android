package me.zerot2.talaria.security

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Decides when the app's screens are behind the phone's fingerprint, face or screen lock.
 *
 * It is a gate in front of the screen, not encryption. Work in the background (following a
 * reply, the periodic check) goes on while locked: it needs the tokens, and the lock does not
 * take them away.
 *
 * Time is counted with a clock that keeps running in sleep and does not follow the wall clock.
 *
 * @param enabled whether the user turned the lock on
 * @param lockAfterSeconds how long the app may be away before it locks; 0 locks at once
 * @param elapsedMillis milliseconds since the device started
 */
class AppLock(
    private val enabled: () -> Boolean,
    private val lockAfterSeconds: () -> Int,
    private val elapsedMillis: () -> Long,
) {
    // A start of the process is always a locked start.
    private val _locked = MutableStateFlow(enabled())
    val locked: StateFlow<Boolean> = _locked.asStateFlow()

    private var leftAt: Long? = null
    private var expected = false

    /** No screen of the app is showing any more. Not called for a rotation. */
    fun onBackground() {
        if (leftAt == null) leftAt = elapsedMillis()
    }

    /** A screen of the app is showing again. */
    fun onForeground() {
        val left = leftAt
        leftAt = null
        val wasExpected = expected
        expected = false
        if (!enabled() || left == null || _locked.value) return
        val limit = lockAfterSeconds() * 1000L
        // "At once" would lock behind every photo picker and browser tab the app itself opened. A set time decides by itself.
        if (limit == 0L && wasExpected) return
        if (elapsedMillis() - left >= limit) _locked.value = true
    }

    /** The app is about to open something it will come back from: a picker, the scanner, the sign-in page. */
    fun expectReturn() {
        expected = true
    }

    /** A picker may finish without stopping the app. Its exception ends when an app screen resumes. */
    fun finishExpectedReturn() {
        if (leftAt == null) expected = false
    }

    /** The user proved who they are. */
    fun unlocked() {
        _locked.value = false
        leftAt = null
    }

    /** The lock was turned on or off in the settings. Turning it on does not lock the screen it was turned on from. */
    fun settingChanged() {
        if (!enabled()) _locked.value = false
    }
}

/** How long the app may be away before it locks, in seconds, as offered in the settings. */
val LOCK_AFTER_CHOICES = listOf(0, 60, 300, 900)

/**
 * What a notification says while the app lock hides its content: the dashboard, and that there
 * is something, never the chat's title or a word of the reply.
 *
 * @return the title and the text to show
 */
fun notificationWords(hide: Boolean, title: String, text: String, dashboardName: String, generic: String): Pair<String, String> =
    if (hide) dashboardName to generic else title to text
