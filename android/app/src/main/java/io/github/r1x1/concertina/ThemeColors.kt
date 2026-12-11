package io.github.r1x1.concertina

import android.os.Build
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext

internal data class ThemeColors(val scheme: ColorScheme, val terminal: TerminalPalette)

@Composable
internal fun systemColorScheme(dark: Boolean): ColorScheme {
    val context = LocalContext.current
    return remember(context, LocalConfiguration.current, dark) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            if (dark) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
        } else {
            if (dark) darkColorScheme() else lightColorScheme()
        }
    }
}

@Composable
internal fun AppTheme.resolveColors(dark: Boolean = this.dark): ThemeColors = when (this) {
    is SeleneTheme -> remember(this, dark) { ThemeColors(rexColorScheme(dark, ui), terminal) }
    is SystemTheme -> {
        val scheme = systemColorScheme(this.dark)
        remember(this, scheme) { systemThemeColors(this, scheme) }
    }
}

internal fun systemThemeColors(theme: SystemTheme, deviceScheme: ColorScheme): ThemeColors {
    val scheme = if (theme == SystemTheme.Dim) deviceScheme.withDimSurfaces() else deviceScheme
    val base = if (theme.dark) TerminalPalette.Dark else TerminalPalette.Light
    return ThemeColors(scheme, base.copy(
        background = scheme.surface.toArgb(),
        foreground = scheme.onSurface.toArgb(),
        accent = scheme.primary.toArgb(),
        cursorText = scheme.onPrimary.toArgb(),
    ))
}

private fun ColorScheme.withDimSurfaces(): ColorScheme {
    // Lift the whole surface ramp together to keep its wallpaper tint and depth.
    fun lift(color: Color) = lerp(color, surfaceBright, 0.4f)
    return copy(
        background = lift(background),
        surface = lift(surface),
        surfaceDim = lift(surfaceDim),
        surfaceContainerLowest = lift(surfaceContainerLowest),
        surfaceContainerLow = lift(surfaceContainerLow),
        surfaceContainer = lift(surfaceContainer),
        surfaceContainerHigh = lift(surfaceContainerHigh),
        surfaceContainerHighest = lift(surfaceContainerHighest),
    )
}

/** Canonical named colors for Graphite and Folio. */
internal object DefaultUiTokens {
    private fun rgb(value: Int)=0xff000000.toInt() or (value and 0xffffff)
    val darkColors=mapOf(
        "night" to rgb(0x111111),"base" to rgb(0x191919),"mantle" to rgb(0x202020),"raised" to rgb(0x292929),"surface" to rgb(0x333333),
        "outline" to rgb(0x3b3b3b),"edge" to rgb(0x494949),"comment" to rgb(0x848484),"muted" to rgb(0xacacac),"subtle" to rgb(0xc7c7c7),
        "text" to rgb(0xe5e5e5),"bright" to rgb(0xf4f4f4),"selection" to rgb(0x414141),"rust" to rgb(0x5e3f3b),
        "red" to rgb(0xe79288),"red_bright" to rgb(0xfab5ac),"green" to rgb(0x91c191),"green_bright" to rgb(0xb0d9b0),
        "yellow" to rgb(0xd8bc7f),"yellow_bright" to rgb(0xe9d4a1),"blue" to rgb(0x94afde),"blue_bright" to rgb(0xb4caf1),
        "magenta" to rgb(0xc89cce),"magenta_bright" to rgb(0xe0bce5),"cyan" to rgb(0x7cc1be),"cyan_bright" to rgb(0xa0d9d6),
        "beam" to rgb(0xd1d1d1),"glow" to rgb(0xededed),"peach" to rgb(0xe6a782))
    val lightColors=mapOf(
        "night" to rgb(0xd1c8b6),"base" to rgb(0xe3dac8),"mantle" to rgb(0xdcd3c1),"raised" to rgb(0xd2c9b7),"surface" to rgb(0xc6bdab),
        "outline" to rgb(0xb9b09f),"edge" to rgb(0xa39b8a),"comment" to rgb(0x595959),"muted" to rgb(0x3e3e3e),"subtle" to rgb(0x2a2a2a),
        "text" to rgb(0x111111),"bright" to rgb(0x080808),"selection" to rgb(0xc7bfad),"rust" to rgb(0xac8d85),
        "red" to rgb(0x732823),"red_bright" to rgb(0x4e1512),"green" to rgb(0x164b1c),"green_bright" to rgb(0x07300c),
        "yellow" to rgb(0x543d00),"yellow_bright" to rgb(0x372700),"blue" to rgb(0x224075),"blue_bright" to rgb(0x122850),
        "magenta" to rgb(0x5c2f63),"magenta_bright" to rgb(0x3e1c44),"cyan" to rgb(0x004948),"cyan_bright" to rgb(0x012f2e),
        "beam" to rgb(0x3a3a3a),"glow" to rgb(0x222222),"peach" to rgb(0x663302))
    val dark=seleneUiTokens(darkColors)
    val light=seleneUiTokens(lightColors)
}

