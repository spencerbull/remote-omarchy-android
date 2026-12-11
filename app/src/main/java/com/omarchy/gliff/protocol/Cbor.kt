package com.omarchy.gliff.protocol

import java.io.ByteArrayOutputStream
import java.nio.charset.StandardCharsets

/**
 * Self-contained RFC 8949 CBOR encoder/decoder matching Rust `minicbor`'s wire format.
 *
 * `minicbor` encodes numbered structs as definite-length CBOR arrays `[f0, f1, ...]` and
 * numbered enums as `[variant_index, [f0, f1, ...]]`.
 */
class CborException(message: String, val isUnknownVariant: Boolean = false, val offset: Int = -1) :
    Exception(message)

class CborEncoder(initialCapacity: Int = 128) {
    private val out = ByteArrayOutputStream(initialCapacity)

    fun toByteArray(): ByteArray = out.toByteArray()

    fun writeUInt(value: Long): CborEncoder {
        require(value >= 0L) { "Negative value passed to writeUInt: $value" }
        writeMajorAndArg(0, value)
        return this
    }

    fun writeUInt(value: Int): CborEncoder = writeUInt(value.toLong() and 0xFFFF_FFFFL)

    fun writeUInt64(value: ULong): CborEncoder {
        writeMajorAndULong(0, value)
        return this
    }

    fun writeInt(value: Long): CborEncoder {
        if (value >= 0L) {
            writeMajorAndArg(0, value)
        } else {
            // Major type 1 encodes -1 - n, so n = -1 - value
            writeMajorAndArg(1, -1L - value)
        }
        return this
    }

    fun writeInt(value: Int): CborEncoder = writeInt(value.toLong())

    fun writeBytes(bytes: ByteArray): CborEncoder {
        writeMajorAndArg(2, bytes.size.toLong())
        out.write(bytes)
        return this
    }

    fun writeText(text: String): CborEncoder {
        val utf8 = text.toByteArray(StandardCharsets.UTF_8)
        writeMajorAndArg(3, utf8.size.toLong())
        out.write(utf8)
        return this
    }

    fun writeArrayHeader(length: Int): CborEncoder {
        writeMajorAndArg(4, length.toLong())
        return this
    }

    fun writeBool(value: Boolean): CborEncoder {
        out.write(if (value) 0xF5 else 0xF4)
        return this
    }

    fun writeNull(): CborEncoder {
        out.write(0xF6)
        return this
    }

    fun writeFloat32(value: Float): CborEncoder {
        out.write(0xFA)
        val bits = java.lang.Float.floatToRawIntBits(value)
        out.write((bits ushr 24) and 0xFF)
        out.write((bits ushr 16) and 0xFF)
        out.write((bits ushr 8) and 0xFF)
        out.write(bits and 0xFF)
        return this
    }

    fun writeFloat64(value: Double): CborEncoder {
        out.write(0xFB)
        val bits = java.lang.Double.doubleToRawLongBits(value)
        for (shift in 56 downTo 0 step 8) {
            out.write(((bits ushr shift) and 0xFFL).toInt())
        }
        return this
    }

    private fun writeMajorAndArg(major: Int, arg: Long) {
        writeMajorAndULong(major, arg.toULong())
    }

    private fun writeMajorAndULong(major: Int, arg: ULong) {
        val prefix = major shl 5
        when {
            arg < 24UL -> out.write(prefix or arg.toInt())
            arg <= 0xFFUL -> {
                out.write(prefix or 24)
                out.write(arg.toInt())
            }
            arg <= 0xFFFFUL -> {
                out.write(prefix or 25)
                out.write((arg shr 8).toInt() and 0xFF)
                out.write(arg.toInt() and 0xFF)
            }
            arg <= 0xFFFF_FFFFUL -> {
                out.write(prefix or 26)
                out.write((arg shr 24).toInt() and 0xFF)
                out.write((arg shr 16).toInt() and 0xFF)
                out.write((arg shr 8).toInt() and 0xFF)
                out.write(arg.toInt() and 0xFF)
            }
            else -> {
                out.write(prefix or 27)
                for (shift in 56 downTo 0 step 8) {
                    out.write(((arg shr shift) and 0xFFUL).toInt())
                }
            }
        }
    }
}

