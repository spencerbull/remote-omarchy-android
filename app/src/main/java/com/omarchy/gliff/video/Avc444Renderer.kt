package com.omarchy.gliff.video

import android.content.Context
import android.opengl.GLES30
import android.opengl.GLSurfaceView
import android.os.Build
import android.util.Log
import android.view.Surface
import android.view.SurfaceHolder
import java.nio.ByteBuffer
import java.nio.ByteOrder
import javax.microedition.khronos.egl.EGLConfig
import javax.microedition.khronos.opengles.GL10

/**
 * Exact viewport transform between Android screen pixels and remote desktop logical coordinates.
 * Shared by the OpenGL renderer and the touch/trackpad controller so clicks align to the sub-pixel.
 */
data class ViewportTransform(
    val surfaceWidth: Int = 1,
    val surfaceHeight: Int = 1,
    /** Top pixels reserved for the HUD pill when the viewport is shrunk for the keyboard. */
    val topInsetPx: Int = 0,
    /** Bottom pixels obscured by the soft keyboard + accessory bar. */
    val bottomInsetPx: Int = 0,
    val viewWidth: Int = 1,
    val viewHeight: Int = 1,
    val logicalWidth: Double = 1.0,
    val logicalHeight: Double = 1.0,
    /** Display rectangle in Android surface pixels (before user zoom/pan). */
    val baseLeft: Float = 0f,
    val baseTop: Float = 0f,
    val baseWidth: Float = 1f,
    val baseHeight: Float = 1f,
    /** User pinch-zoom (`1.0` = fitted to available area, up to `6.0`). */
    val zoom: Float = 1f,
    /** Pan offset in surface pixels relative to centered position. */
    val panX: Float = 0f,
    val panY: Float = 0f,
) {
    val usableHeight: Int get() = (surfaceHeight - topInsetPx - bottomInsetPx).coerceAtLeast(1)

    /** Actual rendered rectangle on screen after zoom and pan. */
    val drawWidth: Float get() = baseWidth * zoom
    val drawHeight: Float get() = baseHeight * zoom
    val drawLeft: Float get() = (surfaceWidth - drawWidth) * 0.5f + panX
    val drawTop: Float get() = topInsetPx + (usableHeight - drawHeight) * 0.5f + panY

    fun containsScreenPoint(sx: Float, sy: Float): Boolean =
        sx >= drawLeft && sx <= drawLeft + drawWidth && sy >= drawTop && sy <= drawTop + drawHeight

    fun screenToLogical(sx: Float, sy: Float): Pair<Double, Double> {
        val u = ((sx - drawLeft) / drawWidth.coerceAtLeast(1f)).coerceIn(0f, 1f)
        val v = ((sy - drawTop) / drawHeight.coerceAtLeast(1f)).coerceIn(0f, 1f)
        return (u * logicalWidth) to (v * logicalHeight)
    }

    fun logicalToScreen(lx: Double, ly: Double): Pair<Float, Float> {
        val u = (lx / logicalWidth.coerceAtLeast(1.0)).toFloat().coerceIn(0f, 1f)
        val v = (ly / logicalHeight.coerceAtLeast(1.0)).toFloat().coerceIn(0f, 1f)
        return (drawLeft + u * drawWidth) to (drawTop + v * drawHeight)
    }

    /**
     * Zoom smoothly around `(focusX, focusY)` (the pinch midpoint) while also applying a
     * concurrent pan delta `(panDx, panDy)`, keeping the point under the user's fingers pinned.
     */
    fun zoomAt(newZoom: Float, focusX: Float, focusY: Float, panDx: Float, panDy: Float): ViewportTransform {
        val clampedZ = newZoom.coerceIn(1f, 6f)
        val u = ((focusX - drawLeft) / drawWidth.coerceAtLeast(1f))
        val v = ((focusY - drawTop) / drawHeight.coerceAtLeast(1f))
        val newDrawW = baseWidth * clampedZ
        val newDrawH = baseHeight * clampedZ
        val targetLeft = focusX + panDx - u * newDrawW
        val targetTop = focusY + panDy - v * newDrawH
        val nextPanX = targetLeft - (surfaceWidth - newDrawW) * 0.5f
        val nextPanY = targetTop - (topInsetPx + (usableHeight - newDrawH) * 0.5f)
        return clamped(clampedZ, nextPanX, nextPanY)
    }

    fun clamped(newZoom: Float, newPanX: Float, newPanY: Float): ViewportTransform {
        val z = newZoom.coerceIn(1f, 6f)
        val dw = baseWidth * z
        val dh = baseHeight * z
        val maxPanX = maxOf(0f, (dw - surfaceWidth) * 0.5f)
        val maxPanY = maxOf(0f, (dh - usableHeight) * 0.5f)
        return copy(
            zoom = z,
            panX = newPanX.coerceIn(-maxPanX, maxPanX),
            panY = newPanY.coerceIn(-maxPanY, maxPanY),
        )
    }

    companion object {
        fun compute(
            surfaceW: Int,
            surfaceH: Int,
            viewW: Int,
            viewH: Int,
            logicalW: Double,
            logicalH: Double,
            zoom: Float,
            panX: Float,
            panY: Float,
            bottomInsetPx: Int = 0,
            topInsetPx: Int = 0,
        ): ViewportTransform {
            val sw = surfaceW.coerceAtLeast(1)
            val sh = surfaceH.coerceAtLeast(1)
            val minUsableH = minOf(sh, 140)
            val topInset = topInsetPx.coerceIn(0, (sh - minUsableH).coerceAtLeast(0))
            val bottomInset = bottomInsetPx.coerceIn(0, (sh - topInset - minUsableH).coerceAtLeast(0))
            val availH = (sh - topInset - bottomInset).coerceAtLeast(1)
            val vw = viewW.coerceAtLeast(1).toFloat()
            val vh = viewH.coerceAtLeast(1).toFloat()
            val fitScale = minOf(sw / vw, availH / vh)
            val bw = vw * fitScale
            val bh = vh * fitScale
            val base = ViewportTransform(
                surfaceWidth = sw,
                surfaceHeight = sh,
                topInsetPx = topInset,
                bottomInsetPx = bottomInset,
                viewWidth = viewW.coerceAtLeast(1),
                viewHeight = viewH.coerceAtLeast(1),
                logicalWidth = logicalW.coerceAtLeast(1.0),
                logicalHeight = logicalH.coerceAtLeast(1.0),
                baseLeft = (sw - bw) * 0.5f,
                baseTop = topInset + (availH - bh) * 0.5f,
                baseWidth = bw,
                baseHeight = bh,
            )
            return base.clamped(zoom, panX, panY)
        }
    }
}

