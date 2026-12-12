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
}
