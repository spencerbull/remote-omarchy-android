package com.omarchy.gliff.protocol

/**
 * Exact wire-compatible gliff protocol messages (v1), matching `crates/gliff-proto/src/msg.rs`
 * and `crates/gliff-proto/src/clipboard.rs`.
 */
object GliffProtocol {
    const val PROTOCOL_VERSION: Int = 1
    val FEATURES: List<String> = emptyList()

    const val HEADER_LEN: Int = 8
    const val MAX_FRAME_BODY: Int = 1 shl 20
    const val MAX_PAYLOAD: Long = 64L * 1024L * 1024L
    const val MAX_FRAME_PAYLOAD: Long = 2L * MAX_PAYLOAD

    // ServerMsg.Error codes
    const val ERROR_VERSION: Int = 1
    const val ERROR_NO_CHROMA: Int = 2
    const val ERROR_NO_CODEC: Int = 3
    const val ERROR_SETUP: Int = 256

    // Clipboard constants
    const val CLIPBOARD_CHUNK: Int = 256 * 1024
    const val CLIPBOARD_WINDOW: Int = 4
    const val CLIPBOARD_MAX_ITEM: Long = 32L * 1024L * 1024L
    const val TEXT_MIME: String = "text/plain;charset=utf-8"
    val TEXT_MIMES: List<String> = listOf(
        "text/plain;charset=utf-8",
        "text/plain",
        "UTF8_STRING",
        "STRING",
        "TEXT",
    )

    fun isIncompatible(code: Int): Boolean = code in 1 until 256

    fun versionMismatch(client: Int, server: Int): String =
        if (client < server) "Client version is too old" else "Server version is too old"
}

enum class Codec(val wire: Int) {
    RawBgra(0),
    H264(1),
    H265(2),
    Av1(3);

    companion object {
        fun fromWire(v: Int): Codec? = entries.firstOrNull { it.wire == v }
    }
}

enum class VideoPipeline(val wire: Int, val label: String) {
    Gpu(0, "GPU"),
    Cpu(1, "CPU");

    companion object {
        fun fromWire(v: Int): VideoPipeline? = entries.firstOrNull { it.wire == v }
    }
}

enum class ChromaMode(val wire: Int, val label: String) {
    Native444(0, "4:4:4"),
    Dual420(1, "4:4:4"),
    Single420(2, "4:2:0");

    companion object {
        fun fromWire(v: Int): ChromaMode? = entries.firstOrNull { it.wire == v }
    }
}

enum class Axis(val wire: Int) {
    Vertical(0),
    Horizontal(1);

    companion object {
        fun fromWire(v: Int): Axis? = entries.firstOrNull { it.wire == v }
    }
}

data class Rect(val x: Int, val y: Int, val width: Int, val height: Int)

data class ClientCaps(
    val codecs: List<Codec>,
    val maxWidth: Int,
    val maxHeight: Int,
    val chroma: List<ChromaMode>,
    val features: List<String> = GliffProtocol.FEATURES,
)

data class OutputInfo(
    val name: String,
    val width: Int,
    val height: Int,
    val scaleMilli: Int,
)

data class SessionInfo(
    val headless: Boolean,
    val output: String,
)

data class ClipboardFile(
    val path: String,
    val size: Long,
    val dir: Boolean,
)

sealed interface ClipboardItem {
    data class Mime(val mime: String) : ClipboardItem
    data class File(val index: Int) : ClipboardItem
}

sealed interface ClientMsg {
    data class Hello(
        val version: Int = GliffProtocol.PROTOCOL_VERSION,
        val keymap: String = "",
        val caps: ClientCaps,
    ) : ClientMsg

    data class Resize(
        val width: Int,
        val height: Int,
        val scale: Float,
    ) : ClientMsg

    data class Key(
        val keycode: Int,
        val pressed: Boolean,
    ) : ClientMsg

    data class PointerMotion(
        val x: Double,
        val y: Double,
    ) : ClientMsg

    data class PointerButton(
        val button: Int,
        val pressed: Boolean,
    ) : ClientMsg

    data class PointerAxis(
        val axis: Axis,
        val value: Double,
        val discrete: Int? = null,
        val stop: Boolean = false,
    ) : ClientMsg

    data class FrameAck(
        val frameId: Long,
        val decodedAtMs: Long,
    ) : ClientMsg

    data object RequestKeyframe : ClientMsg

    data class ClipboardOffer(
        val serial: Int,
        val mimeTypes: List<String>,
        val files: List<ClipboardFile> = emptyList(),
    ) : ClientMsg

