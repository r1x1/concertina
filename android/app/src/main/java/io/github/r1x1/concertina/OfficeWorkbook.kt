package io.github.r1x1.concertina

import java.time.LocalDate
import java.time.LocalTime
import org.xmlpull.v1.XmlPullParser.END_TAG
import org.xmlpull.v1.XmlPullParser.START_TAG
import org.xmlpull.v1.XmlPullParser.TEXT
import kotlin.math.roundToLong

internal sealed interface OfficeDocument
internal class Workbook(val sheets: List<Sheet>): OfficeDocument
internal class Sheet(val name: String,val table: PreviewTable)

internal fun OfficePackage.workbook(): Workbook {
    val book="xl/workbook.xml"
    val links=relationships(book)
    val parts=ArrayList<Pair<String,String>>()
    var date1904=false
    read(book) {event->
        if(event!=START_TAG) return@read
        when(name) {
            "workbookPr" -> date1904=attr("date1904") in listOf("1","true")
            "sheet" -> {
                val path=links[relationshipId()] ?: return@read
                if(!path.startsWith("xl/worksheets/")) return@read
                require(parts.size<64)
                parts.add((attr("name") ?: "Sheet ${parts.size+1}").take(100) to path)
            }
        }
    }
    require(parts.isNotEmpty())
    val strings=ArrayList<String>()
    if(contains("xl/sharedStrings.xml")) {
        val value=StringBuilder()
        var collecting=false
        read("xl/sharedStrings.xml") {event->
            when(event) {
                START_TAG -> when(name) {
                    "si" -> value.clear()
                    "t" -> collecting=true
                }
                TEXT -> if(collecting) value.append(text)
                END_TAG -> when(name) {
                    "t" -> collecting=false
                    "si" -> {require(strings.size<150_000 && value.length<=65536);strings.add(value.toString())}
                }
            }
        }
    }
    val formats=ArrayList<Int>()
    if(contains("xl/styles.xml")) {
        var cells=false
        read("xl/styles.xml") {event->
            if(event==START_TAG && name=="cellXfs") cells=true
            if(event==END_TAG && name=="cellXfs") cells=false
            if(event==START_TAG && cells && name=="xf") formats.add(attr("numFmtId")?.toIntOrNull() ?: 0)
        }
    }
    var remaining=150_000
    return Workbook(parts.map {(title,path)->
        val rows=ArrayList<List<String>>()
        val value=StringBuilder()
        val formula=StringBuilder()
        var record=ArrayList<String>()
        var type=""
        var format=0
        var column=0
        var maxColumns=1
        var collecting=""
        read(path) {event->
            when(event) {
                START_TAG -> when(name) {
                    "row" -> {
                        val number=attr("r")?.toIntOrNull() ?: rows.size+1
                        require(number in rows.size+1..minOf(remaining,50_000))
                        while(rows.size<number-1) rows.add(emptyList())
                        record=ArrayList()
                    }
                    "c" -> {
                        column=attr("r")?.let(::cellColumn) ?: record.size
                        require(column in record.size..63)
                        value.clear()
                        formula.clear()
                        type=attr("t").orEmpty()
                        format=formats.getOrNull(attr("s")?.toIntOrNull() ?: 0) ?: 0
                    }
                    "t","v","f" -> collecting=name
                }
                TEXT -> when(collecting) {
                    "v","t" -> value.append(text)
                    "f" -> formula.append(text)
                }
                END_TAG -> when(name) {
                    "v","t","f" -> collecting=""
                    "c" -> {
                        require(value.length<=65536 && formula.length<=65536)
                        while(record.size<column) record.add("")
                        val raw=value.toString()
                        // Formulas are never executed. Prefer the workbook's cached value.
                        record.add(when {
                            raw.isEmpty() && formula.isNotEmpty() -> "=$formula"
                            type=="s" -> strings[raw.toInt()]
                            type=="b" -> if(raw=="1") "TRUE" else "FALSE"
                            type=="" || type=="n" -> excelDisplay(raw,format,date1904)
                            else -> raw
                        })
                    }
                    "row" -> {
                        maxColumns=maxOf(maxColumns,record.size)
                        rows.add(record)
                        require(rows.size*maxColumns<=remaining)
                    }
                }
            }
        }
        remaining-=rows.size*maxColumns
        Sheet(title,PreviewTable(rows,maxColumns,sheet=true))
    })
}

private fun cellColumn(reference: String): Int {
    var column=0
    for(c in reference) {
        if(c !in 'A'..'Z') break
        column=column*26+(c-'A')+1
        require(column<=64)
    }
    return column-1
}

internal fun excelColumn(index: Int): String {
    val tail='A'+(index%26)
    return if(index<26) tail.toString() else "${'A'+(index/26-1)}$tail"
}

internal fun excelDisplay(raw: String,format: Int,from1904: Boolean): String {
    if(format !in 14..22) return raw
    val serial=raw.takeIf {it.length<32}?.toDoubleOrNull()?.takeIf {it in 0.0..2957000.0} ?: return raw
    val days=serial.toLong()
    val time=LocalTime.MIDNIGHT.plusSeconds(((serial-days)*86400).roundToLong())
    if(format in 18..21) return time.toString()
    val date=if(from1904) LocalDate.of(1904,1,1).plusDays(days)
        else LocalDate.of(1899,12,31).plusDays(if(days>=60) days-1 else days)
    return if(format==22) "$date $time" else date.toString()
}
