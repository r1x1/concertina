package io.github.r1x1.concertina

import androidx.compose.ui.graphics.Color
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toArgb
import java.io.File
import org.junit.Assert.*
import org.junit.Test

class ThemeColorsTest {
    private val themes=ThemeCatalog.parse(sequenceOf(File("src/main/assets/themes/selene-palettes.json"),File("app/src/main/assets/themes/selene-palettes.json"))
        .first {it.exists()}.readText())

    @Test fun systemTerminalUsesMaterialRolesAndModeSpecificAnsiColors() {
        for (dark in listOf(false, true)) {
            val scheme = if (dark) darkColorScheme() else lightColorScheme()
            val palette = systemThemeColors(dark, scheme).terminal
            assertEquals(dark, palette.dark)
            assertEquals(scheme.surface.toArgb(), palette.background)
            assertEquals(scheme.onSurface.toArgb(), palette.foreground)
            assertEquals(scheme.primary.toArgb(), palette.accent)
            assertEquals(scheme.onPrimary.toArgb(), palette.cursorText)
            assertEquals((if (dark) TerminalPalette.Dark else TerminalPalette.Light).ansi, palette.ansi)
        }
    }

    @Test fun everyMaterialRoleComesFromTheSelectedSelenePalette() {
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
            assertRole("highest surface","surface",scheme.surfaceContainerHigh)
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
        fun contrast(a: Color,b: Color): Float {
            val light=maxOf(a.luminance(),b.luminance())
            val dark=minOf(a.luminance(),b.luminance())
            return (light+.05f)/(dark+.05f)
        }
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

    @Test fun missingTokensDoNotInventSeleneValues() {
        val empty=rexColorScheme(true,emptyMap())
        assertEquals(Color.Transparent.toArgb(),empty.surfaceTint.toArgb())
        assertNotEquals(themes[0].colors.getValue("base"),empty.background.toArgb())
    }

    @Test fun workingStatusUsesTheBlueFromEachTheme() {
        themes.forEach { theme ->
            assertEquals(theme.id, theme.colors.getValue("blue"), theme.terminal.workingColor.toArgb())
        }
    }
}