class CborDecoder(private val data: ByteArray) {
    var position: Int = 0

    fun hasRemaining(): Boolean = position < data.size

    fun peekInitialByte(): Int {
        if (position >= data.size) {
            throw CborException("Unexpected end of CBOR input", offset = position)
        }
        return data[position].toInt() and 0xFF
    }

    fun isNull(): Boolean = hasRemaining() && peekInitialByte() == 0xF6

    fun isBreak(): Boolean = hasRemaining() && peekInitialByte() == 0xFF

    fun consumeNull(): Boolean {
        if (isNull()) {
            position++
            return true
        }
        return false
    }

    fun readUInt(): Long {
        val b = readByte()
        val major = b ushr 5
        if (major != 0) {
            throw CborException("Expected uint (major 0), got major $major", offset = position - 1)
        }
        return readArg(b and 0x1F)
    }

    fun readInt(): Long {
        val b = readByte()
        val major = b ushr 5
        return when (major) {
            0 -> readArg(b and 0x1F)
            1 -> -1L - readArg(b and 0x1F)
            else -> throw CborException("Expected int (major 0/1), got major $major", offset = position - 1)
        }
    }

    fun readBytes(): ByteArray {
        val b = readByte()
        val major = b ushr 5
        val ai = b and 0x1F
        if (major != 2) {
            throw CborException("Expected bytes (major 2), got major $major", offset = position - 1)
        }
        if (ai == 31) {
            val out = ByteArrayOutputStream()
            while (!isBreak()) {
                out.write(readBytes())
            }
            position++ // consume break
            return out.toByteArray()
        }
        val len = readArg(ai).toInt()
        ensureAvailable(len)
        val out = data.copyOfRange(position, position + len)
        position += len
        return out
    }

    fun readText(): String {
        val b = readByte()
        val major = b ushr 5
        val ai = b and 0x1F
        if (major != 3) {
            throw CborException("Expected text (major 3), got major $major", offset = position - 1)
        }
        if (ai == 31) {
            val sb = StringBuilder()
            while (!isBreak()) {
                sb.append(readText())
            }
            position++ // consume break
            return sb.toString()
        }
        val len = readArg(ai).toInt()
        ensureAvailable(len)
        val s = String(data, position, len, StandardCharsets.UTF_8)
        position += len
        return s
    }

    /** Returns array length, or null if indefinite-length array. */
    fun readArrayHeader(): Int? {
        val b = readByte()
        val major = b ushr 5
        val ai = b and 0x1F
        if (major != 4) {
            throw CborException("Expected array (major 4), got major $major", offset = position - 1)
        }
        if (ai == 31) return null
        return readArg(ai).toInt()
    }

    fun readBool(): Boolean {
        val b = readByte()
        return when (b) {
            0xF4 -> false
            0xF5 -> true
            else -> throw CborException("Expected bool, got 0x${b.toString(16)}", offset = position - 1)
        }
    }

    fun readFloat(): Float {
        val b = readByte()
        return when (b) {
            0xF9 -> decodeFloat16(readU16())
            0xFA -> java.lang.Float.intBitsToFloat(readU32().toInt())
            0xFB -> java.lang.Double.longBitsToDouble(readU64()).toFloat()
            else -> throw CborException("Expected float, got 0x${b.toString(16)}", offset = position - 1)
        }
    }

    fun readDouble(): Double {
        val b = readByte()
        return when (b) {
            0xF9 -> decodeFloat16(readU16()).toDouble()
            0xFA -> java.lang.Float.intBitsToFloat(readU32().toInt()).toDouble()
            0xFB -> java.lang.Double.longBitsToDouble(readU64())
            else -> throw CborException("Expected double, got 0x${b.toString(16)}", offset = position - 1)
        }
    }

