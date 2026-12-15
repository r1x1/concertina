package io.github.r1x1.concertina

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toArgb
import java.io.File
import org.junit.Assert.*
import org.junit.Test

internal fun contrast(a: Color,b: Color): Float {
    val light=maxOf(a.luminance(),b.luminance())
    val dark=minOf(a.luminance(),b.luminance())
    return (light+.05f)/(dark+.05f)
}

class ThemeColorsTest {
    private val themes=ThemeCatalog.parse(sequenceOf(File("src/main/assets/themes/palettes.json"),File("app/src/main/assets/themes/palettes.json"))
        .first {it.exists()}.readText())

    @Test fun systemTerminalUsesMaterialRolesAndModeSpecificAnsiColors() {
        for (theme in ThemeCatalog.deviceThemes) {
            val deviceScheme = if (theme.dark) darkColorScheme() else lightColorScheme()
            val (scheme, palette) = systemThemeColors(theme, deviceScheme)
            assertEquals(theme.dark, palette.dark)
            assertEquals(scheme.surface.toArgb(), palette.background)
            assertEquals(deviceScheme.onSurface.toArgb(), palette.foreground)
            assertEquals(deviceScheme.primary.toArgb(), palette.accent)
            assertEquals(deviceScheme.onPrimary.toArgb(), palette.cursorText)
            assertEquals((if (theme.dark) TerminalPalette.Dark else TerminalPalette.Light).ansi, palette.ansi)
        }
    }

    @Test fun deviceDimLiftsTheCanvasAndPreservesSurfaceDepth() {
        val deviceScheme = darkColorScheme()
        val dim = systemThemeColors(SystemTheme.Dim, deviceScheme).scheme

        assertTrue(dim.background.luminance() > deviceScheme.background.luminance())
        assertTrue(dim.surface.luminance() > deviceScheme.surface.luminance())
        val ramp = listOf(dim.surfaceContainerLowest, dim.surface, dim.surfaceContainerLow,
            dim.surfaceContainer, dim.surfaceContainerHigh, dim.surfaceContainerHighest, dim.surfaceBright)
        assertTrue(ramp.zipWithNext().all { (lower, higher) -> lower.luminance() < higher.luminance() })
        assertTrue(contrast(dim.background, dim.onBackground) >= 4.5f)
        assertTrue(contrast(dim.surface, dim.onSurface) >= 4.5f)
        assertTrue(contrast(dim.surfaceContainerHigh, dim.onSurfaceVariant) >= 4.5f)
    }

    @Test fun deviceBlackAndLightKeepTheOriginalMaterialSchemes() {
        val black = darkColorScheme()
        val light = lightColorScheme()
        assertSame(black, systemThemeColors(SystemTheme.Black, black).scheme)
        assertSame(light, systemThemeColors(SystemTheme.Light, light).scheme)
    }

    @Test fun everyMaterialRoleComesFromTheSelectedPalette() {
        themes.forEach {theme->
            val scheme=rexColorScheme(theme.terminal.dark,theme.ui)
            val palette=theme.colors.values.toSet()+Color.Transparent.toArgb()
            val roles=listOf(scheme.primary,scheme.onPrimary,scheme.primaryContainer,scheme.onPrimaryContainer,
                scheme.secondary,scheme.onSecondary,scheme.secondaryContainer,scheme.onSecondaryContainer,
                scheme.tertiary,scheme.onTertiary,scheme.tertiaryContainer,scheme.onTertiaryContainer,
                scheme.background,scheme.onBackground,scheme.surface,scheme.onSurface,scheme.surfaceVariant,
                scheme.onSurfaceVariant,scheme.surfaceTint,scheme.surfaceDim,scheme.surfaceBright,
                scheme.surfaceContainerLowest,scheme.surfaceContainerLow,scheme.surfaceContainer,
                scheme.surfaceContainerHigh,scheme.surfaceContainerHighest,scheme.inverseSurface,
                scheme.inverseOnSurface,scheme.inversePrimary,scheme.error,scheme.onError,
                scheme.errorContainer,scheme.onErrorContainer,scheme.outline,scheme.outlineVariant,scheme.scrim)
            roles.forEach {assertTrue("${theme.id} inherited ${it.toArgb().toUInt().toString(16)}",it.toArgb() in palette)}
        }
    }

