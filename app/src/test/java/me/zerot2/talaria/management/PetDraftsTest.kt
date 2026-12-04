package me.zerot2.talaria.management

import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test

class PetDraftsTest {
    @Test fun outOfOrderFramesAndOverlappingTokensKeepOnlyTheBoundedCandidatesForOneJob() {
        fun frame(token: String, index: Int?, uri: String) = buildJsonObject {
            put("token", token); put("count", 3)
            if (index != null) { put("index", index); put("dataUri", uri) }
        }
        val image = "data:image/png;base64,AAAA"
        var drafts = PetDrafts.receive(null, frame("one", null, ""))
        for ((token, index) in listOf("one" to 2, "two" to 1, "one" to 0, "one" to 5, "one" to 0))
            drafts = PetDrafts.receive(drafts, frame(token, index, image))
        drafts = PetDrafts.receive(drafts, frame("one", 1, image + "x".repeat(4 * 1024 * 1024)))
        assertEquals(mapOf(0 to image, 2 to image), drafts?.images)
        assertEquals("one", drafts?.token)
    }
}
