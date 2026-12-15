package io.github.r1x1.concertina

import java.math.BigDecimal

/** The source remains available when a delimited file is too large or irregular for a grid. */
internal class PreviewTable(val records: List<List<String>>,val columns: Int,val sheet: Boolean=false): StructuredDocument {
    private val sample=records.take(100)
    val widths=List(columns) {column->
        val length=sample.maxOfOrNull {it.getOrNull(column)?.length ?: 0} ?: 0
        (length*8+48).coerceIn(88,260)
    }
    val hasHeader=records.size>1 && records.first().size==columns &&
        records.first().all {it.isNotBlank() && it.toDoubleOrNull()==null}

    fun columnName(index: Int,header: Boolean): String {
        if(header) records.first().getOrNull(index)?.takeIf(String::isNotBlank)?.let {return it}
        return if(sheet) excelColumn(index) else "Column ${index+1}"
    }

    fun order(header: Boolean,query: String,sort: Int,descending: Boolean): List<Int> {
        val first=if(header && records.isNotEmpty()) 1 else 0
        // The default order is a contiguous range. Keep it allocation-free per row.
        if(query.isEmpty() && sort !in 0 until columns) return object: AbstractList<Int>() {
            override val size=records.size-first
            override fun get(index: Int): Int {
                if(index !in indices) throw IndexOutOfBoundsException()
                return first+index
            }
        }
        val rows=ArrayList<Int>()
        for(i in first until records.size) {
            if(query.isEmpty() || records[i].any {it.contains(query,ignoreCase=true)}) rows.add(i)
        }
        if(sort !in 0 until columns) return rows
        fun value(i: Int)=records[i].getOrNull(sort).orEmpty()
        // Decide once per column. Mixing numeric and lexical comparisons breaks transitivity.
        val numeric=arrayOfNulls<BigDecimal>(records.size)
        val useNumbers=rows.all {i->
            val raw=value(i)
            numeric[i]=raw.takeIf {it.length<=128}?.toBigDecimalOrNull()
            numeric[i]!=null
        }
        val byCell=Comparator<Int> {a,b->
            if(useNumbers) numeric[a]!!.compareTo(numeric[b]!!)
            else value(a).compareTo(value(b),ignoreCase=true)
        }
        rows.sortWith(if(descending) byCell.reversed() else byCell)
        return rows
    }
}

internal fun parseTable(text: String,separator: Char): PreviewTable? {
    val records=ArrayList<List<String>>()
    var record=ArrayList<String>()
    val field=StringBuilder()
    val budget=PreviewBudget()
    var width=0
    var quoted=false
    var afterQuote=false
    var i=0
    while(i<=text.length) {
        val c=text.getOrNull(i++)
        when {
            quoted -> when {
                c==null -> return null
                c!='"' -> field.append(c)
                text.getOrNull(i)=='"' -> {field.append('"');i++}
                else -> {quoted=false;afterQuote=true}
            }
            c==null || c==separator || c=='\n' || c=='\r' -> {
                if(c==null && field.isEmpty() && !afterQuote && record.isEmpty()) break
                if(field.length>65_536 || !budget.reserve(56L+2L*field.length)) return null
                if(record.isEmpty() && !budget.reserve(96)) return null
                record.add(field.toString())
                field.clear()
                afterQuote=false
                if(c!=separator) {
                    if(c=='\r' && text.getOrNull(i)=='\n') i++
                    if(record.size>width && !budget.reserve(40L*(record.size-width))) return null
                    width=maxOf(width,record.size)
                    records.add(record)
                    record=ArrayList()
                }
            }
            afterQuote -> return null
            c=='"' && field.isEmpty() -> quoted=true
            else -> field.append(c)
        }
    }
    return if(width==0) null else PreviewTable(records,width)
}
