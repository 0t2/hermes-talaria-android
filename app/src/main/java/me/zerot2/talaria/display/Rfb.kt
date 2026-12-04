package me.zerot2.talaria.display

import java.io.IOException
import okio.Buffer
import okio.ByteString

internal data class DesktopFrame(val width: Int, val height: Int, val pixels: IntArray)

/** Shared RFB 3.8 viewer for the ticket-authenticated Xvnc bridge. Requests only raw RGB rectangles. */
internal class Rfb(private val read: suspend () -> ByteString, private val send: (ByteString) -> Unit) {
    private val pending = Buffer()
    private var width = 0
    private var height = 0
    private var pixels = IntArray(0)

    private suspend fun take(size: Int): Buffer {
        if (size !in 0..MAX_BYTES) throw IOException("Invalid RFB length")
        while (pending.size < size) pending.write(read())
        return Buffer().apply { write(pending, size.toLong()) }
    }

    private fun resize(w: Int, h: Int) {
        if (w !in 1..8192 || h !in 1..8192 || w.toLong() * h > MAX_BYTES / 4) throw IOException("Unsupported desktop size")
        width = w
        height = h
        pixels = IntArray(w * h)
    }

    private fun Buffer.u16() = readShort().toInt() and 0xffff
    private fun packet(write: Buffer.() -> Unit) = send(Buffer().apply(write).readByteString())

    suspend fun observe(frame: suspend (DesktopFrame) -> Unit) {
        if (take(12).readUtf8() != "RFB 003.008\n") throw IOException("Unsupported RFB version")
        packet { writeUtf8("RFB 003.008\n") }
        val n = take(1).readByte().toInt() and 255
        if (1.toByte() !in take(n).readByteArray()) throw IOException("Unsupported RFB security type")
        packet { writeByte(1) }
        if (take(4).readInt() != 0) throw IOException("Desktop refused connection")
        packet { writeByte(1) }
        val init = take(24)
        resize(init.u16(), init.u16())
        init.skip(16)
        val nameSize = init.readInt()
        if (nameSize !in 0..65536) throw IOException("Invalid desktop name")
        take(nameSize)
        packet {
            writeInt(0)
            writeByte(32).writeByte(24).writeByte(0).writeByte(1)
            writeShort(255).writeShort(255).writeShort(255).writeByte(16).writeByte(8).writeByte(0)
            writeByte(0).writeShort(0)
        }
        packet { writeByte(2).writeByte(0).writeShort(3).writeInt(0).writeInt(-223).writeInt(-224) }
        request(false)
        while (true) {
            when (take(1).readByte().toInt()) {
                0 -> {
                    val header = take(3)
                    header.skip(1)
                    val count = header.u16()
                    var full = false
                    for (i in 0 until count) {
                        val rect = take(12)
                        val x = rect.u16()
                        val y = rect.u16()
                        val w = rect.u16()
                        val h = rect.u16()
                        when (rect.readInt()) {
                            0 -> {
                                if (x + w > width || y + h > height) throw IOException("Invalid desktop rectangle")
                                val data = take(w * h * 4)
                                for (row in y until y + h) for (col in x until x + w) {
                                    pixels[row * width + col] = data.readIntLe() or 0xff000000.toInt()
                                }
                            }
                            -223 -> { resize(w, h); full = true }
                            -224 -> break
                            else -> throw IOException("Unexpected desktop encoding")
                        }
                    }
                    frame(DesktopFrame(width, height, pixels.copyOf()))
                    request(!full)
                }
                2 -> Unit // Bell
                3 -> {
                    val header = take(7)
                    header.skip(3)
                    val size = header.readInt()
                    if (size !in 0..262144) throw IOException("Invalid clipboard length")
                    take(size)
                }
                else -> throw IOException("Unexpected desktop message")
            }
        }
    }

    private fun request(incremental: Boolean) = packet {
        writeByte(3).writeByte(if (incremental) 1 else 0).writeInt(0).writeShort(width).writeShort(height)
    }

    fun click(x: Int, y: Int) {
        if (x !in 0 until width || y !in 0 until height) return
        packet { for (mask in listOf(1, 0)) writeByte(5).writeByte(mask).writeShort(x).writeShort(y) }
    }

    fun key(keysym: Int) = packet {
        for (pressed in listOf(1, 0)) writeByte(4).writeByte(pressed).writeShort(0).writeInt(keysym)
    }

    private companion object { const val MAX_BYTES = 32 * 1024 * 1024 }
}
