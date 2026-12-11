package com.omarchy.gliff.protocol

import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.EOFException
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream

/**
 * Length-prefixed wire framing matching `crates/gliff-transport/src/lib.rs`:
 *
 * ```
 * u32 LE body_len | u32 LE payload_len | body_len bytes CBOR | payload_len bytes raw payload
 * ```
 */
class FramedReader(raw: InputStream) {
    // Avoid double-buffering when the transport already wraps its stream in a BufferedInputStream.
    private val input = if (raw is BufferedInputStream) raw else BufferedInputStream(raw, 256 * 1024)
    private val headerBuf = ByteArray(GliffProtocol.HEADER_LEN)
    private var payloadLeft: Long = 0L

    @Throws(IOException::class)
    fun readMessage(): ServerMsg {
        while (true) {
            if (payloadLeft > 0L) {
                skipExact(payloadLeft)
                payloadLeft = 0L
            }
            readExact(headerBuf, 0, GliffProtocol.HEADER_LEN)
            val bodyLen = readU32Le(headerBuf, 0)
            val payloadLen = readU32Le(headerBuf, 4)
            if (bodyLen > GliffProtocol.MAX_FRAME_BODY) {
                throw IOException("Frame body of $bodyLen bytes exceeds limit")
            }
            if (payloadLen > GliffProtocol.MAX_FRAME_PAYLOAD) {
                throw IOException("Frame payload of $payloadLen bytes exceeds limit")
            }
            val body = ByteArray(bodyLen.toInt())
            readExact(body, 0, body.size)
            val msg = try {
                ServerMsg.decode(body)
            } catch (e: CborException) {
                throw IOException("CBOR decode error: ${e.message}", e)
            }
            if (msg is ServerMsg.Unknown) {
                // Skip unknown message's payload cleanly per gliff compatibility rules.
                skipExact(payloadLen)
                continue
            }
            payloadLeft = payloadLen
            return msg
        }
    }

    @Throws(IOException::class)
    fun readPayload(length: Int): ByteArray {
        val lenLong = length.toLong() and 0xFFFF_FFFFL
        if (lenLong > GliffProtocol.MAX_PAYLOAD) {
            throw IOException("Payload of $lenLong bytes exceeds limit")
        }
        if (lenLong > payloadLeft) {
            throw IOException("Payload overrun: requested $lenLong bytes with $payloadLeft left")
        }
        val buf = ByteArray(length)
        readExact(buf, 0, length)
        payloadLeft -= lenLong
        return buf
    }

    /** Discard [length] bytes of payload without allocating a frame buffer (e.g. while backgrounded). */
    @Throws(IOException::class)
    fun skipPayload(length: Int) {
        if (length <= 0) return
        val lenLong = length.toLong() and 0xFFFF_FFFFL
        if (lenLong > payloadLeft) {
            throw IOException("Payload overrun: skip $lenLong bytes with $payloadLeft left")
        }
        skipExact(lenLong)
        payloadLeft -= lenLong
    }

    private fun readExact(dst: ByteArray, offset: Int, length: Int) {
        var pos = offset
        var remaining = length
        while (remaining > 0) {
            val n = input.read(dst, pos, remaining)
            if (n < 0) throw EOFException("Connection closed")
            pos += n
            remaining -= n
        }
    }

    private fun skipExact(count: Long) {
        var remaining = count
        val scratch = ByteArray(minOf(remaining, 16384L).toInt())
        while (remaining > 0L) {
            val toRead = minOf(remaining, scratch.size.toLong()).toInt()
            val n = input.read(scratch, 0, toRead)
            if (n < 0) throw EOFException("Connection closed while skipping payload")
            remaining -= n
        }
    }

    private fun readU32Le(b: ByteArray, offset: Int): Long {
        return (b[offset].toLong() and 0xFFL) or
            ((b[offset + 1].toLong() and 0xFFL) shl 8) or
            ((b[offset + 2].toLong() and 0xFFL) shl 16) or
            ((b[offset + 3].toLong() and 0xFFL) shl 24)
    }
}

class FramedWriter(raw: OutputStream) {
    private val output = BufferedOutputStream(raw, 64 * 1024)
    private val lock = Any()
    private val headerBuf = ByteArray(GliffProtocol.HEADER_LEN)

    @Throws(IOException::class)
    fun writeMessage(msg: ClientMsg, vararg payloads: ByteArray) {
        writeMessageBuffered(msg, *payloads)
        flush()
    }

    @Throws(IOException::class)
    fun writeMessageBuffered(msg: ClientMsg, vararg payloads: ByteArray) {
        val body = msg.encode()
        if (body.size > GliffProtocol.MAX_FRAME_BODY) {
            throw IOException("Outbound body of ${body.size} bytes exceeds limit")
        }
        var totalPayload = 0L
        for (p in payloads) {
            if (p.size.toLong() > GliffProtocol.MAX_PAYLOAD) {
                throw IOException("Outbound payload of ${p.size} bytes exceeds limit")
            }
            totalPayload += p.size.toLong()
        }
        if (totalPayload > GliffProtocol.MAX_FRAME_PAYLOAD) {
            throw IOException("Outbound total payload of $totalPayload bytes exceeds limit")
        }
        synchronized(lock) {
            writeU32Le(headerBuf, 0, body.size.toLong())
            writeU32Le(headerBuf, 4, totalPayload)
            output.write(headerBuf)
            output.write(body)
            for (p in payloads) {
                if (p.isNotEmpty()) {
                    output.write(p)
                }
            }
        }
    }

    @Throws(IOException::class)
    fun flush() {
        synchronized(lock) {
            output.flush()
        }
    }

    private fun writeU32Le(b: ByteArray, offset: Int, value: Long) {
        b[offset] = (value and 0xFFL).toByte()
        b[offset + 1] = ((value ushr 8) and 0xFFL).toByte()
        b[offset + 2] = ((value ushr 16) and 0xFFL).toByte()
        b[offset + 3] = ((value ushr 24) and 0xFFL).toByte()
    }
}
