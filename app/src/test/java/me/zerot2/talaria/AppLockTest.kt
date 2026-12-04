package me.zerot2.talaria

import me.zerot2.talaria.security.AppLock
import me.zerot2.talaria.security.notificationWords
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AppLockTest {
    private var on = true
    private var after = 60
    private var clock = 1_000_000L
    private fun lock() = AppLock({ on }, { after }, { clock })

    /** Leaves the app for [seconds] and comes back. */
    private fun AppLock.away(seconds: Long) {
        onBackground()
        clock += seconds * 1000
        onForeground()
    }

    @Test
    fun aColdStartIsLockedWhenTheLockIsOn() {
        assertTrue(lock().locked.value)
        on = false
        assertFalse(lock().locked.value)
    }

    @Test
    fun itLocksOnlyAfterBeingAwayLongEnough() {
        val lock = lock().apply { unlocked() }
        lock.away(59)
        assertFalse(lock.locked.value)
        lock.away(60)
        assertTrue(lock.locked.value)
        // Every choice, just under and just at its time.
        for (seconds in listOf(60, 300, 900)) {
            after = seconds
            val each = lock().apply { unlocked() }
            each.away(seconds - 1L)
            assertFalse("$seconds", each.locked.value)
            each.away(seconds.toLong())
            assertTrue("$seconds", each.locked.value)
        }
    }

    @Test
    fun atOnceMeansEveryTimeTheAppIsLeft() {
        after = 0
        val lock = lock().apply { unlocked() }
        lock.away(0)
        assertTrue(lock.locked.value)
    }

    @Test
    fun whatTheAppItselfOpenedDoesNotLockItBehindItself() {
        after = 0
        val lock = lock().apply { unlocked() }
        // A photo picker, the scanner, the sign-in page.
        lock.expectReturn()
        lock.away(40)
        assertFalse(lock.locked.value)
        // Said once, it counts once.
        lock.away(1)
        assertTrue(lock.locked.value)
    }

    @Test
    fun aPickerThatKeptTheAppVisibleDoesNotExemptTheNextAbsence() {
        after = 0
        val lock = lock().apply { unlocked() }
        lock.expectReturn()
        lock.finishExpectedReturn()
        lock.away(1)
        assertTrue(lock.locked.value)
    }

    @Test
    fun withATimeSetTheTimeDecidesWhateverWasOpened() {
        val lock = lock().apply { unlocked() }
        lock.expectReturn()
        lock.away(61)
        assertTrue(lock.locked.value)
    }

    @Test
    fun aRotationIsNotLeavingTheApp() {
        after = 0
        val lock = lock().apply { unlocked() }
        // The screen that turns is not reported as gone: nothing happens in between.
        lock.onForeground()
        assertFalse(lock.locked.value)
    }

    @Test
    fun itStaysLockedUntilTheUserUnlocksHoweverOftenTheAppComesAndGoes() {
        val lock = lock()
        // The system's own prompt can take the screen away for a moment.
        lock.away(0)
        lock.away(1000)
        assertTrue(lock.locked.value)
        lock.unlocked()
        assertFalse(lock.locked.value)
        // The time away before unlocking does not count against the next return.
        lock.away(1)
        assertFalse(lock.locked.value)
    }

    @Test
    fun switchedOffItNeverLocksAndSwitchingItOffOpensIt() {
        on = false
        val lock = lock()
        lock.away(100_000)
        assertFalse(lock.locked.value)
        on = true
        lock.settingChanged()
        // Turned on from an open screen: that screen stays open.
        assertFalse(lock.locked.value)
        lock.away(61)
        assertTrue(lock.locked.value)
        on = false
        lock.settingChanged()
        assertFalse(lock.locked.value)
    }

    @Test
    fun aHiddenNotificationNamesTheDashboardAndNothingOfTheChat() {
        assertEquals("Home" to "New reply", notificationWords(hide = true, title = "Tax return 2026", text = "You owe…", dashboardName = "Home", generic = "New reply"))
        assertEquals("Tax return 2026" to "You owe…", notificationWords(hide = false, title = "Tax return 2026", text = "You owe…", dashboardName = "Home", generic = "New reply"))
    }
}
