package io.github.r1x1.concertina

import android.util.Xml
import java.io.FilterInputStream
import java.io.InputStream
import java.io.DataInputStream
import java.net.URI
import java.util.zip.ZipFile
import org.xmlpull.v1.XmlPullParser

/** Office files are ZIP packages. Read only specific document parts, within a shared budget.
 * Never resolve a relationship against the phone or the server, or expand XML document types. */
internal class OfficePackage(
    private val zip: ZipFile,private val newParser: ()->XmlPullParser={Xml.newPullParser()},
) {
    val model=PreviewBudget()
    private var budget=PreviewBudget.capacity*2
    private var tokens=budget/12
    private var parts=512

    fun contains(path: String)=zip.getEntry(path)!=null

    fun read(path: String,visit: XmlPullParser.(Int)->Unit) {
        require(--parts>=0)
        val part=requireNotNull(zip.getEntry(path))
        require(part.size in 0..budget)
        budget-=part.size
        XmlInput(zip.getInputStream(part),part.size).use {stream->
            parse(stream,visit)
            require(stream.remaining==0L && stream.read()==-1)
        }
    }

    private fun parse(stream: XmlInput,visit: XmlPullParser.(Int)->Unit) {
        val xml=newParser()
        xml.setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES,true)
        if(xml.getFeature(XmlPullParser.FEATURE_PROCESS_DOCDECL)) {
            xml.setFeature(XmlPullParser.FEATURE_PROCESS_DOCDECL,false)
        }
        xml.setInput(stream,null)
        while(true) {
            stream.beginToken()
            val token=xml.nextToken()
            require(--tokens>=0 && xml.depth<=96)
            when(token) {
                XmlPullParser.END_DOCUMENT -> return
                XmlPullParser.DOCDECL -> error("Document types are not supported")
                XmlPullParser.ENTITY_REF -> {require(xml.text!=null);xml.visit(XmlPullParser.TEXT)}
                XmlPullParser.CDSECT -> xml.visit(XmlPullParser.TEXT)
                XmlPullParser.START_TAG,XmlPullParser.TEXT,XmlPullParser.END_TAG -> xml.visit(token)
            }
        }
    }

    fun relationships(path: String): Map<String,String> {
        val rel=path.substringBeforeLast('/')+"/_rels/"+path.substringAfterLast('/')+".rels"
        if(!contains(rel)) return emptyMap()
        val relativeTo=URI("/$path")
        val root="/"+path.substringBefore('/')+"/"
        val links=HashMap<String,String>()
        read(rel) {event->
            if(event!=XmlPullParser.START_TAG || name!="Relationship" || attr("TargetMode")=="External") return@read
            val id=attr("Id") ?: return@read
            val target=attr("Target") ?: return@read
            if(id.length>128 || target.length>1024) return@read
            val address=runCatching {relativeTo.resolve(target).normalize()}.getOrNull() ?: return@read
            if(address.isAbsolute || address.rawAuthority!=null || address.query!=null) return@read
            val part=address.path?.takeIf {it.startsWith(root)}?.drop(1) ?: return@read
            model.charge(192L+2L*(id.length+part.length))
            if(part.split('/').none {it==".." || it=="."} && contains(part)) links[id]=part
        }
        return links
    }
}

// Do not trust the ZIP directory alone. Also stop a single pathological XML
// token from causing the pull parser to buffer an entire decompressed part.
private class XmlInput(input: InputStream,size: Long): FilterInputStream(input) {
    var remaining=size
        private set
    private var tokenBytes=0
    fun beginToken() {tokenBytes=0}
    private fun consumed(count: Int) {
        remaining-=count
        tokenBytes+=count
        require(remaining>=0 && tokenBytes<=1024*1024)
    }
    override fun read()=super.read().also {if(it>=0) consumed(1)}
    override fun read(bytes: ByteArray,offset: Int,length: Int)=
        super.read(bytes,offset,length).also {if(it>0) consumed(it)}
    override fun skip(n: Long)=0L
}

internal fun XmlPullParser.attr(key: String): String? {
    for(i in 0 until attributeCount) if(getAttributeName(i)==key) return getAttributeValue(i)
    return null
}

internal fun XmlPullParser.relationshipId(): String? {
    for(i in 0 until attributeCount) {
        if(getAttributeName(i)=="id" && getAttributeNamespace(i).endsWith("/relationships")) return getAttributeValue(i)
    }
    return null
}

internal fun ZipFile.readPart(path: String,limit: Int): ByteArray {
    val part=requireNotNull(getEntry(path))
    require(part.size in 0L..limit.toLong())
    val bytes=ByteArray(part.size.toInt())
    DataInputStream(getInputStream(part)).use {
        it.readFully(bytes)
        require(it.read()==-1)
    }
    return bytes
}
