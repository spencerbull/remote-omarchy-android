package com.omarchy.gliff.video

import com.omarchy.gliff.protocol.ChromaMode
import java.io.Closeable
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Coordinates one (`Single420`) or two (`Dual420` / AVC444) asynchronous [H264Decoder]
 * instances and emits matched [DecodedPicture] pairs immediately upon completion — zero
 * polling timeouts and zero idle-drain stalls.
 */
class DualStreamDecoder(
    val width: Int,
    val height: Int,
    val chroma: ChromaMode,
    private val onPictureReady: (DecodedPicture, decodeMs: Float) -> Unit,
    private val onDecoderError: (Exception) -> Unit = {},
) : Closeable {

    val isDual: Boolean = chroma == ChromaMode.Dual420

    private val pairLock = Any()
    private val closed = AtomicBoolean(false)
    private val pendingMain = LinkedHashMap<Long, Yuv420Planes>()
    private val pendingAux = LinkedHashMap<Long, Yuv420Planes>()
    private val frameMeta = LinkedHashMap<Long, FrameGeometry>()
    private val submitTimesNs = LinkedHashMap<Long, Long>()

    private val mainDecoder = H264Decoder(
        width = width,
        height = height,
        tagName = "main",
        onDecoded = { planes -> onPlaneDecoded(isAux = false, planes = planes) },
        onError = { err -> if (!closed.get()) onDecoderError(err) },
    )
    private val auxDecoder: H264Decoder? = if (isDual) {
        H264Decoder(
            width = width,
            height = height,
            tagName = "aux",
            onDecoded = { planes -> onPlaneDecoded(isAux = true, planes = planes) },
            onError = { err -> if (!closed.get()) onDecoderError(err) },
        )
    } else {
        null
    }

    val lastMainWaitMs: Float get() = mainDecoder.lastCodecWaitMs
    val lastMainCopyMs: Float get() = mainDecoder.lastExtractMs
    val lastAuxWaitMs: Float get() = auxDecoder?.lastCodecWaitMs ?: 0f
    val lastAuxCopyMs: Float get() = auxDecoder?.lastExtractMs ?: 0f

    data class FrameGeometry(
        val viewWidth: Int,
        val viewHeight: Int,
        val scaleMilli: Int,
    )

    /** Non-blocking submit of one network frame (main + optional aux) to both async codecs. */
    fun submit(
        frameId: Long,
        mainData: ByteArray,
        auxData: ByteArray?,
        isKeyframe: Boolean,
        geometry: FrameGeometry,
    ) {
        if (closed.get()) return
        synchronized(pairLock) {
            frameMeta[frameId] = geometry
            submitTimesNs[frameId] = System.nanoTime()
            trimMap(frameMeta, 16)
            trimMap(submitTimesNs, 16)
        }
        mainDecoder.submit(mainData, frameId, isKeyframe)
        val auxDec = auxDecoder
        if (auxDec != null && auxData != null && auxData.isNotEmpty()) {
            auxDec.submit(auxData, frameId, isKeyframe)
        }
    }

    private fun onPlaneDecoded(isAux: Boolean, planes: Yuv420Planes) {
        if (closed.get()) return
        var ready: DecodedPicture? = null
        var totalMs = 0f
        synchronized(pairLock) {
            if (closed.get()) return
            if (isAux) {
                pendingAux[planes.frameId] = planes
                trimMap(pendingAux, 6)
            } else {
                pendingMain[planes.frameId] = planes
                trimMap(pendingMain, 6)
            }
            val pair = takeReadyLocked()
            if (pair != null) {
                ready = pair.first
                totalMs = pair.second
            }
        }
        val pic = ready
        if (pic != null && !closed.get()) {
            onPictureReady(pic, totalMs)
        }
    }

    private fun takeReadyLocked(): Pair<DecodedPicture, Float>? {
        if (!isDual) {
            val entry = pendingMain.entries.lastOrNull() ?: return null
            pendingMain.clear()
            val id = entry.key
            val geom = frameMeta.remove(id) ?: FrameGeometry(width, height, 1000)
            val startNs = submitTimesNs.remove(id)
            val elapsedMs = if (startNs != null) (System.nanoTime() - startNs) / 1_000_000f else 0f
            return DecodedPicture(
                frameId = id,
                streamWidth = width,
                streamHeight = height,
                viewWidth = geom.viewWidth,
                viewHeight = geom.viewHeight,
                scaleMilli = geom.scaleMilli,
                main = entry.value,
                aux = null,
            ) to elapsedMs
        }

        // Find newest frameId present in both main and aux.
        var matchedId: Long? = null
        for (id in pendingMain.keys) {
            if (pendingAux.containsKey(id)) {
                matchedId = id
            }
        }
        val id = matchedId ?: return null
        val main = pendingMain.remove(id) ?: return null
        val aux = pendingAux.remove(id) ?: return null
        pendingMain.keys.removeAll { it < id }
        pendingAux.keys.removeAll { it < id }
        val geom = frameMeta.remove(id) ?: FrameGeometry(width, height, 1000)
        val startNs = submitTimesNs.remove(id)
        val elapsedMs = if (startNs != null) (System.nanoTime() - startNs) / 1_000_000f else 0f
        return DecodedPicture(
            frameId = id,
            streamWidth = width,
            streamHeight = height,
            viewWidth = geom.viewWidth,
            viewHeight = geom.viewHeight,
            scaleMilli = geom.scaleMilli,
            main = main,
            aux = aux,
        ) to elapsedMs
    }

    private fun <K, V> trimMap(map: LinkedHashMap<K, V>, maxEntries: Int) {
        while (map.size > maxEntries) {
            val first = map.keys.firstOrNull() ?: break
            map.remove(first)
        }
    }

    override fun close() {
        if (!closed.compareAndSet(false, true)) return
        mainDecoder.close()
        auxDecoder?.close()
        synchronized(pairLock) {
            pendingMain.clear()
            pendingAux.clear()
            frameMeta.clear()
            submitTimesNs.clear()
        }
    }
}
