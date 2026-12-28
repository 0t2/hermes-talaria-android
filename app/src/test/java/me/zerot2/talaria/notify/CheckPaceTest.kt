package me.zerot2.talaria.notify

import me.zerot2.talaria.auth.DashboardsState
import me.zerot2.talaria.auth.Saved
import me.zerot2.talaria.auth.TokenSet
import me.zerot2.talaria.push.PushFile
import me.zerot2.talaria.push.PushPairing
import me.zerot2.talaria.push.PushProblem
import me.zerot2.talaria.push.PushSetup
import me.zerot2.talaria.push.covers
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CheckPaceTest {
    private val paired = PushSetup(
        enabled = true, device = "phone", endpoint = "https://push.example/phone", checkedAtMillis = 1,
        pairings = mapOf("default" to PushPairing("install", "preview", "https://relay.test", "mark")),
    )

    private fun saved(id: String, signedIn: Boolean = true, notify: Boolean = true) =
        Saved(id = id, notify = notify, tokens = if (signedIn) TOKENS else null)

    private fun ready(vararg records: Saved) = DashboardsState.Ready(emptyList(), records.associateBy { it.id }, null)

    @Test
    fun withoutAChoiceTheChecksRunOnlyWherePushDoesNotBringTheNews() {
        assertEquals(CheckPace.Regular, checkPace(null, pushCovers = false))
        assertEquals(CheckPace.Daily, checkPace(null, pushCovers = true))
    }

    @Test
    fun aChoiceIsKeptWhateverPushDoes() {
        for (covers in listOf(true, false)) {
            assertEquals(CheckPace.Regular, checkPace(true, covers))
            assertEquals(CheckPace.Off, checkPace(false, covers))
        }
    }

    @Test
    fun settingTheSwitchAsTheAppWouldLeavesItToTheAppAgain() {
        assertEquals(true, chosenChecks(enabled = true, pushCovers = true))
        assertNull(chosenChecks(enabled = false, pushCovers = true))
        assertEquals(false, chosenChecks(enabled = false, pushCovers = false))
        assertNull(chosenChecks(enabled = true, pushCovers = false))
    }

    @Test
    fun aPairingCoversOnlyWhenEveryProfileSendsHere() {
        assertTrue(paired.covers())
        assertFalse(paired.copy(enabled = false).covers())
        assertFalse(paired.copy(endpoint = null).covers())
        assertFalse(paired.copy(checkedAtMillis = 0).covers())
        assertFalse(paired.copy(pairings = emptyMap()).covers())
        assertFalse(paired.copy(elsewhere = setOf("alice")).covers())
        assertFalse("some profiles were refused", paired.copy(problem = PushProblem.PairingFailed).covers())
        assertFalse(paired.copy(problem = PushProblem.RelayDown).covers())
        assertFalse(paired.copy(problem = PushProblem.NoDistributor).covers())
    }

    @Test
    fun aHermesThePhoneCannotReachStillPushes() {
        assertTrue(paired.copy(problem = PushProblem.Unreachable).covers())
        assertFalse(paired.copy(problem = PushProblem.Unreachable, pairings = emptyMap()).covers())
    }

    @Test
    fun oneDashboardWithoutPushKeepsTheChecks() {
        val push = PushFile(mapOf("a" to paired))
        assertTrue(pushCovers(ready(saved("a")), push))
        assertFalse(pushCovers(ready(saved("a"), saved("b")), push))
        assertTrue("signed out", pushCovers(ready(saved("a"), saved("b", signedIn = false)), push))
        assertTrue("muted", pushCovers(ready(saved("a"), saved("b", notify = false)), push))
        assertFalse(pushCovers(ready(), push))
    }

    private companion object {
        val TOKENS = TokenSet("access")
    }
}
