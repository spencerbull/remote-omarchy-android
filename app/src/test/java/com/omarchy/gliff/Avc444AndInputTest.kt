package com.omarchy.gliff

import com.jcraft.jsch.JSch
import com.jcraft.jsch.KeyPair
import com.omarchy.gliff.input.Evdev
import com.omarchy.gliff.input.TouchController
import com.omarchy.gliff.session.GliffSession
import com.omarchy.gliff.transport.DisplayMode
import com.omarchy.gliff.transport.HostProfile
import com.omarchy.gliff.transport.SshKeyStore
import com.omarchy.gliff.transport.TransportMode
import com.omarchy.gliff.video.Avc444Math
import com.omarchy.gliff.video.H264Decoder
import com.omarchy.gliff.video.ViewportTransform
import com.omarchy.gliff.video.YuvLayout
import java.nio.ByteBuffer
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class Avc444AndInputTest {

    @Test
    fun avc444SplitAndRecombineIsBitExact() {
        for ((w, h) in listOf(4 to 4, 16 to 16, 64 to 32, 320 to 180)) {
            val srcY = ByteArray(w * h) { i -> (i * 7).toByte() }
            val srcU = ByteArray(w * h) { i -> (i * 13 + 1).toByte() }
            val srcV = ByteArray(w * h) { i -> (i * 29 + 2).toByte() }

            val hw = w / 2
            val hh = h / 2
            val mainY = srcY.copyOf()
            val mainU = ByteArray(hw * hh)
            val mainV = ByteArray(hw * hh)
            val auxY = ByteArray(w * h)
            val auxU = ByteArray(hw * hh)
            val auxV = ByteArray(hw * hh)

            // Match crates/gliff-proto/src/chroma.rs split_yuv444
            for (by in 0 until hh) {
                for (bx in 0 until hw) {
                    val sy = 2 * by
                    val idx = by * hw + bx
                    mainU[idx] = srcU[sy * w + 2 * bx]
                    mainV[idx] = srcV[sy * w + 2 * bx]
                    auxU[idx] = srcU[sy * w + 2 * bx + 1]
                    auxV[idx] = srcV[sy * w + 2 * bx + 1]
                }
            }
            for (y in 0 until hh) {
                val srcRow = (2 * y + 1) * w
                System.arraycopy(srcU, srcRow, auxY, y * w, w)
                System.arraycopy(srcV, srcRow, auxY, (hh + y) * w, w)
            }

            val (outY, outU, outV) = Avc444Math.recombine444(
                w, h, mainY, mainU, mainV, auxY, auxU, auxV
            )
            assertArrayEquals("Y mismatch at ${w}x${h}", srcY, outY)
            assertArrayEquals("U mismatch at ${w}x${h}", srcU, outU)
            assertArrayEquals("V mismatch at ${w}x${h}", srcV, outV)
        }
    }

    @Test
    fun bt709BlackAndWhiteConvertAccurately() {
        val (br, bg, bb) = Avc444Math.yuvToRgbBt709(16, 128, 128)
        assertEquals(Triple(0, 0, 0), Triple(br, bg, bb))

        val (wr, wg, wb) = Avc444Math.yuvToRgbBt709(235, 128, 128)
        assertTrue("White should be ~255, got ($wr,$wg,$wb)", wr >= 254 && wg >= 254 && wb >= 254)
    }

    @Test
    fun viewportTransformRoundTripsCenterAndCorners() {
        val vp = ViewportTransform.compute(
            surfaceW = 1080,
            surfaceH = 2400,
            viewW = 1920,
            viewH = 1080,
            logicalW = 1920.0,
            logicalH = 1080.0,
            zoom = 1f,
            panX = 0f,
            panY = 0f,
        )
        val (cx, cy) = vp.screenToLogical(540f, 1200f)
        assertEquals(960.0, cx, 1.0)
        assertEquals(540.0, cy, 1.0)

        val (sx, sy) = vp.logicalToScreen(960.0, 540.0)
        assertEquals(540f, sx, 0.5f)
        assertEquals(1200f, sy, 0.5f)
    }

    @Test
    fun viewportZoomAtPreservesLogicalPointUnderFocalPoint() {
        val base = ViewportTransform.compute(
            surfaceW = 1080,
            surfaceH = 2400,
            viewW = 1080,
            viewH = 2400,
            logicalW = 864.0,
            logicalH = 1920.0,
            zoom = 1f,
            panX = 0f,
            panY = 0f,
        )
        // Pick an off-center focal point on the full-screen remote desktop.
        val focusX = 810f
        val focusY = 720f
        assertTrue(base.containsScreenPoint(focusX, focusY))
        val (beforeLx, beforeLy) = base.screenToLogical(focusX, focusY)

        val zoomed = base.zoomAt(newZoom = 2.5f, focusX = focusX, focusY = focusY, panDx = 0f, panDy = 0f)
        val (afterLx, afterLy) = zoomed.screenToLogical(focusX, focusY)

        assertEquals(2.5f, zoomed.zoom, 0.01f)
        assertEquals("Focal X should remain pinned", beforeLx, afterLx, 2.0)
        assertEquals("Focal Y should remain pinned", beforeLy, afterLy, 2.0)
    }

    @Test
    fun viewportBottomInsetShiftsFrameAboveKeyboardAndRejectsMarginHits() {
        val vp = ViewportTransform.compute(
            surfaceW = 1080,
            surfaceH = 2400,
            viewW = 1920,
            viewH = 1080,
            logicalW = 1920.0,
            logicalH = 1080.0,
            zoom = 1f,
            panX = 0f,
            panY = 0f,
            bottomInsetPx = 900,
        )
        // Usable height is 1500 -> center should be at y = 750 instead of 1200.
        val (_, centerY) = vp.logicalToScreen(960.0, 540.0)
        assertEquals(750f, centerY, 1.0f)
        assertTrue(vp.containsScreenPoint(540f, 750f))
        assertFalse("Top letterbox margin must not be a frame hit", vp.containsScreenPoint(540f, 40f))
        assertFalse("Keyboard inset area must not be a frame hit", vp.containsScreenPoint(540f, 2000f))
    }

    @Test
    fun viewportScalesFullDesktopBetweenTopHudAndKeyboardInPortraitAndLandscape() {
        // Portrait headless desktop (1080x2400) with HUD at top (120px) and Gboard+bar at bottom (1100px)
        val portrait = ViewportTransform.compute(
            surfaceW = 1080,
            surfaceH = 2400,
            viewW = 1080,
            viewH = 2400,
            logicalW = 864.0,
            logicalH = 1920.0,
            zoom = 1f,
            panX = 0f,
            panY = 0f,
            bottomInsetPx = 1100,
            topInsetPx = 120,
        )
        assertEquals(1180, portrait.usableHeight)
        assertEquals(120f, portrait.drawTop, 1f)
        assertEquals(1300f, portrait.drawTop + portrait.drawHeight, 1f)
        assertTrue("Portrait frame must scale down horizontally to fit height", portrait.drawWidth < 600f)

        // Landscape desktop (2400x1080) with deep keyboard (800px = 74% height) + HUD (90px)
        val landscape = ViewportTransform.compute(
            surfaceW = 2400,
            surfaceH = 1080,
            viewW = 2400,
            viewH = 1080,
            logicalW = 1600.0,
            logicalH = 720.0,
            zoom = 1f,
            panX = 0f,
            panY = 0f,
            bottomInsetPx = 800,
            topInsetPx = 90,
        )
        assertEquals(190, landscape.usableHeight)
        assertEquals(90f, landscape.drawTop, 1f)
        assertEquals(280f, landscape.drawTop + landscape.drawHeight, 1f)
    }

    @Test
    fun targetGeometryProducesDesktopUsableScalesAcrossDevices() {
        // Standard FHD+ portrait phone (density 2.75 -> 1.25x = 864x1920 logical, not 392px!)
        val fhdPortrait = GliffSession.computeTargetGeometry(1080, 2400, 2.75f)
        assertEquals(Triple(1080, 2400, 1.25f), fhdPortrait)

        // QHD+ portrait phone (density 3.5 -> 1.75x = 823x1783 logical, not 411px!)
        val qhdPortrait = GliffSession.computeTargetGeometry(1440, 3120, 3.5f)
        assertEquals(Triple(1440, 3120, 1.75f), qhdPortrait)

        // FHD+ landscape phone (2400x1080 -> 1.5x = 1600x720 logical)
        val fhdLandscape = GliffSession.computeTargetGeometry(2400, 1080, 2.75f)
        assertEquals(Triple(2400, 1080, 1.5f), fhdLandscape)

        // Foldable inner screen (2160x1856 -> 1.5x = 1440x1237 logical)
        val foldable = GliffSession.computeTargetGeometry(2160, 1856, 2.5f)
        assertEquals(Triple(2160, 1856, 1.5f), foldable)

        // Low-DPI external display (density 1.0 -> stays 1.0x)
        val dex = GliffSession.computeTargetGeometry(1920, 1080, 1.0f)
        assertEquals(Triple(1920, 1080, 1.0f), dex)

        // Explicit user override is respected and odd dimensions become even
        val manual = GliffSession.computeTargetGeometry(1081, 2401, 2.75f, scaleOverride = 2.0f)
        assertEquals(Triple(1080, 2400, 2.0f), manual)
    }

    @Test
    fun trackpadGainRampsSmoothlyWithVelocity() {
        val slow = TouchController.trackpadGain(20.0)
        val medium = TouchController.trackpadGain(300.0)
        val fast = TouchController.trackpadGain(1200.0)
        assertEquals(1.05, slow, 0.01)
        assertTrue("Medium gain ($medium) should exceed slow ($slow)", medium > slow)
        assertTrue("Fast gain ($fast) should exceed medium ($medium)", fast > medium)
        assertEquals(2.60, fast, 0.01)
    }

    @Test
    fun detectSemiPlanarLayoutDistinguishesNv12AndNv21WithEqualCapacity() {
        // Simulate Android 17 Qualcomm MediaImage2 where uBuf.capacity() == vBuf.capacity() == w*h/2 - 1
        val w = 32
        val h = 16
        val uvSize = w * (h / 2)
        val nv12Raw = ByteArray(uvSize) { i -> if (i % 2 == 0) (40 + (i / 2) % 50).toByte() else (180 + (i / 2) % 40).toByte() }
        val uNv12 = ByteBuffer.wrap(nv12Raw, 0, uvSize - 1).slice()
        val vNv12 = ByteBuffer.wrap(nv12Raw, 1, uvSize - 1).slice()
        assertEquals(uNv12.capacity(), vNv12.capacity())
        assertEquals(YuvLayout.SEMI_PLANAR_NV12, H264Decoder.detectSemiPlanarLayout(uNv12, vNv12, w, w, h))

        // NV21: V leads at offset 0, U follows at offset 1
        val vNv21 = ByteBuffer.wrap(nv12Raw, 0, uvSize - 1).slice()
        val uNv21 = ByteBuffer.wrap(nv12Raw, 1, uvSize - 1).slice()
        assertEquals(YuvLayout.SEMI_PLANAR_NV21, H264Decoder.detectSemiPlanarLayout(uNv21, vNv21, w, w, h))
    }

    @Test
    fun quickAddressParsingCoversSshAndTcp() {
        val ssh = HostProfile.parseQuickAddress("alice@omarchy-box.ts.net")
        assertNotNull(ssh)
        assertEquals(TransportMode.SSH, ssh!!.transport)
        assertEquals("alice", ssh.username)
        assertEquals("omarchy-box.ts.net", ssh.host)
        assertEquals(22, ssh.port)

        val tcp = HostProfile.parseQuickAddress("tcp://100.64.0.10:9000")
        assertNotNull(tcp)
        assertEquals(TransportMode.TCP, tcp!!.transport)
        assertEquals("100.64.0.10", tcp.host)
        assertEquals(9000, tcp.port)

        val hostWithPort = HostProfile.parseQuickAddress("100.64.0.10:9000")
        assertNotNull(hostWithPort)
        assertEquals(TransportMode.TCP, hostWithPort!!.transport)
    }

    @Test
    fun serverCommandQuotesNamedOutputsSafely() {
        val p = HostProfile(
            displayMode = DisplayMode.MIRROR_NAMED,
            outputName = "DP-1;rm -rf /",
            lowBandwidth = true,
        )
        assertEquals("gliff-server --stdio --output 'DP-1;rm -rf /' --low-bandwidth", p.buildServerCommand())
    }

    @Test
    fun evdevCharMappingHandlesLowerUpperAndSymbols() {
        assertEquals(Evdev.KeyStroke(Evdev.KEY_A, false), Evdev.fromAsciiChar('a'))
        assertEquals(Evdev.KeyStroke(Evdev.KEY_A, true), Evdev.fromAsciiChar('A'))
        assertEquals(Evdev.KeyStroke(Evdev.KEY_2, true), Evdev.fromAsciiChar('@'))
        assertEquals(Evdev.KeyStroke(Evdev.KEY_ENTER, false), Evdev.fromAsciiChar('\n'))
    }

    @Test
    fun generatedOpenSshEd25519KeyLoadsAndSignsInJsch() {
        val (pem, pubLine) = SshKeyStore.generateOpenSshEd25519("gliff-test")
        assertTrue(pem.startsWith("-----BEGIN OPENSSH PRIVATE KEY-----"))
        assertTrue(pubLine.startsWith("ssh-ed25519 "))

        val jsch = JSch()
        val kp = KeyPair.load(jsch, pem.toByteArray(Charsets.UTF_8), null)
        try {
            assertEquals(KeyPair.ED25519, kp.keyType)
            val data = "gliff-handshake-challenge".toByteArray()
            val sig = kp.getSignature(data)
            assertNotNull(sig)
            assertTrue(sig.isNotEmpty())
        } finally {
            kp.dispose()
        }
    }
}