internal fun seleneUiTokens(colors: Map<String,Int>)=mapOf(
    "accentSolid" to colors.getValue("beam"),"accentOnSolid" to colors.getValue("base"),
    "accentContainer" to colors.getValue("selection"),"accentOnContainer" to colors.getValue("text"),
    "canvas" to colors.getValue("base"),"surface" to colors.getValue("base"),"surfaceSubtle" to colors.getValue("mantle"),
    "surfaceRaised" to colors.getValue("raised"),"surfaceContainerHigh" to colors.getValue("surface"),"surfaceLowest" to colors.getValue("night"),
    "content" to colors.getValue("text"),"contentSecondary" to colors.getValue("muted"),
    "strokeSubtle" to colors.getValue("outline"),"stroke" to colors.getValue("edge"),
    "dangerSolid" to colors.getValue("red"),"dangerOnSolid" to colors.getValue("base"),
    "dangerContainer" to colors.getValue("rust"),"dangerOnContainer" to colors.getValue("text"),
    "inverseSurface" to colors.getValue("text"),"inverseOnSurface" to colors.getValue("base"),
    "inversePrimary" to colors.getValue("base"),"scrim" to colors.getValue("night"))

/** Material roles are supplied only by the active Selene palette. */
internal fun rexColorScheme(dark: Boolean,ui: Map<String,Int>): ColorScheme=
    (if(dark) darkColorScheme() else lightColorScheme()).withTokens(ui)

/**
 * Maps Rex design tokens onto Material 3 color roles. A token fills every role it stands for,
 * a role with no token keeps the library default, and an absent token never invents a color.
 * The optional surface tier tokens are applied last so each palette keeps its complete neutral
 * ramp instead of inheriting colors from Material defaults.
 */
internal fun ColorScheme.withTokens(ui: Map<String,Int>): ColorScheme {
    fun token(key: String)=ui[key]?.let {Color(it)}
    var scheme=copy(surfaceTint=Color.Transparent)
    token("accentSolid")?.let {c->scheme=scheme.copy(primary=c,secondary=c,tertiary=c)}
    token("accentOnSolid")?.let {c->scheme=scheme.copy(onPrimary=c,onSecondary=c,onTertiary=c)}
    token("accentContainer")?.let {c->scheme=scheme.copy(primaryContainer=c,secondaryContainer=c,tertiaryContainer=c)}
    token("accentOnContainer")?.let {c->scheme=scheme.copy(onPrimaryContainer=c,onSecondaryContainer=c,onTertiaryContainer=c)}
    token("canvas")?.let {c->scheme=scheme.copy(background=c,surfaceDim=c,surfaceContainerLowest=c)}
    token("content")?.let {c->scheme=scheme.copy(onSurface=c,onBackground=c)}
    token("surface")?.let {c->scheme=scheme.copy(surface=c,surfaceContainerLow=c)}
    token("surfaceSubtle")?.let {c->scheme=scheme.copy(surfaceContainer=c)}
    token("surfaceRaised")?.let {c->scheme=scheme.copy(surfaceVariant=c,surfaceBright=c,surfaceContainerHigh=c,surfaceContainerHighest=c)}
    token("contentSecondary")?.let {c->scheme=scheme.copy(onSurfaceVariant=c)}
    token("strokeSubtle")?.let {c->scheme=scheme.copy(outline=c)}
    token("stroke")?.let {c->scheme=scheme.copy(outlineVariant=c)}
    token("dangerSolid")?.let {c->scheme=scheme.copy(error=c)}
    token("dangerOnSolid")?.let {c->scheme=scheme.copy(onError=c)}
    token("dangerContainer")?.let {c->scheme=scheme.copy(errorContainer=c)}
    token("dangerOnContainer")?.let {c->scheme=scheme.copy(onErrorContainer=c)}
    token("surfaceContainerHigh")?.let {c->scheme=scheme.copy(surfaceContainerHigh=c)}
    token("surfaceLowest")?.let {c->scheme=scheme.copy(surfaceDim=c,surfaceContainerLowest=c)}
    token("inverseSurface")?.let {c->scheme=scheme.copy(inverseSurface=c)}
    token("inverseOnSurface")?.let {c->scheme=scheme.copy(inverseOnSurface=c)}
    token("inversePrimary")?.let {c->scheme=scheme.copy(inversePrimary=c)}
    token("scrim")?.let {c->scheme=scheme.copy(scrim=c)}
    return scheme
}
