package com.omarchy.gliff.video

import android.media.Image
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaCodecList
import android.media.MediaFormat
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.Process
import android.util.Log
import java.io.Closeable
import java.nio.ByteBuffer
import java.util.ArrayDeque
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Ultra-low-latency asynchronous hardware (with automatic software fallback) H.264 decoder
 * using Android `MediaCodec.Callback` on a high-priority `HandlerThread`.
 *
 * Key optimizations for high-refresh mobile/foldable displays:
 * - Sets `KEY_FRAME_RATE = 60`, `KEY_OPERATING_RATE = 240`, `KEY_PRIORITY = 0`, and
 *   `KEY_LOW_LATENCY = 1` so Qualcomm/Exynos/MediaTek codecs don't clock-gate down to 1 fps.
 * - Event-driven `onOutputBufferAvailable` delivers decoded frames the microsecond hardware
 *   finishes — zero polling timeouts and zero 120ms idle-drain stalls.
 * - Zero-deinterleave native semi-planar `NV12`/`NV21` bulk copy for `GL_RG8` +
 *   `GL_UNPACK_ROW_LENGTH` GPU upload (~0.3ms on Snapdragon).
 */
class H264Decoder(
    val width: Int,
    val height: Int,
    private val tagName: String = "main",
    private val onDecoded: (Yuv420Planes) -> Unit,
    private val onError: (Exception) -> Unit = {},
) : Closeable {

    private class PendingInput(val data: ByteArray, val frameId: Long)

    private val lock = Any()
    private val closed = AtomicBoolean(false)
    private var codec: MediaCodec? = null
    private var seenKeyframe = false
    private var loggedPlaneLayout = false
    private var latchedSemiPlanar: YuvLayout? = null
    private var rowScratch = ByteArray(maxOf(width * 2, 4096))
    private var packedScratch = ByteArray(maxOf(width, 2048))

    private val pendingInputs = ArrayDeque<PendingInput>(8)
    private val availableInputIndices = ArrayDeque<Int>(16)
    private val submitTimeNs = ConcurrentHashMap<Long, Long>()

    // Ring of 4 reusable direct plane buffers (1 uploading on GL + 1 pending in DualStreamDecoder +
    // 1 extracting + 1 spare) saves ~28MB off-heap RAM vs 6 slots with zero race risk.
    private val ring = Array(4) { Yuv420Planes.allocate(width, height) }
    private var ringCursor = 0

    @Volatile
    var lastExtractMs: Float = 0f
        private set

    @Volatile
    var lastCodecWaitMs: Float = 0f
        private set

    private val callbackThread = HandlerThread("gliff-dec-$tagName", Process.THREAD_PRIORITY_URGENT_DISPLAY).apply {
        start()
    }
    private val callbackHandler = Handler(callbackThread.looper)

    private fun startCodec() {
        val preferredName = selectBestAvcDecoderName()
        val c = if (preferredName != null) {
            runCatching { MediaCodec.createByCodecName(preferredName) }
                .getOrElse { MediaCodec.createDecoderByType(MediaFormat.MIMETYPE_VIDEO_AVC) }
        } else {
            MediaCodec.createDecoderByType(MediaFormat.MIMETYPE_VIDEO_AVC)
        }
        c.setCallback(codecCallback, callbackHandler)

        val configured = tryConfigure(c, lowLatency = true, operatingRate = true, vendorKeys = true) ||
            tryConfigure(c, lowLatency = true, operatingRate = true, vendorKeys = false) ||
            tryConfigure(c, lowLatency = true, operatingRate = false, vendorKeys = false) ||
            tryConfigure(c, lowLatency = false, operatingRate = false, vendorKeys = false)
        if (!configured) {
            runCatching { c.release() }
            throw IllegalStateException("[$tagName] Unable to configure H.264 MediaCodec for ${width}x${height}")
        }
        synchronized(lock) {
            codec = c
        }
        c.start()
        Log.i(TAG, "[$tagName] Async MediaCodec started: ${c.name} (${width}x${height})")
    }

    private fun selectBestAvcDecoderName(): String? {
        val list = MediaCodecList(MediaCodecList.REGULAR_CODECS)
        var bestLowLatencyHw: String? = null
        var bestHw: String? = null
        for (info in list.codecInfos) {
            if (info.isEncoder) continue
            if (!info.supportedTypes.any { it.equals(MediaFormat.MIMETYPE_VIDEO_AVC, ignoreCase = true) }) continue
            val name = info.name
            if (name.contains(".secure", ignoreCase = true)) continue
            val isHw = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                info.isHardwareAccelerated
            } else {
                !name.startsWith("OMX.google.", ignoreCase = true) && !name.startsWith("c2.android.", ignoreCase = true)
            }
            val caps = runCatching { info.getCapabilitiesForType(MediaFormat.MIMETYPE_VIDEO_AVC) }.getOrNull()
            val supportsLowLatency = (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R &&
                caps?.isFeatureSupported(MediaCodecInfo.CodecCapabilities.FEATURE_LowLatency) == true) ||
                name.contains("low_latency", ignoreCase = true) ||
                name.contains("lowlatency", ignoreCase = true)
            if (isHw && supportsLowLatency) {
                bestLowLatencyHw = name
                break
            }
            if (isHw && bestHw == null) {
                bestHw = name
            }
        }
        return bestLowLatencyHw ?: bestHw
    }

    private fun tryConfigure(
        c: MediaCodec,
        lowLatency: Boolean,
        operatingRate: Boolean,
        vendorKeys: Boolean,
    ): Boolean {
        return try {
            c.configure(buildFormat(lowLatency, operatingRate, vendorKeys), null, null, 0)
            true
        } catch (e: Exception) {
            Log.w(TAG, "[$tagName] configure(lowLatency=$lowLatency, opRate=$operatingRate, vendor=$vendorKeys) failed: ${e.message}")
            runCatching { c.reset() }
            c.setCallback(codecCallback, callbackHandler)
            false
        }
    }

    private fun buildFormat(
        enableLowLatency: Boolean,
        enableOperatingRate: Boolean,
        enableVendorKeys: Boolean,
    ): MediaFormat {
        return MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, width, height).apply {
            setInteger(
                MediaFormat.KEY_COLOR_FORMAT,
                MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Flexible,
            )
            setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, maxOf(width * height * 3 / 2, 2 * 1024 * 1024))
            setInteger(MediaFormat.KEY_PRIORITY, 0)
            setInteger(MediaFormat.KEY_FRAME_RATE, 60)
            if (enableOperatingRate) {
                // Keep Qualcomm/Exynos video decoder clocks spun up instead of 1fps power-gating.
                setInteger(MediaFormat.KEY_OPERATING_RATE, 240)
            }
            if (enableLowLatency && Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                setInteger(MediaFormat.KEY_LOW_LATENCY, 1)
            }
            if (enableVendorKeys) {
                // Output frames in decode order with 0 reorder delay (gliff never uses B-frames).
                setInteger("vendor.qti-ext-dec-low-latency.enable", 1)
                setInteger("vendor.qti-ext-dec-picture-order.enable", 1)
                setInteger("vendor.low-latency.enable", 1)
            }
        }
    }

    /**
     * Non-blocking submit of one H.264 Annex-B access unit (`ptsUs = frameId`).
     * Decoded output arrives asynchronously via [onDecoded].
     */
    fun submit(annexB: ByteArray, frameId: Long, isKeyframe: Boolean) {
        if (closed.get() || annexB.isEmpty()) return

        synchronized(lock) {
            if (closed.get()) return
            if (!seenKeyframe) {
                if (!isKeyframe && !containsSpsOrIdr(annexB)) return
                seenKeyframe = true
            }
            submitTimeNs[frameId] = System.nanoTime()
            if (submitTimeNs.size > 32) {
                val cutoff = frameId - 24
                submitTimeNs.keys.removeAll { it < cutoff }
            }
            // Cap pending input queue so transient codec stalls can never build unbounded latency.
            if (pendingInputs.size >= MAX_PENDING_INPUTS) {
                if (isKeyframe) {
                    pendingInputs.clear()
                } else {
                    return
                }
            }
            pendingInputs.addLast(PendingInput(annexB, frameId))
            feedAvailableLocked()
        }
    }

    private fun feedAvailableLocked() {
        val c = codec ?: return
        while (pendingInputs.isNotEmpty() && availableInputIndices.isNotEmpty()) {
            val inIdx = availableInputIndices.removeFirst()
            val item = pendingInputs.removeFirst()
            try {
                val inBuf = c.getInputBuffer(inIdx)
                if (inBuf == null) {
                    c.queueInputBuffer(inIdx, 0, 0, item.frameId, 0)
                } else {
                    inBuf.clear()
                    if (inBuf.capacity() < item.data.size) {
                        Log.w(TAG, "[$tagName] Input buffer too small (${inBuf.capacity()} < ${item.data.size})")
                        c.queueInputBuffer(inIdx, 0, 0, item.frameId, 0)
                    } else {
                        inBuf.put(item.data)
                        c.queueInputBuffer(inIdx, 0, item.data.size, item.frameId, 0)
                    }
                }
            } catch (e: Exception) {
                if (!closed.get()) {
                    Log.w(TAG, "[$tagName] queueInputBuffer failed: ${e.message}")
                    onError(e)
                }
                return
            }
        }
    }

    private val codecCallback = object : MediaCodec.Callback() {
        override fun onInputBufferAvailable(c: MediaCodec, index: Int) {
            if (closed.get()) return
            synchronized(lock) {
                if (closed.get() || codec !== c) return
                availableInputIndices.addLast(index)
                feedAvailableLocked()
            }
        }

        override fun onOutputBufferAvailable(c: MediaCodec, index: Int, info: MediaCodec.BufferInfo) {
            if (closed.get()) {
                runCatching { c.releaseOutputBuffer(index, false) }
                return
            }
            val fid = info.presentationTimeUs
            submitTimeNs.remove(fid)?.let { tSub ->
                lastCodecWaitMs = (System.nanoTime() - tSub) / 1_000_000f
            }
            var planes: Yuv420Planes? = null
            try {
                val image = c.getOutputImage(index)
                if (image != null) {
                    try {
                        val tEx0 = System.nanoTime()
                        planes = extractPlanes(image, fid)
                        lastExtractMs = (System.nanoTime() - tEx0) / 1_000_000f
                    } finally {
                        image.close()
                    }
                }
            } catch (e: Exception) {
                if (!closed.get()) {
                    Log.w(TAG, "[$tagName] Output extract failed: ${e.message}")
                    onError(e)
                }
            } finally {
                runCatching { c.releaseOutputBuffer(index, false) }
            }
            if (planes != null && !closed.get()) {
                onDecoded(planes)
            }
        }

        override fun onError(c: MediaCodec, e: MediaCodec.CodecException) {
            if (!closed.get()) {
                Log.w(TAG, "[$tagName] MediaCodec async error: ${e.message}", e)
                onError(e)
            }
        }

        override fun onOutputFormatChanged(c: MediaCodec, format: MediaFormat) {
            Log.d(TAG, "[$tagName] Output format changed: $format")
        }
    }

    init {
        startCodec()
    }

    private fun extractPlanes(image: Image, frameId: Long): Yuv420Planes {
        val crop = image.cropRect
        val cropL = crop.left.coerceAtLeast(0)
        val cropT = crop.top.coerceAtLeast(0)
        val imgW = minOf(crop.width(), width)
        val imgH = minOf(crop.height(), height)

        val slot = ring[ringCursor]
        ringCursor = (ringCursor + 1) % ring.size

        val planes = image.planes
        val yPlane = planes[0]
        val uPlane = planes[1]
        val vPlane = planes[2]

        if (!loggedPlaneLayout) {
            loggedPlaneLayout = true
            Log.i(
                "GliffPerf",
                "[$tagName] Output layout ${width}x${height} crop=${crop.width()}x${crop.height()} " +
                    "Y(rs=${yPlane.rowStride},ps=${yPlane.pixelStride},cap=${yPlane.buffer.capacity()}) " +
                    "U(rs=${uPlane.rowStride},ps=${uPlane.pixelStride},cap=${uPlane.buffer.capacity()}) " +
                    "V(rs=${vPlane.rowStride},ps=${vPlane.pixelStride},cap=${vPlane.buffer.capacity()})",
            )
        }

        // Fast zero-deinterleave path: bulk memcpy Y + interleaved UV directly for GL_RG8 +
        // GL_UNPACK_ROW_LENGTH when top-left crop is 0 and dimensions fit the stream.
        if (cropL == 0 && cropT == 0 && imgW == width && imgH == height &&
            yPlane.pixelStride == 1 && yPlane.rowStride >= width &&
            uPlane.pixelStride == 2 && vPlane.pixelStride == 2 &&
            uPlane.rowStride == vPlane.rowStride && uPlane.rowStride >= width && (uPlane.rowStride and 1) == 0
        ) {
            val detected = latchedSemiPlanar ?: detectSemiPlanarLayout(
                uBuf = uPlane.buffer,
                vBuf = vPlane.buffer,
                rowStride = uPlane.rowStride,
                width = width,
                height = height,
            ).also { layout ->
                if (layout != null && layout != YuvLayout.PLANAR_I420) {
                    val uCap = uPlane.buffer.capacity()
                    val vCap = vPlane.buffer.capacity()
                    if (uCap != vCap || hasDistinctChroma(uPlane.buffer, vPlane.buffer, uPlane.rowStride, width, height)) {
                        latchedSemiPlanar = layout
                        Log.i("GliffPerf", "[$tagName] Latched native semi-planar GPU path: $layout")
                    }
                }
            }
            if (detected == YuvLayout.SEMI_PLANAR_NV12 || detected == YuvLayout.SEMI_PLANAR_NV21) {
                val isNv12 = detected == YuvLayout.SEMI_PLANAR_NV12
                val yNeeded = (height - 1) * yPlane.rowStride + width
                val hh = height / 2
                val uvNeeded = (hh - 1) * uPlane.rowStride + width
                val yDst = slot.ensureYCapacity(yNeeded)
                val uvDst = slot.ensureUCapacity(uvNeeded)

                val ySrc = yPlane.buffer
                val yCopy = minOf(ySrc.capacity(), yNeeded)
                yDst.clear()
                ySrc.position(0)
                ySrc.limit(yCopy)
                yDst.put(ySrc)
                while (yDst.position() < yNeeded) yDst.put(0)
                yDst.flip()

                val leadBuf = if (isNv12) uPlane.buffer else vPlane.buffer
                val trailBuf = if (isNv12) vPlane.buffer else uPlane.buffer
                val uvCopy = minOf(leadBuf.capacity(), uvNeeded)
                uvDst.clear()
                leadBuf.position(0)
                leadBuf.limit(uvCopy)
                uvDst.put(leadBuf)
                if (uvDst.position() == uvNeeded - 1) {
                    val lastTrailIdx = (hh - 1) * uPlane.rowStride + width - 2
                    val tail = if (lastTrailIdx in 0 until trailBuf.capacity()) trailBuf.get(lastTrailIdx) else 128.toByte()
                    uvDst.put(tail)
                }
                while (uvDst.position() < uvNeeded) uvDst.put(128.toByte())
                uvDst.flip()

                return Yuv420Planes(
                    width = width,
                    height = height,
                    y = yDst,
                    u = uvDst,
                    v = slot.v,
                    frameId = frameId,
                    layout = detected,
                    yRowStride = yPlane.rowStride,
                    uvRowStride = uPlane.rowStride,
                )
            }
        }

        // Fast planar I420 path with stride preservation when cropL == 0 && cropT == 0.
        if (cropL == 0 && cropT == 0 && imgW == width && imgH == height &&
            yPlane.pixelStride == 1 && uPlane.pixelStride == 1 && vPlane.pixelStride == 1 &&
            yPlane.rowStride >= width && uPlane.rowStride >= width / 2 && vPlane.rowStride == uPlane.rowStride
        ) {
            val hw = width / 2
            val hh = height / 2
            val yNeeded = (height - 1) * yPlane.rowStride + width
            val uvNeeded = (hh - 1) * uPlane.rowStride + hw
            val yDst = slot.ensureYCapacity(yNeeded)
            val uDst = slot.ensureUCapacity(uvNeeded)
            val vDst = slot.ensureVCapacity(uvNeeded)
            bulkCopy(yPlane.buffer, yDst, yNeeded, 0)
            bulkCopy(uPlane.buffer, uDst, uvNeeded, 128.toByte())
            bulkCopy(vPlane.buffer, vDst, uvNeeded, 128.toByte())
            return Yuv420Planes(
                width = width,
                height = height,
                y = yDst,
                u = uDst,
                v = vDst,
                frameId = frameId,
                layout = YuvLayout.PLANAR_I420,
                yRowStride = yPlane.rowStride,
                uvRowStride = uPlane.rowStride,
            )
        }

        // Generic fallback for non-zero crop rects or non-contiguous UV buffers.
        val yDst = slot.ensureYCapacity(width * height)
        val uDst = slot.ensureUCapacity((width / 2) * (height / 2))
        val vDst = slot.ensureVCapacity((width / 2) * (height / 2))
        copyPlane(yPlane, cropL, cropT, imgW, imgH, yDst, width, height)
        copyPlane(uPlane, cropL / 2, cropT / 2, imgW / 2, imgH / 2, uDst, width / 2, height / 2)
        copyPlane(vPlane, cropL / 2, cropT / 2, imgW / 2, imgH / 2, vDst, width / 2, height / 2)
        return Yuv420Planes(
            width = width,
            height = height,
            y = yDst,
            u = uDst,
            v = vDst,
            frameId = frameId,
            layout = YuvLayout.PLANAR_I420,
            yRowStride = width,
            uvRowStride = width / 2,
        )
    }

    private fun bulkCopy(src: ByteBuffer, dst: ByteBuffer, needed: Int, pad: Byte) {
        val toCopy = minOf(src.capacity(), needed)
        dst.clear()
        src.position(0)
        src.limit(toCopy)
        dst.put(src)
        while (dst.position() < needed) dst.put(pad)
        dst.flip()
    }

    private fun copyPlane(
        plane: Image.Plane,
        cropX: Int,
        cropY: Int,
        copyW: Int,
        copyH: Int,
        dst: ByteBuffer,
        dstW: Int,
        dstH: Int,
    ) {
        val src = plane.buffer
        val rowStride = plane.rowStride
        val pixelStride = plane.pixelStride

        dst.clear()
        val dstLimit = dstW * dstH

        if (pixelStride == 1 && rowStride == dstW && cropX == 0 && cropY == 0 && copyW == dstW && copyH == dstH) {
            src.position(0)
            src.limit(minOf(src.capacity(), dstLimit))
            dst.put(src)
            dst.flip()
            return
        }

        val neededScratch = maxOf(rowStride, dstW)
        if (rowScratch.size < neededScratch) {
            rowScratch = ByteArray(neededScratch)
        }

        val srcCap = src.capacity()
        if (pixelStride == 1) {
            for (row in 0 until copyH) {
                val srcPos = (cropY + row) * rowStride + cropX
                val available = (srcCap - srcPos).coerceAtLeast(0)
                val toRead = minOf(copyW, available)
                if (toRead > 0) {
                    src.position(srcPos)
                    src.get(rowScratch, 0, toRead)
                    dst.put(rowScratch, 0, toRead)
                }
                if (toRead < dstW) {
                    for (pad in toRead until dstW) dst.put(0)
                }
            }
        } else {
            val rowBytesNeeded = (copyW - 1) * pixelStride + 1
            if (packedScratch.size < dstW) {
                packedScratch = ByteArray(dstW)
            }
            val packedRow = packedScratch
            for (row in 0 until copyH) {
                val srcPos = (cropY + row) * rowStride + cropX * pixelStride
                val available = (srcCap - srcPos).coerceAtLeast(0)
                val toRead = minOf(rowBytesNeeded, available)
                if (toRead > 0) {
                    src.position(srcPos)
                    src.get(rowScratch, 0, toRead)
                    var outCol = 0
                    var srcCol = 0
                    while (outCol < copyW && srcCol < toRead) {
                        packedRow[outCol++] = rowScratch[srcCol]
                        srcCol += pixelStride
                    }
                    while (outCol < dstW) packedRow[outCol++] = 0
                } else {
                    packedRow.fill(0)
                }
                dst.put(packedRow, 0, dstW)
            }
        }

        while (dst.position() < dstLimit) {
            dst.put(0)
        }
        dst.flip()
    }

    override fun close() {
        if (!closed.compareAndSet(false, true)) return
        val c: MediaCodec?
        synchronized(lock) {
            c = codec
            codec = null
            pendingInputs.clear()
            availableInputIndices.clear()
        }
        if (c != null) {
            runCatching { c.stop() }
            runCatching { c.release() }
        }
        callbackThread.quitSafely()
    }

    companion object {
        private const val TAG = "GliffH264"
        private const val MAX_PENDING_INPUTS = 16

        internal fun detectSemiPlanarLayout(
            uBuf: ByteBuffer,
            vBuf: ByteBuffer,
            rowStride: Int,
            width: Int,
            height: Int,
        ): YuvLayout? {
            val uCap = uBuf.capacity()
            val vCap = vBuf.capacity()
            if (uCap == vCap + 1) return YuvLayout.SEMI_PLANAR_NV12
            if (vCap == uCap + 1) return YuvLayout.SEMI_PLANAR_NV21

            val hh = (height / 2).coerceAtLeast(1)
            val hw = (width / 2).coerceAtLeast(1)
            val minCap = minOf(uCap, vCap)
            if (minCap < 4) return null

            var nv12Bad = 0
            var nv21Bad = 0
            val rowStep = (hh / 8).coerceAtLeast(1)
            val colStep = (hw / 8).coerceAtLeast(1)
            var r = 0
            while (r < hh) {
                var c = 0
                while (c < hw) {
                    val off = r * rowStride + c * 2
                    if (off + 2 < minCap) {
                        if (uBuf.get(off + 1) != vBuf.get(off) || vBuf.get(off + 1) != uBuf.get(off + 2)) {
                            nv12Bad++
                        }
                        if (vBuf.get(off + 1) != uBuf.get(off) || uBuf.get(off + 1) != vBuf.get(off + 2)) {
                            nv21Bad++
                        }
                    }
                    c += colStep
                }
                r += rowStep
            }
            return when {
                nv12Bad == 0 && nv21Bad > 0 -> YuvLayout.SEMI_PLANAR_NV12
                nv21Bad == 0 && nv12Bad > 0 -> YuvLayout.SEMI_PLANAR_NV21
                nv12Bad == 0 && nv21Bad == 0 -> YuvLayout.SEMI_PLANAR_NV12
                else -> null
            }
        }

        private fun hasDistinctChroma(
            uBuf: ByteBuffer,
            vBuf: ByteBuffer,
            rowStride: Int,
            width: Int,
            height: Int,
        ): Boolean {
            val hh = (height / 2).coerceAtLeast(1)
            val hw = (width / 2).coerceAtLeast(1)
            val minCap = minOf(uBuf.capacity(), vBuf.capacity())
            val rowStep = (hh / 8).coerceAtLeast(1)
            val colStep = (hw / 8).coerceAtLeast(1)
            var r = 0
            while (r < hh) {
                var c = 0
                while (c < hw) {
                    val off = r * rowStride + c * 2
                    if (off + 1 < minCap && uBuf.get(off) != vBuf.get(off)) {
                        return true
                    }
                    c += colStep
                }
                r += rowStep
            }
            return false
        }

        /** Check if an Annex-B buffer contains an SPS (7) or IDR (5) NAL unit. */
        internal fun containsSpsOrIdr(data: ByteArray): Boolean {
            var i = 0
            while (i + 3 < data.size) {
                if (data[i].toInt() == 0 && data[i + 1].toInt() == 0) {
                    val nalStart = when {
                        data[i + 2].toInt() == 1 -> i + 3
                        i + 4 < data.size && data[i + 2].toInt() == 0 && data[i + 3].toInt() == 1 -> i + 4
                        else -> -1
                    }
                    if (nalStart in 0 until data.size) {
                        val nalType = data[nalStart].toInt() and 0x1F
                        if (nalType == 5 || nalType == 7) return true
                        i = nalStart + 1
                        continue
                    }
                }
                i++
            }
            return false
        }
    }
}
