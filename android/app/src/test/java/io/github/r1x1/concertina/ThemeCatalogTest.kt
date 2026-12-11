package io.github.r1x1.concertina

import androidx.compose.ui.graphics.Color
import java.io.File
import org.junit.Assert.*
import org.junit.Test

class ThemeCatalogTest {
    private val file=sequenceOf(File("src/main/assets/themes/selene-palettes.json"),File("app/src/main/assets/themes/selene-palettes.json"))
        .first {it.exists()}
    private val themes=ThemeCatalog.parse(file.readText())

    @Test fun includesEverySelenePaletteInCanonicalOrder() {
        assertEquals(listOf("selene-graphite","selene-folio","selene-pumice","selene-sakura","selene-tide",
            "selene-bloom","selene-solstice","selene-harvest","selene-frost"),themes.map {it.id})
        assertEquals(7,themes.count {it.terminal.dark})
        assertEquals(2,themes.count {!it.terminal.dark})
        assertTrue(themes.all {it.colors.size==29 && it.terminal.ansi.size==16})
        assertSame(TerminalPalette.Dark,themes[0].terminal)
        assertSame(TerminalPalette.Light,themes[1].terminal)
    }

    @Test fun missingUnknownAndWrongModeSelectionsUseSystemColors() {
        assertSame(SystemTheme.Dark,ThemeCatalog.resolve(themes,true,""))
        assertSame(SystemTheme.Dark,ThemeCatalog.resolve(themes,true,"missing"))
        assertSame(SystemTheme.Light,ThemeCatalog.resolve(themes,false,"selene-sakura"))
        assertEquals("selene-graphite",ThemeCatalog.resolve(themes,true,"selene-graphite").id)
        assertEquals("selene-folio",ThemeCatalog.resolve(themes,false,"selene-folio").id)
        assertEquals("selene-sakura",ThemeCatalog.resolve(themes,true,"selene-sakura").id)
    }

    @Test fun devicePalettesReuseTheirSavedIds() {
        val withDeviceColors = listOf(SystemTheme.Dark,SystemTheme.Light) + themes
        assertEquals("Device colors",ThemeCatalog.resolve(withDeviceColors,true,"system-dark").name)
        assertEquals("Device colors",ThemeCatalog.resolve(withDeviceColors,false,"system-light").name)
        assertSame(SystemTheme.Dark,ThemeCatalog.resolve(withDeviceColors,true,"system-dark"))
        assertSame(SystemTheme.Light,ThemeCatalog.resolve(withDeviceColors,false,"system-light"))
    }

    @Test fun legacyDefaultIdsRetainTheirSelenePalettes() {
        assertEquals("selene-graphite",ThemeCatalog.resolve(themes,true,"concertina-default-dark").id)
        assertEquals("selene-folio",ThemeCatalog.resolve(themes,false,"concertina-default-light").id)
    }

    @Test fun indexedColorsUseTheSixteenCanonicalAnsiColorsAndPreserveTrueColor() {
        val theme=themes.first {it.id=="selene-harvest"}
        val indexed=TerminalCell(0,0,"X",123,456,512 or (13 shl 11),1)
        assertEquals(theme.terminal.ansi[13],theme.terminal.foreground(indexed))
        assertEquals(123,theme.terminal.foreground(indexed.copy(attributes=512 or (200 shl 11))))
        assertEquals(123,theme.terminal.foreground(indexed.copy(attributes=0)))
        assertEquals(Color(theme.ui.getValue("canvas")),rexColorScheme(true,theme.ui).background)
    }

    @Test fun invalidOrIncompleteCatalogColorsAreRejected() {
        val text=file.readText()
        assertThrows(IllegalArgumentException::class.java) {ThemeCatalog.parse(text.replaceFirst("#","bad"))}
        assertThrows(IllegalArgumentException::class.java) {ThemeCatalog.parse(text.replaceFirst("\"night\"","\"missing\""))}
    }
}
