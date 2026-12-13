package io.github.r1x1.concertina

import java.io.File
import org.junit.Assert.*
import org.junit.Test

class ThemeCatalogTest {
    private val file=sequenceOf(File("src/main/assets/themes/palettes.json"),File("app/src/main/assets/themes/palettes.json"))
        .first {it.exists()}
    private val themes=ThemeCatalog.parse(file.readText())

    @Test fun includesEveryPaletteInCanonicalOrder() {
        assertEquals(listOf("graphite","folio","pumice","sakura","tide",
            "bloom","solstice","harvest","frost"),themes.map {it.id})
        assertEquals(7,themes.count {it.terminal.dark})
        assertEquals(2,themes.count {!it.terminal.dark})
        assertTrue(themes.all {it.colors.size==29 && it.terminal.ansi.size==16})
        assertSame(TerminalPalette.Dark,themes[0].terminal)
        assertSame(TerminalPalette.Light,themes[1].terminal)
    }

    @Test fun missingUnknownAndWrongModeSelectionsUseSystemColors() {
        val withDeviceColors = ThemeCatalog.deviceThemes + themes
        assertSame(SystemTheme.Dim,ThemeCatalog.resolve(withDeviceColors,true,""))
        assertSame(SystemTheme.Dim,ThemeCatalog.resolve(withDeviceColors,true,"missing"))
        assertSame(SystemTheme.Dim,ThemeCatalog.resolve(withDeviceColors,true,"system-light"))
        assertSame(SystemTheme.Light,ThemeCatalog.resolve(withDeviceColors,false,"system-dim"))
        assertSame(SystemTheme.Light,ThemeCatalog.resolve(withDeviceColors,false,"sakura"))
        assertEquals("graphite",ThemeCatalog.resolve(themes,true,"graphite").id)
        assertEquals("folio",ThemeCatalog.resolve(themes,false,"folio").id)
        assertEquals("sakura",ThemeCatalog.resolve(themes,true,"sakura").id)
    }

    @Test fun devicePalettesReuseTheirSavedIds() {
        val withDeviceColors = ThemeCatalog.deviceThemes + themes
        assertSame(SystemTheme.Dim,ThemeCatalog.resolve(withDeviceColors,true,"system-dim"))
        assertSame(SystemTheme.Black,ThemeCatalog.resolve(withDeviceColors,true,"system-dark"))
        assertSame(SystemTheme.Light,ThemeCatalog.resolve(withDeviceColors,false,"system-light"))
    }

    @Test fun prefixedPaletteIdsRestoreOnlyMatchingPalettesInTheSavedMode() {
        val catalog=ThemeCatalog.deviceThemes + themes
        for(theme in themes) {
            val saved="legacy-${theme.id}"
            assertSame(theme,ThemeCatalog.resolve(catalog,theme.dark,saved))
            assertSame(if(theme.dark) SystemTheme.Light else SystemTheme.Dim,ThemeCatalog.resolve(catalog,!theme.dark,saved))
        }
        assertSame(SystemTheme.Dim,ThemeCatalog.resolve(catalog,true,"legacy-system-dark"))
    }

    @Test fun legacyDefaultIdsRetainTheirPalettes() {
        assertEquals("graphite",ThemeCatalog.resolve(themes,true,"concertina-default-dark").id)
        assertEquals("folio",ThemeCatalog.resolve(themes,false,"concertina-default-light").id)
    }

    @Test fun invalidOrIncompleteCatalogColorsAreRejected() {
        val text=file.readText()
        assertThrows(IllegalArgumentException::class.java) {ThemeCatalog.parse(text.replaceFirst("#","bad"))}
        assertThrows(IllegalArgumentException::class.java) {ThemeCatalog.parse(text.replaceFirst("\"night\"","\"missing\""))}
    }
}