/**
 * OpenGL ES 3.0 renderer implementing gliff's exact AVC444 (`Dual420`) recombination and
 * BT.709 limited-range YUV->RGB conversion on the GPU, plus `Single420` fallback, crisp text
 * scaling, pinch-zoom/pan, and hardware cursor overlay.
 */
class Avc444Renderer : GLSurfaceView.Renderer {

    private val frameLock = Any()
    private var pendingPicture: DecodedPicture? = null
    private var hasUploadedFrame = false
    private var uploadedWidth = 0
    private var uploadedHeight = 0
    private var uploadedHasAux = false
    private var uploadedMainLayout = YuvLayout.PLANAR_I420
    private var uploadedAuxLayout = YuvLayout.PLANAR_I420

    // Dynamic OpenGL clear color synced with the active Omarchy theme's darkBackground.
    private var clearR = 0x13 / 255f
    private var clearG = 0x14 / 255f
    private var clearB = 0x1c / 255f

    // Cursor state (updated from network/touch thread, uploaded on GL thread).
    private var pendingCursor: RemoteCursorShape? = null
    private var cursorUploadBuf: ByteBuffer? = null
    private var cursorWidth = 0
    private var cursorHeight = 0
    private var cursorHotX = 0
    private var cursorHotY = 0
    private var cursorLogicalX = 0.0
    private var cursorLogicalY = 0.0
    private var cursorVisible = false
    private var showLocalFallbackCursor = false

    @Volatile
    var viewport: ViewportTransform = ViewportTransform()
        private set

    private var surfaceW = 1
    private var surfaceH = 1
    private var topInsetPx = 0
    private var bottomInsetPx = 0
    private var viewW = 1
    private var viewH = 1
    private var logicalW = 1.0
    private var logicalH = 1.0
    private var userZoom = 1f
    private var userPanX = 0f
    private var userPanY = 0f

    // GL handles
    private var videoProgram = 0
    private var cursorProgram = 0
    private val yuvTextures = IntArray(6) // mainY, mainU, mainV, auxY, auxU, auxV
    private var cursorTexture = 0
    private var quadVbo = 0

    // Video uniforms
    private var uMainYLoc = -1
    private var uMainULoc = -1
    private var uMainVLoc = -1
    private var uAuxYLoc = -1
    private var uAuxULoc = -1
    private var uAuxVLoc = -1
    private var uStreamSizeLoc = -1
    private var uHasAuxLoc = -1
    private var uMainFormatLoc = -1
    private var uAuxFormatLoc = -1
    private var uFootprintLoc = -1
    private var uScaleOffsetLoc = -1

    // Cursor uniforms
    private var uCursorTexLoc = -1
    private var uCursorRectLoc = -1
    private var uCursorFallbackLoc = -1

    fun submitFrame(picture: DecodedPicture) {
        synchronized(frameLock) {
            pendingPicture = picture
            viewW = picture.viewWidth
            viewH = picture.viewHeight
            logicalW = picture.logicalWidth
            logicalH = picture.logicalHeight
            recomputeViewportLocked()
        }
    }

