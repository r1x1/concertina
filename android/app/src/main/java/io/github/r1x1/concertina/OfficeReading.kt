package io.github.r1x1.concertina

import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import org.xmlpull.v1.XmlPullParser.END_TAG
import org.xmlpull.v1.XmlPullParser.START_TAG
import org.xmlpull.v1.XmlPullParser.TEXT

internal class OfficeReading(val slides: Boolean,val pages: List<List<ReadingBlock>>): OfficeDocument {
    val outline=if(slides) {
        pages.mapIndexed {index,page->
            val first=page.firstOrNull {it is ReadingBlock.Paragraph} as? ReadingBlock.Paragraph
            Section(index,first?.content?.text?.take(160) ?: "Slide ${index+1}")
        }
    } else {
        pages.first().mapIndexedNotNull {index,item->
            if(item is ReadingBlock.Paragraph && (item.style==ReadingStyle.TITLE || item.style==ReadingStyle.HEADING))
                Section(index,item.content.text.take(160)) else null
        }
    }
    class Section(val position: Int,val title: String)
}

internal sealed interface ReadingBlock {
    class Paragraph(val content: AnnotatedString,val style: ReadingStyle): ReadingBlock
    class Picture(val path: String): ReadingBlock
    class Row(val table: ReadingTable,val index: Int): ReadingBlock
}
internal enum class ReadingStyle { TITLE, HEADING, CAPTION, BULLET, BODY }
internal class ReadingTable(val cells: List<List<String>>) {
    val columns=cells.maxOf {it.size}
}

internal fun OfficePackage.wordDocument()=OfficeReading(false,listOf(readingPage("word/document.xml",false)))

internal fun OfficePackage.presentation(): OfficeReading {
    // Slide numbers in part filenames need not match the order in the presentation.
    val book="ppt/presentation.xml"
    val links=relationships(book)
    val slides=ArrayList<String>()
    read(book) {event->
        if(event==START_TAG && name=="sldId") {
            val path=requireNotNull(links[relationshipId()])
            require(slides.size<240 && path.startsWith("ppt/slides/"))
            slides.add(path)
        }
    }
    require(slides.isNotEmpty())
    return OfficeReading(true,slides.map {readingPage(it,true)})
}

private fun paragraphStyle(value: String?)=when {
    value=="Title" || value=="title" || value=="ctrTitle" -> ReadingStyle.TITLE
    value=="Caption" || value=="Subtitle" || value=="subTitle" -> ReadingStyle.CAPTION
    value?.startsWith("Heading",true)==true -> ReadingStyle.HEADING
    value?.startsWith("List",true)==true -> ReadingStyle.BULLET
    else -> ReadingStyle.BODY
}

/** A reflowed document, never a reproduction of print layout. Read text runs, table rows
 * and local picture references. Skip revisions marked as deleted, fields and external objects. */
private fun OfficePackage.readingPage(path: String,slide: Boolean): List<ReadingBlock> {
    val links=relationships(path)
    val result=ArrayList<ReadingBlock>()
    var rows=ArrayList<List<String>>()
    var cells=ArrayList<String>()
    var cell: StringBuilder?=null
    var tableDepth=0
    var deleted=0
    var shape=ReadingStyle.BODY
    var style=shape
    var paragraph=AnnotatedString.Builder()
    var inText=false
    var bold=false
    var italic=false
    var runStart=0
    var paragraphs=0
    var runs=0
    read(path) {event->
        if(event==START_TAG && name=="del") deleted++
        if(event==END_TAG && name=="del") deleted--
        if(deleted>0) return@read
        when(event) {
            START_TAG -> when(name) {
                "sp" -> shape=ReadingStyle.BODY
                "ph" -> shape=paragraphStyle(attr("type"))
                "tbl" -> {require(++tableDepth==1);rows=ArrayList()}
                "tr" -> {model.charge(128);cells=ArrayList()}
                "tc" -> {model.charge(64);cell=StringBuilder()}
                "p" -> {
                    model.charge(256)
                    require(++paragraphs<=25_000)
                    paragraph=AnnotatedString.Builder()
                    style=if(slide) shape else ReadingStyle.BODY
                }
                "pStyle" -> style=paragraphStyle(attr("val"))
                "numPr","buChar","buAutoNum" -> style=ReadingStyle.BULLET
                "r" -> {
                    model.charge(128)
                    require(++runs<=100_000)
                    runStart=paragraph.length
                    bold=false
                    italic=false
                }
                "rPr" -> if(slide) {
                    bold=attr("b")=="1"
                    italic=attr("i")=="1"
                }
                "b" -> bold=attr("val")!="0"
                "i" -> italic=attr("val")!="0"
                "t" -> inText=true
                "tab" -> paragraph.append('\t')
                "br" -> paragraph.append('\n')
                "blip" -> {
                    model.charge(64)
                    val image=links[attr("embed")] ?: return@read
                    if(image.startsWith(if(slide) "ppt/media/" else "word/media/")) result.add(ReadingBlock.Picture(image))
                }
            }
            TEXT -> if(inText) {
                require(paragraph.length+text.length<=32_768)
                model.charge(2L*text.length)
                paragraph.append(text)
            }
            END_TAG -> when(name) {
                "t" -> inText=false
                "r" -> if((bold || italic) && runStart<paragraph.length) {
                    paragraph.addStyle(SpanStyle(fontWeight=if(bold) FontWeight.Bold else null,
                        fontStyle=if(italic) FontStyle.Italic else null),runStart,paragraph.length)
                }
                "p" -> if(paragraph.length>0) {
                    val content=paragraph.toAnnotatedString()
                    val field=cell
                    if(field==null) result.add(ReadingBlock.Paragraph(content,style))
                    else {
                        if(field.isNotEmpty()) field.append('\n')
                        require(field.length+content.length<=32_768)
                        field.append(content.text)
                    }
                }
                "tc" -> {
                    require(cells.size<64)
                    cells.add(cell?.toString().orEmpty())
                    cell=null
                }
                "tr" -> if(cells.isNotEmpty()) rows.add(cells)
                "tbl" -> {
                    tableDepth--
                    if(rows.isNotEmpty()) {
                        val table=ReadingTable(rows)
                        for(i in rows.indices) result.add(ReadingBlock.Row(table,i))
                    }
                }
            }
        }
        require(result.size<=25_000)
    }
    return result
}
