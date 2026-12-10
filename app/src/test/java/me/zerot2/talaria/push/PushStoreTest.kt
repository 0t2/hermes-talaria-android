package me.zerot2.talaria.push

import java.io.File
import java.nio.file.Files
import me.zerot2.talaria.auth.Sealer
import me.zerot2.talaria.auth.SealerUnavailable
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PushStoreTest {
    private val folder: File = Files.createTempDirectory("push").toFile()
    private val file = File(folder, "push.bin")

    /** The Keystore does not answer, as some devices have it for a moment after a start. */
    private var busy = false
    private val sealer = object : Sealer {
        override fun seal(plain: ByteArray): ByteArray = plain.reversedArray()

        override fun open(sealed: ByteArray): ByteArray {
            if (busy) throw SealerUnavailable(IllegalStateException("The Keystore did not answer"))
            return sealed.reversedArray()
        }
    }

    private val kept = PushFile(mapOf("d1" to PushSetup(enabled = true, device = "phone", endpoint = "https://push.example/up1")))

    @After
    fun close() {
        folder.deleteRecursively()
    }

    @Test
    fun recentPairingIsReusedOnlyForTheSameEndpointAndCurrentProfiles() {
        val now = 200_000_000L
        val setup = PushSetup(pairings = mapOf("default" to PushPairing("install", "preview", "https://relay.test", "mark")),
            checkedAtMillis = now - 60_000)
        assertTrue(setup.pairingsAreCurrent("mark", now, setOf("default")))
        assertFalse(setup.pairingsAreCurrent("new-mark", now, setOf("default")))
        assertFalse(setup.pairingsAreCurrent("mark", now, setOf("default", "alice")))
        assertFalse(setup.pairingsAreCurrent("mark", now + 86_400_000L))
        assertFalse(setup.copy(checkedAtMillis = 0).pairingsAreCurrent("mark", now))
        assertFalse(setup.copy(problem = PushProblem.PairingFailed).pairingsAreCurrent("mark", now))
    }

    @Test
    fun whatIsWrittenIsReadBackAndNothingKeptIsEmpty() {
        val store = PushStore(file, sealer)
        assertEquals(PushFile(), store.read())
        assertTrue(store.write(kept))
        assertEquals(kept, PushStore(file, sealer).read())
    }

    @Test
    fun aFileTheKeystoreWouldNotOpenIsNotWrittenOverUntilItHasBeenRead() {
        assertTrue(PushStore(file, sealer).write(kept))
        val sealed = file.readBytes()

        busy = true
        val store = PushStore(file, sealer)
        assertNull(store.read())
        assertTrue(store.unread)
        // What this start holds is nothing: written, it would turn the feature off for good.
        assertFalse(store.write(PushFile(mapOf("d2" to PushSetup(enabled = true)))))
        assertTrue(sealed.contentEquals(file.readBytes()))

        // Read once the Keystore answers, the file joins what was set meanwhile, which has the last word.
        busy = false
        val late = store.read()!!
        assertFalse(store.unread)
        val all = readLate(late, PushFile(mapOf("d1" to kept.dashboards.getValue("d1").copy(problem = PushProblem.Unreachable), "d2" to PushSetup(enabled = true))))
        assertEquals(setOf("d1", "d2"), all.dashboards.keys)
        assertEquals(PushProblem.Unreachable, all.dashboards.getValue("d1").problem)
        assertEquals("https://push.example/up1", all.dashboards.getValue("d1").endpoint)
        assertTrue(store.write(all))
        assertEquals(all, PushStore(file, sealer).read())
    }

    @Test
    fun aDamagedFileIsNothingKeptAndCanBeWrittenAgain() {
        file.writeBytes("not what was sealed".toByteArray())
        val store = PushStore(file, sealer)
        assertEquals(PushFile(), store.read())
        assertFalse(store.unread)
        assertTrue(store.write(kept))
        assertEquals(kept, store.read())
    }
}