    @Test fun canonicalNamesMapToStableMaterialRoles() {
        themes.forEach {theme->
            val c=theme.colors;val scheme=rexColorScheme(theme.terminal.dark,theme.ui)
            fun assertRole(name: String,expected: String,actual: Color)=assertEquals("${theme.id} $name",c.getValue(expected),actual.toArgb())
            assertRole("background","base",scheme.background);assertRole("surface","base",scheme.surface)
            assertRole("surface container","mantle",scheme.surfaceContainer)
            assertRole("raised surface","raised",scheme.surfaceVariant)
            assertRole("high surface","surface",scheme.surfaceContainerHigh)
            assertRole("lowest surface","night",scheme.surfaceContainerLowest)
            assertRole("text","text",scheme.onSurface);assertRole("muted text","muted",scheme.onSurfaceVariant)
            assertRole("primary","beam",scheme.primary);assertRole("selection","selection",scheme.primaryContainer)
            assertRole("outline","outline",scheme.outline);assertRole("edge","edge",scheme.outlineVariant)
            assertRole("error","red",scheme.error);assertRole("error container","rust",scheme.errorContainer)
            assertRole("inverse surface","text",scheme.inverseSurface);assertRole("inverse primary","base",scheme.inversePrimary)
            assertRole("scrim","night",scheme.scrim)
        }
    }

    @Test fun graphiteAndFolioStaticDefaultsExactlyMatchTheirCatalogRows() {
        assertEquals(themes[0].colors,DefaultUiTokens.darkColors)
        assertEquals(themes[1].colors,DefaultUiTokens.lightColors)
        assertEquals(themes[0].ui,DefaultUiTokens.dark)
        assertEquals(themes[1].ui,DefaultUiTokens.light)
    }

    @Test fun everyTextAndControlPairKeepsReadableContrast() {
        themes.forEach {theme->
            val scheme=rexColorScheme(theme.terminal.dark,theme.ui)
            val pairs=listOf("surface text" to (scheme.surface to scheme.onSurface),
                "working pane label" to (scheme.surface to theme.terminal.workingColor),
                "working session label" to (scheme.surfaceVariant to theme.terminal.workingColor),
                "muted text" to (scheme.surfaceVariant to scheme.onSurfaceVariant),
                "primary" to (scheme.primary to scheme.onPrimary),
                "primary container" to (scheme.primaryContainer to scheme.onPrimaryContainer),
                "error" to (scheme.error to scheme.onError),
                "error container" to (scheme.errorContainer to scheme.onErrorContainer),
                "inverse primary" to (scheme.inverseSurface to scheme.inversePrimary))
            pairs.forEach {(name,pair)->assertTrue("${theme.id} $name",contrast(pair.first,pair.second)>=4.5f)}
        }
    }

    @Test fun missingTokensDoNotInventPaletteValues() {
        val empty=rexColorScheme(true,emptyMap())
        assertEquals(Color.Transparent.toArgb(),empty.surfaceTint.toArgb())
        assertNotEquals(themes[0].colors.getValue("base"),empty.background.toArgb())
    }

    @Test fun workingStatusUsesTheBlueFromEachTheme() {
        themes.forEach { theme ->
            assertEquals(theme.id, theme.colors.getValue("blue"), theme.terminal.workingColor.toArgb())
        }
    }

    @Test fun recoveryColorsFollowEveryThemeAndKeepReadableContrast() {
        val schemes = themes.map { it.id to (rexColorScheme(it.terminal.dark, it.ui) to it.colors.values.toSet()) } +
            ThemeCatalog.deviceThemes.map { theme ->
                val base = if (theme.dark) darkColorScheme() else lightColorScheme()
                theme.id to (systemThemeColors(theme, base).scheme to null)
            }
        for ((id, entry) in schemes) {
            val (scheme, palette) = entry
            val colors = recoveryColors(scheme)
            if (palette != null) {
                val used = listOf(colors.bar, colors.canvas, colors.surface, colors.key, colors.line,
                    colors.text, colors.quiet, colors.action, colors.onAction, colors.tint, colors.onTint, colors.sky)
                used.forEach { assertTrue("$id leaked ${it.toArgb().toUInt().toString(16)}", it.toArgb() in palette) }
            }
            val pairs = listOf(
                "header text" to (colors.bar to colors.text),
                "header quiet" to (colors.bar to colors.quiet),
                "canvas text" to (colors.canvas to colors.text),
                "canvas quiet" to (colors.canvas to colors.quiet),
                "canvas sky" to (colors.canvas to colors.sky),
                "surface text" to (colors.surface to colors.text),
                "surface quiet" to (colors.surface to colors.quiet),
                "surface sky" to (colors.surface to colors.sky),
                "secondary button" to (colors.key to colors.text),
                "primary button" to (colors.action to colors.onAction),
                "input badge" to (colors.tint to colors.onTint),
            )
            pairs.forEach { (name, pair) ->
                assertTrue("$id $name contrast ${contrast(pair.first, pair.second)}", contrast(pair.first, pair.second) >= 4.5f)
            }
        }
    }