    fun updateCursorShape(shape: RemoteCursorShape) {
        synchronized(frameLock) {
            pendingCursor = shape
        }
    }

    fun updateCursorPosition(logicalX: Double, logicalY: Double, visible: Boolean, fallback: Boolean) {
        synchronized(frameLock) {
            cursorLogicalX = logicalX
            cursorLogicalY = logicalY
            cursorVisible = visible
            showLocalFallbackCursor = fallback
        }
    }

    fun setZoomPan(zoom: Float, panX: Float, panY: Float) {
        synchronized(frameLock) {
            userZoom = zoom
            userPanX = panX
            userPanY = panY
            recomputeViewportLocked()
            userZoom = viewport.zoom
            userPanX = viewport.panX
            userPanY = viewport.panY
        }
    }

    fun zoomAt(newZoom: Float, focusX: Float, focusY: Float, panDx: Float, panDy: Float): Float {
        synchronized(frameLock) {
            val next = viewport.zoomAt(newZoom, focusX, focusY, panDx, panDy)
            viewport = next
            userZoom = next.zoom
            userPanX = next.panX
            userPanY = next.panY
            return next.zoom
        }
    }

    fun setViewportInsets(topPx: Int, bottomPx: Int) {
        synchronized(frameLock) {
            val nextTop = topPx.coerceAtLeast(0)
            val nextBottom = bottomPx.coerceAtLeast(0)
            if (topInsetPx == nextTop && bottomInsetPx == nextBottom) return
            topInsetPx = nextTop
            bottomInsetPx = nextBottom
            recomputeViewportLocked()
            userZoom = viewport.zoom
            userPanX = viewport.panX
            userPanY = viewport.panY
        }
    }

    fun setBottomInset(insetPx: Int) {
        setViewportInsets(topInsetPx, insetPx)
    }

    fun setClearColor(r: Float, g: Float, b: Float) {
        synchronized(frameLock) {
            clearR = r.coerceIn(0f, 1f)
            clearG = g.coerceIn(0f, 1f)
            clearB = b.coerceIn(0f, 1f)
        }
    }

    fun resetZoom() {
        setZoomPan(1f, 0f, 0f)
    }

    private fun recomputeViewportLocked() {
        viewport = ViewportTransform.compute(
            surfaceW = surfaceW,
            surfaceH = surfaceH,
            viewW = viewW,
            viewH = viewH,
            logicalW = logicalW,
            logicalH = logicalH,
            zoom = userZoom,
            panX = userPanX,
            panY = userPanY,
            bottomInsetPx = bottomInsetPx,
            topInsetPx = topInsetPx,
        )
    }

