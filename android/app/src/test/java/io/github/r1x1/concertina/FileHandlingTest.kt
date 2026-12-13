package io.github.r1x1.concertina

import org.junit.Assert.*
import org.junit.Test

class FileHandlingTest {
    @Test fun sourcePreferenceIsPerFormatAndLinkedLinesAlwaysOpenSource() {
        val defaults=FileHandling()
        val custom=defaults.copy(sourceFormats=setOf(SourceFormat.HTML,SourceFormat.DELIMITED))
        for(mode in TextMode.entries) {
            assertFalse(defaults.openSource(mode,null))
            assertTrue(defaults.openSource(mode,42))
            assertEquals(mode in listOf(TextMode.HTML,TextMode.CSV,TextMode.TSV),custom.openSource(mode,null))
        }
        assertTrue(custom.openSource(sourceSyntax("report.XHTML").mode,null))
    }

    @Test fun automaticImageBackgroundKeepsViewerDefaultsAndExplicitChoicesOverrideBoth() {
        for(dark in listOf(true,false)) {
            assertEquals(dark,FileHandling().imageBackground.dark(dark))
            assertTrue(ImageBackground.DARK.dark(dark))
            assertFalse(ImageBackground.LIGHT.dark(dark))
        }
    }

    @Test fun readingAndCodeHaveDistinctSizesAndLogsCanWrapIndependently() {
        val defaults=FileHandling()
        assertEquals(12,defaults.codeSize)
        assertEquals(12,defaults.readingSize)
        assertEquals(12,defaults.documentSize(false))
        assertEquals(14,defaults.documentSize(true))
        assertEquals(26,defaults.copy(readingSize=26).documentSize(true))
        assertTrue(defaults.wrap(TextMode.PROSE))
        assertTrue(defaults.wrap(TextMode.CODE))
        assertFalse(defaults.wrap(TextMode.LOG))
        val custom=defaults.copy(wrapText=false,wrapLogs=true)
        assertFalse(custom.wrap(TextMode.PROSE))
        assertFalse(custom.wrap(TextMode.HTML))
        assertTrue(custom.wrap(TextMode.LOG))
    }

    @Test fun tableDefaultsPreserveDetectionOrOverrideForSheetsAndDelimitedText() {
        val sheet=PreviewTable(listOf(listOf("Season","Hits"),listOf("Spring","42")),2,sheet=true)
        val table=requireNotNull(parseTable("1,2\n3,4",','))
        assertTrue(FileHandling().tableHeader.useHeader(sheet))
        assertFalse(FileHandling().tableHeader.useHeader(table))
        assertFalse(TableHeader.DATA.useHeader(sheet))
        assertTrue(TableHeader.HEADER.useHeader(table))
        assertFalse(TableHeader.HEADER.useHeader(PreviewTable(emptyList(),0,sheet=true)))
    }
}
