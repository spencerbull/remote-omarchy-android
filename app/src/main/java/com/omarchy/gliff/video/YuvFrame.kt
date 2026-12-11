package com.omarchy.gliff.video

import java.nio.ByteBuffer

enum class YuvLayout(val shaderCode: Int) {
    /** Three separate 8-bit planes: `y`, `u`, `v`. */
    PLANAR_I420(0),
    /** Luma `y` + interleaved `UV` (`GL_RG8`, R=U, G=V) in `u` buffer. */
    SEMI_PLANAR_NV12(1),
    /** Luma `y` + interleaved `VU` (`GL_RG8`, R=V, G=U) in `u` buffer. */
    SEMI_PLANAR_NV21(2),
}

/**
 * 8-bit YUV 4:2:0 frame extracted from Android `MediaCodec`.
 *
 * Supports both tightly-packed planar I420 (`PLANAR_I420`) and native stride-preserving
 * semi-planar NV12/NV21 (`SEMI_PLANAR_NV12` / `SEMI_PLANAR_NV21`) so Qualcomm/Exynos/MediaTek
 * hardware decoders upload directly via `GL_RG8` + `GL_UNPACK_ROW_LENGTH` with zero CPU
 * byte-by-byte de-interleaving.
 */
class Yuv420Planes(
    val width: Int,
    val height: Int,
    var y: ByteBuffer,
    var u: ByteBuffer,
    var v: ByteBuffer,
    val frameId: Long,
    var layout: YuvLayout = YuvLayout.PLANAR_I420,
    var yRowStride: Int = width,
    var uvRowStride: Int = width / 2,
) {
    fun ensureYCapacity(bytes: Int): ByteBuffer {
        if (y.capacity() < bytes) {
            y = ByteBuffer.allocateDirect(bytes)
        }
        return y
    }

    fun ensureUCapacity(bytes: Int): ByteBuffer {
        if (u.capacity() < bytes) {
            u = ByteBuffer.allocateDirect(bytes)
        }
        return u
    }

    fun ensureVCapacity(bytes: Int): ByteBuffer {
        if (v.capacity() < bytes) {
            v = ByteBuffer.allocateDirect(bytes)
        }
        return v
    }

    companion object {
        fun allocate(width: Int, height: Int, frameId: Long = 0L): Yuv420Planes {
            // Pre-align row stride to 64 bytes (Qualcomm/Exynos/MediaTek hardware decoder alignment)
            // so the first decoded frames never trigger an 80MB burst reallocation of the ring.
            val alignedRowStride = (width + 63) and 63.inv()
            val yLen = alignedRowStride * height
            val uvLen = alignedRowStride * ((height + 1) / 2)
            return Yuv420Planes(
                width = width,
                height = height,
                y = ByteBuffer.allocateDirect(yLen),
                // Full interleaved UV size up front for NV12/NV21; V allocated lazily only for I420.
                u = ByteBuffer.allocateDirect(uvLen),
                v = ByteBuffer.allocateDirect(0),
                frameId = frameId,
                layout = YuvLayout.PLANAR_I420,
                yRowStride = width,
                uvRowStride = width / 2,
            )
        }
    }
}

/**
 * A decoded remote desktop picture ready for GPU upload and AVC444 recombination.
 * Geometry travels with each picture (matching desktop `gliff`'s `Picture`), so
 * pointer mapping never uses a mismatched stream configuration.
 */
data class DecodedPicture(
    val frameId: Long,
    val streamWidth: Int,
    val streamHeight: Int,
    val viewWidth: Int,
    val viewHeight: Int,
    val scaleMilli: Int,
    val main: Yuv420Planes,
    val aux: Yuv420Planes?,
) {
    val hasAux: Boolean get() = aux != null

    /** Remote logical width/height used for pointer coordinates (`width / scale`). */
    val logicalWidth: Double
        get() = streamWidth.toDouble() / (scaleMilli.coerceAtLeast(1) / 1000.0)

    val logicalHeight: Double
        get() = streamHeight.toDouble() / (scaleMilli.coerceAtLeast(1) / 1000.0)
}

/** Remote cursor bitmap (`argb` arrives from server as BGRA bytes, `width * height * 4`). */
data class RemoteCursorShape(
    val width: Int,
    val height: Int,
    val hotX: Int,
    val hotY: Int,
    val bgra: ByteArray,
)

/**
 * Pure Kotlin reference AVC444 recombine + BT.709 limited-range math matching
 * `crates/gliff-proto/src/chroma.rs` and `crates/gliff-proto/src/color.rs`.
 * Used by unit tests to verify the exact formula replicated in our GLES 3.0 shader.
 */
object Avc444Math {
    /** Recombine planar main + aux 4:2:0 into planar 4:4:4 (y, u, v). */
    fun recombine444(
        width: Int,
        height: Int,
        mainY: ByteArray,
        mainU: ByteArray,
        mainV: ByteArray,
        auxY: ByteArray,
        auxU: ByteArray,
        auxV: ByteArray,
    ): Triple<ByteArray, ByteArray, ByteArray> {
        require(width % 2 == 0 && height % 2 == 0) { "Dimensions must be even" }
        val halfW = width / 2
        val halfH = height / 2
        val outY = mainY.copyOf()
        val outU = ByteArray(width * height)
        val outV = ByteArray(width * height)

        for (by in 0 until halfH) {
            val sy = 2 * by
            for (bx in 0 until halfW) {
                val uvIdx = by * halfW + bx
                outU[sy * width + 2 * bx] = mainU[uvIdx]
                outV[sy * width + 2 * bx] = mainV[uvIdx]
                outU[sy * width + 2 * bx + 1] = auxU[uvIdx]
                outV[sy * width + 2 * bx + 1] = auxV[uvIdx]
            }
        }
        for (y in 0 until halfH) {
            val dst = (2 * y + 1) * width
            System.arraycopy(auxY, y * width, outU, dst, width)
            System.arraycopy(auxY, (halfH + y) * width, outV, dst, width)
        }
        return Triple(outY, outU, outV)
    }

    /** BT.709 limited range YUV -> RGB (0..255). */
    fun yuvToRgbBt709(y8: Int, u8: Int, v8: Int): Triple<Int, Int, Int> {
        val yy = y8.toFloat() - 16.0f
        val cb = u8.toFloat() - 128.0f
        val cr = v8.toFloat() - 128.0f
        val r = (1.1644f * yy + 1.7927f * cr).coerceIn(0f, 255f).toInt()
        val g = (1.1644f * yy - 0.2132f * cb - 0.5329f * cr).coerceIn(0f, 255f).toInt()
        val b = (1.1644f * yy + 2.1124f * cb).coerceIn(0f, 255f).toInt()
        return Triple(r, g, b)
    }
}