    override fun onSurfaceCreated(gl: GL10?, config: EGLConfig?) {
        val r: Float
        val g: Float
        val b: Float
        synchronized(frameLock) {
            r = clearR
            g = clearG
            b = clearB
        }
        GLES30.glClearColor(r, g, b, 1.0f)
        GLES30.glDisable(GLES30.GL_DEPTH_TEST)
        GLES30.glPixelStorei(GLES30.GL_UNPACK_ALIGNMENT, 1)

        videoProgram = linkProgram(VIDEO_VERT, VIDEO_FRAG)
        uMainYLoc = GLES30.glGetUniformLocation(videoProgram, "uMainY")
        uMainULoc = GLES30.glGetUniformLocation(videoProgram, "uMainU")
        uMainVLoc = GLES30.glGetUniformLocation(videoProgram, "uMainV")
        uAuxYLoc = GLES30.glGetUniformLocation(videoProgram, "uAuxY")
        uAuxULoc = GLES30.glGetUniformLocation(videoProgram, "uAuxU")
        uAuxVLoc = GLES30.glGetUniformLocation(videoProgram, "uAuxV")
        uStreamSizeLoc = GLES30.glGetUniformLocation(videoProgram, "uStreamSize")
        uHasAuxLoc = GLES30.glGetUniformLocation(videoProgram, "uHasAux")
        uMainFormatLoc = GLES30.glGetUniformLocation(videoProgram, "uMainFormat")
        uAuxFormatLoc = GLES30.glGetUniformLocation(videoProgram, "uAuxFormat")
        uFootprintLoc = GLES30.glGetUniformLocation(videoProgram, "uFootprint")
        uScaleOffsetLoc = GLES30.glGetUniformLocation(videoProgram, "uScaleOffset")

        // Bind static texture-unit sampler uniforms once at program creation.
        GLES30.glUseProgram(videoProgram)
        GLES30.glUniform1i(uMainYLoc, 0)
        GLES30.glUniform1i(uMainULoc, 1)
        GLES30.glUniform1i(uMainVLoc, 2)
        GLES30.glUniform1i(uAuxYLoc, 3)
        GLES30.glUniform1i(uAuxULoc, 4)
        GLES30.glUniform1i(uAuxVLoc, 5)

        cursorProgram = linkProgram(CURSOR_VERT, CURSOR_FRAG)
        uCursorTexLoc = GLES30.glGetUniformLocation(cursorProgram, "uCursorTex")
        uCursorRectLoc = GLES30.glGetUniformLocation(cursorProgram, "uCursorRect")
        uCursorFallbackLoc = GLES30.glGetUniformLocation(cursorProgram, "uFallback")
        GLES30.glUseProgram(cursorProgram)
        GLES30.glUniform1i(uCursorTexLoc, 0)

        GLES30.glGenTextures(6, yuvTextures, 0)
        for (tex in yuvTextures) {
            GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, tex)
            GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MIN_FILTER, GLES30.GL_NEAREST)
            GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MAG_FILTER, GLES30.GL_NEAREST)
            GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_S, GLES30.GL_CLAMP_TO_EDGE)
            GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_T, GLES30.GL_CLAMP_TO_EDGE)
        }

        val cTex = IntArray(1)
        GLES30.glGenTextures(1, cTex, 0)
        cursorTexture = cTex[0]
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, cursorTexture)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MIN_FILTER, GLES30.GL_LINEAR)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MAG_FILTER, GLES30.GL_NEAREST)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_S, GLES30.GL_CLAMP_TO_EDGE)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_T, GLES30.GL_CLAMP_TO_EDGE)

        // Fullscreen unit quad: (posX, posY, texU, texV) in [0..1]
        val quad = floatArrayOf(
            0f, 0f, 0f, 0f,
            1f, 0f, 1f, 0f,
            0f, 1f, 0f, 1f,
            1f, 1f, 1f, 1f,
        )
        val vb = ByteBuffer.allocateDirect(quad.size * 4).order(ByteOrder.nativeOrder()).asFloatBuffer()
        vb.put(quad).position(0)
        val vbos = IntArray(1)
        GLES30.glGenBuffers(1, vbos, 0)
        quadVbo = vbos[0]
        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, quadVbo)
        GLES30.glBufferData(GLES30.GL_ARRAY_BUFFER, quad.size * 4, vb, GLES30.GL_STATIC_DRAW)
        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, 0)

        uploadedWidth = 0
        uploadedHeight = 0
        hasUploadedFrame = false
    }

    override fun onSurfaceChanged(gl: GL10?, width: Int, height: Int) {
        GLES30.glViewport(0, 0, width, height)
        synchronized(frameLock) {
            surfaceW = width.coerceAtLeast(1)
            surfaceH = height.coerceAtLeast(1)
            recomputeViewportLocked()
        }
    }

    override fun onDrawFrame(gl: GL10?) {
        val pic: DecodedPicture?
        val cursorShape: RemoteCursorShape?
        val vp: ViewportTransform
        val cVisible: Boolean
        val cFallback: Boolean
        val cx: Double
        val cy: Double
        val bgR: Float
        val bgG: Float
        val bgB: Float

        synchronized(frameLock) {
            pic = pendingPicture
            pendingPicture = null
            cursorShape = pendingCursor
            pendingCursor = null
            vp = viewport
            cVisible = cursorVisible
            cFallback = showLocalFallbackCursor
            cx = cursorLogicalX
            cy = cursorLogicalY
            bgR = clearR
            bgG = clearG
            bgB = clearB
        }

        GLES30.glClearColor(bgR, bgG, bgB, 1.0f)
        GLES30.glClear(GLES30.GL_COLOR_BUFFER_BIT)

        if (pic != null) {
            val tUp0 = System.nanoTime()
            uploadPicture(pic)
            val upMs = (System.nanoTime() - tUp0) / 1_000_000f
            if (pic.frameId % 30L == 0L) {
                Log.i("GliffPerf", "GL upload ${pic.streamWidth}x${pic.streamHeight} aux=${pic.hasAux}: ${"%.1f".format(upMs)}ms")
            }
        }
        if (cursorShape != null) {
            uploadCursor(cursorShape)
        }
        if (!hasUploadedFrame) return

        // Convert surface pixel rect to NDC [-1, 1] (top-left origin -> GL bottom-left origin).
        val ndcLeft = (vp.drawLeft / vp.surfaceWidth) * 2f - 1f
        val ndcRight = ((vp.drawLeft + vp.drawWidth) / vp.surfaceWidth) * 2f - 1f
        val ndcTop = 1f - (vp.drawTop / vp.surfaceHeight) * 2f
        val ndcBottom = 1f - ((vp.drawTop + vp.drawHeight) / vp.surfaceHeight) * 2f

        GLES30.glDisable(GLES30.GL_BLEND)
        GLES30.glUseProgram(videoProgram)
        GLES30.glUniform4f(uScaleOffsetLoc, ndcLeft, ndcTop, ndcRight - ndcLeft, ndcBottom - ndcTop)
        GLES30.glUniform2i(uStreamSizeLoc, uploadedWidth, uploadedHeight)
        GLES30.glUniform1i(uHasAuxLoc, if (uploadedHasAux) 1 else 0)
        GLES30.glUniform1i(uMainFormatLoc, uploadedMainLayout.shaderCode)
        GLES30.glUniform1i(uAuxFormatLoc, uploadedAuxLayout.shaderCode)
        GLES30.glUniform2f(
            uFootprintLoc,
            uploadedWidth / vp.drawWidth.coerceAtLeast(1f),
            uploadedHeight / vp.drawHeight.coerceAtLeast(1f),
        )

        for (unit in 0 until 6) {
            GLES30.glActiveTexture(GLES30.GL_TEXTURE0 + unit)
            GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, yuvTextures[unit])
        }

        drawQuad()

        if (cVisible) {
            drawCursor(vp, cx, cy, cFallback)
        }
    }

    private fun uploadPicture(pic: DecodedPicture) {
        val w = pic.streamWidth
        val h = pic.streamHeight
        val hw = w / 2
        val hh = h / 2
        val dimChanged = (w != uploadedWidth || h != uploadedHeight)
        val mainRealloc = dimChanged || pic.main.layout != uploadedMainLayout

        uploadR8(yuvTextures[0], w, h, pic.main.yRowStride, pic.main.y, dimChanged)
        if (pic.main.layout == YuvLayout.PLANAR_I420) {
            uploadR8(yuvTextures[1], hw, hh, pic.main.uvRowStride, pic.main.u, mainRealloc)
            uploadR8(yuvTextures[2], hw, hh, pic.main.uvRowStride, pic.main.v, mainRealloc)
        } else {
            uploadRg8(yuvTextures[1], hw, hh, pic.main.uvRowStride / 2, pic.main.u, mainRealloc)
        }
        uploadedMainLayout = pic.main.layout

        val aux = pic.aux
        if (aux != null) {
            val auxRealloc = dimChanged || !uploadedHasAux || aux.layout != uploadedAuxLayout
            uploadR8(yuvTextures[3], w, h, aux.yRowStride, aux.y, dimChanged || !uploadedHasAux)
            if (aux.layout == YuvLayout.PLANAR_I420) {
                uploadR8(yuvTextures[4], hw, hh, aux.uvRowStride, aux.u, auxRealloc)
                uploadR8(yuvTextures[5], hw, hh, aux.uvRowStride, aux.v, auxRealloc)
            } else {
                uploadRg8(yuvTextures[4], hw, hh, aux.uvRowStride / 2, aux.u, auxRealloc)
            }
            uploadedAuxLayout = aux.layout
            uploadedHasAux = true
        } else {
            uploadedHasAux = false
        }

        uploadedWidth = w
        uploadedHeight = h
        hasUploadedFrame = true
    }

    private fun uploadR8(texId: Int, w: Int, h: Int, rowStridePx: Int, buf: ByteBuffer, reallocate: Boolean) {
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, texId)
        GLES30.glPixelStorei(GLES30.GL_UNPACK_ROW_LENGTH, if (rowStridePx > w) rowStridePx else 0)
        buf.position(0)
        if (reallocate) {
            GLES30.glTexImage2D(
                GLES30.GL_TEXTURE_2D,
                0,
                GLES30.GL_R8,
                w,
                h,
                0,
                GLES30.GL_RED,
                GLES30.GL_UNSIGNED_BYTE,
                buf,
            )
        } else {
            GLES30.glTexSubImage2D(
                GLES30.GL_TEXTURE_2D,
                0,
                0,
                0,
                w,
                h,
                GLES30.GL_RED,
                GLES30.GL_UNSIGNED_BYTE,
                buf,
            )
        }
        if (rowStridePx > w) {
            GLES30.glPixelStorei(GLES30.GL_UNPACK_ROW_LENGTH, 0)
        }
    }

    private fun uploadRg8(texId: Int, w: Int, h: Int, rowStrideTexels: Int, buf: ByteBuffer, reallocate: Boolean) {
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, texId)
        GLES30.glPixelStorei(GLES30.GL_UNPACK_ROW_LENGTH, if (rowStrideTexels > w) rowStrideTexels else 0)
        buf.position(0)
        if (reallocate) {
            GLES30.glTexImage2D(
                GLES30.GL_TEXTURE_2D,
                0,
                GLES30.GL_RG8,
                w,
                h,
                0,
                GLES30.GL_RG,
                GLES30.GL_UNSIGNED_BYTE,
                buf,
            )
        } else {
            GLES30.glTexSubImage2D(
                GLES30.GL_TEXTURE_2D,
                0,
                0,
                0,
                w,
                h,
                GLES30.GL_RG,
                GLES30.GL_UNSIGNED_BYTE,
                buf,
            )
        }
        if (rowStrideTexels > w) {
            GLES30.glPixelStorei(GLES30.GL_UNPACK_ROW_LENGTH, 0)
        }
    }

    private fun uploadCursor(shape: RemoteCursorShape) {
        if (shape.width <= 0 || shape.height <= 0 || shape.bgra.size != shape.width * shape.height * 4) {
            cursorWidth = 0
            cursorHeight = 0
            return
        }
        var buf = cursorUploadBuf
        if (buf == null || buf.capacity() < shape.bgra.size) {
            buf = ByteBuffer.allocateDirect(shape.bgra.size)
            cursorUploadBuf = buf
        }
        buf.clear()
        buf.put(shape.bgra).flip()
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, cursorTexture)
        GLES30.glTexImage2D(
            GLES30.GL_TEXTURE_2D,
            0,
            GLES30.GL_RGBA8,
            shape.width,
            shape.height,
            0,
            GLES30.GL_RGBA,
            GLES30.GL_UNSIGNED_BYTE,
            buf,
        )
        cursorWidth = shape.width
        cursorHeight = shape.height
        cursorHotX = shape.hotX
        cursorHotY = shape.hotY
    }

    private fun drawCursor(vp: ViewportTransform, lx: Double, ly: Double, fallback: Boolean) {
        val useBitmap = cursorWidth > 0 && cursorHeight > 0 && !fallback
        val (sx, sy) = vp.logicalToScreen(lx, ly)
        val rawScale = (vp.drawWidth / vp.logicalWidth.toFloat().coerceAtLeast(1f)).coerceAtLeast(0.75f)
        val minDim = minOf(cursorWidth, cursorHeight).coerceAtLeast(1)
        val effScale = if (useBitmap) maxOf(rawScale, 24f / minDim) else 1f
        val cw = if (useBitmap) cursorWidth * effScale else 34f
        val ch = if (useBitmap) cursorHeight * effScale else 34f
        val leftPx = if (useBitmap) sx - cursorHotX * effScale else sx - 3f
        val topPx = if (useBitmap) sy - cursorHotY * effScale else sy - 3f

        val ndcLeft = (leftPx / vp.surfaceWidth) * 2f - 1f
        val ndcRight = ((leftPx + cw) / vp.surfaceWidth) * 2f - 1f
        val ndcTop = 1f - (topPx / vp.surfaceHeight) * 2f
        val ndcBottom = 1f - ((topPx + ch) / vp.surfaceHeight) * 2f

        GLES30.glEnable(GLES30.GL_BLEND)
        GLES30.glBlendFunc(GLES30.GL_ONE, GLES30.GL_ONE_MINUS_SRC_ALPHA)
        GLES30.glUseProgram(cursorProgram)
        GLES30.glUniform4f(uCursorRectLoc, ndcLeft, ndcTop, ndcRight - ndcLeft, ndcBottom - ndcTop)
        GLES30.glUniform1i(uCursorFallbackLoc, if (useBitmap) 0 else 1)
        GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, cursorTexture)
        drawQuad()
        GLES30.glDisable(GLES30.GL_BLEND)
    }

    private fun drawQuad() {
        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, quadVbo)
        GLES30.glEnableVertexAttribArray(0)
        GLES30.glEnableVertexAttribArray(1)
        GLES30.glVertexAttribPointer(0, 2, GLES30.GL_FLOAT, false, 16, 0)
        GLES30.glVertexAttribPointer(1, 2, GLES30.GL_FLOAT, false, 16, 8)
        GLES30.glDrawArrays(GLES30.GL_TRIANGLE_STRIP, 0, 4)
        GLES30.glDisableVertexAttribArray(0)
        GLES30.glDisableVertexAttribArray(1)
        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, 0)
    }

    private fun linkProgram(vertSrc: String, fragSrc: String): Int {
        val vs = compileShader(GLES30.GL_VERTEX_SHADER, vertSrc)
        val fs = compileShader(GLES30.GL_FRAGMENT_SHADER, fragSrc)
        val prog = GLES30.glCreateProgram()
        GLES30.glAttachShader(prog, vs)
        GLES30.glAttachShader(prog, fs)
        GLES30.glLinkProgram(prog)
        val status = IntArray(1)
        GLES30.glGetProgramiv(prog, GLES30.GL_LINK_STATUS, status, 0)
        if (status[0] == 0) {
            val log = GLES30.glGetProgramInfoLog(prog)
            GLES30.glDeleteProgram(prog)
            throw RuntimeException("GL program link failed: $log")
        }
        GLES30.glDeleteShader(vs)
        GLES30.glDeleteShader(fs)
        return prog
    }

    private fun compileShader(type: Int, src: String): Int {
        val shader = GLES30.glCreateShader(type)
        GLES30.glShaderSource(shader, src)
        GLES30.glCompileShader(shader)
        val status = IntArray(1)
        GLES30.glGetShaderiv(shader, GLES30.GL_COMPILE_STATUS, status, 0)
        if (status[0] == 0) {
            val log = GLES30.glGetShaderInfoLog(shader)
            GLES30.glDeleteShader(shader)
            Log.e(TAG, "Shader compile error:\n$log")
            throw RuntimeException("Shader compile failed: $log")
        }
        return shader
    }

    companion object {
        private const val TAG = "GliffGL"

        private const val VIDEO_VERT = """#version 300 es
layout(location = 0) in vec2 aPos;
layout(location = 1) in vec2 aTex;
uniform vec4 uScaleOffset; // (left, top, width, height) in NDC
out vec2 vTex;
void main() {
    vec2 ndc = vec2(uScaleOffset.x + aPos.x * uScaleOffset.z,
                    uScaleOffset.y + aPos.y * uScaleOffset.w);
    gl_Position = vec4(ndc, 0.0, 1.0);
    vTex = aTex;
}
"""

        // Exact AVC444 (Dual420) recombine + BT.709 limited-range conversion matching
        // `crates/gliff-vk/shaders/recombine.comp` and `common.glsl`.
        private const val VIDEO_FRAG = """#version 300 es
precision highp float;
precision highp int;
in vec2 vTex;
out vec4 fragColor;

uniform sampler2D uMainY;
uniform sampler2D uMainU;
uniform sampler2D uMainV;
uniform sampler2D uAuxY;
uniform sampler2D uAuxU;
uniform sampler2D uAuxV;
uniform ivec2 uStreamSize;
uniform int uHasAux;
uniform int uMainFormat;
uniform int uAuxFormat;
uniform vec2 uFootprint;

vec2 fetchUv(sampler2D uTex, sampler2D vTex, int fmt, ivec2 b) {
    if (fmt == 1) {
        return texelFetch(uTex, b, 0).rg;
    } else if (fmt == 2) {
        return texelFetch(uTex, b, 0).gr;
    } else {
        return vec2(texelFetch(uTex, b, 0).r, texelFetch(vTex, b, 0).r);
    }
}

vec3 yuvToRgb(float y8, float u8, float v8) {
    float y = y8 * 255.0 - 16.0;
    float cb = u8 * 255.0 - 128.0;
    float cr = v8 * 255.0 - 128.0;
    vec3 rgb = vec3(
        1.1644 * y + 1.7927 * cr,
        1.1644 * y - 0.2132 * cb - 0.5329 * cr,
        1.1644 * y + 2.1124 * cb
    );
    return clamp(rgb / 255.0, 0.0, 1.0);
}

vec3 samplePixel(ivec2 p) {
    ivec2 c = clamp(p, ivec2(0), uStreamSize - ivec2(1));
    float yVal = texelFetch(uMainY, c, 0).r;
    ivec2 b = c >> 1;
    float uVal;
    float vVal;
    if (uHasAux == 0) {
        vec2 uv = fetchUv(uMainU, uMainV, uMainFormat, b);
        uVal = uv.x;
        vVal = uv.y;
    } else if ((c.y & 1) == 0) {
        if ((c.x & 1) == 0) {
            vec2 uv = fetchUv(uMainU, uMainV, uMainFormat, b);
            uVal = uv.x;
            vVal = uv.y;
        } else {
            vec2 uv = fetchUv(uAuxU, uAuxV, uAuxFormat, b);
            uVal = uv.x;
            vVal = uv.y;
        }
    } else {
        int halfH = uStreamSize.y >> 1;
        uVal = texelFetch(uAuxY, ivec2(c.x, b.y), 0).r;
        vVal = texelFetch(uAuxY, ivec2(c.x, halfH + b.y), 0).r;
    }
    return yuvToRgb(yVal, uVal, vVal);
}

void main() {
    vec2 px = vTex * vec2(uStreamSize);
    float maxFoot = max(uFootprint.x, uFootprint.y);
    if (maxFoot <= 1.05) {
        // 1:1 or zoomed-in: uniform branch keeps 4:4:4 text razor-sharp with zero fwidth() cost.
        fragColor = vec4(samplePixel(ivec2(floor(px))), 1.0);
    } else {
        // Downscaled desktop on phone: 4-tap RGSS box average keeps small text legible.
        vec2 delta = uFootprint * 0.25;
        vec3 acc = samplePixel(ivec2(floor(px + vec2(-delta.x, -delta.y * 0.5))))
                 + samplePixel(ivec2(floor(px + vec2( delta.x,  delta.y * 0.5))))
                 + samplePixel(ivec2(floor(px + vec2( delta.x * 0.5, -delta.y))))
                 + samplePixel(ivec2(floor(px + vec2(-delta.x * 0.5,  delta.y))));
        fragColor = vec4(acc * 0.25, 1.0);
    }
}
"""

        private const val CURSOR_VERT = """#version 300 es
layout(location = 0) in vec2 aPos;
layout(location = 1) in vec2 aTex;
uniform vec4 uCursorRect;
out vec2 vTex;
void main() {
    vec2 ndc = vec2(uCursorRect.x + aPos.x * uCursorRect.z,
                    uCursorRect.y + aPos.y * uCursorRect.w);
    gl_Position = vec4(ndc, 0.0, 1.0);
    vTex = aTex;
}
"""

        // Renders either the remote BGRA cursor bitmap (swizzled to RGBA) or a crisp procedural
        // pointer arrow when no remote cursor shape is active (e.g. Trackpad mode fallback).
        private const val CURSOR_FRAG = """#version 300 es
precision highp float;
in vec2 vTex;
out vec4 fragColor;
uniform sampler2D uCursorTex;
uniform int uFallback;

void main() {
    if (uFallback == 0) {
        // Server sends BGRA premultiplied alpha; swizzle B<->R.
        vec4 c = texture(uCursorTex, vTex);
        fragColor = vec4(c.b, c.g, c.r, c.a);
    } else {
        // Crisp minimal arrow pointer with dark outline and light fill.
        vec2 p = vTex;
        float d1 = p.x - 0.12;
        float d2 = p.y - 0.12;
        float diag = (p.x - 0.12) * 1.15 - (p.y - 0.12) * 0.72;
        float bottom = (p.y - 0.12) - 0.74 + (p.x - 0.12) * 0.35;
        bool inOuter = d1 >= -0.04 && d2 >= -0.04 && diag <= 0.04 && bottom <= 0.04 && (p.x + p.y) <= 1.05;
        bool inInner = d1 >= 0.02 && d2 >= 0.02 && diag <= -0.03 && bottom <= -0.03 && (p.x + p.y) <= 0.96;
        if (inInner) {
            fragColor = vec4(0.95, 0.96, 1.0, 0.95);
        } else if (inOuter) {
            fragColor = vec4(0.05, 0.05, 0.08, 0.95);
        } else {
            discard;
        }
    }
}
"""
    }
}

