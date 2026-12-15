package io.github.r1x1.concertina

import android.content.*
import android.database.Cursor
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.os.ParcelFileDescriptor
import java.io.FileNotFoundException
import java.io.IOException
import java.util.UUID
import java.util.concurrent.Semaphore

// Keep ordinary text directly pasteable. Leave headroom for other Binder traffic
// and stream larger clips through a grant for a single, unguessable URI.
internal const val INLINE_CLIP_CHARS=256*1024
internal const val MAX_CLIP_CHARS=PREVIEW_TEXT_BYTES

class TextClipProvider: ContentProvider() {
    private data class Clip(val uri: Uri,val text: String)
    companion object {
        @Volatile private var current: Clip?=null
        private val readers=Semaphore(2)
        internal fun publish(context: Context,label: String,text: String) {
            require(text.length<=MAX_CLIP_CHARS)
            val manager=context.getSystemService(ClipboardManager::class.java)
            if(text.length<=INLINE_CLIP_CHARS) {
                manager.setPrimaryClip(ClipData.newPlainText(label,text))
                current=null
                return
            }
            val uri=Uri.parse("content://${context.packageName}.clipboard/${UUID.randomUUID()}")
            val previous=current
            current=Clip(uri,text)
            try {
                manager.setPrimaryClip(ClipData(label,arrayOf("text/plain"),ClipData.Item(uri)))
            } catch(error: Exception) {
                current=previous
                throw error
            }
            // Keep no persistent copy, and never retain superseded strings in callbacks.
            Handler(Looper.getMainLooper()).postDelayed({
                if(current?.uri==uri) current=null
            },60*60*1000L)
        }
    }

    override fun onCreate()=true
    override fun getType(uri: Uri)=if(current?.uri==uri) "text/plain" else null
    override fun openFile(uri: Uri,mode: String): ParcelFileDescriptor {
        val clip=current?.takeIf {it.uri==uri && mode=="r"} ?: throw FileNotFoundException()
        if(!readers.tryAcquire()) throw FileNotFoundException("Clipboard busy")
        try {
            return openPipeHelper(uri,"text/plain",null,clip) {pipe,_,_,_,_->
                try {
                    ParcelFileDescriptor.AutoCloseOutputStream(pipe).bufferedWriter().use {out->
                        var start=0
                        while(start<clip.text.length) {
                            val count=minOf(8192,clip.text.length-start)
                            out.write(clip.text,start,count)
                            start+=count
                        }
                    }
                } catch(_: IOException) {
                    // The receiving app closed its end of the pipe.
                } finally {readers.release()}
            }
        } catch(error: Exception) {
            readers.release()
            throw error
        }
    }
    override fun query(uri: Uri,projection: Array<out String>?,selection: String?,
        selectionArgs: Array<out String>?,sortOrder: String?): Cursor?=null
    override fun insert(uri: Uri,values: ContentValues?): Uri?=null
    override fun delete(uri: Uri,selection: String?,selectionArgs: Array<out String>?)=0
    override fun update(uri: Uri,values: ContentValues?,selection: String?,selectionArgs: Array<out String>?)=0
}
