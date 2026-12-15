package me.zerot2.talaria.privateinbox

import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

// Public conformance vector from the Swift sender.
internal const val CODE = "talaria1.AAECAwQFBgcICQoLDA0ODxAREhMUFRYXGBkaGxwdHh8"
internal const val NAME = "630dcd2966c4336691125448.2000086400.00000000-0000-4000-8000-000000000001.jwe"
internal const val SAMPLE = "eyJhbGciOiJkaXIiLCJlbmMiOiJBMjU2R0NNIiwia2lkIjoiNjMwZGNkMjk2NmM0MzM2NjkxMTI1NDQ4In0..BwcHBwcHBwcHBwcH.dEjDJB8t7cb2rSOwuGfAq5Fwrxrpg6MjzItuyjTuAisXdN1c6CTWqCDOkc3yJ-kWi2WDeeWRLD-t2NHPVYizwGiVwAK5-BrxfOsHcNahPPirVjFFlJQ_RppfS3wcQn__7LWtSWPr8SryIKYEvOKCON9d6xQXYUYKiteOvw.qvxPqAQzSj0JTDnFQcwkaw"

class EnvelopeTest {
    @Test fun pickingOnlyConsumesUsableTextOnConfirmation() = runBlocking {
        var deletes = 0
        var time = 10L
        fun choice(text: String?) = prepareChoice(
            Letter("hidden", text, if (text == null) "AP8=" else null, 60, 1, true, "test"),
            { time },
        ) { deletes++ }
        for (text in listOf(null, "first\nsecond", "***", "\n", "a".repeat(49153))) {
            assertNull(choice(text).use)
        }
        val use = checkNotNull(choice("  example \r\n").use)
        assertEquals(0, deletes)
        time = 60
        assertTrue(runCatching { use() }.isFailure)
        assertEquals(0, deletes)
        time = 11
        assertEquals("  example ", checkNotNull(choice("  example \r\n").use)())
        assertEquals(1, deletes)
    }

    @Test fun onlySingleLineTextCanFillASecret() {
        assertEquals("  key ", inboxValue("  key \r\n"))
        assertEquals("key", inboxValue("key\n"))
        for (value in listOf(null, "", "\n", "key\n\n", "a\nb", "a\rb", "key\r", "a\u0000b", "***")) {
            assertNull(inboxValue(value))
        }
    }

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