    data class ClipboardRequest(
        val id: Int,
        val serial: Int,
        val item: ClipboardItem,
    ) : ClientMsg

    data class ClipboardData(
        val id: Int,
        val offset: Long,
        val dataLen: Int,
        val done: Boolean,
    ) : ClientMsg

    data class Ping(val t: Long) : ClientMsg

    data object Bye : ClientMsg

    data class ClipboardAck(
        val id: Int,
        val received: Long,
    ) : ClientMsg

    data class ClipboardAbort(val id: Int) : ClientMsg

    data class Keymap(val keymap: String) : ClientMsg

    data class Pong(val t: Long) : ClientMsg

    fun encode(): ByteArray {
        val enc = CborEncoder()
        when (this) {
            is Hello -> {
                enc.writeArrayHeader(2).writeUInt(0)
                enc.writeArrayHeader(3)
                enc.writeUInt(version)
                enc.writeText(keymap)
                // ClientCaps
                enc.writeArrayHeader(5)
                enc.writeArrayHeader(caps.codecs.size)
                caps.codecs.forEach { enc.writeUInt(it.wire) }
                enc.writeUInt(caps.maxWidth)
                enc.writeUInt(caps.maxHeight)
                enc.writeArrayHeader(caps.chroma.size)
                caps.chroma.forEach { enc.writeUInt(it.wire) }
                enc.writeArrayHeader(caps.features.size)
                caps.features.forEach { enc.writeText(it) }
            }
            is Resize -> {
                enc.writeArrayHeader(2).writeUInt(1)
                enc.writeArrayHeader(3)
                enc.writeUInt(width)
                enc.writeUInt(height)
                enc.writeFloat32(scale)
            }
            is Key -> {
                enc.writeArrayHeader(2).writeUInt(2)
                enc.writeArrayHeader(2)
                enc.writeUInt(keycode)
                enc.writeBool(pressed)
            }
            is PointerMotion -> {
                enc.writeArrayHeader(2).writeUInt(3)
                enc.writeArrayHeader(2)
                enc.writeFloat64(x)
                enc.writeFloat64(y)
            }
            is PointerButton -> {
                enc.writeArrayHeader(2).writeUInt(4)
                enc.writeArrayHeader(2)
                enc.writeUInt(button)
                enc.writeBool(pressed)
            }
            is PointerAxis -> {
                enc.writeArrayHeader(2).writeUInt(5)
                enc.writeArrayHeader(4)
                enc.writeUInt(axis.wire)
                enc.writeFloat64(value)
                if (discrete == null) enc.writeNull() else enc.writeInt(discrete)
                enc.writeBool(stop)
            }
            is FrameAck -> {
                enc.writeArrayHeader(2).writeUInt(6)
                enc.writeArrayHeader(2)
                enc.writeUInt(frameId)
                enc.writeUInt(decodedAtMs)
            }
            is RequestKeyframe -> {
                enc.writeArrayHeader(2).writeUInt(7)
                enc.writeArrayHeader(0)
            }
            is ClipboardOffer -> {
                enc.writeArrayHeader(2).writeUInt(8)
                enc.writeArrayHeader(3)
                enc.writeUInt(serial)
                enc.writeArrayHeader(mimeTypes.size)
                mimeTypes.forEach { enc.writeText(it) }
                enc.writeArrayHeader(files.size)
                files.forEach { f ->
                    enc.writeArrayHeader(3)
                    enc.writeText(f.path)
                    enc.writeUInt(f.size)
                    enc.writeBool(f.dir)
                }
            }
            is ClipboardRequest -> {
                enc.writeArrayHeader(2).writeUInt(9)
                enc.writeArrayHeader(3)
                enc.writeUInt(id)
                enc.writeUInt(serial)
                encodeClipboardItem(enc, item)
            }
            is ClipboardData -> {
                enc.writeArrayHeader(2).writeUInt(10)
                enc.writeArrayHeader(4)
                enc.writeUInt(id)
                enc.writeUInt(offset)
                enc.writeUInt(dataLen)
                enc.writeBool(done)
            }
            is Ping -> {
                enc.writeArrayHeader(2).writeUInt(11)
                enc.writeArrayHeader(1)
                enc.writeUInt(t)
            }
            is Bye -> {
                enc.writeArrayHeader(2).writeUInt(12)
                enc.writeArrayHeader(0)
            }
            is ClipboardAck -> {
                enc.writeArrayHeader(2).writeUInt(13)
                enc.writeArrayHeader(2)
                enc.writeUInt(id)
                enc.writeUInt(received)
            }
            is ClipboardAbort -> {
                enc.writeArrayHeader(2).writeUInt(14)
                enc.writeArrayHeader(1)
                enc.writeUInt(id)
            }
            is Keymap -> {
                enc.writeArrayHeader(2).writeUInt(15)
                enc.writeArrayHeader(1)
                enc.writeText(keymap)
            }
            is Pong -> {
                enc.writeArrayHeader(2).writeUInt(16)
                enc.writeArrayHeader(1)
                enc.writeUInt(t)
            }
        }
        return enc.toByteArray()
    }
}