class Avc444SurfaceView(context: Context) : GLSurfaceView(context) {
    val renderer = Avc444Renderer()

    init {
        setEGLContextClientVersion(3)
        setRenderer(renderer)
        renderMode = RENDERMODE_WHEN_DIRTY
    }

    override fun surfaceChanged(holder: SurfaceHolder, format: Int, w: Int, h: Int) {
        super.surfaceChanged(holder, format, w, h)
        // Hint Samsung / LTPO / ARR displays to stay seamlessly at 60Hz+ instead of dropping
        // to 20Hz between sporadic desktop frames.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            runCatching {
                holder.surface.setFrameRate(
                    60f,
                    Surface.FRAME_RATE_COMPATIBILITY_DEFAULT,
                    Surface.CHANGE_FRAME_RATE_ONLY_IF_SEAMLESS,
                )
            }
        } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            runCatching {
                holder.surface.setFrameRate(60f, Surface.FRAME_RATE_COMPATIBILITY_DEFAULT)
            }
        }
    }

    fun submitFrame(picture: DecodedPicture) {
        renderer.submitFrame(picture)
        requestRender()
    }

    fun updateCursorShape(shape: RemoteCursorShape) {
        renderer.updateCursorShape(shape)
        requestRender()
    }

    fun updateCursorPosition(logicalX: Double, logicalY: Double, visible: Boolean, fallback: Boolean) {
        renderer.updateCursorPosition(logicalX, logicalY, visible, fallback)
        requestRender()
    }

    fun setZoomPan(zoom: Float, panX: Float, panY: Float) {
        renderer.setZoomPan(zoom, panX, panY)
        requestRender()
    }

    fun zoomAt(newZoom: Float, focusX: Float, focusY: Float, panDx: Float, panDy: Float): Float {
        val z = renderer.zoomAt(newZoom, focusX, focusY, panDx, panDy)
        requestRender()
        return z
    }

    fun setViewportInsets(topInsetPx: Int, bottomInsetPx: Int) {
        renderer.setViewportInsets(topInsetPx, bottomInsetPx)
        requestRender()
    }

    fun setBottomInset(insetPx: Int) {
        renderer.setBottomInset(insetPx)
        requestRender()
    }

    fun resetZoom() {
        renderer.resetZoom()
        requestRender()
    }

    fun setClearColor(r: Float, g: Float, b: Float) {
        renderer.setClearColor(r, g, b)
        requestRender()
    }
}
