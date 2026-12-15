package io.github.r1x1.concertina

import android.util.JsonReader
import android.util.JsonToken
import org.json.JSONObject
import java.io.StringReader

/** Flat preorder storage lets the list skip a collapsed branch in one step. */
internal class JsonField(val parent: Int,val depth: Int,val key: String,val type: JsonToken,val value: String) {
    var after=0
    var children=0
    val branch get()=type==JsonToken.BEGIN_OBJECT || type==JsonToken.BEGIN_ARRAY
    val summary get()=when(type) {
        JsonToken.BEGIN_OBJECT -> if(children==1) "1 field" else "$children fields"
        JsonToken.BEGIN_ARRAY -> if(children==1) "1 item" else "$children items"
        JsonToken.STRING -> if(value.isEmpty()) "\"\"" else value
        else -> value
    }
}

internal class PreviewJson(val fields: List<JsonField>): StructuredDocument {
    private val identifier=Regex("[A-Za-z_][A-Za-z0-9_]*")

    fun path(index: Int): String {
        val parts=ArrayList<String>()
        var i=index
        while(i>0) {
            val field=fields[i]
            parts+=when {
                fields[field.parent].type==JsonToken.BEGIN_ARRAY -> field.key
                identifier.matches(field.key) -> "."+field.key
                else -> "["+JSONObject.quote(field.key)+"]"
            }
            i=field.parent
        }
        return parts.asReversed().joinToString("",prefix="$")
    }

    fun visible(expanded: Set<Int>,query: String): List<Int> {
        val rows=ArrayList<Int>()
        var i=if(fields.first().children==0) 0 else 1
        while(i<fields.size) {
            val field=fields[i]
            if(query.isNotEmpty()) {
                if(field.key.contains(query,true) || field.value.contains(query,true)) rows.add(i)
                i++
            } else {
                rows.add(i)
                i=if(i in expanded) i+1 else field.after
            }
        }
        return rows
    }
}

internal fun parseJson(source: String): PreviewJson? {
    val budget=PreviewBudget()
    val fields=ArrayList<JsonField>()
    try {
        JsonReader(StringReader(source)).use {reader->
            fun read(parent: Int,depth: Int,key: String) {
                require(depth<=64 && key.length<=1024)
                val type=reader.peek()
                val value=when(type) {
                    JsonToken.NUMBER,JsonToken.STRING -> reader.nextString()
                    JsonToken.BOOLEAN -> reader.nextBoolean().toString()
                    JsonToken.NULL -> {reader.nextNull();"null"}
                    JsonToken.BEGIN_OBJECT -> {reader.beginObject();""}
                    JsonToken.BEGIN_ARRAY -> {reader.beginArray();""}
                    else -> error("Invalid JSON token")
                }
                require(value.length<=65_536)
                budget.charge(192L+2L*(key.length+value.length))
                val index=fields.size
                val field=JsonField(parent,depth,key,type,value)
                fields.add(field)
                if(field.branch) {
                    val array=type==JsonToken.BEGIN_ARRAY
                    while(reader.hasNext()) {
                        read(index,depth+1,if(array) "[${field.children}]" else reader.nextName())
                        field.children++
                    }
                    if(array) reader.endArray() else reader.endObject()
                }
                field.after=fields.size
            }
            read(-1,0,"$")
            if(reader.peek()!=JsonToken.END_DOCUMENT) return null
        }
    } catch(_: Exception) {return null}
    return PreviewJson(fields)
}