sealed interface ServerMsg {
    data class HelloAck(
        val version: Int,
        val session: SessionInfo,
        val outputs: List<OutputInfo>,
        val features: List<String>,
    ) : ServerMsg

    data class StreamConfig(
        val codec: Codec,
        val chroma: ChromaMode,
        val pipeline: VideoPipeline?,
        val width: Int,
        val height: Int,
        val scaleMilli: Int,
        val extradata: ByteArray,
        val auxExtradata: ByteArray?,
        val viewWidth: Int,
        val viewHeight: Int,
        val fpsCap: Int,
    ) : ServerMsg {
        override fun equals(other: Any?): Boolean {
            if (this === other) return true
            if (other !is StreamConfig) return false
            return codec == other.codec &&
                chroma == other.chroma &&
                pipeline == other.pipeline &&
                width == other.width &&
                height == other.height &&
                scaleMilli == other.scaleMilli &&
                extradata.contentEquals(other.extradata) &&
                ((auxExtradata == null && other.auxExtradata == null) ||
                    (auxExtradata != null && other.auxExtradata != null && auxExtradata.contentEquals(other.auxExtradata))) &&
                viewWidth == other.viewWidth &&
                viewHeight == other.viewHeight &&
                fpsCap == other.fpsCap
        }

        override fun hashCode(): Int {
            var r = codec.hashCode()
            r = 31 * r + chroma.hashCode()
            r = 31 * r + (pipeline?.hashCode() ?: 0)
            r = 31 * r + width
            r = 31 * r + height
            r = 31 * r + scaleMilli
            r = 31 * r + extradata.contentHashCode()
            r = 31 * r + (auxExtradata?.contentHashCode() ?: 0)
            r = 31 * r + viewWidth
            r = 31 * r + viewHeight
            r = 31 * r + fpsCap
            return r
        }
    }

    data class VideoFrame(
        val frameId: Long,
        val ptsUs: Long,
        val keyframe: Boolean,
        val damage: List<Rect>,
        val dataLen: Int,
        val auxLen: Int,
    ) : ServerMsg

    data class CursorShape(
        val id: Int,
        val width: Int,
        val height: Int,
        val hotX: Int,
        val hotY: Int,
        val argbLen: Int,
    ) : ServerMsg

    data class CursorPos(
        val x: Double,
        val y: Double,
        val shapeId: Int,
        val visible: Boolean,
    ) : ServerMsg

    data class ClipboardOffer(
        val serial: Int,
        val mimeTypes: List<String>,
        val files: List<ClipboardFile>,
    ) : ServerMsg

    data class ClipboardRequest(
        val id: Int,
        val serial: Int,
        val item: ClipboardItem,
    ) : ServerMsg

    data class ClipboardData(
        val id: Int,
        val offset: Long,
        val dataLen: Int,
        val done: Boolean,
    ) : ServerMsg

    data class Pong(
        val t: Long,
        val serverNowMs: Long,
    ) : ServerMsg

    data class Error(
        val code: Int,
        val message: String,
        val version: Int?,
    ) : ServerMsg

    data class ClipboardAck(
        val id: Int,
        val received: Long,
    ) : ServerMsg

    data class ClipboardAbort(val id: Int) : ServerMsg

    data class Ping(val t: Long) : ServerMsg

    /** Top-level variant from a newer server; caller skips its payload. */
    data class Unknown(val variant: Int) : ServerMsg

