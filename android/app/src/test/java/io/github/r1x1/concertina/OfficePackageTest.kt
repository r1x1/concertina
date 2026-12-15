package io.github.r1x1.concertina

import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.kxml2.io.KXmlParser

class OfficePackageTest {
    @get:Rule val temp=TemporaryFolder()

    private fun read(vararg parts: Pair<String,String>,check: (OfficePackage)->Unit) {
        val file=temp.newFile()
        ZipOutputStream(file.outputStream()).use {out->
            for((name,xml) in parts) {
                out.putNextEntry(ZipEntry(name))
                out.write(xml.toByteArray())
                out.closeEntry()
            }
        }
        ZipFile(file).use {zip->check(OfficePackage(zip) {KXmlParser()})}
    }

    @Test fun sheetNamesAndCellPositionsArePreservedWithoutEvaluatingFormulas() {
        read(
            "xl/workbook.xml" to """<workbook xmlns:r="urn:office/relationships"><sheets>
                <sheet name="Survey" r:id="r3"/><sheet name="Notes" r:id="r1"/>
                </sheets></workbook>""",
            "xl/_rels/workbook.xml.rels" to """<Relationships>
                <Relationship Id="r1" Target="/xl/worksheets/notes.xml"/>
                <Relationship Id="r3" Target="worksheets/sheet4.xml"/></Relationships>""",
            "xl/sharedStrings.xml" to """<sst><si><r><t>Depth</t></r><r><t> &amp; level</t></r></si></sst>""",
            "xl/worksheets/notes.xml" to "<worksheet/>",
            "xl/worksheets/sheet4.xml" to """<worksheet><sheetData>
                <row r="1"><c r="A1" t="s"><v>0</v></c><c r="C1" t="inlineStr"><is><t>Flag</t></is></c></row>
                <row r="3"><c r="A3"><f>6*7</f><v>42</v></c><c r="B3"><f>SUM(A3:A10)</f></c><c r="C3" t="b"><v>0</v></c></row>
                </sheetData></worksheet>"""
        ) {pkg->
            val sheets=pkg.workbook().sheets
            assertEquals(listOf("Survey","Notes"),sheets.map {it.name})
            val data=sheets.first().table
            assertEquals(listOf("Depth & level","","Flag"),data.records.first())
            assertEquals(emptyList<String>(),data.records[1])
            assertEquals(listOf("42","=SUM(A3:A10)","FALSE"),data.records[2])
            assertEquals("C",data.columnName(2,false))
            assertTrue(sheets.last().table.records.isEmpty())
        }
    }

    @Test fun denseSheetExceedsFormerGridAndTokenLimits() {
        val row="<row>"+"<c><v>1</v></c>".repeat(50)+"</row>"
        read(
            "xl/workbook.xml" to """<workbook xmlns:r="urn:office/relationships"><sheet r:id="r"/></workbook>""",
            "xl/_rels/workbook.xml.rels" to """<Relationships><Relationship Id="r" Target="worksheets/one.xml"/></Relationships>""",
            "xl/worksheets/one.xml" to "<worksheet>"+row.repeat(3100)+"</worksheet>"
        ) {pkg->
            val rows=pkg.workbook().sheets.single().table.records
            assertEquals(155_000,rows.sumOf {it.size})
            assertEquals("1",rows.last().last())
        }
    }

    @Test fun oversizedIndividualTokenStopsTheStreamingParser() {
        read("part.xml" to ("<doc>"+"x".repeat(2*1024*1024)+"</doc>")) {pkg->
            assertThrows(Exception::class.java) {pkg.read("part.xml") {}}
        }
    }

    @Test fun wideSparseSheetStreamsMoreThanEightMiB() {
        val padding="<!--"+"a".repeat(8192)+"-->"
        read(
            "xl/workbook.xml" to """<workbook xmlns:r="urn:office/relationships"><sheet r:id="r"/></workbook>""",
            "xl/_rels/workbook.xml.rels" to """<Relationships><Relationship Id="r" Target="worksheets/one.xml"/></Relationships>""",
            "xl/worksheets/one.xml" to """<worksheet>${padding.repeat(1024)}
                <row r="40"><c r="XFD40"><v>42</v></c></row></worksheet>"""
        ) {pkg->
            val table=pkg.workbook().sheets.single().table
            assertEquals(40,table.records.size)
            assertEquals("XFD",table.columnName(16_383,false))
            assertEquals("42",table.records.last().last())
        }
    }

