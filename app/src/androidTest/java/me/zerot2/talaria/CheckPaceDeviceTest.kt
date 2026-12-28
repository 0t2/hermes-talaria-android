package me.zerot2.talaria

import android.app.job.JobScheduler
import android.content.ContextWrapper
import android.content.SharedPreferences
import androidx.test.platform.app.InstrumentationRegistry
import me.zerot2.talaria.notify.ActivityCheckJob
import me.zerot2.talaria.notify.CheckPace
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Before
import org.junit.Test

/** The background check follows real-time notifications, and the user's choice is kept over that and over a restart. */
class CheckPaceDeviceTest {
    private val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as TalariaApplication
    private val own = object : ContextWrapper(app) {
        override fun getSharedPreferences(file: String, mode: Int): SharedPreferences = super.getSharedPreferences("check-pace-test", mode)
    }

    private fun kept() = own.getSharedPreferences("", 0)
    private fun period() = app.getSystemService(JobScheduler::class.java).getPendingJob(1)?.intervalMillis

    /**
     * Android runs a job it was just given at once, and a check at work puts off the next change
     * until it is done, by the app's own preferences: each step waits for that check.
     */
    private fun change(change: () -> Unit) {
        Thread.sleep(500)
        val until = System.currentTimeMillis() + 40_000
        while (ActivityCheckJob.running && System.currentTimeMillis() < until) Thread.sleep(100)
        assertFalse(ActivityCheckJob.running)
        change()
    }

    @Before
    fun clear() {
        kept().edit().clear().commit()
    }

    @After
    fun restore() {
        kept().edit().clear().commit()
        change { ActivityCheckJob.schedule(app, app.container.preferences.checkPace) }
    }

    @Test
    fun theJobFollowsPushUntilTheUserChooses() {
        val preferences = Preferences(own)
        change { preferences.followPush(app, true) }
        assertEquals(CheckPace.Daily.periodMillis, period())
        assertFalse(preferences.backgroundChecks)
        change { preferences.followPush(app, false) }
        assertEquals(CheckPace.Regular.periodMillis, period())

        change { preferences.followPush(app, true) }
        change { preferences.setBackgroundChecks(app, true) }
        assertEquals(CheckPace.Regular.periodMillis, period())
        assertEquals(CheckPace.Regular, Preferences(own).checkPace)
        change { preferences.setBackgroundChecks(app, false) }
        assertEquals("the app decides again", CheckPace.Daily, Preferences(own).checkPace)

        change { preferences.followPush(app, false) }
        change { preferences.setBackgroundChecks(app, false) }
        assertEquals(null, period())
        assertEquals(CheckPace.Off, Preferences(own).checkPace)
    }

    @Test
    fun onlyOffIsTakenOverFromEarlierVersions() {
        kept().edit().putBoolean("background_checks", true).commit()
        assertEquals(CheckPace.Regular, Preferences(own).checkPace)
        change { Preferences(own).followPush(app, true) }
        assertEquals(CheckPace.Daily, Preferences(own).checkPace)
        kept().edit().clear().putBoolean("background_checks", false).commit()
        assertEquals(CheckPace.Off, Preferences(own).checkPace)
    }
}