    companion object {
        fun decode(bytes: ByteArray): ServerMsg {
            val d = CborDecoder(bytes)
            val outerLen = d.readArrayHeader()
            val variant = d.readUInt().toInt()
            val msg = when (variant) {
                0 -> decodeHelloAck(d)
                1 -> decodeStreamConfig(d)
                2 -> decodeVideoFrame(d)
                3 -> decodeCursorShape(d)
                4 -> decodeCursorPos(d)
                5 -> decodeClipboardOffer(d)
                6 -> decodeClipboardRequest(d)
                7 -> decodeClipboardData(d)
                8 -> decodePong(d)
                9 -> decodeError(d)
                10 -> decodeClipboardAck(d)
                11 -> decodeClipboardAbort(d)
                12 -> decodePing(d)
                else -> {
                    d.skip()
                    Unknown(variant)
                }
            }
            d.skipRemainingArrayFields(outerLen, 2)
            return msg
        }

        private fun decodeHelloAck(d: CborDecoder): HelloAck {
            val len = d.readArrayHeader()
            val version = d.readUInt().toInt()
            val session = decodeSessionInfo(d)
            val outputs = readList(d) { decodeOutputInfo(d) }
            val features = readList(d) { d.readText() }
            d.skipRemainingArrayFields(len, 4)
            return HelloAck(version, session, outputs, features)
        }

        private fun decodeSessionInfo(d: CborDecoder): SessionInfo {
            val len = d.readArrayHeader()
            val headless = d.readBool()
            val output = d.readText()
            d.skipRemainingArrayFields(len, 2)
            return SessionInfo(headless, output)
        }

        private fun decodeOutputInfo(d: CborDecoder): OutputInfo {
            val len = d.readArrayHeader()
            val name = d.readText()
            val width = d.readUInt().toInt()
            val height = d.readUInt().toInt()
            val scaleMilli = d.readUInt().toInt()
            d.skipRemainingArrayFields(len, 4)
            return OutputInfo(name, width, height, scaleMilli)
        }

        private fun decodeStreamConfig(d: CborDecoder): StreamConfig {
            val len = d.readArrayHeader()
            val codecWire = d.readUInt().toInt()
            val codec = Codec.fromWire(codecWire)
                ?: throw CborException("Unknown codec $codecWire", isUnknownVariant = true)
            val chromaWire = d.readUInt().toInt()
            val chroma = ChromaMode.fromWire(chromaWire)
                ?: throw CborException("Unknown chroma $chromaWire", isUnknownVariant = true)
            val pipeline = if (d.consumeNull()) {
                null
            } else {
                val pWire = d.readUInt().toInt()
                VideoPipeline.fromWire(pWire) // optional enum: unknown becomes null
            }
            val width = d.readUInt().toInt()
            val height = d.readUInt().toInt()
            val scaleMilli = d.readUInt().toInt()
            val extradata = d.readBytes()
            val auxExtradata = if (d.consumeNull()) null else d.readBytes()
            val viewWidth = d.readUInt().toInt()
            val viewHeight = d.readUInt().toInt()
            val fpsCap = d.readUInt().toInt()
            d.skipRemainingArrayFields(len, 11)
            return StreamConfig(
                codec = codec,
                chroma = chroma,
                pipeline = pipeline,
                width = width,
                height = height,
                scaleMilli = scaleMilli,
                extradata = extradata,
                auxExtradata = auxExtradata,
                viewWidth = viewWidth,
                viewHeight = viewHeight,
                fpsCap = fpsCap,
            )
        }

        private fun decodeVideoFrame(d: CborDecoder): VideoFrame {
            val len = d.readArrayHeader()
            val frameId = d.readUInt()
            val ptsUs = d.readUInt()
            val keyframe = d.readBool()
            val damage = readList(d) {
                val rl = d.readArrayHeader()
                val x = d.readInt().toInt()
                val y = d.readInt().toInt()
                val w = d.readInt().toInt()
                val h = d.readInt().toInt()
                d.skipRemainingArrayFields(rl, 4)
                Rect(x, y, w, h)
            }
            val dataLen = d.readUInt().toInt()
            val auxLen = d.readUInt().toInt()
            d.skipRemainingArrayFields(len, 6)
            return VideoFrame(frameId, ptsUs, keyframe, damage, dataLen, auxLen)
        }

        private fun decodeCursorShape(d: CborDecoder): CursorShape {
            val len = d.readArrayHeader()
            val id = d.readUInt().toInt()
            val width = d.readUInt().toInt()
            val height = d.readUInt().toInt()
            val hotX = d.readInt().toInt()
            val hotY = d.readInt().toInt()
            val argbLen = d.readUInt().toInt()
            d.skipRemainingArrayFields(len, 6)
            return CursorShape(id, width, height, hotX, hotY, argbLen)
        }

        private fun decodeCursorPos(d: CborDecoder): CursorPos {
            val len = d.readArrayHeader()
            val x = d.readDouble()
            val y = d.readDouble()
            val shapeId = d.readUInt().toInt()
            val visible = d.readBool()
            d.skipRemainingArrayFields(len, 4)
            return CursorPos(x, y, shapeId, visible)
        }

        private fun decodeClipboardOffer(d: CborDecoder): ClipboardOffer {
            val len = d.readArrayHeader()
            val serial = d.readUInt().toInt()
            val mimeTypes = readList(d) { d.readText() }
            val files = readList(d) {
                val fl = d.readArrayHeader()
                val path = d.readText()
                val size = d.readUInt()
                val dir = d.readBool()
                d.skipRemainingArrayFields(fl, 3)
                ClipboardFile(path, size, dir)
            }
            d.skipRemainingArrayFields(len, 3)
            return ClipboardOffer(serial, mimeTypes, files)
        }

        private fun decodeClipboardRequest(d: CborDecoder): ClipboardRequest {
            val len = d.readArrayHeader()
            val id = d.readUInt().toInt()
            val serial = d.readUInt().toInt()
            val item = decodeClipboardItem(d)
            d.skipRemainingArrayFields(len, 3)
            return ClipboardRequest(id, serial, item)
        }

        private fun decodeClipboardData(d: CborDecoder): ClipboardData {
            val len = d.readArrayHeader()
            val id = d.readUInt().toInt()
            val offset = d.readUInt()
            val dataLen = d.readUInt().toInt()
            val done = d.readBool()
            d.skipRemainingArrayFields(len, 4)
            return ClipboardData(id, offset, dataLen, done)
        }

        private fun decodePong(d: CborDecoder): Pong {
            val len = d.readArrayHeader()
            val t = d.readUInt()
            val serverNowMs = d.readUInt()
            d.skipRemainingArrayFields(len, 2)
            return Pong(t, serverNowMs)
        }

        private fun decodeError(d: CborDecoder): Error {
            val len = d.readArrayHeader()
            val code = d.readUInt().toInt()
            val message = d.readText()
            val version = if (d.hasMoreArrayFields(len, 2)) {
                if (d.consumeNull()) null else d.readUInt().toInt()
            } else {
                null
            }
            val readCount = if (d.hasMoreArrayFields(len, 2) || len == null || len > 2) 3 else 2
            d.skipRemainingArrayFields(len, minOf(readCount, len ?: readCount))
            return Error(code, message, version)
        }

        private fun decodeClipboardAck(d: CborDecoder): ClipboardAck {
            val len = d.readArrayHeader()
            val id = d.readUInt().toInt()
            val received = d.readUInt()
            d.skipRemainingArrayFields(len, 2)
            return ClipboardAck(id, received)
        }

        private fun decodeClipboardAbort(d: CborDecoder): ClipboardAbort {
            val len = d.readArrayHeader()
            val id = d.readUInt().toInt()
            d.skipRemainingArrayFields(len, 1)
            return ClipboardAbort(id)
        }

        private fun decodePing(d: CborDecoder): Ping {
            val len = d.readArrayHeader()
            val t = d.readUInt()
            d.skipRemainingArrayFields(len, 1)
            return Ping(t)
        }

        private inline fun <T> readList(d: CborDecoder, readElem: () -> T): List<T> {
            val len = d.readArrayHeader()
            val out = ArrayList<T>(len ?: 4)
            if (len == null) {
                while (!d.isBreak()) {
                    out.add(readElem())
                }
                d.position++
            } else {
                repeat(len) { out.add(readElem()) }
            }
            return out
        }
    }
}

private fun encodeClipboardItem(enc: CborEncoder, item: ClipboardItem) {
    when (item) {
        is ClipboardItem.Mime -> {
            enc.writeArrayHeader(2).writeUInt(0)
            enc.writeArrayHeader(1).writeText(item.mime)
        }
        is ClipboardItem.File -> {
            enc.writeArrayHeader(2).writeUInt(1)
            enc.writeArrayHeader(1).writeUInt(item.index)
        }
    }
}

private fun decodeClipboardItem(d: CborDecoder): ClipboardItem {
    val outerLen = d.readArrayHeader()
    val variant = d.readUInt().toInt()
    val fieldsLen = d.readArrayHeader()
    val item = when (variant) {
        0 -> ClipboardItem.Mime(d.readText())
        1 -> ClipboardItem.File(d.readUInt().toInt())
        else -> throw CborException("Unknown ClipboardItem variant $variant", isUnknownVariant = true)
    }
    d.skipRemainingArrayFields(fieldsLen, 1)
    d.skipRemainingArrayFields(outerLen, 2)
    return item
}