    /** Skip one complete CBOR data item (for unknown fields or unknown enum values). */
    fun skip() {
        val b = readByte()
        val major = b ushr 5
        val ai = b and 0x1F
        when (major) {
            0, 1 -> readArg(ai)
            2, 3 -> {
                if (ai == 31) {
                    while (!isBreak()) skip()
                    position++
                } else {
                    val len = readArg(ai).toInt()
                    ensureAvailable(len)
                    position += len
                }
            }
            4 -> {
                if (ai == 31) {
                    while (!isBreak()) skip()
                    position++
                } else {
                    val len = readArg(ai).toInt()
                    repeat(len) { skip() }
                }
            }
            5 -> {
                if (ai == 31) {
                    while (!isBreak()) {
                        skip()
                        skip()
                    }
                    position++
                } else {
                    val len = readArg(ai).toInt()
                    repeat(len) {
                        skip()
                        skip()
                    }
                }
            }
            6 -> {
                readArg(ai)
                skip()
            }
            7 -> when {
                ai < 24 -> Unit
                ai == 24 -> readByte()
                ai == 25 -> {
                    ensureAvailable(2)
                    position += 2
                }
                ai == 26 -> {
                    ensureAvailable(4)
                    position += 4
                }
                ai == 27 -> {
                    ensureAvailable(8)
                    position += 8
                }
                else -> throw CborException("Invalid simple/float additional info $ai", offset = position - 1)
            }
        }
    }

    /** Read elements from a CBOR array, skipping any extra trailing fields from a newer peer. */
    inline fun <T> readStruct(block: (fieldCount: Int?) -> T): T {
        val len = readArrayHeader()
        return block(len)
    }

    fun skipRemainingArrayFields(arrayLen: Int?, fieldsRead: Int) {
        if (arrayLen == null) {
            while (!isBreak()) skip()
            position++
        } else {
            var remaining = arrayLen - fieldsRead
            while (remaining > 0) {
                skip()
                remaining--
            }
        }
    }

    fun hasMoreArrayFields(arrayLen: Int?, fieldsRead: Int): Boolean {
        return if (arrayLen == null) {
            !isBreak()
        } else {
            fieldsRead < arrayLen
        }
    }

    private fun readByte(): Int {
        if (position >= data.size) {
            throw CborException("Unexpected end of CBOR input", offset = position)
        }
        return data[position++].toInt() and 0xFF
    }

    private fun ensureAvailable(n: Int) {
        if (n < 0 || position + n > data.size) {
            throw CborException("Truncated CBOR input (need $n bytes at $position)", offset = position)
        }
    }

    private fun readArg(ai: Int): Long = when {
        ai < 24 -> ai.toLong()
        ai == 24 -> readByte().toLong()
        ai == 25 -> readU16().toLong()
        ai == 26 -> readU32()
        ai == 27 -> readU64()
        else -> throw CborException("Invalid CBOR additional info: $ai", offset = position - 1)
    }

    private fun readU16(): Int {
        ensureAvailable(2)
        val v = ((data[position].toInt() and 0xFF) shl 8) or (data[position + 1].toInt() and 0xFF)
        position += 2
        return v
    }

    private fun readU32(): Long {
        ensureAvailable(4)
        val v = ((data[position].toLong() and 0xFF) shl 24) or
            ((data[position + 1].toLong() and 0xFF) shl 16) or
            ((data[position + 2].toLong() and 0xFF) shl 8) or
            (data[position + 3].toLong() and 0xFF)
        position += 4
        return v
    }

    private fun readU64(): Long {
        ensureAvailable(8)
        var v = 0L
        for (i in 0 until 8) {
            v = (v shl 8) or (data[position + i].toLong() and 0xFF)
        }
        position += 8
        return v
    }

    private fun decodeFloat16(half: Int): Float {
        val sign = (half ushr 15) and 1
        val exp = (half ushr 10) and 0x1F
        val mant = half and 0x3FF
        val f = when (exp) {
            0 -> if (mant == 0) 0.0f else Math.scalb(mant.toDouble(), -24).toFloat()
            31 -> if (mant == 0) Float.POSITIVE_INFINITY else Float.NaN
            else -> Math.scalb((mant + 1024).toDouble(), exp - 25).toFloat()
        }
        return if (sign == 1) -f else f
    }
}