    @Test fun markdownThemeFollowsEveryThemeAndKeepsReadableContrast() {
        val entries = themes.map { it.id to (rexColorScheme(it.terminal.dark, it.ui) to it.colors.values.toSet()) } +
            ThemeCatalog.deviceThemes.map { theme ->
                val base = if (theme.dark) darkColorScheme() else lightColorScheme()
                theme.id to (systemThemeColors(theme, base).scheme to null)
            }
        for ((id, entry) in entries) {
            val (scheme, palette) = entry
            val md = markdownTheme(scheme)
            if (palette != null) {
                val used = listOf(md.paper, md.ink, md.muted, md.wash, md.line, md.accent)
                used.forEach { assertTrue("$id leaked ${it.toArgb().toUInt().toString(16)}", it.toArgb() in palette) }
            }
            val pairs = listOf(
                "paper ink" to (md.paper to md.ink),
                "paper muted" to (md.paper to md.muted),
                "paper accent" to (md.paper to md.accent),
                "wash ink" to (md.wash to md.ink),
            )
            pairs.forEach { (name, pair) ->
                assertTrue("$id $name contrast ${contrast(pair.first, pair.second)}", contrast(pair.first, pair.second) >= 4.5f)
            }
        }
    }

    @Test fun sourceInkColorsFollowEveryThemeAndKeepReadableContrast() {
        val entries = themes.map { Triple(it.id, rexColorScheme(it.terminal.dark, it.ui), it.terminal to it.colors.values.toSet()) } +
            ThemeCatalog.deviceThemes.map { theme ->
                val base = if (theme.dark) darkColorScheme() else lightColorScheme()
                val resolved = systemThemeColors(theme, base)
                Triple(theme.id, resolved.scheme, resolved.terminal to null)
            }
        for ((id, scheme, pair) in entries) {
            val (terminal, palette) = pair
            val source = SourceColors(scheme, terminal)
            for (ink in Ink.entries) {
                val color = source.color(ink)
                if (palette != null && ink != Ink.COMMENT) {
                    assertTrue("$id $ink leaked ${color.toArgb().toUInt().toString(16)}", color.toArgb() in palette)
                }
                val rendered = color.compositeOver(scheme.surface)
                assertTrue("$id $ink contrast ${contrast(scheme.surface, rendered)}", contrast(scheme.surface, rendered) >= 4.5f)
            }
        }
    }

    @Test fun mediaColorSchemePreservesDarkThemesAndFallsBackToGraphiteForLight() {
        val sakura = themes.first { it.id == "sakura" }
        val sakuraScheme = rexColorScheme(true, sakura.ui)
        val sakuraMedia = mediaColorScheme(sakuraScheme)
        assertEquals(Color.Black, sakuraMedia.surface)
        assertEquals(Color.White, sakuraMedia.onSurface)
        assertEquals(sakuraScheme.primary, sakuraMedia.primary)
        assertEquals(sakuraScheme.surfaceContainerHigh, sakuraMedia.surfaceContainerHigh)
        assertEquals(sakuraScheme.surfaceContainerLowest, sakuraMedia.surfaceContainerLowest)

        val folio = themes.first { it.id == "folio" }
        val folioMedia = mediaColorScheme(rexColorScheme(false, folio.ui))
        val graphite = rexColorScheme(true, DefaultUiTokens.dark)
        assertEquals(Color.Black, folioMedia.surface)
        assertEquals(Color.White, folioMedia.onSurface)
        assertEquals(graphite.primary, folioMedia.primary)
        assertEquals(graphite.surfaceContainerHigh, folioMedia.surfaceContainerHigh)
    }
}
