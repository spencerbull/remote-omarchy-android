package com.omarchy.gliff

import com.omarchy.gliff.transport.SshTransport
import com.omarchy.gliff.ui.OmarchyMode
import com.omarchy.gliff.ui.OmarchyPalette
import com.omarchy.gliff.ui.OmarchyRgb
import com.omarchy.gliff.ui.OmarchyThemes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class OmarchyThemeTest {

    private val catppuccin = """
        mode = "dark"

        accent = "#89b4fa"
        background = "#1e1e2e"
        dark_background = "#161622"
        lighter_background = "#313244"
        foreground = "#cdd6f4"
        red = "#f38ba8"
        yellow = "#f9e2af"
        green = "#a6e3a1"
        blue = "#89b4fa"
    """.trimIndent()

    @Test
    fun parsesQuotedValuesAndInlineComments() {
        val raw = OmarchyPalette.parseColorsToml(
            "accent = \"#644AC9\" # Purple\n" +
                "color0 = '#FFFBEB'\n" +
                "# comment = \"x\"\n" +
                "bare = 12deg\n" +
                "bad key! = \"#112233\"\n"
        )
        assertEquals("#644AC9", raw["accent"])
        assertEquals("#FFFBEB", raw["color0"])
        assertEquals("12deg", raw["bare"])
        assertFalse(raw.containsKey("#comment"))
        assertFalse(raw.containsKey("comment"))
        assertFalse(raw.containsKey("badkey!"))
    }

    @Test
    fun resolvesSemanticPalette() {
        val p = OmarchyPalette.fromColorsToml(catppuccin, legacyLightMarker = false)
        assertNotNull(p)
        p!!
        assertEquals(OmarchyMode.DARK, p.mode)
        assertEquals(OmarchyRgb(0x89, 0xb4, 0xfa), p.accent)
        assertEquals(OmarchyRgb(0x16, 0x16, 0x22), p.darkBackground)
        assertEquals(OmarchyRgb(0x31, 0x32, 0x44), p.lighterBackground)
        assertEquals(OmarchyRgb(0xf3, 0x8b, 0xa8), p.red)
        assertEquals(OmarchyRgb(0xa6, 0xe3, 0xa1), p.green)
        assertEquals(OmarchyRgb(0xf9, 0xe2, 0xaf), p.yellow)
    }

    @Test
    fun fallsBackToAnsiNamesAndDerivedShades() {
        val toml = """
            color0 = "#202020"
            color7 = "#e0e0e0"
            color4 = "#5080ff"
        """.trimIndent()
        val p = OmarchyPalette.fromColorsToml(toml, legacyLightMarker = false)
        assertNotNull(p)
        p!!
        assertEquals(OmarchyRgb(0x20, 0x20, 0x20), p.background)
        assertEquals(OmarchyRgb(0xe0, 0xe0, 0xe0), p.foreground)
        assertEquals(OmarchyRgb(0x50, 0x80, 0xff), p.accent)
        assertEquals(OmarchyRgb(0x20, 0x20, 0x20).mix(OmarchyRgb.BLACK, 0.25f), p.darkBackground)
        assertEquals(OmarchyRgb(0x20, 0x20, 0x20), p.lighterBackground)
        assertEquals(OmarchyMode.DARK, p.mode)
    }

    @Test
    fun modeComesFromKeyThenMarkerThenLuminance() {
        val light = "background = \"#FFFBEB\"\nmode = \"light\"\n"
        assertEquals(OmarchyMode.LIGHT, OmarchyPalette.fromColorsToml(light, false)!!.mode)

        val darkKeyed = "background = \"#FFFBEB\"\nmode = \"dark\"\n"
        assertEquals(OmarchyMode.DARK, OmarchyPalette.fromColorsToml(darkKeyed, true)!!.mode)

        val themeTypeLight = "background = \"#101010\"\ntheme_type = \"light\"\n"
        assertEquals(OmarchyMode.LIGHT, OmarchyPalette.fromColorsToml(themeTypeLight, false)!!.mode)

        val marker = "background = \"#101010\"\n"
        assertEquals(OmarchyMode.LIGHT, OmarchyPalette.fromColorsToml(marker, true)!!.mode)

        val bright = "background = \"#FFFBEB\"\n"
        assertEquals(OmarchyMode.LIGHT, OmarchyPalette.fromColorsToml(bright, false)!!.mode)

        val dim = "background = \"#1e1e2e\"\n"
        assertEquals(OmarchyMode.DARK, OmarchyPalette.fromColorsToml(dim, false)!!.mode)
    }

    @Test
    fun missingBackgroundMeansNoPalette() {
        assertNull(OmarchyPalette.fromColorsToml("accent = \"#ff0000\"\n", false))
        assertNull(OmarchyPalette.fromColorsToml("background = \"blue\"\n", false))
    }

    @Test
    fun textColourMaximisesContrast() {
        assertEquals("#ffffff", OmarchyRgb(0x64, 0x4a, 0xc9).contrastingForegroundCss())
        assertEquals("rgb(0 0 6 / 80%)", OmarchyRgb(0xf9, 0xe2, 0xaf).contrastingForegroundCss())
        assertEquals("rgb(0 0 6 / 80%)", OmarchyRgb(0x7a, 0xa2, 0xf7).contrastingForegroundCss())
        assertEquals("rgb(0 0 6 / 80%)", OmarchyRgb(0x99, 0x99, 0x99).contrastingForegroundCss())
    }

    @Test
    fun rejectsMalformedColoursWithoutPanicking() {
        assertNull(OmarchyRgb.parse("#a\u00e9xxx"))
        assertNull(OmarchyRgb.parse("#1e1e2e80"))
        assertNull(OmarchyRgb.parse("#fff"))
        assertNull(OmarchyRgb.parse("1e1e2e"))
        assertEquals(OmarchyRgb(0x1e, 0x1e, 0x2e), OmarchyRgb.parse("#1E1e2E"))
        assertNull(OmarchyPalette.fromColorsToml("background = \"#a\u00e9xxx\"\n", false))
    }

    @Test
    fun wcagContrastAndMixMathAreAccurate() {
        assertEquals(21.0f, OmarchyRgb.BLACK.contrast(OmarchyRgb.WHITE), 0.05f)
        assertEquals(1.0f, OmarchyRgb.BLACK.contrast(OmarchyRgb.BLACK), 0.001f)
        assertEquals(0.0f, OmarchyRgb.BLACK.luminance(), 0.0001f)
        assertEquals(1.0f, OmarchyRgb.WHITE.luminance(), 0.0001f)
        assertEquals(OmarchyRgb(0, 0, 0), OmarchyRgb.BLACK.mix(OmarchyRgb.WHITE, 0f))
        assertEquals(OmarchyRgb(255, 255, 255), OmarchyRgb.BLACK.mix(OmarchyRgb.WHITE, 1f))
        assertEquals(OmarchyRgb(128, 128, 128), OmarchyRgb.BLACK.mix(OmarchyRgb.WHITE, 0.5f))
    }

    @Test
    fun allBundledOmarchyPresetsParseCleanlyWithCrispContrast() {
        assertTrue("Expected curated Omarchy themes", OmarchyThemes.all.size >= 16)
        val ids = OmarchyThemes.all.map { it.id }
        assertEquals("Preset IDs must be unique", ids.size, ids.toSet().size)

        var darkCount = 0
        var lightCount = 0
        for (preset in OmarchyThemes.all) {
            val palette = OmarchyPalette.fromColorsToml(preset.colorsToml, name = preset.displayName)
            assertNotNull("Preset ${preset.id} failed to parse", palette)
            palette!!

            if (palette.isLight) lightCount++ else darkCount++

            val fgContrast = palette.foreground.contrast(palette.surfaceCardRgb)
            assertTrue(
                "Preset ${preset.id} foreground contrast on card too low: $fgContrast",
                fgContrast >= 4.5f,
            )

            val secondaryContrast = palette.textSecondaryRgb.contrast(palette.surfaceCardRgb)
            assertTrue(
                "Preset ${preset.id} secondary text contrast too low: $secondaryContrast",
                secondaryContrast >= 3.3f,
            )

            val accentFgContrast = palette.accent.contrast(palette.accent.contrastingForeground())
            assertTrue(
                "Preset ${preset.id} accent button text contrast too low: $accentFgContrast",
                accentFgContrast >= 4.0f,
            )
        }

        assertTrue("Should include dark Omarchy themes", darkCount >= 10)
        assertTrue("Should include light Omarchy themes", lightCount >= 3)
    }

    @Test
    fun remoteThemeOutputParserHandlesValidLegacyAndEmptyResponses() {
        val output = """
            NAME:solitude
            LIGHT:0
            ---COLORS---
            mode = "dark"
            background = "#101315"
            dark_background = "#0c0e10"
            foreground = "#cacccc"
            accent = "#798186"
        """.trimIndent()

        val snap = SshTransport.parseRemoteThemeOutput(output)
        assertNotNull(snap)
        snap!!
        assertEquals("solitude", snap.name)
        assertFalse(snap.legacyLightMarker)

        val palette = OmarchyPalette.fromColorsToml(snap.colorsToml, snap.legacyLightMarker, snap.name)
        assertNotNull(palette)
        assertEquals(OmarchyMode.DARK, palette!!.mode)
        assertEquals(OmarchyRgb(0x10, 0x13, 0x15), palette.background)
        assertEquals(OmarchyRgb(0x0c, 0x0e, 0x10), palette.darkBackground)

        val legacyLightOut = """
            NAME:custom-light
            LIGHT:1
            ---COLORS---
            background = "#1a1b26"
            foreground = "#ffffff"
        """.trimIndent()
        val legacySnap = SshTransport.parseRemoteThemeOutput(legacyLightOut)!!
        assertTrue(legacySnap.legacyLightMarker)
        assertEquals(
            OmarchyMode.LIGHT,
            OmarchyPalette.fromColorsToml(legacySnap.colorsToml, legacySnap.legacyLightMarker)!!.mode,
        )

        // Non-Omarchy host produces empty stdout -> returns null cleanly
        assertNull(SshTransport.parseRemoteThemeOutput(""))
        assertNull(SshTransport.parseRemoteThemeOutput("NAME:foo\nLIGHT:0\n---COLORS---\n   \n"))
        assertNull(SshTransport.parseRemoteThemeOutput("some unrelated shell output"))
    }

    @Test
    fun themeLookupAndDisplayNameFormatting() {
        assertEquals("tokyo-night", OmarchyThemes.byId("tokyo-night").id)
        assertEquals("catppuccin-latte", OmarchyThemes.byId("Catppuccin Latte").id)
        assertEquals(OmarchyThemes.DEFAULT_ID, OmarchyThemes.byId("unknown-theme").id)

        assertEquals("Tokyo Night", OmarchyThemes.formatThemeDisplayName("tokyo-night"))
        assertEquals("Catppuccin Latte", OmarchyThemes.formatThemeDisplayName("catppuccin-latte"))
        assertEquals("Osaka Jade", OmarchyThemes.formatThemeDisplayName("osaka-jade"))
        assertEquals("Omarchy", OmarchyThemes.formatThemeDisplayName("   "))
    }
}
