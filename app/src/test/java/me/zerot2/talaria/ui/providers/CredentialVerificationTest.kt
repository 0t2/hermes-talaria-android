package me.zerot2.talaria.ui.providers

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CredentialVerificationTest {
    @Test fun onlyTheCurrentSuccessfulChallengeCanSubmitOnce() {
        val verification = CredentialVerification()
        var submissions = 0
        val disposed = verification.begin { submissions++ }
        verification.cancel()
        disposed(true)
        assertFalse(verification.asking)
        val cancelled = verification.begin { submissions++ }
        cancelled(false)
        assertFalse(verification.asking)
        val active = verification.begin { submissions++ }
        cancelled(true)
        assertTrue(verification.asking)
        assertEquals(0, submissions)
        active(true)
        active(true)
        assertFalse(verification.asking)
        assertEquals(1, submissions)
    }
}
