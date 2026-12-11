package com.omarchy.gliff.protocol

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream

/**
 * Verifies byte-for-byte wire compatibility against the frozen test vectors in
 * `crates/gliff-proto/src/msg.rs` and `crates/gliff-transport/src/lib.rs`.
 */
class ProtocolWireTest {

    private fun ByteArray.toHex(): String = joinToString("") { "%02x".format(it) }

    private fun String.hexToBytes(): ByteArray {
        check(length % 2 == 0)
        return ByteArray(length / 2) { i ->
            substring(i * 2, i * 2 + 2).toInt(16).toByte()
        }
    }

    @Test
    fun clientMsgEncodingsMatchRustFrozenVectors() {
        val hello = ClientMsg.Hello(
            version = 1,
            keymap = "k",
            caps = ClientCaps(
                codecs = listOf(Codec.H264),
                maxWidth = 3840,
                maxHeight = 2160,
                chroma = listOf(ChromaMode.Dual420, ChromaMode.Single420),
                features = listOf("f"),
            ),
        )
        assertEquals("82008301616b858101190f00190870820102816166", hello.encode().toHex())

        val key = ClientMsg.Key(keycode = 30, pressed = true)
        assertEquals("820282181ef5", key.encode().toHex())

        val motion = ClientMsg.PointerMotion(x = 12.5, y = 7.25)
        assertEquals("820382fb4029000000000000fb401d000000000000", motion.encode().toHex())

        val ack = ClientMsg.FrameAck(frameId = 42, decodedAtMs = 1000)
        assertEquals("820682182a1903e8", ack.encode().toHex())

        assertEquals("820780", ClientMsg.RequestKeyframe.encode().toHex())
    }

    @Test
    fun serverMsgDecodingsMatchRustFrozenVectors() {
        val helloAck = ServerMsg.decode("8200840182f5616f8184616f1907801904381903e880".hexToBytes())
        assertEquals(
            ServerMsg.HelloAck(
                version = 1,
                session = SessionInfo(headless = true, output = "o"),
                outputs = listOf(OutputInfo(name = "o", width = 1920, height = 1080, scaleMilli = 1000)),
                features = emptyList(),
            ),
            helloAck,
        )

        val streamCfg = ServerMsg.decode(
            "82018b0101001907801904381903e840f6190780190438183c".hexToBytes()
        )
        assertEquals(
            ServerMsg.StreamConfig(
                codec = Codec.H264,
                chroma = ChromaMode.Dual420,
                pipeline = VideoPipeline.Gpu,
                width = 1920,
                height = 1080,
                scaleMilli = 1000,
                extradata = byteArrayOf(),
                auxExtradata = null,
                viewWidth = 1920,
                viewHeight = 1080,
                fpsCap = 60,
            ),
            streamCfg,
        )

        val videoFrame = ServerMsg.decode("8202860102f5818400000a0a18641832".hexToBytes())
        assertEquals(
            ServerMsg.VideoFrame(
                frameId = 1,
                ptsUs = 2,
                keyframe = true,
                damage = listOf(Rect(0, 0, 10, 10)),
                dataLen = 100,
                auxLen = 50,
            ),
            videoFrame,
        )

        val err = ServerMsg.decode("82098301616d01".hexToBytes())
        assertEquals(ServerMsg.Error(code = 1, message = "m", version = 1), err)
    }

    @Test
    fun frameLayoutMatchesRustVector() {
        val out = ByteArrayOutputStream()
        val writer = FramedWriter(out)
        writer.writeMessage(ClientMsg.Key(keycode = 30, pressed = true), "ab".toByteArray())
        assertEquals("0600000002000000820282181ef56162", out.toByteArray().toHex())
    }

    @Test
    fun framedReaderSkipsUnknownMessageAndItsPayload() {
        val wire = ByteArrayOutputStream()
        // Unknown server variant 99 with 10-byte payload
        val unknownBody = CborEncoder().writeArrayHeader(2).writeUInt(99).writeArrayHeader(1).writeUInt(10).toByteArray()
        writeRawFrame(wire, unknownBody, ByteArray(10) { 0x55 })
        // Known Ping(77) with no payload
        val pingBody = CborEncoder().writeArrayHeader(2).writeUInt(12).writeArrayHeader(1).writeUInt(77).toByteArray()
        writeRawFrame(wire, pingBody, byteArrayOf())

        val reader = FramedReader(ByteArrayInputStream(wire.toByteArray()))
        assertEquals(ServerMsg.Ping(77), reader.readMessage())
    }

    @Test
    fun framedReaderSkipsUnreadPayloadAndReadsNextMessage() {
        val wire = ByteArrayOutputStream()
        val clipDataBody = CborEncoder()
            .writeArrayHeader(2).writeUInt(7)
            .writeArrayHeader(4).writeUInt(2).writeUInt(0).writeUInt(4).writeBool(true)
            .toByteArray()
        writeRawFrame(wire, clipDataBody, "test".toByteArray())
        val pingBody = CborEncoder().writeArrayHeader(2).writeUInt(12).writeArrayHeader(1).writeUInt(99).toByteArray()
        writeRawFrame(wire, pingBody, byteArrayOf())

        val reader = FramedReader(ByteArrayInputStream(wire.toByteArray()))
        val first = reader.readMessage() as ServerMsg.ClipboardData
        assertEquals(4, first.dataLen)
        // Intentionally skip reading payload and read next message directly
        assertEquals(ServerMsg.Ping(99), reader.readMessage())
    }

    @Test
    fun unknownOptionalPipelineDecodesAsNull() {
        // StreamConfig with pipeline = 99 (unknown future enum)
        val body = CborEncoder()
            .writeArrayHeader(2).writeUInt(1)
            .writeArrayHeader(12) // Also tests extra trailing field!
            .writeUInt(1) // H264
            .writeUInt(1) // Dual420
            .writeUInt(99) // unknown VideoPipeline
            .writeUInt(1920).writeUInt(1080).writeUInt(1000)
            .writeBytes(byteArrayOf()).writeNull()
            .writeUInt(1920).writeUInt(1080).writeUInt(60)
            .writeText("extra-future-field")
            .toByteArray()
        val cfg = ServerMsg.decode(body) as ServerMsg.StreamConfig
        assertNull(cfg.pipeline)
        assertEquals(1920, cfg.width)
        assertEquals(60, cfg.fpsCap)
    }

    @Test
    fun clipboardPayloadRoundTrip() {
        val wire = ByteArrayOutputStream()
        val body = CborEncoder()
            .writeArrayHeader(2).writeUInt(7)
            .writeArrayHeader(4).writeUInt(1).writeUInt(0).writeUInt(5).writeBool(true)
            .toByteArray()
        writeRawFrame(wire, body, "hello".toByteArray())
        val reader = FramedReader(ByteArrayInputStream(wire.toByteArray()))
        val msg = reader.readMessage() as ServerMsg.ClipboardData
        assertEquals(5, msg.dataLen)
        assertArrayEquals("hello".toByteArray(), reader.readPayload(5))
    }

    private fun writeRawFrame(out: ByteArrayOutputStream, body: ByteArray, payload: ByteArray) {
        fun u32le(v: Int): ByteArray = byteArrayOf(
            (v and 0xFF).toByte(),
            ((v ushr 8) and 0xFF).toByte(),
            ((v ushr 16) and 0xFF).toByte(),
            ((v ushr 24) and 0xFF).toByte(),
        )
        out.write(u32le(body.size))
        out.write(u32le(payload.size))
        out.write(body)
        out.write(payload)
    }
}
