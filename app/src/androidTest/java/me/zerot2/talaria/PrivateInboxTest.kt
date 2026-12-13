package me.zerot2.talaria

import java.util.UUID
import me.zerot2.talaria.privateinbox.*
import org.junit.Assert.*
import org.junit.Test

class PrivateInboxTest {
    @Test fun importedKeyIsNonExportableAndAccountBound() {
        val account = "test-" + UUID.randomUUID()
        val keys = InboxKeys(account)
        val device = keys.pair("talaria1.AAECAwQFBgcICQoLDA0ODxAREhMUFRYXGBkaGxwdHh8")
        try {
            val restored = InboxKeys(account).load()!!
            assertNull(restored.key.encoded)
            assertNull(InboxKeys("$account-other").load())
            val row = Row.parse("/inbox", restored.id, "630dcd2966c4336691125448.2000086400.00000000-0000-4000-8000-000000000001.jwe")!!
            assertEquals("你好\n", decrypt(restored, row, "eyJhbGciOiJkaXIiLCJlbmMiOiJBMjU2R0NNIiwia2lkIjoiNjMwZGNkMjk2NmM0MzM2NjkxMTI1NDQ4In0..BwcHBwcHBwcHBwcH.dEjDJB8t7cb2rSOwuGfAq5Fwrxrpg6MjzItuyjTuAisXdN1c6CTWqCDOkc3yJ-kWi2WDeeWRLD-t2NHPVYizwGiVwAK5-BrxfOsHcNahPPirVjFFlJQ_RppfS3wcQn__7LWtSWPr8SryIKYEvOKCON9d6xQXYUYKiteOvw.qvxPqAQzSj0JTDnFQcwkaw").text)
        } finally {
            keys.forget(device)
        }
        assertNull(keys.load())
    }
}
