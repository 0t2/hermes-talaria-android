package me.zerot2.talaria.privateinbox

import org.junit.Assert.*
import org.junit.Test

// Public conformance vector from the Swift sender.
internal const val CODE = "talaria1.AAECAwQFBgcICQoLDA0ODxAREhMUFRYXGBkaGxwdHh8"
internal const val NAME = "630dcd2966c4336691125448.2000086400.00000000-0000-4000-8000-000000000001.jwe"
internal const val SAMPLE = "eyJhbGciOiJkaXIiLCJlbmMiOiJBMjU2R0NNIiwia2lkIjoiNjMwZGNkMjk2NmM0MzM2NjkxMTI1NDQ4In0..BwcHBwcHBwcHBwcH.dEjDJB8t7cb2rSOwuGfAq5Fwrxrpg6MjzItuyjTuAisXdN1c6CTWqCDOkc3yJ-kWi2WDeeWRLD-t2NHPVYizwGiVwAK5-BrxfOsHcNahPPirVjFFlJQ_RppfS3wcQn__7LWtSWPr8SryIKYEvOKCON9d6xQXYUYKiteOvw.qvxPqAQzSj0JTDnFQcwkaw"

class EnvelopeTest {
    @Test fun readsSwiftTextAndValidatesAllBindings() {
        val device = Device.parse(CODE)
        assertEquals("630dcd2966c4336691125448", device.id)
        val row = Row.parse("/inbox", device.id, NAME)!!
        val letter = decrypt(device, row, SAMPLE)
        assertEquals("Demo", letter.title)
        assertEquals("你好\n", letter.text)
        assertTrue(letter.once)
        assertTrue(runCatching { decrypt(device, row, SAMPLE.dropLast(3) + "AAA") }.isFailure)
        assertTrue(runCatching { decrypt(device, Row(row.path, row.exp + 1, row.id, 0.0), SAMPLE) }.isFailure)
        assertTrue(runCatching { decrypt(device, Row(row.path, row.exp, "renamed", 0.0), SAMPLE) }.isFailure)
        assertTrue(runCatching { decrypt(Device.parse(CODE.replace("AAE", "BAE")), row, SAMPLE) }.isFailure)
        assertTrue(runCatching { Device.parse("talaria1.invalid") }.isFailure)
        assertNull(Row.parse("/inbox", device.id, "../$NAME"))
        assertNull(Row.parse("/inbox", "other", NAME))
    }
}
