package me.zerot2.talaria.net

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.descriptors.PrimitiveKind
import kotlinx.serialization.descriptors.PrimitiveSerialDescriptor
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder
import okhttp3.Headers
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotSame
import org.junit.Test

class ReplyDecodeTest {
    @Test fun decodingRunsAwayFromTheCaller() = runBlocking {
        val caller = Thread.currentThread()
        val reply = Reply(200, Headers.Builder().build(), "\"payload\"")
        val decoded = reply.decodeOnDefault<Decoded>()!!
        assertEquals("payload", decoded.text)
        assertNotSame(caller, decoded.thread)
    }

    @Serializable(with = DecodedSerializer::class)
    private data class Decoded(val text: String, val thread: Thread)

    private object DecodedSerializer : KSerializer<Decoded> {
        override val descriptor = PrimitiveSerialDescriptor("Decoded", PrimitiveKind.STRING)

        override fun deserialize(decoder: Decoder): Decoded = Decoded(decoder.decodeString(), Thread.currentThread())

        override fun serialize(encoder: Encoder, value: Decoded) = encoder.encodeString(value.text)
    }
}