    @Test fun linksCannotEscapeThePackageAndXmlTypesAreRejected() {
        read(
            "xl/_rels/workbook.xml.rels" to """<Relationships>
                <Relationship Id="r1" Target="https://example.invalid/xl/doc.xml"/>
                <Relationship Id="r2" Target="../doc.xml"/>
                <Relationship Id="r3" Target="doc.xml" TargetMode="External"/>
                </Relationships>""",
            "doc.xml" to "<test/>","xl/doc.xml" to "<!DOCTYPE doc><doc/>"
        ) {pkg->
            assertTrue(pkg.relationships("xl/workbook.xml").isEmpty())
            assertThrows(Exception::class.java) {pkg.read("xl/doc.xml") {}}
        }
    }

    @Test fun standardDatesTimesAndColumnsAreReadable() {
        assertEquals("1900-03-01",excelDisplay("61",14,false))
        assertEquals("1904-01-01 12:00",excelDisplay("0.5",22,true))
        assertEquals("18:00",excelDisplay("0.75",20,false))
        assertEquals("0.75",excelDisplay("0.75",0,false))
        assertEquals("AA",excelColumn(26))
        assertEquals("BL",excelColumn(63))
    }

    @Test fun wordStylesTablesAndPictureReferencesHaveReadingOrder() {
        read(
            "word/document.xml" to """<document><body>
                <p><pPr><pStyle val="Heading1"/></pPr><r><t>Intro</t></r></p>
                <p><r><t>Hello </t></r><del><r><t>old</t></r></del><r><rPr><b/></rPr><t>reader</t></r></p>
                <tbl><tr><tc><p><r><t>A</t></r></p></tc><tc><p><r><t>B</t></r></p></tc></tr></tbl>
                <p><r><blip embed="img"/></r></p></body></document>""",
            "word/media/picture.png" to "sample",
            "word/_rels/document.xml.rels" to """<Relationships>
                <Relationship Id="img" Target="media/picture.png"/></Relationships>"""
        ) {pkg->
            val doc=pkg.wordDocument()
            assertEquals("Intro",doc.outline.single().title)
            val page=doc.pages.single()
            assertEquals(ReadingStyle.HEADING,(page[0] as ReadingBlock.Paragraph).style)
            val content=(page[1] as ReadingBlock.Paragraph).content
            assertEquals("Hello reader",content.text)
            assertEquals(6,content.spanStyles.single().start)
            assertEquals(listOf("A","B"),(page[2] as ReadingBlock.Row).table.cells.single())
            assertEquals("word/media/picture.png",(page[3] as ReadingBlock.Picture).path)
        }
    }

    @Test fun slidesFollowRelationshipOrderNotZipOrder() {
        read(
            "ppt/presentation.xml" to """<presentation xmlns:r="urn:office/relationships">
                <sldId id="256" r:id="b"/><sldId id="257" r:id="a"/></presentation>""",
            "ppt/_rels/presentation.xml.rels" to """<Relationships>
                <Relationship Id="a" Target="slides/slide1.xml"/>
                <Relationship Id="b" Target="slides/slide2.xml"/></Relationships>""",
            "ppt/slides/slide1.xml" to """<sp><p><r><t>Last</t></r></p></sp>""",
            "ppt/slides/slide2.xml" to """<sp><ph type="ctrTitle"/><p><r><t>First</t></r></p></sp>"""
        ) {pkg->
            val deck=pkg.presentation()
            assertEquals(listOf("First","Last"),deck.outline.map {it.title})
            val slides=deck.pages
            assertEquals(listOf("First","Last"),slides.map {(it.single() as ReadingBlock.Paragraph).content.text})
            assertEquals(ReadingStyle.TITLE,(slides.first().single() as ReadingBlock.Paragraph).style)
        }
    }
}
